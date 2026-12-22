from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import threading
import time
import uuid
from datetime import datetime
from pathlib import Path
from typing import Any

from .bwapi_ini import temporary_bot_config, temporary_bwapi_ini
from .cherryvis import summarize_trace
from .config import DEFAULT_REPO_ROOT, RUNS_DIR, SCENARIOS_PATH, EnvConfig
from .generated_maps import (
    discover_bw_map_specs,
    discover_generated_maps,
    resolve_map_for_starcraft,
)
from .replay import analyze_replay_file
from .sscait import detect_bwapi_version, get_installed_bot


def _resolve_tournament_module(bwapi_dll: Path | None) -> Path | None:
    """Resolve matching BASIL/BWAIShotgun Tournament Module DLL (enables setGUI(false) + max speed)."""
    ver = detect_bwapi_version(bwapi_dll)
    ver_map = {"4.1.2": "TM_412.dll", "4.2.0": "TM_420.dll", "4.4.0": "TM_440.dll", "3.7.5": "TM_375.dll"}
    if not ver or ver not in ver_map:
        return None
    from .config import MCP_ROOT

    tm_path = MCP_ROOT / "bin" / "tm" / ver_map[ver]
    return tm_path if tm_path.exists() else None

_RUN_LOCK = threading.Lock()
_EXCEPTION_RE =re.compile(r"(Exception|Error)(:|\s|$)")


def load_scenarios(
    scenarios_path: Path = SCENARIOS_PATH,
    cfg: EnvConfig | None = None,
) -> dict[str, dict[str, Any]]:
    scenarios: dict[str, dict[str, Any]] = {}
    if scenarios_path.exists():
        data = json.loads(scenarios_path.read_text(encoding="utf-8"))
        if isinstance(data, dict) and "scenarios" in data and isinstance(data["scenarios"], dict):
            scenarios = {k: dict(v) for k, v in data["scenarios"].items() if isinstance(v, dict)}
        elif isinstance(data, dict):
            scenarios = {k: dict(v) for k, v in data.items() if isinstance(v, dict)}

    effective_cfg = cfg if cfg is not None else (EnvConfig(repo_dir=DEFAULT_REPO_ROOT) if scenarios_path == SCENARIOS_PATH else None)
    if effective_cfg is not None:
        for name, spec_entry in discover_bw_map_specs(effective_cfg).items():
            if name not in scenarios:
                scenarios[name] = spec_entry
            else:
                # Preserve scenarios.json values while surfacing live compilation/sync metadata
                merged = dict(scenarios[name])
                merged.setdefault("spec_file", spec_entry.get("spec_file"))
                merged["dist_compiled"] = spec_entry["dist_compiled"]
                merged["dist_scx_path"] = spec_entry["dist_scx_path"]
                merged["synced_to_starcraft"] = spec_entry["synced_to_starcraft"]
                scenarios[name] = merged

    return scenarios


def scan_maps(starcraft_dir: Path | None, cfg: EnvConfig | None = None) -> list[str]:
    found: set[str] = set()
    if starcraft_dir:
        maps_dir = starcraft_dir / "maps"
        if maps_dir.exists():
            for ext in ("*.scx", "*.scm"):
                for p in maps_dir.rglob(ext):
                    try:
                        found.add(str(p.relative_to(starcraft_dir)).replace("\\", "/"))
                    except ValueError:
                        found.add(str(p))
    if cfg is not None:
        for entry in discover_generated_maps(cfg):
            found.add(str(entry["relative_map_path"]))
    return sorted(found)


def check_java_arch(java_exe: Path | None) -> dict[str, Any]:
    if not java_exe or not java_exe.exists():
        return {"found": False}
    try:
        proc = subprocess.run([str(java_exe), "-version"], capture_output=True, text=True, timeout=5)
        out = (proc.stderr + "\n" + proc.stdout).strip()
        is_64 = "64-Bit" in out or "amd64" in out.lower()
        return {
            "found": True,
            "path": str(java_exe),
            "version_output": out.splitlines()[:3],
            "is_64_bit": is_64,
            "bwapi4j_32bit_warning": is_64,
        }
    except Exception as exc:
        return {"found": True, "path": str(java_exe), "error": str(exc)}


def build_ecgberht_jar(cfg: EnvConfig, log_path: Path | None = None) -> dict[str, Any]:
    gradlew = cfg.repo_dir / ("gradlew.bat" if os.name == "nt" else "gradlew")
    env = os.environ.copy()
    if cfg.java_home:
        env["JAVA_HOME"] = str(cfg.java_home)
    # Not during a headless game, because the bot loads its classes from this jar
    with _RUN_LOCK:
        proc = subprocess.run(
            [str(gradlew), "fatJar", "--no-daemon"],
            cwd=str(cfg.repo_dir),
            env=env,
            capture_output=True,
            text=True,
            timeout=180,
        )
    if log_path:
        log_path.write_text(proc.stdout + "\n" + proc.stderr, encoding="utf-8", errors="replace")
    return {
        "ok": proc.returncode == 0,
        "returncode": proc.returncode,
        "jar_exists": cfg.bot_jar.exists(),
        "jar_path": str(cfg.bot_jar),
        "stderr_tail": proc.stderr.splitlines()[-15:] if proc.returncode != 0 else [],
    }


