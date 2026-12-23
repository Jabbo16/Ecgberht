from __future__ import annotations

import json
import os
import re
import shutil
import signal
import subprocess
import time
import uuid
from collections.abc import Iterator
from contextlib import contextmanager
from datetime import datetime
from pathlib import Path
from typing import Any

from bw_test_mcp.cherryvis import summarize_trace
from bw_test_mcp.config import RUNS_DIR, discover_mise_java_home
from bw_test_mcp.runner import build_bot_overrides, extract_bot_log_errors

from .chk import parse_chk, serialize_chk
from .config import (
    DEFAULT_REPO_ROOT,
    MapEnvConfig,
    validate_relative_subdir,
    validate_scenario_name,
)
from .mpq import read_extra_files, read_scx_chk, write_scx
from .triggers import COND_ELAPSED_TIME

# OpenBW counts the elapsed time of the triggers in frames, and StarCraft in steps of 15 frames
FRAMES_PER_ELAPSED_SECOND = 15

REQUIRED_OPENBW_MPQS: tuple[str, ...] = ("StarDat.mpq", "BrooDat.mpq", "Patch_rt.mpq")
ALLOWED_OPENBW_LAUNCHERS: frozenset[str] = frozenset({"bwapilauncher", "bwapilauncher.exe"})
ALLOWED_GAME_TYPES: dict[str, str] = {
    "USE_MAP_SETTINGS": "USE MAP SETTINGS",
    "USE MAP SETTINGS": "USE MAP SETTINGS",
    "MELEE": "MELEE",
    "FREE_FOR_ALL": "FREE FOR ALL",
    "TOP_VS_BOTTOM": "TOP VS BOTTOM",
}
ALLOWED_RACES: frozenset[str] = frozenset({"Terran", "Zerg", "Protoss", "Random"})

MAX_OPENBW_TIMEOUT_SECONDS = 600
MIN_OPENBW_TIMEOUT_SECONDS = 5
MAX_BOT_LOG_BYTES = 100 * 1024 * 1024
BOT_EXIT_SECONDS = 15
SHARED_MEMORY_DIR = Path("/dev/shm")

_CONTROL_RE = re.compile(r"[\x00-\x1f\x7f-\x9f]")
_SAFE_ENV_KEYS: tuple[str, ...] = (
    "PATH",
    "HOME",
    "USER",
    "LANG",
    "LC_ALL",
    "TMPDIR",
    "TEMP",
    "TMP",
    "SystemRoot",
    "WINDIR",
)


def _reject_control_chars(val: str, field_name: str) -> str:
    if _CONTROL_RE.search(val):
        raise ValueError(f"OpenBW env field '{field_name}' contains illegal control characters")
    return val.strip()


def validate_openbw_launcher(launcher_path: Path, openbw_dir: Path | None = None) -> Path:
    """Validate that `launcher_path` resolves to the OpenBW `BWAPILauncher` confined inside `openbw_dir`."""
    resolved = launcher_path.resolve()
    if not resolved.is_file():
        raise FileNotFoundError(f"OpenBW launcher not found or not a file: {launcher_path}")
    if resolved.name.lower() not in ALLOWED_OPENBW_LAUNCHERS:
        raise ValueError(f"Unsupported OpenBW launcher '{resolved.name}'. Allowed: {sorted(ALLOWED_OPENBW_LAUNCHERS)}")
    if openbw_dir is not None and not resolved.is_relative_to(openbw_dir.resolve()):
        raise ValueError(f"OpenBW launcher must reside inside openbw_dir ({openbw_dir}): {launcher_path}")
    return resolved


def _resolve_java_executable() -> str | None:
    """Resolve `java` preferring explicit ECGBERHT_JAVA_HOME / JAVA_HOME, then mise, before PATH."""
    exe_name = "java.exe" if os.name == "nt" else "java"
    for home in (
        os.environ.get("ECGBERHT_JAVA_HOME", "").strip(),
        os.environ.get("JAVA_HOME", "").strip(),
        discover_mise_java_home(DEFAULT_REPO_ROOT),
    ):
        if home:
            cand = Path(home) / "bin" / exe_name
            if cand.is_file():
                return str(cand.resolve())
    found = shutil.which(exe_name)
    return str(Path(found).resolve()) if found else None


