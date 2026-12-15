from __future__ import annotations

import os
import re
import shutil
import subprocess
import time
from pathlib import Path
from typing import Any

from .config import MapEnvConfig, validate_relative_subdir, validate_scenario_name

REQUIRED_OPENBW_MPQS: tuple[str, ...] = ("StarDat.mpq", "BrooDat.mpq", "Patch_rt.mpq")
ALLOWED_OPENBW_LAUNCHERS: frozenset[str] = frozenset({"bwapilauncher", "bwapilauncher.exe"})
_EXCEPTION_RE = re.compile(r"(Exception|Error)(:|\s|$)")
_CONTROL_RE = re.compile(r"[\x00-\x1f\x7f]")


def _sanitize_env_value(val: str) -> str:
    return _CONTROL_RE.sub("", str(val)).strip()


def validate_openbw_launcher(launcher_path: Path) -> Path:
    """Ensure `launcher_path` points to an allowlisted OpenBW `BWAPILauncher` file."""
    resolved = launcher_path.resolve()
    if not resolved.is_file():
        raise FileNotFoundError(f"OpenBW launcher not found or not a file: {launcher_path}")
    if resolved.name.lower() not in ALLOWED_OPENBW_LAUNCHERS:
        raise ValueError(
            f"Unsupported OpenBW launcher binary '{resolved.name}'. Allowed: {sorted(ALLOWED_OPENBW_LAUNCHERS)}"
        )
    return resolved


def _find_mpqs(openbw_dir: Path) -> tuple[list[str], list[str]]:
    """Locate required StarCraft 1.16.1 MPQ data files (case-insensitive) inside `openbw_dir`."""
    if not openbw_dir.is_dir():
        return [], list(REQUIRED_OPENBW_MPQS)

    existing_lower: set[str] = set()
    for search_dir in (openbw_dir, openbw_dir / "bwapi-data"):
        if search_dir.is_dir():
            for child in search_dir.iterdir():
                if child.is_file():
                    existing_lower.add(child.name.lower())

    found = [mpq for mpq in REQUIRED_OPENBW_MPQS if mpq.lower() in existing_lower]
    missing = [mpq for mpq in REQUIRED_OPENBW_MPQS if mpq.lower() not in existing_lower]
    return found, missing


def check_openbw_environment(cfg: MapEnvConfig) -> dict[str, Any]:
    """Verify local OpenBW headless runtime: MPQ data files, BWAPILauncher, bridge library, Java, and Ecgberht.jar."""
    launcher = cfg.resolved_openbw_launcher
    bridge = cfg.resolved_openbw_bridge_lib
    java_exe = shutil.which("java") or shutil.which("java.exe")

    dir_exists = bool(cfg.openbw_dir and cfg.openbw_dir.is_dir())
    found_mpqs, missing_mpqs = _find_mpqs(cfg.openbw_dir) if cfg.openbw_dir else ([], list(REQUIRED_OPENBW_MPQS))
    launcher_ok = bool(launcher and launcher.is_file() and launcher.name.lower() in ALLOWED_OPENBW_LAUNCHERS)
    bridge_ok = bool(bridge and bridge.is_file())
    jar_ok = cfg.bot_jar.is_file()

    ready = dir_exists and not missing_mpqs and launcher_ok and bool(java_exe) and jar_ok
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
    """Build sanitized OpenBW environment variables for headless execution without modifying base files."""
    env = dict(os.environ)
    raw_game_type = str(scenario_cfg.get("game_type") or "USE_MAP_SETTINGS").strip().upper()
    openbw_game_type = "USE MAP SETTINGS" if raw_game_type == "USE_MAP_SETTINGS" else raw_game_type.replace("_", " ")
    mode = str(scenario_cfg.get("mode") or "SINGLE_PLAYER").strip().upper()
    auto_menu = "SINGLE_PLAYER" if mode == "SINGLE_PLAYER" else "LAN"

    env["OPENBW_ENABLE_UI"] = "1" if enable_ui else "0"
    env["BWAPI_CONFIG_AUTO_MENU__AUTO_MENU"] = _sanitize_env_value(auto_menu)
    env["BWAPI_CONFIG_AUTO_MENU__MAP"] = _sanitize_env_value(relative_map_path.replace("\\", "/"))
    env["BWAPI_CONFIG_AUTO_MENU__GAME_TYPE"] = _sanitize_env_value(openbw_game_type)
    env["BWAPI_CONFIG_AUTO_MENU__RACE"] = "Terran"
    env["BWAPI_CONFIG_AUTO_MENU__ENEMY_RACE"] = _sanitize_env_value(str(scenario_cfg.get("enemy_race") or "Zerg"))
    env["BWAPI_CONFIG_AUTO_MENU__ENEMY_COUNT"] = str(int(scenario_cfg.get("enemy_count") or 1))
    env["BWAPI_CONFIG_AUTO_MENU__AUTO_RESTART"] = "OFF"

    bridge = cfg.resolved_openbw_bridge_lib
    if bridge and bridge.is_file():
        env["BWAPI_CONFIG_AI__AI"] = _sanitize_env_value(str(bridge.resolve()))
    return env