def extract_bot_log_errors(log_path: Path) -> dict[str, Any]:
    if not log_path.exists():
        return {"exists": False, "exception_count": 0, "samples": []}
    lines = log_path.read_text(encoding="utf-8", errors="replace").splitlines()
    samples: list[str] = []
    for idx, line in enumerate(lines):
        if _EXCEPTION_RE.search(line) and "at " not in line[:6]:
            snippet = "\n".join(lines[idx : idx + 4])
            samples.append(snippet)
    return {
        "exists": True,
        "total_lines": len(lines),
        "exception_count": len(samples),
        "samples": samples[:10],
    }


def _list_windows_pids(image_name: str) -> set[int]:
    """Snapshot running PIDs for a given Windows image name (DropLauncher TaskTracker pattern)."""
    if os.name != "nt":
        return set()
    try:
        proc = subprocess.run(
            ["tasklist", "/FI", f"IMAGENAME eq {image_name}", "/FO", "CSV", "/NH"],
            capture_output=True,
            text=True,
            timeout=5,
        )
        pids: set[int] = set()
        for line in proc.stdout.splitlines():
            parts = [p.strip('"') for p in line.split(",")]
            if len(parts) >= 2 and parts[0].lower() == image_name.lower() and parts[1].isdigit():
                pids.add(int(parts[1]))
        return pids
    except Exception:
        return set()


def _kill_pid(pid: int) -> None:
    if os.name != "nt":
        return
    try:
        subprocess.run(["taskkill", "/F", "/PID", str(pid)], capture_output=True, timeout=5)
    except Exception:
        pass


def _prepare_opponent_installpath(
    run_dir: Path,
    base_bwapi_ini: Path,
    installed_opp: dict[str, Any] | None,
    direct_dll: str | None,
    rel_replay: str,
) -> Path:
    """
    Create an isolated --installpath directory for Player 2 so opponent bots using
    different BWAPI versions (4.1.2 / 4.2.0 / 4.4.0) and different bot types
    (AI_MODULE DLL vs EXE / JAVA_JNI / JAVA_MIRROR client) never collide with Ecgberht's bwapi.ini or read/write dirs.
    """
    opp_root = run_dir / "opp_install"
    opp_bwapi_data = opp_root / "bwapi-data"
    opp_bwapi_data.mkdir(parents=True, exist_ok=True)
    (opp_bwapi_data / "read").mkdir(exist_ok=True)
    (opp_bwapi_data / "write").mkdir(exist_ok=True)
    (opp_bwapi_data / "logs").mkdir(exist_ok=True)
    (opp_bwapi_data / "BWTA2").mkdir(exist_ok=True)
    (opp_bwapi_data / "BWTA").mkdir(exist_ok=True)

    # Preload shared BWTA/BWTA2 map analysis cache so BWTA2 bots do not spend 40-60s analyzing maps and LAN-dropping
    from .config import MCP_ROOT

    bwta2_cache = MCP_ROOT / "bots" / "_bwta2_cache"
    if bwta2_cache.exists():
        shutil.copytree(bwta2_cache, opp_bwapi_data / "BWTA2", dirs_exist_ok=True)
        shutil.copytree(bwta2_cache, opp_bwapi_data / "BWTA", dirs_exist_ok=True)

    # Copy opponent's read/ directory and AI/ config files if present so learning/config files work
    if installed_opp and installed_opp.get("ai_dir"):
        src_ai = Path(installed_opp["ai_dir"])
        bot_root = src_ai.parent
        src_read = bot_root / "read"
        if src_read.exists():
            shutil.copytree(src_read, opp_bwapi_data / "read", dirs_exist_ok=True)
        if src_ai.exists():
            opp_ai_dir = opp_bwapi_data / "AI"
            opp_ai_dir.mkdir(exist_ok=True)
            for f in src_ai.iterdir():
                if f.is_file() and f.suffix.lower() not in (".dll", ".exe", ".pdb"):
                    shutil.copy2(f, opp_ai_dir / f.name)

    bot_type = (
        str(installed_opp.get("bot_type", "")).upper() if installed_opp else ("AI_MODULE" if direct_dll else "CLIENT")
    )
    opp_ai_entry = "NULL"
    if bot_type == "AI_MODULE":
        opp_ai_entry = str(installed_opp["entry_file"]) if installed_opp else str(direct_dll)

    opp_bwapi_dll_path = (
        Path(installed_opp["bwapi_dll"])
        if installed_opp and installed_opp.get("bwapi_dll") and Path(installed_opp["bwapi_dll"]).exists()
        else None
    )
    opp_tm = _resolve_tournament_module(opp_bwapi_dll_path)

    from .bwapi_ini import patch_ini_text

    orig_ini = base_bwapi_ini.read_text(encoding="utf-8", errors="replace")
    opp_ai_section: dict[str, str] = {"ai": opp_ai_entry, "ai_dbg": opp_ai_entry}
    if opp_tm:
        opp_ai_section["tournament"] = str(opp_tm)
    opp_ini_text = patch_ini_text(
        orig_ini,
        {
            "ai": opp_ai_section,
            "auto_menu": {
                "auto_menu": "OFF",
                "pause_dbg": "OFF",
                "auto_restart": "OFF",
                "save_replay": "",
            },
            "config": {
                "holiday": "OFF",
                "shared_memory": "OFF" if bot_type == "AI_MODULE" else "ON",
            },
            "starcraft": {
                "speed_override": "0",
                "sound": "OFF",
                "drop_players": "ON",
            },
        },
    )
    (opp_bwapi_data / "bwapi.ini").write_text(opp_ini_text, encoding="utf-8")
    return opp_root


