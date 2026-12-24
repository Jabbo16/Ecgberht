from __future__ import annotations

import contextlib
import csv
import json
import os
import re
import shlex
import shutil
import signal
import subprocess
import threading
import time
import uuid
from collections import Counter
from collections.abc import Callable
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime
from pathlib import Path
from typing import Any

from .cherryvis import summarize_trace
from .config import RUNS_DIR, EnvConfig
from .generated_maps import resolve_map_for_scdocker
from .replay import analyze_replay_file
from .runner import build_ecgberht_jar, extract_bot_log_errors, load_scenarios
from .sscait import BOTS_DIR, get_installed_bot

# Official BASIL BWAPI 4.4.0 DLL expected by sc-docker/scbw/bwapi.py
BASIL_BWAPI_440_URL = "https://raw.githubusercontent.com/Bytekeeper/BWAIShotgun/master/test-resources/BWAPI440.dll"
BASIL_BWAPI_440_MD5 = "cf7a19fe79fad87f88177c6e327eaedc"

DEFAULT_SCDOCKER_MAP = "sscait/(2)Benzene.scx"
VALID_SCBW_GAME_TYPES: frozenset[str] = frozenset(
    {
        "TOP_VS_BOTTOM",
        "MELEE",
        "FREE_FOR_ALL",
        "ONE_ON_ONE",
        "USE_MAP_SETTINGS",
        "CAPTURE_THE_FLAG",
        "GREED",
        "SLAUGHTER",
        "SUDDEN_DEATH",
        "TEAM_MELEE",
        "TEAM_FREE_FOR_ALL",
        "TEAM_CAPTURE_THE_FLAG",
    }
)

_BOT_TYPE_TO_SCBW = {
    "AI_MODULE": "AI_MODULE",
    "JAVA_JNI": "JAVA_JNI",
    "JAVA_MIRROR": "JAVA_JNI",
    "EXE": "EXE",
    "JYTHON": "JYTHON",
}


def _to_wsl_path(win_path: Path) -> str:
    """Convert a Windows Path (e.g. D:\\Users\\...) to a WSL mount path (/mnt/d/Users/...)."""
    if os.name != "nt":
        return str(win_path)
    resolved = str(win_path.resolve())
    if len(resolved) >= 2 and resolved[1] == ":":
        drive = resolved[0].lower()
        rest = resolved[2:].replace("\\", "/")
        return f"/mnt/{drive}{rest}"
    return resolved.replace("\\", "/")


def _run_linux(
    script: str,
    wsl_distro: str = "Ubuntu",
    timeout: int = 120,
) -> subprocess.CompletedProcess[str]:
    """Run a bash script inside WSL (on Windows) or natively (on Linux) via binary LF stdin."""
    if os.name == "nt":
        cmd = ["wsl", "-d", wsl_distro, "--", "bash", "-l"]
    else:
        cmd = ["bash", "-l"]
    normalized = (script.replace("\r\n", "\n") + "\n").encode("utf-8")
    proc = subprocess.Popen(
        cmd,
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        start_new_session=os.name != "nt",
    )
    try:
        stdout, stderr = proc.communicate(normalized, timeout=timeout)
    except BaseException:
        # Killing only bash would leave the programs it started running
        if os.name != "nt":
            with contextlib.suppress(ProcessLookupError):
                os.killpg(proc.pid, signal.SIGKILL)
        else:
            proc.kill()
        proc.communicate()
        raise
    return subprocess.CompletedProcess(
        args=cmd,
        returncode=proc.returncode,
        stdout=stdout.decode("utf-8", errors="replace"),
        stderr=stderr.decode("utf-8", errors="replace"),
    )


def _wsl_file_to_local(wsl_path: str, local_dst: Path, wsl_distro: str = "Ubuntu") -> bool:
    """Copy a file from WSL filesystem to a Windows local path via /mnt/..."""
    local_dst.parent.mkdir(parents=True, exist_ok=True)
    if os.name != "nt":
        src = Path(os.path.expanduser(wsl_path))
        if not src.exists():
            return False
        shutil.copy2(src, local_dst)
        return True
    dst_wsl = _to_wsl_path(local_dst)
    proc = _run_linux(
        f'if [ -f {shlex.quote(wsl_path)} ]; then cp -f {shlex.quote(wsl_path)} {shlex.quote(dst_wsl)} && echo OK; fi',
        wsl_distro=wsl_distro,
        timeout=30,
    )
    return proc.returncode == 0 and "OK" in proc.stdout and local_dst.exists()


def check_scdocker_environment(cfg: EnvConfig) -> dict[str, Any]:
    """Verify WSL/Linux Docker daemon, starcraft:game image, sc_net network, and scbw.play CLI."""
    distro = cfg.wsl_distro
    venv = cfg.scbw_venv
    scbw_dir = cfg.scbw_dir
    script = f"""
set -e
SCBW_DIR={shlex.quote(scbw_dir)}
SCBW_DIR="${{SCBW_DIR/#~/$HOME}}"
SCBW_VENV={shlex.quote(venv)}
SCBW_VENV="${{SCBW_VENV/#~/$HOME}}"
echo "DOCKER_VER=$(docker info --format '{{{{.ServerVersion}}}}' 2>/dev/null || echo MISSING)"
echo "HAS_GAME_IMG=$(docker images -q starcraft:game 2>/dev/null | head -n 1)"
echo "HAS_SC_NET=$(docker network ls --filter name=^sc_net$ -q 2>/dev/null | head -n 1)"
echo "HAS_SCBW=$([ -x "$SCBW_VENV/bin/scbw.play" ] && echo YES || echo NO)"
echo "BOTS=$(ls -1 "$SCBW_DIR/bots" 2>/dev/null | tr '\\n' ',' | sed 's/,$//')"
echo "MAPS=$(find "$SCBW_DIR/maps" -type f \\( -iname '*.scx' -o -iname '*.scm' \\) 2>/dev/null | sed "s|^$SCBW_DIR/maps/||" | head -n 50 | tr '\\n' ',' | sed 's/,$//')"
"""
    try:
        proc = _run_linux(script, wsl_distro=distro, timeout=20)
    except Exception as exc:
        return {"available": False, "wsl_distro": distro, "error": str(exc)}

    kv: dict[str, str] = {}
    for line in proc.stdout.splitlines():
        if "=" in line:
            k, v = line.split("=", 1)
            kv[k.strip()] = v.strip()

    docker_ver = kv.get("DOCKER_VER", "MISSING")
    has_img = bool(kv.get("HAS_GAME_IMG"))
    has_net = bool(kv.get("HAS_SC_NET"))
    has_scbw = kv.get("HAS_SCBW") == "YES"
    bots = [b for b in kv.get("BOTS", "").split(",") if b]
    maps = [m for m in kv.get("MAPS", "").split(",") if m]
    return {
        "available": docker_ver != "MISSING" and has_img and has_scbw,
        "wsl_distro": distro if os.name == "nt" else "native-linux",
        "docker_version": docker_ver if docker_ver != "MISSING" else None,
        "starcraft_game_image": has_img,
        "sc_net_exists": has_net,
        "scbw_play_ready": has_scbw,
        "installed_bots": bots,
        "installed_maps": maps,
    }


