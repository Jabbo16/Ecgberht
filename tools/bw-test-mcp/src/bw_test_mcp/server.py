from __future__ import annotations

from pathlib import Path
from typing import Any, Dict, List, Optional

try:
    from mcp.server.mcpserver import MCPServer as _MCPServer
except ImportError:
    from mcp.server.fastmcp import FastMCP as _MCPServer  # type: ignore[no-redef]

from .cherryvis import query_trace, summarize_trace
from .config import LOCAL_CONFIG_PATH, RUNS_DIR, resolve_config, save_local_config
from .replay import analyze_replay_file
from .runner import (
    analyze_recorded_run,
    check_java_arch,
    list_recorded_runs,
    load_scenarios,
    run_headless_scenario,
    scan_maps,
)

mcp = _MCPServer("bw-test-mcp")


@mcp.tool()
def check_environment(
    starcraft_dir: Optional[str] = None,
    bwheadless_exe: Optional[str] = None,
    screp_exe: Optional[str] = None,
    java_home: Optional[str] = None,
) -> Dict[str, Any]:
    """
    Verify local Windows test environment: StarCraft 1.16.1, bwapi.ini, BWAPI.dll,
    bwheadless.exe (LF3/headless), mise JDK, Ecgberht.jar, and screp.exe.
    """
    cfg = resolve_config(
        starcraft_dir=starcraft_dir,
        bwheadless_exe=bwheadless_exe,
        screp_exe=screp_exe,
        java_home=java_home,
    )
    bwh = cfg.resolved_bwheadless_exe
    dll = cfg.resolved_bwapi_dll
    screp = cfg.resolved_screp_exe
    maps = scan_maps(cfg.starcraft_dir)

    return {
        "repo_dir": str(cfg.repo_dir),
        "local_config_path": str(LOCAL_CONFIG_PATH),
        "starcraft_dir": {
            "path": str(cfg.starcraft_dir) if cfg.starcraft_dir else None,
            "exists": bool(cfg.starcraft_dir and cfg.starcraft_dir.exists()),
            "starcraft_exe_exists": bool(cfg.starcraft_exe and cfg.starcraft_exe.exists()),
            "bwapi_ini_exists": bool(cfg.bwapi_ini and cfg.bwapi_ini.exists()),
            "bwapi_dll": str(dll) if dll else None,
            "bwapi_dll_exists": bool(dll and dll.exists()),
            "maps_detected_count": len(maps),
        },
        "bwheadless": {
            "path": str(bwh) if bwh else None,
            "exists": bool(bwh and bwh.exists()),
            "extra_args": cfg.bwheadless_extra_args,
        },
        "java": check_java_arch(cfg.java_exe),
        "bot_jar": {
            "path": str(cfg.bot_jar),
            "exists": cfg.bot_jar.exists(),
        },
        "screp": {
            "path": str(screp) if screp else None,
            "exists": bool(screp and screp.exists()),
        },
    }


@mcp.tool()
def configure_environment(
    starcraft_dir: Optional[str] = None,
    bwheadless_exe: Optional[str] = None,
    bwapi_dll: Optional[str] = None,
    screp_exe: Optional[str] = None,
    java_home: Optional[str] = None,
    bwheadless_extra_args: Optional[List[str]] = None,
    default_timeout_seconds: Optional[int] = None,
) -> Dict[str, Any]:
    """
    Persist local paths (StarCraft directory, bwheadless.exe, screp.exe, java_home)
    into tools/bw-test-mcp/local_config.json (gitignored).
    """
    updates: Dict[str, Any] = {
        "starcraft_dir": starcraft_dir,
        "bwheadless_exe": bwheadless_exe,
        "bwapi_dll": bwapi_dll,
        "screp_exe": screp_exe,
        "java_home": java_home,
        "bwheadless_extra_args": bwheadless_extra_args,
        "default_timeout_seconds": default_timeout_seconds,
    }
    saved = save_local_config(updates)
    return {"saved_to": str(LOCAL_CONFIG_PATH), "config": saved}


@mcp.tool()
def list_scenarios(starcraft_dir: Optional[str] = None) -> Dict[str, Any]:
    """List predefined test scenarios from scenarios.json and available maps in StarCraft/maps."""
    cfg = resolve_config(starcraft_dir=starcraft_dir)
    return {
        "scenarios": load_scenarios(),
        "available_maps": scan_maps(cfg.starcraft_dir)[:100],
    }