def _is_32bit_linux_java(java_exe: str) -> bool:
    """JBWAPI has no 32-bit Linux library, so that Java cannot play."""
    path = Path(java_exe)
    if not path.is_file():
        return False
    with path.open("rb") as exe:
        return exe.read(5) == b"\x7fELF\x01"


def _find_mpqs(openbw_dir: Path) -> tuple[list[str], list[str]]:
    """Locate required non-empty StarCraft 1.16.1 MPQ data files (case-insensitive) inside `openbw_dir`."""
    if not openbw_dir.is_dir():
        return [], list(REQUIRED_OPENBW_MPQS)

    existing_lower: set[str] = set()
    for search_dir in (openbw_dir, openbw_dir / "bwapi-data"):
        if search_dir.is_dir():
            for child in search_dir.iterdir():
                if child.is_file() and child.stat().st_size >= 4:
                    existing_lower.add(child.name.lower())

    found = [mpq for mpq in REQUIRED_OPENBW_MPQS if mpq.lower() in existing_lower]
    missing = [mpq for mpq in REQUIRED_OPENBW_MPQS if mpq.lower() not in existing_lower]
    return found, missing


def check_openbw_environment(cfg: MapEnvConfig) -> dict[str, Any]:
    """Verify local OpenBW headless runtime using strict allowlist & confinement checks."""
    launcher = cfg.resolved_openbw_launcher
    java_exe = _resolve_java_executable()

    dir_exists = bool(cfg.openbw_dir and cfg.openbw_dir.is_dir())
    found_mpqs, missing_mpqs = _find_mpqs(cfg.openbw_dir) if cfg.openbw_dir else ([], list(REQUIRED_OPENBW_MPQS))

    launcher_ok = False
    if launcher is not None and cfg.openbw_dir is not None:
        try:
            validate_openbw_launcher(launcher, openbw_dir=cfg.openbw_dir)
            launcher_ok = True
        except (FileNotFoundError, ValueError):
            launcher_ok = False

    java_32bit = java_exe is not None and _is_32bit_linux_java(java_exe)
    jar_ok = cfg.bot_jar.is_file()
    ready = dir_exists and not missing_mpqs and launcher_ok and bool(java_exe) and not java_32bit and jar_ok
    return {
        "ready": ready,
        "openbw_dir": str(cfg.openbw_dir) if cfg.openbw_dir else None,
        "openbw_dir_exists": dir_exists,
        "mpqs_found": found_mpqs,
        "mpqs_missing": missing_mpqs,
        "launcher": str(launcher) if launcher else None,
        "launcher_exists": launcher_ok,
        "java_exe": java_exe,
        "java_32bit_not_supported": java_32bit,
        "bot_jar": str(cfg.bot_jar),
        "bot_jar_exists": jar_ok,
    }