def sync_map_to_openbw(cfg: MapEnvConfig, source_scx: Path, scenario_name: str) -> tuple[Path, str]:
    """Copy a compiled `.scx` into `<openbw_dir>/<generated_maps_subdir>/<scenario_name>.scx`."""
    if not cfg.openbw_dir or not cfg.openbw_dir.is_dir():
        raise FileNotFoundError("openbw_dir is not configured or does not exist.")
    safe_name = validate_scenario_name(scenario_name)
    safe_subdir = validate_relative_subdir(cfg.generated_maps_subdir)
    dest_dir = cfg.openbw_generated_maps_dir
    assert dest_dir is not None
    dest_dir.mkdir(parents=True, exist_ok=True)
    dest = (dest_dir / f"{safe_name}.scx").resolve()
    if not dest.is_relative_to(cfg.openbw_dir.resolve()):
        raise ValueError(f"OpenBW map destination escapes openbw_dir: {dest}")
    shutil.copy2(source_scx, dest)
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


def _terminate_proc(proc: subprocess.Popen[str]) -> None:
    if proc.poll() is not None:
        return
    try:
        proc.terminate()
        proc.wait(timeout=5)
    except Exception:
        try:
            proc.kill()
            proc.wait(timeout=3)
        except Exception:
            pass


def run_openbw_scenario(
    cfg: MapEnvConfig,
    scenario_name: str,
    map_scx_path: Path,
    scenario_cfg: dict[str, Any],
    timeout_seconds: int = 120,
    enable_ui: bool = False,
) -> dict[str, Any]:
    """
    Execute a headless OpenBW match for Ecgberht and return a normalized result payload
    compatible with `evaluate_regression_assertions(...)`.
    """
    env_check = check_openbw_environment(cfg)
    if not env_check["ready"]:
        raise RuntimeError(f"OpenBW environment is not ready: {env_check}")
    assert cfg.openbw_dir is not None
    assert cfg.resolved_openbw_launcher is not None

    launcher = validate_openbw_launcher(cfg.resolved_openbw_launcher)
    java_exe = str(env_check["java_exe"])
    _synced_map, rel_map = sync_map_to_openbw(cfg, map_scx_path, scenario_name)
    proc_env = build_openbw_env(cfg, rel_map, scenario_cfg, enable_ui=enable_ui)

    start = time.monotonic()
    launcher_proc = subprocess.Popen(
        [str(launcher)],
        cwd=str(cfg.openbw_dir),
        env=proc_env,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
    )
    bot_proc = subprocess.Popen(
        [java_exe, "-Dbwapi4j.bridgeType=OPENBW", "-jar", str(cfg.bot_jar.resolve())],
        cwd=str(cfg.repo_dir),
        env=proc_env,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
    )

    timed_out = False
    bot_stdout = ""
    bot_stderr = ""
    launcher_stderr = ""
    try:
        try:
            bot_stdout, bot_stderr = bot_proc.communicate(timeout=max(5, int(timeout_seconds)))
        except subprocess.TimeoutExpired:
            timed_out = True
            _terminate_proc(bot_proc)
            bot_stdout, bot_stderr = bot_proc.communicate(timeout=5)
        try:
            _l_out, launcher_stderr = launcher_proc.communicate(timeout=10)
        except subprocess.TimeoutExpired:
            _terminate_proc(launcher_proc)
            _l_out, launcher_stderr = launcher_proc.communicate(timeout=5)
    finally:
        _terminate_proc(bot_proc)
        _terminate_proc(launcher_proc)

    elapsed = round(time.monotonic() - start, 2)
    combined_log = "\n".join(part for part in (bot_stdout, bot_stderr) if part)
    bot_log_errors = parse_bot_log_exceptions(combined_log)

    return {
        "ok": (not timed_out) and bot_proc.returncode == 0 and bot_log_errors["exception_count"] == 0,
        "backend": "openbw",
        "scenario_name": scenario_name,
        "map": rel_map,
        "timed_out": timed_out,
        "duration_seconds": elapsed,
        "bot_returncode": bot_proc.returncode,
        "launcher_returncode": launcher_proc.returncode,
        "bot_log_errors": bot_log_errors,
        "launcher_stderr_tail": launcher_stderr.splitlines()[-15:] if launcher_stderr else [],
    }