def _validate_game_id(raw: str) -> str:
    """Game ids go into shell scripts and paths, so only plain file names are allowed."""
    if not re.fullmatch(r"[A-Za-z0-9_-][A-Za-z0-9._-]*", raw):
        raise ValueError(f"Invalid game id {raw!r}: use only letters, digits, '.', '_' and '-'")
    return raw


def _sanitize_name(raw: str) -> str:
    return re.sub(r"[^a-zA-Z0-9_-]", "_", raw)


def sync_ecgberht_to_scdocker(
    cfg: EnvConfig,
    bot_name: str = "Ecgberht",
    force_strat: str | None = None,
    build_jar: bool = False,
    clean_learning: bool = False,
    enable_cherryvis: bool = True,
    test_scenario_mode: bool = False,
    jar: Path | None = None,
) -> dict[str, Any]:
    """
    Copy Ecgberht.jar (or another `jar`), config.json, bot.json, and BASIL BWAPI 4.4.0 DLL into ~/.scbw/bots/<bot_name>/.
    """
    if jar is None and (build_jar or not cfg.bot_jar.exists()):
        build_res = build_ecgberht_jar(cfg)
        if not build_res.get("ok"):
            raise RuntimeError(f"Failed to build Ecgberht.jar: {build_res}")

    safe_bot = _sanitize_name(bot_name)
    jar_wsl = _to_wsl_path(jar or cfg.bot_jar)
    scbw_dir = cfg.scbw_dir

    bot_config = {
        "bwapiConfig": {
            "localSpeed": 0,
            "frameSkip": 0,
            "userInput": False,
            "completeMapInformation": False,
        },
        "ecgConfig": {
            "debugConsole": True,  # Without it the bot hides its exceptions
            "debugScreen": False,
            "debugText": False,
            "enableLatCom": True,
            "sounds": False,
            "sscait": False,
            "enableSkyCladObserver": False,
            "forceStrat": force_strat or "",
            "testScenarioMode": bool(test_scenario_mode),
            "enableCherryVisDump": bool(enable_cherryvis),
            "enableCherryVisDraw": True,
            "enableCherryVisHeatmaps": False,
            "cherryVisOnlyLosses": False,
            "debugDisableAttack": False,
            "humanMode": False,
        },
    }
    bot_meta = {
        "name": safe_bot,
        "race": "Terran",
        "botType": "JAVA_JNI",
    }

    cfg_json_str = json.dumps(bot_config, indent=2)
    meta_json_str = json.dumps(bot_meta, indent=2)

    clean_cmd = (
        f'rm -rf "$SCBW_DIR/bots/{safe_bot}/read/"* "$SCBW_DIR/bots/{safe_bot}/write/"*'
        if clean_learning
        else ":"
    )
    script = f"""
set -euo pipefail
SCBW_DIR={shlex.quote(scbw_dir)}
SCBW_DIR="${{SCBW_DIR/#~/$HOME}}"
BOT_DIR="$SCBW_DIR/bots/{safe_bot}"
mkdir -p "$BOT_DIR/AI" "$BOT_DIR/read" "$BOT_DIR/write"
{clean_cmd}
cp -f {shlex.quote(jar_wsl)} "$BOT_DIR/AI/Ecgberht.jar"
if [ ! -f "$BOT_DIR/BWAPI.dll" ] || [ "$(md5sum "$BOT_DIR/BWAPI.dll" | awk '{{print $1}}')" != "{BASIL_BWAPI_440_MD5}" ]; then
    if [ -f "$SCBW_DIR/bots/Ecgberht/BWAPI.dll" ] && [ "$(md5sum "$SCBW_DIR/bots/Ecgberht/BWAPI.dll" | awk '{{print $1}}')" = "{BASIL_BWAPI_440_MD5}" ]; then
        cp -f "$SCBW_DIR/bots/Ecgberht/BWAPI.dll" "$BOT_DIR/BWAPI.dll"
    else
        curl -fsSL {shlex.quote(BASIL_BWAPI_440_URL)} -o "$BOT_DIR/BWAPI.dll"
    if ! echo "{BASIL_BWAPI_440_MD5}  $BOT_DIR/BWAPI.dll" | md5sum -c --status; then
      rm -f "$BOT_DIR/BWAPI.dll"
      echo "The downloaded BWAPI.dll has a wrong checksum" >&2
      exit 1
    fi
    fi
fi
cat > "$BOT_DIR/bot.json" << 'EOF_META'
{meta_json_str}
EOF_META
cat > "$BOT_DIR/AI/config.json" << 'EOF_CFG'
{cfg_json_str}
EOF_CFG
echo "SYNCED_ECGBERHT={safe_bot}"
"""
    proc = _run_linux(script, wsl_distro=cfg.wsl_distro, timeout=60)
    if proc.returncode != 0:
        raise RuntimeError(f"Failed to sync Ecgberht to sc-docker:\n{proc.stderr or proc.stdout}")
    return {"bot_name": safe_bot, "force_strat": force_strat or "", "jar": str(jar or cfg.bot_jar)}