def build_openbw_env(
    cfg: MapEnvConfig,
    relative_map_path: str,
    scenario_cfg: dict[str, Any],
    enable_ui: bool = False,
) -> dict[str, str]:
    """
    Build a minimal, allowlisted OpenBW environment for headless execution.
    Never inherits ambient `LD_PRELOAD`, `JAVA_TOOL_OPTIONS`, `BWAPI_CONFIG_*`, or host secrets.
    """
    env: dict[str, str] = {}
    for key in _SAFE_ENV_KEYS:
        val = os.environ.get(key)
        if val is not None:
            env[key] = val
    if enable_ui:
        for ui_key in ("DISPLAY", "WAYLAND_DISPLAY", "XAUTHORITY"):
            val = os.environ.get(ui_key)
            if val is not None:
                env[ui_key] = val

    raw_mode = _reject_control_chars(str(scenario_cfg.get("mode") or "SINGLE_PLAYER"), "mode").upper()
    if raw_mode != "SINGLE_PLAYER":
        raise ValueError(
            f"OpenBW runner currently supports SINGLE_PLAYER mode only (got {raw_mode!r}); "
            "use bwheadless or sc-docker for MULTIPLAYER matches."
        )

    raw_game_type = _reject_control_chars(str(scenario_cfg.get("game_type") or "USE_MAP_SETTINGS"), "game_type").upper()
    if raw_game_type not in ALLOWED_GAME_TYPES:
        raise ValueError(f"Unsupported OpenBW game_type {raw_game_type!r}. Allowed: {sorted(ALLOWED_GAME_TYPES)}")

    raw_race = _reject_control_chars(str(scenario_cfg.get("enemy_race") or "Zerg"), "enemy_race").title()
    if raw_race not in ALLOWED_RACES:
        raise ValueError(f"Unsupported enemy_race {raw_race!r}. Allowed: {sorted(ALLOWED_RACES)}")

    raw_count = scenario_cfg.get("enemy_count")
    enemy_count = int(raw_count) if raw_count is not None else 1
    if not (0 <= enemy_count <= 7):
        raise ValueError(f"enemy_count must be between 0 and 7, got {enemy_count}")

    clean_map = _reject_control_chars(relative_map_path.replace("\\", "/"), "map")
    env["OPENBW_ENABLE_UI"] = "1" if enable_ui else "0"
    env["BWAPI_CONFIG_AUTO_MENU__AUTO_MENU"] = "SINGLE_PLAYER"
    env["BWAPI_CONFIG_AUTO_MENU__MAP"] = clean_map
    env["BWAPI_CONFIG_AUTO_MENU__GAME_TYPE"] = ALLOWED_GAME_TYPES[raw_game_type]
    env["BWAPI_CONFIG_AUTO_MENU__RACE"] = "Terran"
    env["BWAPI_CONFIG_AUTO_MENU__ENEMY_RACE"] = raw_race
    env["BWAPI_CONFIG_AUTO_MENU__ENEMY_COUNT"] = str(enemy_count)
    env["BWAPI_CONFIG_AUTO_MENU__AUTO_RESTART"] = "OFF"

    max_frames = scenario_cfg.get("max_frames")
    if max_frames is not None:
        mf = int(max_frames)
        if mf > 0:
            env["ECGBERHT_MAX_FRAMES"] = str(mf)

    launcher = cfg.resolved_openbw_launcher
    if launcher is not None and cfg.openbw_dir is not None:
        env["LD_LIBRARY_PATH"] = str(validate_openbw_launcher(launcher, openbw_dir=cfg.openbw_dir).parent)
        env["OPENBW_MPQ_PATH"] = str(cfg.openbw_dir.resolve())

    return env


def sync_map_to_openbw(cfg: MapEnvConfig, source_scx: Path, scenario_name: str) -> tuple[Path, str]:
    """Atomically copy a compiled `.scx` into `<openbw_dir>/<generated_maps_subdir>/<scenario_name>.scx`."""
    if not cfg.openbw_dir or not cfg.openbw_dir.is_dir():
        raise FileNotFoundError("openbw_dir is not configured or does not exist.")
    safe_name = validate_scenario_name(scenario_name)
    safe_subdir = validate_relative_subdir(cfg.generated_maps_subdir)
    dest_dir = cfg.openbw_generated_maps_dir
    assert dest_dir is not None
    dest = (dest_dir / f"{safe_name}.scx").resolve()
    if not dest.is_relative_to(cfg.openbw_dir.resolve()):
        raise ValueError(f"OpenBW map destination escapes openbw_dir: {dest}")
    chk_map = parse_chk(read_scx_chk(source_scx))
    for trigger in chk_map.triggers:
        for condition in trigger.conditions:
            if condition.condition_type == COND_ELAPSED_TIME:
                condition.amount *= FRAMES_PER_ELAPSED_SECOND
    write_scx(dest, serialize_chk(chk_map), read_extra_files(source_scx)[0])
    return dest, f"{safe_subdir}/{safe_name}.scx"


