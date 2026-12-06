from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import time
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional

from .bwapi_ini import temporary_bot_config, temporary_bwapi_ini
from .cherryvis import summarize_trace
from .config import EnvConfig, RUNS_DIR, SCENARIOS_PATH
from .replay import analyze_replay_file


_EXCEPTION_RE = re.compile(r"(Exception|Error)(:|\s|$)")


def load_scenarios(scenarios_path: Path = SCENARIOS_PATH) -> Dict[str, Dict[str, Any]]:
    if not scenarios_path.exists():
        return {}
    data = json.loads(scenarios_path.read_text(encoding="utf-8"))
    if isinstance(data, dict) and "scenarios" in data and isinstance(data["scenarios"], dict):
        return data["scenarios"]
    return data if isinstance(data, dict) else {}


def scan_maps(starcraft_dir: Optional[Path]) -> List[str]:
    if not starcraft_dir:
        return []
    maps_dir = starcraft_dir / "maps"
    if not maps_dir.exists():
        return []
    found: List[str] = []
    for ext in ("*.scx", "*.scm"):
        for p in maps_dir.rglob(ext):
            try:
                found.append(str(p.relative_to(starcraft_dir)).replace("\\", "/"))
            except ValueError:
                found.append(str(p))
    return sorted(found)


def check_java_arch(java_exe: Optional[Path]) -> Dict[str, Any]:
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


def build_ecgberht_jar(cfg: EnvConfig, log_path: Optional[Path] = None) -> Dict[str, Any]:
    gradlew = cfg.repo_dir / ("gradlew.bat" if os.name == "nt" else "gradlew")
    env = os.environ.copy()
    if cfg.java_home:
        env["JAVA_HOME"] = str(cfg.java_home)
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


def extract_bot_log_errors(log_path: Path) -> Dict[str, Any]:
    if not log_path.exists():
        return {"exists": False, "exception_count": 0, "samples": []}
    lines = log_path.read_text(encoding="utf-8", errors="replace").splitlines()
    samples: List[str] = []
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


def _terminate_proc(proc: Optional[subprocess.Popen[Any]]) -> None:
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


