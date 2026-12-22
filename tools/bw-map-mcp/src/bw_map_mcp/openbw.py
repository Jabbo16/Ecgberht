from __future__ import annotations

import os
import re
import shutil
import signal
import subprocess
import tempfile
import time
from pathlib import Path
from typing import Any

from .config import MapEnvConfig, atomic_write_bytes, validate_relative_subdir, validate_scenario_name

REQUIRED_OPENBW_MPQS: tuple[str, ...] = ("StarDat.mpq", "BrooDat.mpq", "Patch_rt.mpq")
ALLOWED_OPENBW_LAUNCHERS: frozenset[str] = frozenset({"bwapilauncher", "bwapilauncher.exe"})
ALLOWED_OPENBW_BRIDGE_LIBS: frozenset[str] = frozenset(
    {
        "libopenbwapi4jbridge.so",
        "openbwapi4jbridge.dll",
        "libbwapi4jbridge.so",
        "bwapi4jbridge.dll",
    }
)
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
MAX_LOG_READ_BYTES = 512 * 1024

_EXCEPTION_RE = re.compile(r"(Exception|Error)(:|\s|$)")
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
    """Validate that `launcher_path` resolves to an allowlisted `BWAPILauncher` confined inside `openbw_dir`."""
    resolved = launcher_path.resolve()
    if not resolved.is_file():
        raise FileNotFoundError(f"OpenBW launcher not found or not a file: {launcher_path}")
    if resolved.name.lower() not in ALLOWED_OPENBW_LAUNCHERS:
        raise ValueError(
            f"Unsupported OpenBW launcher binary '{resolved.name}'. Allowed: {sorted(ALLOWED_OPENBW_LAUNCHERS)}"
        )
    if openbw_dir is not None and not resolved.is_relative_to(openbw_dir.resolve()):
        raise ValueError(f"OpenBW launcher must reside inside openbw_dir ({openbw_dir}): {launcher_path}")
    return resolved


def validate_openbw_bridge_lib(bridge_path: Path, openbw_dir: Path | None = None) -> Path:
    """Validate that `bridge_path` resolves to an allowlisted BWAPI4J native bridge confined inside `openbw_dir`."""
    resolved = bridge_path.resolve()
    if not resolved.is_file():
        raise FileNotFoundError(f"OpenBW bridge library not found or not a file: {bridge_path}")
    if resolved.name.lower() not in ALLOWED_OPENBW_BRIDGE_LIBS:
        raise ValueError(
            f"Unsupported OpenBW bridge library '{resolved.name}'. Allowed: {sorted(ALLOWED_OPENBW_BRIDGE_LIBS)}"
        )
    if openbw_dir is not None and not resolved.is_relative_to(openbw_dir.resolve()):
        raise ValueError(f"OpenBW bridge library must reside inside openbw_dir ({openbw_dir}): {bridge_path}")
    return resolved