def _terminate_proc_group(proc: subprocess.Popen[Any] | None) -> None:
    if proc is None or proc.poll() is not None:
        return
    if os.name != "nt":
        try:
            os.killpg(os.getpgid(proc.pid), signal.SIGTERM)
        except OSError:
            proc.terminate()
    else:
        proc.terminate()
    try:
        proc.wait(timeout=5)
        return
    except subprocess.TimeoutExpired:
        pass
    if os.name != "nt":
        try:
            os.killpg(os.getpgid(proc.pid), signal.SIGKILL)
        except OSError:
            proc.kill()
    else:
        proc.kill()
    try:
        proc.wait(timeout=3)
    except subprocess.TimeoutExpired:
        pass


def _remove_shared_memory(*names: str) -> None:
    """A killed game leaves its entry, and the next bot would wait for that dead game."""
    for name in names:
        (SHARED_MEMORY_DIR / f"bwapi_shared_memory_{name}").unlink(missing_ok=True)


@contextmanager
def _one_game_at_a_time() -> Iterator[None]:
    """All the OpenBW games share one list, so a bot could join the game of another run."""
    if not SHARED_MEMORY_DIR.is_dir():  # Windows
        yield
        return
    import fcntl

    fd = os.open(SHARED_MEMORY_DIR, os.O_RDONLY)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX)
        yield
    finally:
        os.close(fd)


def _log_tail(path: Path) -> list[str]:
    with path.open("rb") as log:
        log.seek(max(0, path.stat().st_size - 4096))
        return log.read().decode("utf-8", errors="replace").splitlines()[-15:]


def _write_bot_config(cfg: MapEnvConfig, scenario_cfg: dict[str, Any], dest: Path) -> None:
    # The copy next to the jar, because bw-test-mcp changes the one in the repo while it plays
    config = json.loads((cfg.bot_jar.parent / "config.json").read_text(encoding="utf-8"))
    overrides = build_bot_overrides(
        scenario_cfg,
        str(scenario_cfg.get("game_type") or "USE_MAP_SETTINGS").upper().replace(" ", "_"),
        scenario_cfg.get("force_strat"),
        scenario_cfg.get("test_scenario_mode"),
    )
    merged = {**config, **{section: {**config.get(section, {}), **vals} for section, vals in overrides.items()}}
    dest.write_text(json.dumps(merged, indent=4), encoding="utf-8")