def sync_opponent_and_map_to_scdocker(
    cfg: EnvConfig,
    opponent_bot: str,
    map_path: str,
) -> dict[str, Any]:
    """
    Ensure opponent bot (from tools/bw-test-mcp/bots/<name> if present locally),
    BWTA2 cache, map file, and sc_net docker network exist in ~/.scbw/.
    """
    scbw_dir = cfg.scbw_dir
    installed = get_installed_bot(opponent_bot)

    # Resolve map path on host (including bw-map-mcp/dist generated maps and STARCRAFT_DIR)
    win_map_file, scbw_map_rel = resolve_map_for_scdocker(cfg, map_path)

    lines = [
        "set -euo pipefail",
        f"SCBW_DIR={shlex.quote(scbw_dir)}",
        'SCBW_DIR="${SCBW_DIR/#~/$HOME}"',
        'mkdir -p "$SCBW_DIR/bots" "$SCBW_DIR/maps" "$SCBW_DIR/bwapi-data/BWTA" "$SCBW_DIR/bwapi-data/BWTA2" "$SCBW_DIR/games"',
        "docker network inspect sc_net >/dev/null 2>&1 || docker network create sc_net >/dev/null",
    ]

    # Sync BWTA2 cache if present
    bwta2_cache = BOTS_DIR / "_bwta2_cache"
    if bwta2_cache.exists():
        lines.append(f'cp -f {shlex.quote(_to_wsl_path(bwta2_cache))}/* "$SCBW_DIR/bwapi-data/BWTA2/" 2>/dev/null || true')

    # Sync map file if found on host
    if win_map_file is not None:
        map_dst = f'"$SCBW_DIR"/maps/{shlex.quote(scbw_map_rel)}'
        lines.append(f'mkdir -p "$(dirname {map_dst})"')
        lines.append(f"cp -f {shlex.quote(_to_wsl_path(win_map_file))} {map_dst}")

    # Sync opponent bot from local bw-test-mcp/bots/ if present
    if installed:
        ai_dir = Path(installed["ai_dir"])
        bot_src_dir = Path(installed["bot_dir"]) if installed.get("bot_dir") else ai_dir.parent
        main_bin = Path(installed.get("entry_file") or installed.get("binary_path"))
        bwapi_dll = Path(installed["bwapi_dll"]) if installed.get("bwapi_dll") else None
        scbw_type = _BOT_TYPE_TO_SCBW.get(str(installed.get("bot_type", "AI_MODULE")), "AI_MODULE")
        opp_name = str(installed["name"])
        opp_race = str(installed.get("race", "Random"))
        meta_json = json.dumps({"name": opp_name, "race": opp_race, "botType": scbw_type}, indent=2)

        if "/" in opp_name or opp_name in ("", ".", ".."):
            raise ValueError(f"Invalid opponent bot name: {opp_name!r}")
        opp_dst = f'"$SCBW_DIR"/bots/{shlex.quote(opp_name)}'
        lines.append(f"mkdir -p {opp_dst}/AI {opp_dst}/supplementalAI {opp_dst}/read {opp_dst}/write")
        if bwapi_dll and bwapi_dll.exists():
            lines.append(f"cp -f {shlex.quote(_to_wsl_path(bwapi_dll))} {opp_dst}/BWAPI.dll")

        # Put primary binary + non-DLL/EXE/JAR configs in AI/, extra DLL dependencies in supplementalAI/
        # so scbw's single-candidate glob in AI/ never fails (e.g. libgmp-10.dll, libmpfr-4.dll).
        main_ext = main_bin.suffix.lower()
        for item in ai_dir.iterdir():
            if not item.is_file():
                continue
            item_wsl = _to_wsl_path(item)
            if item.resolve() == main_bin.resolve() or item.suffix.lower() != main_ext:
                lines.append(f"cp -f {shlex.quote(item_wsl)} {opp_dst}/AI/{shlex.quote(item.name)}")
            else:
                lines.append(f"cp -f {shlex.quote(item_wsl)} {opp_dst}/supplementalAI/{shlex.quote(item.name)}")

        read_src = bot_src_dir / "read"
        if read_src.exists():
            lines.append(f"cp -rf {shlex.quote(_to_wsl_path(read_src))}/. {opp_dst}/read/ 2>/dev/null || true")

        lines.append(f"cat > {opp_dst}/bot.json << 'EOF_OPP'\n{meta_json}\nEOF_OPP")

    proc = _run_linux("\n".join(lines), wsl_distro=cfg.wsl_distro, timeout=60)
    if proc.returncode != 0:
        raise RuntimeError(f"Failed to sync opponent/map to sc-docker:\n{proc.stderr or proc.stdout}")
    # `opponent_bot` can be part of the name, but sc-docker needs the full one
    full_name = str(installed["name"]) if installed else opponent_bot
    return {"opponent_bot": full_name, "scbw_map_rel": scbw_map_rel, "synced_from_local": bool(installed)}


def _parse_frames_csv(csv_path: Path) -> dict[str, Any]:
    if not csv_path.exists():
        return {}
    rows: list[dict[str, str]] = []
    with csv_path.open("r", encoding="utf-8", errors="replace", newline="") as f:
        reader = csv.DictReader(f)
        for row in reader:
            rows.append(row)
    if not rows:
        return {}

    def _f(row: dict[str, str], key: str) -> float:
        try:
            return float(row.get(key, 0) or 0)
        except ValueError:
            return 0.0

    last = rows[-1]
    max_frame_ms = max(_f(r, "frame_time_max") for r in rows)
    avg_frame_ms = sum(_f(r, "frame_time_avg") for r in rows) / len(rows)
    lag_55 = sum(1 for r in rows if _f(r, "frame_time_max") >= 55.0)
    lag_1000 = sum(1 for r in rows if _f(r, "frame_time_max") >= 1000.0)
    total_minerals = sum(_f(r, "minerals_gathered") for r in rows)
    total_spent_m = sum(_f(r, "minerals_spent") for r in rows)
    total_gas = sum(_f(r, "gas_gathered") for r in rows)
    total_spent_g = sum(_f(r, "gas_spent") for r in rows)
    peak_supply = max(int(_f(r, "supply_used")) for r in rows)
    final_frame = int(_f(last, "frame_count"))
    return {
        "final_frame": final_frame,
        "duration_time": f"{final_frame // 24 // 60:02d}:{(final_frame // 24) % 60:02d}",
        "max_frame_time_ms": round(max_frame_ms, 2),
        "avg_frame_time_ms": round(avg_frame_ms, 2),
        "seconds_over_55ms": lag_55,
        "seconds_over_1000ms": lag_1000,
        "peak_supply_used": peak_supply // 2,
        "minerals_gathered": int(total_minerals),
        "minerals_spent": int(total_spent_m),
        "gas_gathered": int(total_gas),
        "gas_spent": int(total_spent_g),
    }


def _parse_unit_events_csv(csv_path: Path) -> dict[str, Any]:
    if not csv_path.exists():
        return {}
    own_completed: Counter[str] = Counter()
    own_lost: Counter[str] = Counter()
    enemy_seen: Counter[str] = Counter()
    enemy_destroyed: Counter[str] = Counter()
    seen_ids: set[str] = set()

    with csv_path.open("r", encoding="utf-8", errors="replace", newline="") as f:
        reader = csv.DictReader(f)
        for row in reader:
            ev = (row.get("event_type") or "").strip()
            own = (row.get("player_owned") or "").strip().lower() == "true"
            utype = (row.get("unit_type") or "").strip()
            uid = (row.get("unit_id") or "").strip()
            if not utype or utype.startswith("Resource_") or utype.startswith("Critter_"):
                continue
            if ev == "unitComplete" and own:
                own_completed[utype] += 1
            elif ev == "unitDestroy":
                if own:
                    own_lost[utype] += 1
                else:
                    enemy_destroyed[utype] += 1
            elif ev == "unitShow" and not own and uid and uid not in seen_ids:
                seen_ids.add(uid)
                enemy_seen[utype] += 1

    return {
        "own_completed": dict(own_completed.most_common(15)),
        "own_lost": dict(own_lost.most_common(15)),
        "enemy_seen": dict(enemy_seen.most_common(15)),
        "enemy_destroyed": dict(enemy_destroyed.most_common(15)),
    }