@mcp.tool()
def run_scenario(
    scenario: Optional[str] = None,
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
    starcraft_dir: Optional[str] = None,
    bwheadless_exe: Optional[str] = None,
) -> Dict[str, Any]:
    """
    Run an automated headless StarCraft match for Ecgberht via bwheadless (no GUI),
    collecting replay.rep, CherryVis trace.json, and bot.log, and returning an instant diagnosis.
    Opponent modes: 'self' (Ecgberht mirror, fastest), 'dll' (custom opponent_dll), or 'idle'.
    Set max_frames (e.g. 14400 = 10 min) to cleanly leave & flush replay + CherryVis trace after N frames.
    """
    cfg = resolve_config(starcraft_dir=starcraft_dir, bwheadless_exe=bwheadless_exe)
    return run_headless_scenario(
        cfg=cfg,
        scenario_name=scenario,
        map_path=map_path,
        game_type=game_type,
        enemy_race=enemy_race,
        enemy_count=enemy_count,
        opponent=opponent,
        opponent_dll=opponent_dll,
        force_strat=force_strat,
        test_scenario_mode=test_scenario_mode,
        build_jar=build_jar,
        max_frames=max_frames,
        timeout_seconds=timeout_seconds,
        local_speed=local_speed,
    )


@mcp.tool()
def list_runs(limit: int = 20) -> List[Dict[str, Any]]:
    """List previously executed headless test runs and their metadata."""
    return list_recorded_runs(limit=limit)


@mcp.tool()
def analyze_run(
    run_id: str,
    screp_exe: Optional[str] = None,
) -> Dict[str, Any]:
    """
    Analyze a recorded run combining bot.log exceptions, CherryVis trace.json telemetry
    (production stalls, supply blocks, squad oscillations, command spikes), and replay.rep via screp.
    """
    cfg = resolve_config(screp_exe=screp_exe)
    return analyze_recorded_run(cfg=cfg, run_id=run_id)


@mcp.tool()
def query_cherryvis(
    run_id: Optional[str] = None,
    trace_path: Optional[str] = None,
    start_frame: int = 0,
    end_frame: Optional[int] = None,
    keys: Optional[List[str]] = None,
    log_filter: Optional[str] = None,
    max_entries: int = 80,
) -> Dict[str, Any]:
    """
    Query a CherryVis trace.json (from a run_id or direct file path) over a frame range,
    filtering specific board keys or log messages without loading the entire raw trace.
    """
    resolved_path: Optional[Path] = None
    if trace_path:
        resolved_path = Path(trace_path)
    elif run_id:
        resolved_path = RUNS_DIR / run_id / "trace.json"
    if not resolved_path or not resolved_path.exists():
        raise FileNotFoundError(f"CherryVis trace.json not found: {resolved_path}")
    return query_trace(
        trace_path=resolved_path,
        start_frame=start_frame,
        end_frame=end_frame,
        keys=keys,
        log_filter=log_filter,
        max_entries=max_entries,
    )


@mcp.tool()
def analyze_replay(
    replay_path: str,
    player_name: Optional[str] = None,
    window_start_frame: Optional[int] = None,
    window_end_frame: Optional[int] = None,
    screp_exe: Optional[str] = None,
) -> Dict[str, Any]:
    """
    Parse and analyze any StarCraft: Brood War .rep replay using screp.exe:
    header, players, APM/EAPM, build order, command breakdown, command-spam bursts,
    and optional raw command slice over [window_start_frame, window_end_frame].
    """
    cfg = resolve_config(screp_exe=screp_exe)
    screp = cfg.resolved_screp_exe
    if not screp or not screp.exists():
        raise FileNotFoundError(
            "screp.exe not found. Set SCREP_EXE env var, add screp to PATH, or call configure_environment."
        )
    window = (
        (int(window_start_frame), int(window_end_frame))
        if window_start_frame is not None and window_end_frame is not None
        else None
    )
    return analyze_replay_file(
        screp_exe=screp,
        replay_path=Path(replay_path),
        player_name=player_name,
        commands_window=window,
    )


def main() -> None:
    mcp.run(transport="stdio")


if __name__ == "__main__":
    main()