def _resolve_java_executable() -> str | None:
    """Resolve `java` preferring explicit ECGBERHT_JAVA_HOME / JAVA_HOME before PATH."""
    exe_name = "java.exe" if os.name == "nt" else "java"
    for env_key in ("ECGBERHT_JAVA_HOME", "JAVA_HOME"):
        raw = os.environ.get(env_key, "").strip()
        if raw:
            cand = Path(raw) / "bin" / exe_name
            if cand.is_file():
                return str(cand.resolve())
    found = shutil.which(exe_name)
    return str(Path(found).resolve()) if found else None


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
    bridge = cfg.resolved_openbw_bridge_lib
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

    bridge_ok = False
    if bridge is not None and cfg.openbw_dir is not None:
        try:
            validate_openbw_bridge_lib(bridge, openbw_dir=cfg.openbw_dir)
            bridge_ok = True
        except (FileNotFoundError, ValueError):
            bridge_ok = False

    jar_ok = cfg.bot_jar.is_file()
    ready = dir_exists and not missing_mpqs and launcher_ok and bridge_ok and bool(java_exe) and jar_ok
    return {
        "ready": ready,
        "openbw_dir": str(cfg.openbw_dir) if cfg.openbw_dir else None,
        "openbw_dir_exists": dir_exists,
        "mpqs_found": found_mpqs,
        "mpqs_missing": missing_mpqs,
        "launcher": str(launcher) if launcher else None,
        "launcher_ok": launcher_ok,
        "bridge_lib": str(bridge) if bridge else None,
        "bridge_lib_exists": bridge_ok,
        "java_exe": java_exe,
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
    # External JVM client (Ecgberht via BWAPI4J) connects over IPC; BWAPILauncher must NOT dlopen an AI module
    env["BWAPI_CONFIG_AI__AI"] = "NULL"
    env["BWAPI_CONFIG_AI__AI_DBG"] = "NULL"

    max_frames = scenario_cfg.get("max_frames")
    if max_frames is not None:
        mf = int(max_frames)
        if mf > 0:
            env["ECGBERHT_MAX_FRAMES"] = str(mf)

    bridge = cfg.resolved_openbw_bridge_lib
    if bridge is not None and cfg.openbw_dir is not None:
        validated_bridge = validate_openbw_bridge_lib(bridge, openbw_dir=cfg.openbw_dir)
        env["LD_LIBRARY_PATH"] = str(validated_bridge.parent)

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
    atomic_write_bytes(dest, source_scx.read_bytes())
    return dest, f"{safe_subdir}/{safe_name}.scx"


def parse_bot_log_exceptions(log_text: str) -> dict[str, Any]:
    lines = log_text.splitlines()
    samples: list[str] = []
    for idx, line in enumerate(lines):
        if _EXCEPTION_RE.search(line) and "at " not in line[:6]:
            samples.append("\n".join(lines[idx : idx + 4]))
    return {
        "exists": True,
        "total_lines": len(lines),
        "exception_count": len(samples),
        "samples": samples[:10],
    }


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


def _read_capped_log(path: Path) -> str:
    if not path.is_file():
        return ""
    data = path.read_bytes()
    if len(data) > MAX_LOG_READ_BYTES:
        data = data[-MAX_LOG_READ_BYTES:]
    return data.decode("utf-8", errors="replace")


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
    assert cfg.resolved_openbw_bridge_lib is not None

    launcher = validate_openbw_launcher(cfg.resolved_openbw_launcher, openbw_dir=cfg.openbw_dir)
    bridge = validate_openbw_bridge_lib(cfg.resolved_openbw_bridge_lib, openbw_dir=cfg.openbw_dir)
    java_exe = str(env_check["java_exe"])

    raw_timeout = timeout_seconds if timeout_seconds is not None else scenario_cfg.get("timeout_seconds", 120)
    eff_timeout = max(MIN_OPENBW_TIMEOUT_SECONDS, min(MAX_OPENBW_TIMEOUT_SECONDS, int(raw_timeout)))

    _synced_map, rel_map = sync_map_to_openbw(cfg, map_scx_path, scenario_name)
    proc_env = build_openbw_env(cfg, rel_map, scenario_cfg, enable_ui=enable_ui)

    java_cmd = [
        java_exe,
        f"-Djava.library.path={bridge.parent}",
        "-Dbwapi4j.bridgeType=OPENBW",
        "-Dbwapi4j.extractDependencies=false",
        "-jar",
        str(cfg.bot_jar.resolve()),
    ]

    start = time.monotonic()
    timed_out = False
    launcher_crashed_early = False
    launcher_proc: subprocess.Popen[Any] | None = None
    bot_proc: subprocess.Popen[Any] | None = None

    with tempfile.TemporaryDirectory(prefix="bw_openbw_") as tmp_dir:
        tmp_root = Path(tmp_dir)
        launcher_log_path = tmp_root / "launcher.log"
        bot_log_path = tmp_root / "bot.log"

        with launcher_log_path.open("wb") as l_fh, bot_log_path.open("wb") as b_fh:
            try:
                launcher_proc = subprocess.Popen(
                    [str(launcher)],
                    cwd=str(cfg.openbw_dir),
                    env=proc_env,
                    stdout=l_fh,
                    stderr=subprocess.STDOUT,
                    start_new_session=True,
                )
                bot_proc = subprocess.Popen(
                    java_cmd,
                    cwd=str(cfg.repo_dir),
                    env=proc_env,
                    stdout=b_fh,
                    stderr=subprocess.STDOUT,
                    start_new_session=True,
                )

                deadline = time.monotonic() + eff_timeout
                while True:
                    bot_rc = bot_proc.poll()
                    launcher_rc = launcher_proc.poll()
                    if bot_rc is not None:
                        break
                    if launcher_rc is not None and launcher_rc != 0:
                        launcher_crashed_early = True
                        break
                    if time.monotonic() >= deadline:
                        timed_out = True
                        break
                    time.sleep(0.1)

                if timed_out or launcher_crashed_early:
                    _terminate_proc_group(bot_proc)
                if launcher_proc.poll() is None:
                    try:
                        launcher_proc.wait(timeout=10)
                    except subprocess.TimeoutExpired:
                        _terminate_proc_group(launcher_proc)
            finally:
                _terminate_proc_group(bot_proc)
                _terminate_proc_group(launcher_proc)

        bot_log_text = _read_capped_log(bot_log_path)
        launcher_log_text = _read_capped_log(launcher_log_path)

    elapsed = round(time.monotonic() - start, 2)
    bot_log_errors = parse_bot_log_exceptions(bot_log_text)
    bot_rc_final = bot_proc.returncode if bot_proc is not None else -1
    launcher_rc_final = launcher_proc.returncode if launcher_proc is not None else -1

    ok = (
        (not timed_out)
        and (not launcher_crashed_early)
        and bot_rc_final == 0
        and launcher_rc_final == 0
        and bot_log_errors["exception_count"] == 0
    )
    return {
        "ok": ok,
        "backend": "openbw",
        "scenario_name": scenario_name,
        "map": rel_map,
        "timed_out": timed_out,
        "launcher_crashed_early": launcher_crashed_early,
        "duration_seconds": elapsed,
        "bot_returncode": bot_rc_final,
        "launcher_returncode": launcher_rc_final,
        "ignored_settings": [k for k in ("bot_config_overrides", "opponent_bot") if scenario_cfg.get(k)],
        "bot_log_errors": bot_log_errors,
        "launcher_log_tail": launcher_log_text.splitlines()[-15:] if launcher_log_text else [],
    }