def _extract_chats_and_alerts(replay_summary: dict[str, Any] | None, screp_exe: Path | None, replay_path: Path) -> dict[str, Any]:
    """Extract in-game chat messages, strategy info, and opponent unit training from screp -cmds."""
    if not screp_exe or not screp_exe.exists() or not replay_path.exists():
        return {}
    try:
        proc = subprocess.run(
            [str(screp_exe), "-cmds", str(replay_path)],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=45,
        )
        if proc.returncode != 0 or not proc.stdout.strip():
            return {}
        data = json.loads(proc.stdout)
    except Exception:
        return {}

    header = data.get("Header") or {}
    players = header.get("Players") or []
    cmds = (data.get("Commands") or {}).get("Cmds") or []

    ecg = next((p for p in players if "ecgberht" in str(p.get("Name", "")).lower()), players[0] if players else None)
    opp = next((p for p in players if ecg is None or p.get("ID") != ecg.get("ID")), None)

    chats: list[dict[str, Any]] = []
    start_strat: str | None = None
    end_strat: str | None = None
    alerts: list[str] = []

    opp_trains: Counter[str] = Counter()
    ecg_trains: Counter[str] = Counter()

    for c in cmds:
        t = (c.get("Type") or {}).get("Name", "")
        frame = int(c.get("Frame", 0))
        if t == "Chat":
            msg = str(c.get("Message", ""))
            ts = f"{frame // 24 // 60:02d}:{(frame // 24) % 60:02d}"
            chats.append({"frame": frame, "time": ts, "message": msg})
            m_pick = re.search(r"(?:lets pick|Forcing|picking)\s+([A-Za-z0-9_]+)", msg)
            if m_pick and start_strat is None:
                start_strat = m_pick.group(1)
                end_strat = start_strat
            m_trans = re.search(r"(?:Transitioning.*?to|Aborting opening .+? to)\s+([A-Za-z0-9_]+)", msg)
            if m_trans:
                end_strat = m_trans.group(1)
            if any(
                k in msg
                for k in (
                    "Transitioning",
                    "Aborting opening",
                    "Lurker",
                    "Spire",
                    "9 pool",
                    "Overpool",
                    "12 Hatch",
                    "Bad zerg",
                    "Mutalisk",
                    "Carrier",
                    "Dark Templar",
                )
            ):
                alerts.append(f"{ts} {msg}")
        elif t in ("Train", "Unit Morph"):
            uname = str((c.get("Unit") or {}).get("Name", "?"))
            pid = c.get("PlayerID")
            if ecg and pid == ecg.get("ID"):
                ecg_trains[uname] += 1
            elif opp and pid == opp.get("ID"):
                opp_trains[uname] += 1

    return {
        "start_strat": start_strat,
        "end_strat": end_strat,
        "alerts": alerts,
        "chats": chats,
        "ecgberht_trains": dict(ecg_trains.most_common()),
        "opponent_trains": dict(opp_trains.most_common()),
    }