def _detect_bwheadless_capabilities(bwheadless: Path) -> dict[str, bool]:
    """
    Detect ByteKeeper/bwheadless fork capabilities vs upstream tscmoo/bwheadless.
    ByteKeeper's fork takes `-h <player_count>` and `-gs <gamespeed>` (3 = Normal / LF3).
    """
    try:
        proc = subprocess.run([str(bwheadless), "--help"], capture_output=True, text=True, timeout=5)
        out = (proc.stdout or "") + "\n" + (proc.stderr or "")
        return {
            "host_takes_count": "--host <n>" in out or "-h,  --host <n>" in out,
            "supports_gamespeed": "--gamespeed" in out or "-gs" in out,
        }
    except Exception:
        return {"host_takes_count": False, "supports_gamespeed": False}


def _launch_opponent_client(
    installed_opp: dict[str, Any],
    java_exe: Path,
    opp_log: Any,
    java_home: Path | None,
) -> subprocess.Popen[Any] | None:
    """Launch an external client process for JAVA_JNI / JAVA_MIRROR / EXE bots (returns None for AI_MODULE DLLs)."""
    bot_type = str(installed_opp.get("bot_type", "")).upper()
    if bot_type == "AI_MODULE":
        return None
    entry = Path(installed_opp["entry_file"])
    cwd = Path(installed_opp.get("ai_dir") or entry.parent)
    env = os.environ.copy()
    if java_home:
        env["JAVA_HOME"] = str(java_home)

    if "JAVA" in bot_type or entry.suffix.lower() == ".jar":
        # Prefer custom launcher script if bundled, else run jar directly with 32-bit mise JVM
        run_bat = cwd / "run_proxy.bat"
        if run_bat.exists():
            return subprocess.Popen(
                ["cmd", "/c", str(run_bat)], cwd=str(cwd), env=env, stdout=opp_log, stderr=subprocess.STDOUT
            )
        return subprocess.Popen(
            [str(java_exe), "-jar", str(entry)], cwd=str(cwd), env=env, stdout=opp_log, stderr=subprocess.STDOUT
        )

    if bot_type == "EXE" or entry.suffix.lower() == ".exe":
        return subprocess.Popen([str(entry)], cwd=str(cwd), env=env, stdout=opp_log, stderr=subprocess.STDOUT)

    return None


def _terminate_proc(proc: subprocess.Popen[Any] | None) -> None:
    if proc is None or proc.poll() is not None:
        return
    try:
        proc.terminate()
        proc.wait(timeout=5)
    except Exception:
        try:
            proc.kill()
        except Exception:
            pass


def build_bot_overrides(
    scenario_cfg: dict[str, Any],
    game_type: str,
    force_strat: str | None = None,
    test_scenario_mode: bool | None = None,
    local_speed: int = 0,
) -> dict[str, dict[str, Any]]:
    """Changes to the bot's `config.json` for a scenario."""
    bot_overrides: dict[str, dict[str, Any]] = {
        "bwapiConfig": {
            "localSpeed": int(local_speed),
            "frameSkip": 16 if int(local_speed) == 0 else 0,
            "userInput": False,
            "completeMapInformation": False,
        },
        "ecgConfig": {
            "debugConsole": True,  # Without it the bot hides its exceptions, so `max_exceptions` always passes
            "debugScreen": False,
            "debugText": False,
            "sounds": False,
            "enableCherryVisDump": True,
            "enableSkyCladObserver": False,
        },
    }
    if isinstance(scenario_cfg.get("bot_config_overrides"), dict):
        for sec, vals in scenario_cfg["bot_config_overrides"].items():
            if isinstance(vals, dict) and sec in bot_overrides:
                bot_overrides[sec].update(vals)
    if force_strat is not None:
        bot_overrides["ecgConfig"]["forceStrat"] = force_strat
    if test_scenario_mode is not None:
        bot_overrides["ecgConfig"]["testScenarioMode"] = bool(test_scenario_mode)
    elif game_type == "USE_MAP_SETTINGS":
        bot_overrides["ecgConfig"].setdefault("testScenarioMode", True)
    return bot_overrides