def run_openbw_scenario(
    cfg: MapEnvConfig,
    scenario_name: str,
    map_scx_path: Path,
    scenario_cfg: dict[str, Any],
    timeout_seconds: int | None = None,
    enable_ui: bool = False,
) -> dict[str, Any]:
    """
    Execute a headless OpenBW match for Ecgberht with file-backed logs (no pipe deadlocks),
    strict process-group teardown, and normalized diagnostics for `evaluate_regression_assertions`.
    """
    env_check = check_openbw_environment(cfg)
    if not env_check["ready"]:
        raise RuntimeError(f"OpenBW environment is not ready: {env_check}")
    assert cfg.openbw_dir is not None
    assert cfg.resolved_openbw_launcher is not None

    launcher = validate_openbw_launcher(cfg.resolved_openbw_launcher, openbw_dir=cfg.openbw_dir)
    raw_timeout = timeout_seconds if timeout_seconds is not None else scenario_cfg.get("timeout_seconds", 120)
    eff_timeout = max(MIN_OPENBW_TIMEOUT_SECONDS, min(MAX_OPENBW_TIMEOUT_SECONDS, int(raw_timeout)))

    synced_map, rel_map = sync_map_to_openbw(cfg, map_scx_path, scenario_name)
    proc_env = build_openbw_env(cfg, str(synced_map), scenario_cfg, enable_ui=enable_ui)

    # Same folder as the other test runs, so `query_cherryvis` and `list_runs` of bw-test-mcp find it
    run_id = f"{datetime.now():%Y%m%d_%H%M%S}_openbw_{scenario_name}_{uuid.uuid4().hex[:4]}"
    run_dir = RUNS_DIR / run_id
    run_dir.mkdir(parents=True)
    proc_env["ECGBERHT_CHERRYVIS_DIR"] = str(run_dir)
    _write_bot_config(cfg, scenario_cfg, run_dir / "config.json")

    java_cmd = [
        str(env_check["java_exe"]),
        f"-Djava.library.path={launcher.parent}",  # For libzstd-jni.so
        "-jar",
        str(cfg.bot_jar.resolve()),
    ]

    stop_reason: str | None = None
    game_end: float | None = None
    bot_log_path = run_dir / "bot.log"
    with _one_game_at_a_time(), bot_log_path.open("wb") as log, (run_dir / "launcher.log").open("wb") as launcher_log:
        start = time.monotonic()
        _remove_shared_memory("game_list")
        # The game waits for the bot, which connects to it through shared memory
        game = subprocess.Popen(
            [str(launcher)],
            cwd=str(run_dir),
            env=proc_env,
            stdout=launcher_log,
            stderr=subprocess.STDOUT,
            start_new_session=True,
        )
        try:
            proc = subprocess.Popen(
                java_cmd,
                cwd=str(run_dir),
                env=proc_env,
                stdout=log,
                stderr=subprocess.STDOUT,
                start_new_session=True,
            )
            try:
                while proc.poll() is None and stop_reason is None:
                    if time.monotonic() - start >= eff_timeout:
                        stop_reason = f"The game did not finish in {eff_timeout} s"
                    elif bot_log_path.stat().st_size > MAX_BOT_LOG_BYTES:
                        stop_reason = "The bot log grew too much, so the bot is probably in an endless loop"
                    elif game.poll() is not None:
                        game_end = game_end or time.monotonic()
                        if time.monotonic() - game_end >= BOT_EXIT_SECONDS:
                            stop_reason = "The game closed, but the bot did not. Check `launcher.log`."
                    time.sleep(0.1)
            finally:
                _terminate_proc_group(proc)
        finally:
            _terminate_proc_group(game)
            _remove_shared_memory(str(game.pid), "game_list")

    if bot_log_path.stat().st_size > MAX_BOT_LOG_BYTES:
        os.truncate(bot_log_path, 1024 * 1024)
    trace_path = run_dir / "trace.json"
    try:
        summary = summarize_trace(trace_path) if trace_path.is_file() else None
    except ValueError:  # The bot was stopped while it wrote the trace
        summary = None
    has_trace = summary is not None
    bot_log_errors = extract_bot_log_errors(bot_log_path)
    error = stop_reason or (None if has_trace else "The game left no trace. Check `bot_log_tail`.")
    meta = {
        "run_id": run_id,
        "execution_mode": "OPENBW",
        "scenario": scenario_name,
        "map": rel_map,
        "timed_out": stop_reason is not None,
        "elapsed_wall_seconds": round(time.monotonic() - start, 2),
        "bot_exit_code": proc.returncode,
        "has_trace": has_trace,
        "has_replay": False,
    }
    (run_dir / "meta.json").write_text(json.dumps(meta, indent=2), encoding="utf-8")
    return {
        "ok": error is None and proc.returncode == 0 and bot_log_errors["exception_count"] == 0,
        "error": error,
        "backend": "openbw",
        "meta": meta,
        "ignored_settings": [
            k
            for k in ("opponent", "opponent_bot", "opponent_dll")
            if scenario_cfg.get(k) and scenario_cfg[k] != "blizzard"
        ],
        "bot_log_errors": bot_log_errors,
        "bot_log_tail": _log_tail(bot_log_path),
        "cherryvis_summary": summary,
    }