def _analyze_local_scdocker_dir(
    run_dir: Path,
    screp_exe: Path | None,
    meta: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Build unified diagnostic analysis from an imported sc-docker game directory."""
    scores_0: dict[str, Any] = {}
    scores_1: dict[str, Any] = {}
    result_json: dict[str, Any] = {}

    for fname, target in (
        ("scores_0.json", scores_0),
        ("scores_1.json", scores_1),
        ("result.json", result_json),
    ):
        p = run_dir / fname
        if p.exists():
            try:
                target.update(json.loads(p.read_text(encoding="utf-8", errors="replace")))
            except Exception:
                pass

    frames_0 = _parse_frames_csv(run_dir / "frames_0.csv")
    frames_1 = _parse_frames_csv(run_dir / "frames_1.csv")
    units_0 = _parse_unit_events_csv(run_dir / "unit_events_0.csv")
    bot_errors = extract_bot_log_errors(run_dir / "bot.log")

    trace_path = run_dir / "trace.json"
    cherryvis_summary: dict[str, Any] | None = None
    if trace_path.exists():
        try:
            cherryvis_summary = summarize_trace(trace_path)
        except Exception as exc:
            cherryvis_summary = {"error": str(exc), "trace_path": str(trace_path)}

    replay_path = run_dir / "replay.rep"
    replay_summary: dict[str, Any] | None = None
    if replay_path.exists() and screp_exe and screp_exe.exists():
        try:
            replay_summary = analyze_replay_file(
                screp_exe=screp_exe,
                replay_path=replay_path,
                player_name="Ecgberht",
            )
        except Exception as exc:
            replay_summary = {"error": str(exc), "replay_path": str(replay_path)}

    extra_cmds = _extract_chats_and_alerts(replay_summary, screp_exe, replay_path)

    win = scores_0.get("is_winner")
    if win is None and isinstance(result_json.get("winner"), int):
        win = result_json["winner"] == 0

    gv = (cherryvis_summary or {}).get("game_values") or {}
    start_strat = extra_cmds.get("start_strat") or gv.get("startStrat")
    end_strat = extra_cmds.get("end_strat") or gv.get("endStrat")

    return {
        "ok": True,
        "meta": meta or {},
        "win": win,
        "crashed": bool(scores_0.get("is_crashed", False)),
        "opponent_crashed": bool(scores_1.get("is_crashed", False)),
        "nostart": bool(scores_0.get("is_nostart", False)),
        "opponent_nostart": bool(scores_1.get("is_nostart", False)),
        "timed_out": bool(scores_0.get("timed_out", False)),
        "start_strat": start_strat,
        "end_strat": end_strat,
        "alerts": extra_cmds.get("alerts", []),
        "scores": {"ecgberht": scores_0, "opponent": scores_1},
        "frame_telemetry": {"ecgberht": frames_0, "opponent": frames_1},
        "unit_events": units_0,
        "trains": {
            "ecgberht": extra_cmds.get("ecgberht_trains", {}),
            "opponent": extra_cmds.get("opponent_trains", {}),
        },
        "bot_log_errors": bot_errors,
        "cherryvis_summary": cherryvis_summary,
        "replay_summary": replay_summary,
        "chats": extra_cmds.get("chats", []),
    }


def _import_scdocker_game(
    cfg: EnvConfig,
    game_name: str,
    run_dir: Path,
) -> dict[str, bool]:
    """Copy replay, scores, frames.csv, unit_events.csv, and logs from ~/.scbw/games/<game_name> to run_dir."""
    _validate_game_id(game_name)
    scbw_dir = cfg.scbw_dir
    game_base = f"{scbw_dir}/games/{game_name}"
    mapping = {
        f"{game_base}/player_0.rep": run_dir / "replay.rep",
        f"{game_base}/player_1.rep": run_dir / "opponent_replay.rep",
        f"{game_base}/result.json": run_dir / "result.json",
        f"{game_base}/logs_0/bot.log": run_dir / "bot.log",
        f"{game_base}/logs_0/game.log": run_dir / "game_0.log",
        f"{game_base}/logs_0/scores.json": run_dir / "scores_0.json",
        f"{game_base}/logs_0/frames.csv": run_dir / "frames_0.csv",
        f"{game_base}/logs_0/unit_events.csv": run_dir / "unit_events_0.csv",
        f"{game_base}/logs_1/bot.log": run_dir / "opponent_bot.log",
        f"{game_base}/logs_1/game.log": run_dir / "game_1.log",
        f"{game_base}/logs_1/scores.json": run_dir / "scores_1.json",
        f"{game_base}/logs_1/frames.csv": run_dir / "frames_1.csv",
        f"{game_base}/logs_1/unit_events.csv": run_dir / "unit_events_1.csv",
    }

    run_dir.mkdir(parents=True, exist_ok=True)
    dst_wsl = _to_wsl_path(run_dir)
    # Single batched shell call for fast import
    copy_cmds = [
        f"SCBW_DIR={shlex.quote(scbw_dir)}",
        'SCBW_DIR="${SCBW_DIR/#~/$HOME}"',
        f'if [ -d "$SCBW_DIR/games/{game_name}" ]; then G="$SCBW_DIR/games/{game_name}"; '
        f'elif [ -d "$SCBW_DIR/games/GAME_{game_name}" ]; then G="$SCBW_DIR/games/GAME_{game_name}"; '
        f'else G="$SCBW_DIR/games/{game_name}"; fi',
        f'D={shlex.quote(dst_wsl)}',
        'mkdir -p "$D"',
    ]
    for src, dst in mapping.items():
        rel_src = src.replace(game_base, "$G", 1)
        copy_cmds.append(f'[ -f "{rel_src}" ] && cp -f "{rel_src}" "$D/{dst.name}" || true')

    # Import newest CherryVis trace.json + game_summary.json written into write_0/cherryvis/
    copy_cmds.append(
        'LATEST_TRACE=$(find "$G/write_0/cherryvis" -type f -name "trace.json" -printf "%T@ %p\\n" 2>/dev/null | sort -nr | head -n 1 | cut -d" " -f2-)'
    )
    copy_cmds.append('[ -n "$LATEST_TRACE" ] && [ -f "$LATEST_TRACE" ] && cp -f "$LATEST_TRACE" "$D/trace.json" || true')
    copy_cmds.append(
        'LATEST_SUMMARY=$(find "$G/write_0/cherryvis" -type f -name "game_summary.json" -printf "%T@ %p\\n" 2>/dev/null | sort -nr | head -n 1 | cut -d" " -f2-)'
    )
    copy_cmds.append(
        '[ -n "$LATEST_SUMMARY" ] && [ -f "$LATEST_SUMMARY" ] && cp -f "$LATEST_SUMMARY" "$D/game_summary.json" || true'
    )
    _run_linux("\n".join(copy_cmds), wsl_distro=cfg.wsl_distro, timeout=30)

    out = {dst.name: dst.exists() for dst in mapping.values()}
    out["trace.json"] = (run_dir / "trace.json").exists()
    out["game_summary.json"] = (run_dir / "game_summary.json").exists()
    return out


def _is_nostart_result(analysis: dict[str, Any]) -> bool:
    """Return True if either bot's TM scores.json flagged is_nostart (e.g. Wine/Java startup timeout)."""
    if analysis.get("nostart") or analysis.get("opponent_nostart"):
        return True
    scores = analysis.get("scores") or {}
    return bool(
        (scores.get("ecgberht") or {}).get("is_nostart")
        or (scores.get("opponent") or {}).get("is_nostart")
    )


class _LaunchStagger:
    """Thread-safe launch pacemaker ensuring container pairs start at least `stagger_seconds` apart."""

    def __init__(self, stagger_seconds: float) -> None:
        self._stagger = max(0.0, float(stagger_seconds))
        self._lock = threading.Lock()
        self._next_launch = 0.0

    def wait_for_slot(self) -> float:
        if self._stagger <= 0.0:
            return 0.0
        with self._lock:
            now = time.monotonic()
            slot = max(now, self._next_launch)
            self._next_launch = slot + self._stagger
            delay = slot - now
        if delay > 0.0:
            time.sleep(delay)
        return delay


def _resolve_scdocker_scenario_options(
    cfg: EnvConfig,
    scenario: str | None,
    map_path: str | None,
    game_type: str | None,
    force_strat: str | None,
    timeout_seconds: int | None,
    max_frames: int | None,
    test_scenario_mode: bool | None,
) -> dict[str, Any]:
    """Resolve optional scenario defaults from `scenarios.json` + `bw-map-mcp` specs for sc-docker."""
    scenario_cfg: dict[str, Any] = {}
    if scenario:
        scenarios = load_scenarios(cfg=cfg)
        if scenario not in scenarios:
            raise ValueError(f"Unknown scenario '{scenario}'. Available: {sorted(scenarios.keys())}")
        scenario_cfg = dict(scenarios[scenario])

    eff_map = map_path or scenario_cfg.get("map") or DEFAULT_SCDOCKER_MAP
    eff_game_type_raw = game_type or scenario_cfg.get("game_type")
    eff_game_type: str | None = None
    if eff_game_type_raw:
        eff_game_type = str(eff_game_type_raw).strip().upper()
        if eff_game_type not in VALID_SCBW_GAME_TYPES:
            raise ValueError(
                f"Unsupported sc-docker game_type {eff_game_type!r}. Valid: {sorted(VALID_SCBW_GAME_TYPES)}"
            )

    ecg_overrides = (
        scenario_cfg.get("bot_config_overrides", {}).get("ecgConfig", {})
        if isinstance(scenario_cfg.get("bot_config_overrides"), dict)
        else {}
    )
    eff_force_strat = force_strat if force_strat is not None else (ecg_overrides.get("forceStrat") or None)
    eff_test_mode = (
        bool(test_scenario_mode)
        if test_scenario_mode is not None
        else bool(ecg_overrides.get("testScenarioMode", eff_game_type == "USE_MAP_SETTINGS"))
    )
    eff_timeout = int(
        timeout_seconds if timeout_seconds is not None else (scenario_cfg.get("timeout_seconds") or 300)
    )
    eff_max_frames = (
        max_frames
        if max_frames is not None
        else (scenario_cfg.get("max_frames") if scenario else 36000)
    )
    return {
        "map_path": str(eff_map),
        "game_type": eff_game_type,
        "force_strat": eff_force_strat,
        "test_scenario_mode": eff_test_mode,
        "timeout_seconds": eff_timeout,
        "max_frames": eff_max_frames,
    }


def _ecg_profile_name(force_strat: str | None, test_scenario_mode: bool) -> str:
    parts = ["Ecgberht"]
    if force_strat:
        parts.append(_sanitize_name(force_strat))
    if test_scenario_mode:
        parts.append("scenario")
    return "_".join(parts)


def _run_scdocker_attempt(
    cfg: EnvConfig,
    ecg_bot_name: str,
    opponent_bot: str,
    scbw_map_rel: str,
    force_strat: str | None,
    timeout_seconds: int,
    max_frames: int | None,
    persist_learning: bool,
    game_speed: int,
    seed_override: int | None,
    game_type: str | None = None,
    scenario: str | None = None,
) -> dict[str, Any]:
    tag = uuid.uuid4().hex[:8].upper()
    game_name = f"GAME_{tag}"
    map_stem = _sanitize_name(Path(scbw_map_rel).stem)
    run_id = f"{datetime.now().strftime('%Y%m%d_%H%M%S')}_scdocker_{map_stem}_{tag[:4]}"
    run_dir = RUNS_DIR / run_id
    run_dir.mkdir(parents=True, exist_ok=True)

    args = [
        f"{cfg.scbw_venv}/bin/scbw.play",
        "--bots",
        ecg_bot_name,
        opponent_bot,
        "--map",
        scbw_map_rel,
        "--headless",
        "--game_name",
        tag,
        "--game_speed",
        str(int(game_speed)),
        "--timeout",
        str(int(timeout_seconds)),
        "--log_level",
        "INFO",
    ]
    if game_type:
        args.extend(["--game_type", game_type])
    if max_frames is not None and int(max_frames) > 0:
        args.extend(["--timeout_at_frame", str(int(max_frames))])
    if persist_learning:
        args.append("--read_overwrite")
    if seed_override is not None:
        args.extend(["--seed_override", str(int(seed_override))])

    cmd_str = (
        f"SCBW_VENV={shlex.quote(cfg.scbw_venv)}\n"
        'SCBW_VENV="${SCBW_VENV/#~/$HOME}"\n'
        '"$SCBW_VENV/bin/scbw.play" '
        + " ".join(shlex.quote(a) for a in args[1:])
    )
    t0 = time.time()
    limit_seconds = int(timeout_seconds) + 120
    try:
        proc = _run_linux(cmd_str, wsl_distro=cfg.wsl_distro, timeout=limit_seconds)
    except subprocess.TimeoutExpired:
        _run_linux(
            f"docker ps -aq --filter name={game_name} | xargs -r docker rm -f",
            wsl_distro=cfg.wsl_distro,
            timeout=60,
        )
        proc = subprocess.CompletedProcess(args, 124, "", f"scbw.play did not finish in {limit_seconds} s")
    wall_seconds = round(time.time() - t0, 2)

    (run_dir / "scbw.log").write_text(
        (proc.stdout or "") + ("\n--- STDERR ---\n" + proc.stderr if proc.stderr else ""),
        encoding="utf-8",
    )

    imported = _import_scdocker_game(cfg, game_name, run_dir)
    meta = {
        "run_id": run_id,
        "scdocker_game_name": game_name,
        "execution_mode": "SC_DOCKER",
        "scenario": scenario,
        "game_type": game_type or "FREE_FOR_ALL",
        "ecgberht_bot": ecg_bot_name,
        "opponent_bot": opponent_bot,
        "map": scbw_map_rel,
        "force_strat": force_strat,
        "persist_learning": persist_learning,
        "elapsed_wall_seconds": wall_seconds,
        "scbw_exit_code": proc.returncode,
        "has_replay": imported.get("replay.rep", False),
        "has_scores": imported.get("scores_0.json", False),
        "has_frames_csv": imported.get("frames_0.csv", False),
        "has_trace": imported.get("trace.json", False),
    }
    (run_dir / "meta.json").write_text(json.dumps(meta, indent=2), encoding="utf-8")

    analysis = _analyze_local_scdocker_dir(run_dir, cfg.resolved_screp_exe, meta=meta)
    if proc.returncode != 0 and not imported.get("scores_0.json"):
        analysis["ok"] = False
        analysis["error"] = (proc.stderr or proc.stdout or f"scbw.play exited {proc.returncode}")[-1500:]
    return analysis


def run_scdocker_match(
    cfg: EnvConfig,
    opponent_bot: str,
    map_path: str | None = None,
    scenario: str | None = None,
    game_type: str | None = None,
    force_strat: str | None = None,
    test_scenario_mode: bool | None = None,
    build_jar: bool = False,
    timeout_seconds: int | None = None,
    max_frames: int | None = None,
    persist_learning: bool = False,
    clean_learning: bool = False,
    enable_cherryvis: bool = True,
    game_speed: int = 0,
    seed_override: int | None = None,
    bot_profile_name: str | None = None,
    skip_sync: bool = False,
    scbw_map_rel_override: str | None = None,
    nostart_retries: int = 1,
    retry_backoff_seconds: float = 3.0,
    before_launch: Callable[[], Any] | None = None,
) -> dict[str, Any]:
    """
    Launch a single match in ByteKeeper/sc-docker (BASIL Linux/Wine containers),
    import replay + CherryVis trace.json + TM CSVs + logs into tools/bw-test-mcp/runs/<run_id>/, and analyze it.
    Automatically retries up to `nostart_retries` times when TM reports `is_nostart == True`.
    Supports standard maps, `bw-map-mcp` generated maps (`tools/bw-map-mcp/dist/`), and named scenarios.
    """
    resolved = _resolve_scdocker_scenario_options(
        cfg=cfg,
        scenario=scenario,
        map_path=map_path,
        game_type=game_type,
        force_strat=force_strat,
        timeout_seconds=timeout_seconds,
        max_frames=max_frames,
        test_scenario_mode=test_scenario_mode,
    )
    eff_map = resolved["map_path"]
    eff_game_type = resolved["game_type"]
    eff_force_strat = resolved["force_strat"]
    eff_test_mode = resolved["test_scenario_mode"]
    eff_timeout = resolved["timeout_seconds"]
    eff_max_frames = resolved["max_frames"]

    ecg_bot_name = bot_profile_name or _ecg_profile_name(eff_force_strat, eff_test_mode)

    if not skip_sync:
        sync_ecgberht_to_scdocker(
            cfg=cfg,
            bot_name=ecg_bot_name,
            force_strat=eff_force_strat,
            build_jar=build_jar,
            clean_learning=clean_learning,
            enable_cherryvis=enable_cherryvis,
            test_scenario_mode=eff_test_mode,
        )
        sync_info = sync_opponent_and_map_to_scdocker(
            cfg=cfg,
            opponent_bot=opponent_bot,
            map_path=eff_map,
        )
        scbw_map_rel = sync_info["scbw_map_rel"]
        opponent_bot = sync_info.get("opponent_bot", opponent_bot)
    else:
        scbw_map_rel = scbw_map_rel_override or eff_map

    max_retries = max(0, int(nostart_retries))
    previous_nostart_run_ids: list[str] = []
    analysis: dict[str, Any] = {}

    for attempt in range(max_retries + 1):
        if before_launch is not None:
            before_launch()
        elif attempt > 0 and retry_backoff_seconds > 0:
            time.sleep(float(retry_backoff_seconds))

        analysis = _run_scdocker_attempt(
            cfg=cfg,
            ecg_bot_name=ecg_bot_name,
            opponent_bot=opponent_bot,
            scbw_map_rel=scbw_map_rel,
            force_strat=eff_force_strat,
            timeout_seconds=eff_timeout,
            max_frames=eff_max_frames,
            persist_learning=persist_learning,
            game_speed=game_speed,
            seed_override=seed_override,
            game_type=eff_game_type,
            scenario=scenario,
        )
        if not _is_nostart_result(analysis) or attempt >= max_retries:
            meta = analysis.setdefault("meta", {})
            meta["nostart_retries_used"] = attempt
            if previous_nostart_run_ids:
                meta["previous_nostart_run_ids"] = previous_nostart_run_ids
            run_id = meta.get("run_id")
            if run_id:
                meta_path = RUNS_DIR / run_id / "meta.json"
                if meta_path.parent.exists():
                    meta_path.write_text(json.dumps(meta, indent=2), encoding="utf-8")
            analysis["nostart_retries_used"] = attempt
            return analysis

        prev_id = (analysis.get("meta") or {}).get("run_id")
        if prev_id:
            previous_nostart_run_ids.append(str(prev_id))

    return analysis


def run_scdocker_batch(
    cfg: EnvConfig,
    opponent_bot: str,
    map_path: str | None = None,
    scenario: str | None = None,
    game_type: str | None = None,
    games: int = 10,
    force_strat: str | None = None,
    test_scenario_mode: bool | None = None,
    parallel: int = 4,
    persist_learning: bool = False,
    clean_learning: bool = True,
    enable_cherryvis: bool = True,
    build_jar: bool = False,
    timeout_seconds: int | None = None,
    max_frames: int | None = None,
    game_speed: int = 0,
    stagger_seconds: float = 3.0,
    nostart_retries: int = 1,
) -> dict[str, Any]:
    """
    Run a batch of N matches in sc-docker (parallel across Docker containers when persist_learning=False,
    or sequential with --read_overwrite when persist_learning=True to mimic BASIL UCB learning).
    Staggers parallel container launches by `stagger_seconds` and retries `is_nostart` games automatically.
    """
    games = max(1, min(int(games), 50))
    workers = 1 if persist_learning else max(1, min(int(parallel), 6, games))

    resolved = _resolve_scdocker_scenario_options(
        cfg=cfg,
        scenario=scenario,
        map_path=map_path,
        game_type=game_type,
        force_strat=force_strat,
        timeout_seconds=timeout_seconds,
        max_frames=max_frames,
        test_scenario_mode=test_scenario_mode,
    )
    eff_map = resolved["map_path"]
    eff_game_type = resolved["game_type"]
    eff_force_strat = resolved["force_strat"]
    eff_test_mode = resolved["test_scenario_mode"]
    eff_timeout = resolved["timeout_seconds"]
    eff_max_frames = resolved["max_frames"]

    ecg_bot_name = _ecg_profile_name(eff_force_strat, eff_test_mode)
    sync_ecgberht_to_scdocker(
        cfg=cfg,
        bot_name=ecg_bot_name,
        force_strat=eff_force_strat,
        build_jar=build_jar,
        clean_learning=clean_learning,
        enable_cherryvis=enable_cherryvis,
        test_scenario_mode=eff_test_mode,
    )
    sync_info = sync_opponent_and_map_to_scdocker(
        cfg=cfg,
        opponent_bot=opponent_bot,
        map_path=eff_map,
    )
    scbw_map_rel = sync_info["scbw_map_rel"]
    opponent_bot = sync_info.get("opponent_bot", opponent_bot)

    t0 = time.time()
    results: list[dict[str, Any]] = [{} for _ in range(games)]
    pacemaker = _LaunchStagger(stagger_seconds) if workers > 1 else None

    def _run_one(idx: int) -> tuple[int, dict[str, Any]]:
        res = run_scdocker_match(
            cfg=cfg,
            opponent_bot=opponent_bot,
            map_path=eff_map,
            scenario=scenario,
            game_type=eff_game_type,
            force_strat=eff_force_strat,
            test_scenario_mode=eff_test_mode,
            build_jar=False,
            timeout_seconds=eff_timeout,
            max_frames=eff_max_frames,
            persist_learning=persist_learning,
            clean_learning=False,
            enable_cherryvis=enable_cherryvis,
            game_speed=game_speed,
            bot_profile_name=ecg_bot_name,
            skip_sync=True,
            scbw_map_rel_override=scbw_map_rel,
            nostart_retries=nostart_retries,
            retry_backoff_seconds=stagger_seconds,
            before_launch=pacemaker.wait_for_slot if pacemaker is not None else None,
        )
        return idx, res

    def _run_one_safely(idx: int) -> tuple[int, dict[str, Any]]:
        try:
            return _run_one(idx)
        except Exception as exc:  # One failed game must not lose the results of the others
            return idx, {"ok": False, "error": f"{type(exc).__name__}: {exc}"}

    if workers == 1:
        for i in range(games):
            idx, res = _run_one_safely(i)
            results[idx] = res
    else:
        with ThreadPoolExecutor(max_workers=workers) as pool:
            futs = [pool.submit(_run_one_safely, i) for i in range(games)]
            for fut in as_completed(futs):
                idx, res = fut.result()
                results[idx] = res

    total_wall = round(time.time() - t0, 2)
    wins = sum(1 for r in results if r.get("win") is True)
    losses = sum(1 for r in results if r.get("win") is False)
    crashes = sum(1 for r in results if r.get("crashed"))
    opp_crashes = sum(1 for r in results if r.get("opponent_crashed"))
    nostarts = sum(1 for r in results if _is_nostart_result(r))
    nostart_retries_total = sum(int(r.get("nostart_retries_used") or 0) for r in results)
    timeouts = sum(1 for r in results if r.get("timed_out"))
    total_exceptions = sum((r.get("bot_log_errors") or {}).get("exception_count", 0) for r in results)

    durations = [
        (r.get("frame_telemetry") or {}).get("ecgberht", {}).get("final_frame")
        or (r.get("replay_summary") or {}).get("duration_frames")
        for r in results
    ]
    valid_durs = [d for d in durations if isinstance(d, int) and d > 0]
    avg_frames = int(sum(valid_durs) / len(valid_durs)) if valid_durs else 0

    strat_counts: Counter[str] = Counter()
    compact_games: list[dict[str, Any]] = []
    for i, r in enumerate(results, 1):
        meta = r.get("meta") or {}
        ft = (r.get("frame_telemetry") or {}).get("ecgberht") or {}
        rep = r.get("replay_summary") or {}
        cvis = r.get("cherryvis_summary") or {}
        gv = cvis.get("game_values") or {}
        ecg_player = next(
            (p for p in (rep.get("players") or []) if "ecgberht" in str(p.get("name", "")).lower()),
            {},
        )
        s_key = f"{r.get('start_strat') or '?'}->{r.get('end_strat') or '?'}"
        strat_counts[s_key] += 1
        compact_games.append(
            {
                "game": i,
                "error": r.get("error"),
                "run_id": meta.get("run_id"),
                "scdocker_game_name": meta.get("scdocker_game_name"),
                "win": r.get("win"),
                "crashed": r.get("crashed"),
                "opponent_crashed": r.get("opponent_crashed"),
                "nostart": r.get("nostart"),
                "opponent_nostart": r.get("opponent_nostart"),
                "nostart_retries_used": r.get("nostart_retries_used", 0),
                "timed_out": r.get("timed_out"),
                "duration_frames": ft.get("final_frame") or rep.get("duration_frames"),
                "duration_time": ft.get("duration_time") or rep.get("duration_time"),
                "wall_seconds": meta.get("elapsed_wall_seconds"),
                "start_strat": r.get("start_strat"),
                "end_strat": r.get("end_strat"),
                "apm": ecg_player.get("apm"),
                "max_frame_ms": ft.get("max_frame_time_ms"),
                "exceptions": (r.get("bot_log_errors") or {}).get("exception_count", 0),
                "has_trace": bool(meta.get("has_trace")),
                "supply_blocked_frames": gv.get("supplyBlockedFrames"),
                "production_idle_frames": gv.get("productionIdleFrames"),
                "cherryvis_anomalies": cvis.get("anomalies", []),
                "alerts": r.get("alerts", []),
                "opponent_trains": (r.get("trains") or {}).get("opponent", {}),
                "ecgberht_trains": (r.get("trains") or {}).get("ecgberht", {}),
                "scores": r.get("scores", {}),
                "replay_path": str(RUNS_DIR / meta["run_id"] / "replay.rep") if meta.get("run_id") else None,
                "trace_path": str(RUNS_DIR / meta["run_id"] / "trace.json") if meta.get("has_trace") and meta.get("run_id") else None,
            }
        )

    failed_games = sum(1 for r in results if r.get("ok") is False)
    return {
        "ok": failed_games == 0,
        "failed_games": failed_games,
        "opponent_bot": opponent_bot,
        "scenario": scenario,
        "map": scbw_map_rel,
        "game_type": eff_game_type or "FREE_FOR_ALL",
        "force_strat": eff_force_strat,
        "persist_learning": persist_learning,
        "parallel_workers": workers,
        "games_played": games,
        "wins": wins,
        "losses": losses,
        "unknown": games - wins - losses,
        "winrate_pct": round(100.0 * wins / max(1, wins + losses), 1),
        "crashes": crashes,
        "opponent_crashes": opp_crashes,
        "nostarts": nostarts,
        "nostart_retries_total": nostart_retries_total,
        "timeouts": timeouts,
        "total_java_exceptions": total_exceptions,
        "avg_duration_frames": avg_frames,
        "avg_duration_time": f"{avg_frames // 24 // 60:02d}:{(avg_frames // 24) % 60:02d}",
        "total_wall_seconds": total_wall,
        "strategy_breakdown": dict(strat_counts.most_common()),
        "games": compact_games,
    }


def list_scdocker_games(cfg: EnvConfig, limit: int = 20) -> list[dict[str, Any]]:
    """List recent sc-docker games stored inside ~/.scbw/games/."""
    scbw_dir = cfg.scbw_dir
    script = f"""
python3 - << 'EOF_PY'
import json, os, pathlib
base = pathlib.Path(os.path.expanduser({scbw_dir!r})) / "games"
if not base.exists():
    print("[]")
    raise SystemExit(0)
dirs = sorted([d for d in base.iterdir() if d.is_dir()], key=lambda d: d.stat().st_mtime, reverse=True)[:{int(limit)}]
out = []
for d in dirs:
    rec = {{"game_name": d.name, "mtime": int(d.stat().st_mtime)}}
    for idx in (0, 1):
        sf = d / f"logs_{{idx}}" / "scores.json"
        if sf.exists():
            try:
                rec[f"scores_{{idx}}"] = json.loads(sf.read_text(encoding="utf-8", errors="replace"))
            except Exception:
                pass
    rf = d / "result.json"
    if rf.exists():
        try:
            rec["result"] = json.loads(rf.read_text(encoding="utf-8", errors="replace"))
        except Exception:
            pass
    rec["has_replay"] = (d / "player_0.rep").exists()
    out.append(rec)
print(json.dumps(out))
EOF_PY
"""
    proc = _run_linux(script, wsl_distro=cfg.wsl_distro, timeout=20)
    if proc.returncode != 0:
        raise RuntimeError(f"Could not list sc-docker games: {(proc.stderr or proc.stdout)[-500:]}")
    return json.loads(proc.stdout)


def analyze_scdocker_game(cfg: EnvConfig, game_id_or_run_id: str) -> dict[str, Any]:
    """
    Analyze either an imported sc-docker run in tools/bw-test-mcp/runs/<run_id>
    or a raw sc-docker game directory in ~/.scbw/games/<GAME_...>.
    """
    local_dir = RUNS_DIR / _validate_game_id(game_id_or_run_id)
    if local_dir.exists() and (
        (local_dir / "meta.json").exists()
        or (local_dir / "scores_0.json").exists()
        or (local_dir / "frames_0.csv").exists()
        or (local_dir / "replay.rep").exists()
    ):
        meta = {}
        meta_path = local_dir / "meta.json"
        if meta_path.exists():
            try:
                meta = json.loads(meta_path.read_text(encoding="utf-8"))
            except Exception:
                pass
        return _analyze_local_scdocker_dir(local_dir, cfg.resolved_screp_exe, meta=meta)

    # Otherwise import from ~/.scbw/games/<game_id_or_run_id>, and keep the files for `query_cherryvis`
    imported = _import_scdocker_game(cfg, game_id_or_run_id, local_dir)
    if not any(imported.values()):
        with contextlib.suppress(OSError):
            local_dir.rmdir()  # Only removes it when empty
        raise FileNotFoundError(f"sc-docker game not found in runs/ or {cfg.scbw_dir}/games/{game_id_or_run_id}")
    meta = {"run_id": game_id_or_run_id, "scdocker_game_name": game_id_or_run_id, "execution_mode": "SC_DOCKER"}
    (local_dir / "meta.json").write_text(json.dumps(meta, indent=2), encoding="utf-8")
    return _analyze_local_scdocker_dir(local_dir, cfg.resolved_screp_exe, meta=meta)