def run_headless_scenario(
    cfg: EnvConfig,
    scenario_name: str | None = None,
    map_path: str | None = None,
    game_type: str | None = None,
    enemy_race: str | None = None,
    enemy_count: int | None = None,
    opponent: str | None = None,
    opponent_bot: str | None = None,
    opponent_dll: str | None = None,
    force_strat: str | None = None,
    test_scenario_mode: bool | None = None,
    build_jar: bool = True,
    max_frames: int | None = None,
    timeout_seconds: int | None = None,
    local_speed: int = 0,
) -> dict[str, Any]:
    """
    Launch Ecgberht + StarCraft 1.16.1 via bwheadless for a predefined scenario or custom map,
    capturing replay.rep, CherryVis trace.json, and bot.log cleanly into tools/bw-test-mcp/runs/<run_id>/.

    Execution modes:
    - SINGLE_PLAYER (used automatically for UMS maps or opponent="blizzard"):
      Runs bwheadless --headful with bwapi.ini [auto_menu] SINGLE_PLAYER (USE_MAP_SETTINGS or MELEE vs Blizzard AI).
    - MULTIPLAYER headless (SMEM Local PC, zero GUI, LF3 latency):
      * opponent="self" (default for melee): Ecgberht vs Ecgberht mirror at localSpeed=0.
      * opponent_bot="<name>": Ecgberht vs a downloaded SSCAIT / local bot (Zerg, Protoss, Terran; DLL/JAR/EXE).
      * opponent="dll" + opponent_dll="<path>": Ecgberht vs a direct BWAPI AI DLL.
      * opponent="idle": 2nd bwheadless joins over LAN without BWAPI.
    """
    scenarios = load_scenarios(cfg=cfg)
    scenario_cfg: dict[str, Any] = {}
    if scenario_name:
        if scenario_name not in scenarios:
            raise ValueError(f"Unknown scenario '{scenario_name}'. Available: {sorted(scenarios.keys())}")
        scenario_cfg = dict(scenarios[scenario_name])

    effective_map = map_path or scenario_cfg.get("map")
    if not effective_map:
        raise ValueError("Either 'scenario' (with a map) or 'map_path' must be provided.")

    if not cfg.starcraft_dir or not cfg.starcraft_dir.exists():
        raise FileNotFoundError(
            "StarCraft directory is not configured or does not exist. "
            "Set STARCRAFT_DIR env var, pass starcraft_dir, or call configure_environment."
        )
    bwheadless = cfg.resolved_bwheadless_exe
    if not bwheadless or not bwheadless.exists():
        raise FileNotFoundError(
            "bwheadless executable not found. Set BWHEADLESS_EXE env var, place bwheadless_lf3.exe in bin/ or STARCRAFT_DIR, "
            "or call configure_environment."
        )
    bwapi_ini = cfg.bwapi_ini
    if not bwapi_ini or not bwapi_ini.exists():
        raise FileNotFoundError(f"bwapi.ini not found at {bwapi_ini}")
    bwapi_dll = cfg.resolved_bwapi_dll
    if not bwapi_dll or not bwapi_dll.exists():
        raise FileNotFoundError(f"BWAPI.dll not found at {bwapi_dll}")
    java_exe = cfg.java_exe
    if not java_exe or not java_exe.exists():
        raise FileNotFoundError("Java executable not found via mise/JAVA_HOME/PATH.")

    # Resolve & stage map on disk (auto-staging compiled bw-map-mcp dist maps into STARCRAFT_DIR)
    map_file, rel_map_str, is_generated_map = resolve_map_for_starcraft(cfg, str(effective_map))

    # Generated maps from bw-map-mcp are UMS scenarios by default unless a multiplayer opponent or explicit game_type is requested
    has_explicit_multiplayer_opp = bool(
        opponent_bot
        or opponent_dll
        or scenario_cfg.get("opponent_bot")
        or scenario_cfg.get("opponent_dll")
        or opponent in ("self", "dll", "idle")
    )
    default_game_type = "USE_MAP_SETTINGS" if (is_generated_map and not has_explicit_multiplayer_opp) else "MELEE"
    effective_game_type = game_type or scenario_cfg.get("game_type", default_game_type)
    effective_mode = scenario_cfg.get(
        "mode", "SINGLE_PLAYER" if effective_game_type == "USE_MAP_SETTINGS" else "MULTIPLAYER"
    )
    effective_enemy_race = enemy_race or scenario_cfg.get("enemy_race", "Terran")
    effective_enemy_count = int(enemy_count if enemy_count is not None else scenario_cfg.get("enemy_count", 1))
    effective_timeout = int(timeout_seconds or scenario_cfg.get("timeout_seconds") or cfg.default_timeout_seconds)
    effective_max_frames = max_frames if max_frames is not None else scenario_cfg.get("max_frames")

    effective_opponent_bot_name = opponent_bot or scenario_cfg.get("opponent_bot")
    installed_opp: dict[str, Any] | None = None
    if effective_opponent_bot_name:
        installed_opp = get_installed_bot(effective_opponent_bot_name)
        if installed_opp is None:
            raise FileNotFoundError(
                f"Opponent bot '{effective_opponent_bot_name}' is not installed locally. "
                "Download it first with download_sscait_bot or register it with install_local_bot."
            )

    effective_opponent_dll = opponent_dll or scenario_cfg.get("opponent_dll")
    if installed_opp and str(installed_opp.get("bot_type", "")).upper() == "AI_MODULE":
        effective_opponent_dll = installed_opp.get("entry_file")

    if installed_opp:
        effective_opponent = "bot"
        effective_enemy_race = enemy_race or str(installed_opp.get("race", effective_enemy_race))
    elif effective_opponent_dll:
        effective_opponent = "dll"
    else:
        effective_opponent = (
            opponent
            or scenario_cfg.get("opponent")
            or (
                "blizzard"
                if (effective_game_type == "USE_MAP_SETTINGS" or effective_mode == "SINGLE_PLAYER")
                else "self"
            )
        )

    use_single_player = (
        effective_game_type == "USE_MAP_SETTINGS"
        or effective_opponent == "blizzard"
        or (
            effective_mode == "SINGLE_PLAYER"
            and not installed_opp
            and effective_opponent not in ("self", "dll", "idle")
        )
    )
    if effective_opponent == "self":
        effective_enemy_race = "Terran"

    run_label = re.sub(r"[^a-zA-Z0-9._-]", "_", scenario_name or map_file.stem)
    run_id = f"{datetime.now().strftime('%Y%m%d_%H%M%S')}_{run_label}_{uuid.uuid4().hex[:4]}"
    run_dir = RUNS_DIR / run_id
    run_dir.mkdir(parents=True, exist_ok=True)

    # Optional Gradle fatJar build
    build_result: dict[str, Any] | None = None
    if build_jar or not cfg.bot_jar.exists():
        build_result = build_ecgberht_jar(cfg, log_path=run_dir / "build.log")
        if not build_result["ok"]:
            return {
                "ok": False,
                "run_id": run_id,
                "stage": "build",
                "build": build_result,
            }

    # Prepare replay path inside StarCraft's maps/replays so BWAPI can always write it, then copy to run_dir
    rel_replay = f"maps/replays/mcp_{run_id}.rep"
    sc_replay_path = cfg.starcraft_dir / rel_replay
    sc_replay_path.parent.mkdir(parents=True, exist_ok=True)

    if use_single_player:
        ini_updates: dict[str, dict[str, str]] = {
            "ai": {
                "ai": "NULL",
                "ai_dbg": "NULL",
            },
            "auto_menu": {
                "auto_menu": "SINGLE_PLAYER",
                "pause_dbg": "OFF",
                "character_name": "FIRST",
                "race": "Terran",
                "enemy_count": str(effective_enemy_count),
                "enemy_race": effective_enemy_race,
                "game_type": effective_game_type,
                "map": rel_map_str.replace("\\", "/"),
                "auto_restart": "OFF",
                "save_replay": rel_replay,
            },
            "config": {
                "holiday": "OFF",
                "shared_memory": "ON",
            },
            "window": {
                "windowed": "ON",
            },
            "starcraft": {
                "sound": "OFF",
            },
        }
    else:
        # Host always uses Ecgberht's external Java client (NULL); opponent uses isolated --installpath!
        host_tm = _resolve_tournament_module(bwapi_dll)
        host_ai_section: dict[str, str] = {
            "ai": "NULL",
            "ai_dbg": "NULL",
        }
        if host_tm:
            host_ai_section["tournament"] = str(host_tm)
        ini_updates = {
            "ai": host_ai_section,
            "auto_menu": {
                "auto_menu": "OFF",
                "pause_dbg": "OFF",
                "auto_restart": "OFF",
                "save_replay": rel_replay.replace("/", "\\"),
            },
            "config": {
                "holiday": "OFF",
                "shared_memory": "ON",
            },
            "starcraft": {
                "speed_override": "0",
                "sound": "OFF",
            },
        }

    bot_overrides = build_bot_overrides(
        scenario_cfg, effective_game_type, force_strat, test_scenario_mode, local_speed
    )

    bot_log_path = run_dir / "bot.log"
    opp_bot_log_path = run_dir / "opponent_bot.log"
    bwh_host_log_path = run_dir / "bwheadless_host.log"
    bwh_join_log_path = run_dir / "bwheadless_join.log"
    trace_path = run_dir / "trace.json"
    opp_trace_dir = run_dir / "opponent_trace"

    bot_proc: subprocess.Popen[Any] | None = None
    opp_bot_proc: subprocess.Popen[Any] | None = None
    bwh_host_proc: subprocess.Popen[Any] | None = None
    bwh_join_proc: subprocess.Popen[Any] | None = None
    timed_out = False
    game_name =f"mcp_{run_id[-10:]}"
    net_flag = "--lan" if effective_opponent == "idle" else "--localpc"

    # Both files are shared, so a second run at the same time would back up the patched versions
    with (
        _RUN_LOCK,
        temporary_bwapi_ini(bwapi_ini, ini_updates),
        temporary_bot_config(cfg.bot_config_json, bot_overrides),
    ):
        started_at = time.time()
        bot_env = os.environ.copy()
        bot_env["ECGBERHT_CHERRYVIS_DIR"] = str(run_dir)
        if effective_max_frames is not None and int(effective_max_frames) > 0:
            bot_env["ECGBERHT_MAX_FRAMES"] = str(int(effective_max_frames))
        if cfg.java_home:
            bot_env["JAVA_HOME"] = str(cfg.java_home)

        with (
            bot_log_path.open("w", encoding="utf-8") as bot_log,
            bwh_host_log_path.open("w", encoding="utf-8") as host_log,
            bwh_join_log_path.open("w", encoding="utf-8") as join_log,
            opp_bot_log_path.open("w", encoding="utf-8") as opp_log,
        ):
            # Snapshot StarCraft.exe PIDs before launch (DropLauncher TaskTracker pattern)
            pre_sc_pids = _list_windows_pids("StarCraft.exe")

            if use_single_player:
                # Single-player UMS or vs Blizzard AI via bwheadless --headful + bwapi.ini [auto_menu].
                # Launch minimized without stealing focus (SW_SHOWMINNOACTIVE=7) so StarCraft does not clip the mouse.
                sp_cmd = [
                    str(bwheadless),
                    "--headful",
                    "-e",
                    str(cfg.starcraft_exe),
                    "-l",
                    str(bwapi_dll),
                    "--installpath",
                    str(cfg.starcraft_dir),
                    *cfg.bwheadless_extra_args,
                ]
                sp_kwargs: dict[str, Any] = {}
                if os.name == "nt":
                    si = subprocess.STARTUPINFO()
                    si.dwFlags |= subprocess.STARTF_USESHOWWINDOW
                    si.wShowWindow = 7  # SW_SHOWMINNOACTIVE
                    sp_kwargs["startupinfo"] = si
                bwh_host_proc = subprocess.Popen(
                    sp_cmd,
                    cwd=str(cfg.starcraft_dir),
                    stdout=host_log,
                    stderr=subprocess.STDOUT,
                    **sp_kwargs,
                )
                time.sleep(1.5)
                bot_proc = subprocess.Popen(
                    [str(java_exe), "-jar", str(cfg.bot_jar)],
                    cwd=str(cfg.repo_dir),
                    env=bot_env,
                    stdout=bot_log,
                    stderr=subprocess.STDOUT,
                )
            else:
                # Detect ByteKeeper/bwheadless fork (-h <n> and -gs 3 LF3) vs upstream tscmoo (-h)
                bwh_caps = _detect_bwheadless_capabilities(bwheadless)
                host_flag = ["-h", "2"] if bwh_caps["host_takes_count"] else ["-h"]
                gs_flags = ["-gs", "3"] if bwh_caps["supports_gamespeed"] else []

                # 1. Host bwheadless instance (Player 1: Ecgberht)
                host_env = os.environ.copy()
                host_env["BWAPI_CONFIG_INI"] = str(bwapi_ini)
                host_cmd = [
                    str(bwheadless),
                    "-e",
                    str(cfg.starcraft_exe),
                    "-l",
                    str(bwapi_dll),
                    "--installpath",
                    str(cfg.starcraft_dir),
                    *host_flag,
                    *gs_flags,
                    "-m",
                    str(map_file),
                    "-n",
                    "Ecgberht",
                    "-r",
                    "Terran",
                    "-g",
                    game_name,
                    net_flag,
                    *cfg.bwheadless_extra_args,
                ]
                bwh_host_proc = subprocess.Popen(
                    host_cmd,
                    cwd=str(cfg.starcraft_dir),
                    env=host_env,
                    stdout=host_log,
                    stderr=subprocess.STDOUT,
                )
                time.sleep(1.5)

                # 2. Connect Ecgberht Java BWAPI client #1 to Host instance
                bot_proc = subprocess.Popen(
                    [str(java_exe), "-jar", str(cfg.bot_jar)],
                    cwd=str(cfg.repo_dir),
                    env=bot_env,
                    stdout=bot_log,
                    stderr=subprocess.STDOUT,
                )
                time.sleep(2.0)

                # 3. Join bwheadless instance (Player 2: self / SSCAIT bot / DLL / idle)
                # Uses an isolated --installpath + BWAPI_CONFIG_INI + cwd when running an external bot/DLL
                # so BWAPI 4.1.2 / 4.2.0 / 4.4.0 and DLL/EXE/JAVA bots never clash with Ecgberht's bwapi.ini.
                opp_display_name = (
                    installed_opp["name"]
                    if installed_opp
                    else ("Ecgberht_P2" if effective_opponent == "self" else "Opponent")
                )
                opp_bwapi_dll = (
                    Path(installed_opp["bwapi_dll"])
                    if installed_opp and installed_opp.get("bwapi_dll") and Path(installed_opp["bwapi_dll"]).exists()
                    else bwapi_dll
                )
                isolated_opp = installed_opp is not None or effective_opponent == "dll"
                opp_install_path = (
                    _prepare_opponent_installpath(run_dir, bwapi_ini, installed_opp, effective_opponent_dll, rel_replay)
                    if isolated_opp
                    else cfg.starcraft_dir
                )
                join_env = os.environ.copy()
                join_env["BWAPI_CONFIG_INI"] = str(opp_install_path / "bwapi-data" / "bwapi.ini")
                if installed_opp and installed_opp.get("ai_dir"):
                    join_env["PATH"] = str(installed_opp["ai_dir"]) + os.pathsep + join_env.get("PATH", "")
                join_cmd = [
                    str(bwheadless),
                    "-e",
                    str(cfg.starcraft_exe),
                    "--installpath",
                    str(opp_install_path),
                    "-j",
                    *gs_flags,
                    "-n",
                    opp_display_name[:24],
                    "-r",
                    effective_enemy_race,
                    "-g",
                    game_name,
                    net_flag,
                    *cfg.bwheadless_extra_args,
                ]
                if effective_opponent != "idle":
                    join_cmd[3:3] = ["-l", str(opp_bwapi_dll)]
                bwh_join_proc = subprocess.Popen(
                    join_cmd,
                    cwd=str(opp_install_path if isolated_opp else cfg.starcraft_dir),
                    env=join_env,
                    stdout=join_log,
                    stderr=subprocess.STDOUT,
                )

                # 4. Launch external client process for Player 2 when self-play or JAR/EXE client bot
                if effective_opponent == "self":
                    time.sleep(1.5)
                    opp_env = os.environ.copy()
                    opp_env["ECGBERHT_CHERRYVIS_DIR"] = str(opp_trace_dir)
                    if cfg.java_home:
                        opp_env["JAVA_HOME"] = str(cfg.java_home)
                    opp_bot_proc = subprocess.Popen(
                        [str(java_exe), "-jar", str(cfg.bot_jar)],
                        cwd=str(cfg.repo_dir),
                        env=opp_env,
                        stdout=opp_log,
                        stderr=subprocess.STDOUT,
                    )
                elif installed_opp:
                    time.sleep(1.5)
                    opp_bot_proc = _launch_opponent_client(installed_opp, java_exe, opp_log, cfg.java_home)

            try:
                deadline = started_at + effective_timeout
                while time.time() < deadline:
                    # Match completes cleanly when trace.json is written or host exits
                    if trace_path.exists() and trace_path.stat().st_size > 0:
                        time.sleep(2.0)  # Let BWAPI finish flushing the .rep file
                        break
                    if bwh_host_proc.poll() is not None:
                        time.sleep(1.5)
                        break
                    if bot_proc.poll() is not None and (time.time() - started_at) > 8.0:
                        break
                    time.sleep(0.5)
                else:
                    timed_out = True
            finally:
                _terminate_proc(bwh_host_proc)
                _terminate_proc(bwh_join_proc)
                _terminate_proc(bot_proc)
                _terminate_proc(opp_bot_proc)
                # Kill any StarCraft.exe children spawned by bwheadless
                for pid in _list_windows_pids("StarCraft.exe") - pre_sc_pids:
                    _kill_pid(pid)

    elapsed_s = round(time.time() - started_at, 2)

    # Copy replay into run_dir if StarCraft saved it
    copied_replay: Path | None = None
    if sc_replay_path.exists():
        copied_replay = run_dir / "replay.rep"
        shutil.copy2(sc_replay_path, copied_replay)

    # Run immediate automated analysis
    bot_errors = extract_bot_log_errors(bot_log_path)
    cherryvis_summary = summarize_trace(trace_path) if trace_path.exists() else None
    replay_summary = None
    if copied_replay and cfg.resolved_screp_exe and cfg.resolved_screp_exe.exists():
        try:
            replay_summary = analyze_replay_file(cfg.resolved_screp_exe, copied_replay, player_name="Ecgberht")
        except Exception as exc:
            replay_summary = {"error": str(exc)}

    meta = {
        "run_id": run_id,
        "scenario": scenario_name,
        "map": effective_map,
        "game_type": effective_game_type,
        "execution_mode": "SINGLE_PLAYER" if use_single_player else "MULTIPLAYER_HEADLESS",
        "opponent_mode": effective_opponent,
        "opponent_bot": effective_opponent_bot_name,
        "enemy_race": effective_enemy_race,
        "elapsed_wall_seconds": elapsed_s,
        "timed_out": timed_out,
        "has_trace": trace_path.exists(),
        "has_replay": copied_replay is not None,
        "bot_exit_code": bot_proc.returncode if bot_proc else None,
        "bwheadless_host_exit_code": bwh_host_proc.returncode if bwh_host_proc else None,
        "bwheadless_join_exit_code": bwh_join_proc.returncode if bwh_join_proc else None,
    }
    (run_dir / "meta.json").write_text(json.dumps(meta, indent=2), encoding="utf-8")

    played = meta["has_trace"] or meta["has_replay"]
    summary = {
        "ok": played and not timed_out and bot_errors["exception_count"] == 0,
        "error": None if played else "The game left no trace and no replay. Check the exit codes in `meta`.",
        "meta": meta,
        "bot_log_errors": bot_errors,
        "cherryvis_summary": cherryvis_summary,
        "replay_summary": replay_summary,
    }
    (run_dir / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    return summary


def list_recorded_runs(limit: int = 20) -> list[dict[str, Any]]:
    if not RUNS_DIR.exists():
        return []
    runs: list[dict[str, Any]] = []
    # By date, because imported games have names without a date
    for entry in sorted(RUNS_DIR.iterdir(), key=lambda p: p.stat().st_mtime, reverse=True):
        if not entry.is_dir():
            continue
        meta_path = entry / "meta.json"
        try:
            meta = json.loads(meta_path.read_text(encoding="utf-8")) if meta_path.exists() else {"run_id": entry.name}
        except ValueError as exc:
            meta = {"run_id": entry.name, "error": f"Unreadable meta.json: {exc}"}
        runs.append(meta)
        if len(runs) >= limit:
            break
    return runs


def analyze_recorded_run(cfg: EnvConfig, run_id: str) -> dict[str, Any]:
    run_dir = RUNS_DIR / run_id
    if not run_dir.exists():
        raise FileNotFoundError(f"Run not found: {run_id}")
    meta_path = run_dir / "meta.json"
    meta = json.loads(meta_path.read_text(encoding="utf-8")) if meta_path.exists() else {"run_id": run_id}
    bot_errors = extract_bot_log_errors(run_dir / "bot.log")

    trace_path = run_dir / "trace.json"
    cherryvis = summarize_trace(trace_path) if trace_path.exists() else None

    replay_path = run_dir / "replay.rep"
    replay = None
    if replay_path.exists():
        if cfg.resolved_screp_exe and cfg.resolved_screp_exe.exists():
            replay = analyze_replay_file(cfg.resolved_screp_exe, replay_path)
        else:
            replay = {
                "replay_path": str(replay_path),
                "warning": "screp.exe not configured/found; install icza/screp to parse .rep files",
            }

    all_anomalies: list[dict[str, Any]] = []
    if bot_errors["exception_count"] > 0:
        all_anomalies.append(
            {
                "source": "bot.log",
                "type": "java_exceptions",
                "severity": "critical",
                "count": bot_errors["exception_count"],
                "samples": bot_errors["samples"][:5],
            }
        )
    if cherryvis:
        for a in cherryvis.get("anomalies", []):
            all_anomalies.append({"source": "cherryvis", **a})
    if isinstance(replay, dict):
        for a in replay.get("anomalies", []):
            all_anomalies.append({"source": "replay", **a})

    return {
        "run_id": run_id,
        "meta": meta,
        "combined_anomalies": all_anomalies,
        "bot_log_errors": bot_errors,
        "cherryvis": cherryvis,
        "replay": replay,
    }