def run_headless_scenario(
    cfg: EnvConfig,
    scenario_name: Optional[str] = None,
    map_path: Optional[str] = None,
    game_type: Optional[str] = None,
    enemy_race: Optional[str] = None,
    enemy_count: Optional[int] = None,
    opponent: Optional[str] = None,
    opponent_dll: Optional[str] = None,
    force_strat: Optional[str] = None,
    test_scenario_mode: Optional[bool] = None,
    build_jar: bool = True,
    max_frames: Optional[int] = None,
    timeout_seconds: Optional[int] = None,
    local_speed: int = 0,
) -> Dict[str, Any]:
    """
    Launch Ecgberht + StarCraft 1.16.1 via bwheadless (no GUI) for a predefined scenario or custom map,
    capturing replay.rep, CherryVis trace.json, and bot.log cleanly into tools/bw-test-mcp/runs/<run_id>/.

    Opponent modes for bwheadless multiplayer lobby:
    - "self" (default): Ecgberht vs Ecgberht mirror over Local PC (SMEM), both at localSpeed=0.
    - "dll": Ecgberht vs an opponent BWAPI AI DLL (requires opponent_dll).
    - "idle": 2nd bwheadless joins over LAN without BWAPI (for UMS micro triggers / passive opponent).
    """
    scenarios = load_scenarios()
    scenario_cfg: Dict[str, Any] = {}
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
            "bwheadless.exe not found. Set BWHEADLESS_EXE env var, place bwheadless.exe in STARCRAFT_DIR, "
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

    effective_game_type = game_type or scenario_cfg.get("game_type", "MELEE")
    effective_enemy_race = enemy_race or scenario_cfg.get("enemy_race", "Terran")
    effective_enemy_count = int(enemy_count if enemy_count is not None else scenario_cfg.get("enemy_count", 1))
    effective_timeout = int(timeout_seconds or scenario_cfg.get("timeout_seconds") or cfg.default_timeout_seconds)
    effective_max_frames = max_frames if max_frames is not None else scenario_cfg.get("max_frames")
    effective_opponent_dll = opponent_dll or scenario_cfg.get("opponent_dll")
    effective_opponent = opponent or scenario_cfg.get("opponent") or ("dll" if effective_opponent_dll else "self")
    if effective_opponent == "self":
        effective_enemy_race = "Terran"

    # Resolve map path on disk so bwheadless -m gets an exact path
    map_file = Path(effective_map)
    if not map_file.is_absolute():
        map_file = cfg.starcraft_dir / effective_map
    if not map_file.exists():
        raise FileNotFoundError(f"Map file not found: {map_file}")

    run_label = re.sub(r"[^a-zA-Z0-9._-]", "_", scenario_name or map_file.stem)
    run_id = f"{datetime.now().strftime('%Y%m%d_%H%M%S')}_{run_label}"
    run_dir = RUNS_DIR / run_id
    run_dir.mkdir(parents=True, exist_ok=True)

    # Optional Gradle fatJar build
    build_result: Optional[Dict[str, Any]] = None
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

    ai_setting = f"NULL, {effective_opponent_dll}" if (effective_opponent == "dll" and effective_opponent_dll) else "NULL"
    ini_updates: Dict[str, Dict[str, str]] = {
        "ai": {
            "ai": ai_setting,
            "ai_dbg": ai_setting,
        },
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
    }

    bot_overrides: Dict[str, Any] = {
        "bwapiConfig": {
            "localSpeed": int(local_speed),
            "frameSkip": 0,
            "userInput": False,
            "completeMapInformation": False,
        },
        "ecgConfig": {
            "debugConsole": False,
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

    bot_log_path = run_dir / "bot.log"
    opp_bot_log_path = run_dir / "opponent_bot.log"
    bwh_host_log_path = run_dir / "bwheadless_host.log"
    bwh_join_log_path = run_dir / "bwheadless_join.log"
    trace_path = run_dir / "trace.json"
    opp_trace_dir = run_dir / "opponent_trace"

    bot_proc: Optional[subprocess.Popen[Any]] = None
    opp_bot_proc: Optional[subprocess.Popen[Any]] = None
    bwh_host_proc: Optional[subprocess.Popen[Any]] = None
    bwh_join_proc: Optional[subprocess.Popen[Any]] = None
    timed_out = False
    started_at = time.time()
    game_name = f"mcp_{run_id[-10:]}"
    net_flag = "--lan" if effective_opponent == "idle" else "--localpc"

    with temporary_bwapi_ini(bwapi_ini, ini_updates), temporary_bot_config(cfg.bot_config_json, bot_overrides):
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

            # 1. Host bwheadless instance (Player 1: Ecgberht)
            host_cmd = [
                str(bwheadless),
                "-e",
                str(cfg.starcraft_exe),
                "-l",
                str(bwapi_dll),
                "--installpath",
                str(cfg.starcraft_dir),
                "-h",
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

            # 3. Join bwheadless instance (Player 2: self / DLL / idle)
            join_cmd = [
                str(bwheadless),
                "-e",
                str(cfg.starcraft_exe),
                "--installpath",
                str(cfg.starcraft_dir),
                "-j",
                "-n",
                "Ecgberht_P2" if effective_opponent == "self" else "Opponent",
                "-r",
                effective_enemy_race,
                "-g",
                game_name,
                net_flag,
                *cfg.bwheadless_extra_args,
            ]
            if effective_opponent != "idle":
                join_cmd[3:3] = ["-l", str(bwapi_dll)]
            bwh_join_proc = subprocess.Popen(
                join_cmd,
                cwd=str(cfg.starcraft_dir),
                stdout=join_log,
                stderr=subprocess.STDOUT,
            )

            # 4. If self-play mirror, connect Ecgberht Java BWAPI client #2 to Join instance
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
    copied_replay: Optional[Path] = None
    if sc_replay_path.exists():
        copied_replay = run_dir / "replay.rep"
        shutil.copy2(sc_replay_path, copied_replay)

    # Run immediate automated analysis
    bot_errors = extract_bot_log_errors(bot_log_path)
    cherryvis_summary = summarize_trace(trace_path) if trace_path.exists() else None
    replay_summary = None
    if copied_replay and cfg.resolved_screp_exe and cfg.resolved_screp_exe.exists():
        try:
            replay_summary = analyze_replay_file(cfg.resolved_screp_exe, copied_replay)
        except Exception as exc:
            replay_summary = {"error": str(exc)}

    meta = {
        "run_id": run_id,
        "scenario": scenario_name,
        "map": effective_map,
        "game_type": effective_game_type,
        "opponent_mode": effective_opponent,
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

    summary = {
        "ok": not timed_out and bot_errors["exception_count"] == 0,
        "meta": meta,
        "bot_log_errors": bot_errors,
        "cherryvis_summary": cherryvis_summary,
        "replay_summary": replay_summary,
    }
    (run_dir / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    return summary


def list_recorded_runs(limit: int = 20) -> List[Dict[str, Any]]:
    if not RUNS_DIR.exists():
        return []
    runs: List[Dict[str, Any]] = []
    for entry in sorted(RUNS_DIR.iterdir(), reverse=True):
        if not entry.is_dir():
            continue
        meta_path = entry / "meta.json"
        meta = json.loads(meta_path.read_text(encoding="utf-8")) if meta_path.exists() else {"run_id": entry.name}
        runs.append(meta)
        if len(runs) >= limit:
            break
    return runs


def analyze_recorded_run(cfg: EnvConfig, run_id: str) -> Dict[str, Any]:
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

    all_anomalies: List[Dict[str, Any]] = []
    if bot_errors["exception_count"] > 0:
        all_anomalies.append({
            "source": "bot.log",
            "type": "java_exceptions",
            "severity": "critical",
            "count": bot_errors["exception_count"],
            "samples": bot_errors["samples"][:5],
        })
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
