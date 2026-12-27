from __future__ import annotations

import subprocess
import sys
from pathlib import Path
from typing import Any

try:
    from mcp.server.mcpserver import MCPServer as _MCPServer
except ImportError:
    from mcp.server.fastmcp import FastMCP as _MCPServer  # type: ignore[no-redef]

from .basil import (
    analyze_basil_games as _analyze_basil_games,
)
from .basil import (
    download_basil_replays as _download_basil_replays,
)
from .basil import (
    fetch_basil_games as _fetch_basil_games,
)
from .basil import (
    fetch_basil_read_archive as _fetch_basil_read_archive,
)
from .cherryvis import query_trace
from .compare import (
    compare_scdocker_panel as _compare_scdocker_panel,
)
from .compare import (
    compare_scdocker_versions as _compare_scdocker_versions,
)
from .config import LOCAL_CONFIG_PATH, RUNS_DIR, load_local_config, resolve_config, save_local_config
from .generated_maps import discover_generated_maps, summarize_bw_map_environment
from .replay import analyze_replay_file, merge_replay_facts, run_replay_engine
from .runner import (
    analyze_recorded_run,
    check_java_arch,
    list_recorded_runs,
    load_scenarios,
    run_headless_scenario,
    scan_maps,
)
from .scdocker import (
    analyze_scdocker_game as _analyze_scdocker_game,
)
from .scdocker import (
    check_scdocker_environment as _check_scdocker_environment,
)
from .scdocker import (
    list_scdocker_games as _list_scdocker_games,
)
from .scdocker import (
    run_scdocker_batch as _run_scdocker_batch,
)
from .scdocker import (
    run_scdocker_match as _run_scdocker_match,
)
from .sscait import (
    download_sscait_bot as _download_sscait_bot,
)
from .sscait import (
    install_local_bot as _install_local_bot,
)
from .sscait import (
    list_installed_bots as _list_installed_bots,
)
from .sscait import (
    list_sscait_bots as _list_sscait_bots,
)

mcp = _MCPServer("bw-test-mcp")


@mcp.tool()
def check_environment(
    starcraft_dir: str | None = None,
    bwheadless_exe: str | None = None,
    screp_exe: str | None = None,
    java_home: str | None = None,
) -> dict[str, Any]:
    """
    Verify local test environment: StarCraft 1.16.1, bwapi.ini, BWAPI.dll, bwheadless_lf3.exe,
    mise JDK, Ecgberht.jar, screp.exe, installed opponent bots, bw-map-mcp generated maps/specs,
    and ByteKeeper/sc-docker (WSL/Linux Docker).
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
    maps = scan_maps(cfg.starcraft_dir, cfg=cfg)
    installed_bots = _list_installed_bots()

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
        "installed_opponent_bots": [
            {"name": b.get("name"), "race": b.get("race"), "bot_type": b.get("bot_type")} for b in installed_bots
        ],
        "bw_map_mcp": summarize_bw_map_environment(cfg),
        "sc_docker": _check_scdocker_environment(cfg),
    }


@mcp.tool()
def configure_environment(
    starcraft_dir: str | None = None,
    bwheadless_exe: str | None = None,
    bwapi_dll: str | None = None,
    screp_exe: str | None = None,
    java_home: str | None = None,
    bwheadless_extra_args: list[str] | None = None,
    default_timeout_seconds: int | None = None,
    wsl_distro: str | None = None,
    scbw_venv: str | None = None,
    scbw_dir: str | None = None,
) -> dict[str, Any]:
    """
    Persist local paths (StarCraft directory, bwheadless_lf3.exe, screp.exe, java_home,
    and WSL/Linux sc-docker settings) into tools/bw-test-mcp/local_config.json (gitignored).
    """
    updates: dict[str, Any] = {
        "starcraft_dir": starcraft_dir,
        "bwheadless_exe": bwheadless_exe,
        "bwapi_dll": bwapi_dll,
        "screp_exe": screp_exe,
        "java_home": java_home,
        "bwheadless_extra_args": bwheadless_extra_args,
        "default_timeout_seconds": default_timeout_seconds,
        "wsl_distro": wsl_distro,
        "scbw_venv": scbw_venv,
        "scbw_dir": scbw_dir,
    }
    saved = save_local_config(updates)
    return {"saved_to": str(LOCAL_CONFIG_PATH), "config": saved}


@mcp.tool()
def list_scenarios(starcraft_dir: str | None = None) -> dict[str, Any]:
    """
    List predefined test scenarios (Melee vs Blizzard AI, LF3 mirrors, SSCAIT bots, UMS micro maps,
    and specs discovered from tools/bw-map-mcp/specs/), available StarCraft maps, and compiled
    generated maps from tools/bw-map-mcp/dist/.
    """
    cfg = resolve_config(starcraft_dir=starcraft_dir)
    return {
        "scenarios": load_scenarios(cfg=cfg),
        "available_maps": scan_maps(cfg.starcraft_dir, cfg=cfg)[:150],
        "generated_maps": discover_generated_maps(cfg),
    }


@mcp.tool()
def run_scenario(
    scenario: str | None = None,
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
    starcraft_dir: str | None = None,
    bwheadless_exe: str | None = None,
) -> dict[str, Any]:
    """
    Run an automated StarCraft match for Ecgberht via bwheadless (LF3 headless multiplayer or SINGLE_PLAYER UMS/Blizzard AI),
    collecting replay.rep, CherryVis trace.json, and bot.log, and returning an instant diagnosis.
    Also discovers specs from tools/bw-map-mcp/specs/ and auto-stages compiled UMS/regression maps from
    tools/bw-map-mcp/dist/ into STARCRAFT_DIR.
    Opponent modes: 'self' (Ecgberht mirror), 'blizzard' (SINGLE_PLAYER Blizzard AI or UMS),
    opponent_bot='<installed SSCAIT/local bot name>', 'dll' (custom opponent_dll), or 'idle'.
    Set max_frames (e.g. 7200 = 5 min) to cleanly leave & flush replay + CherryVis trace after N frames.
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
        opponent_bot=opponent_bot,
        opponent_dll=opponent_dll,
        force_strat=force_strat,
        test_scenario_mode=test_scenario_mode,
        build_jar=build_jar,
        max_frames=max_frames,
        timeout_seconds=timeout_seconds,
        local_speed=local_speed,
    )


@mcp.tool()
def list_runs(limit: int = 20) -> list[dict[str, Any]]:
    """List previously executed test runs and their metadata."""
    return list_recorded_runs(limit=limit)


@mcp.tool()
def analyze_run(
    run_id: str,
    screp_exe: str | None = None,
) -> dict[str, Any]:
    """
    Analyze a recorded run combining bot.log exceptions, CherryVis trace.json telemetry
    (production stalls, supply blocks, squad oscillations, command spikes), and replay.rep via screp.
    """
    cfg = resolve_config(screp_exe=screp_exe)
    return analyze_recorded_run(cfg=cfg, run_id=run_id)


@mcp.tool()
def query_cherryvis(
    run_id: str | None = None,
    trace_path: str | None = None,
    start_frame: int = 0,
    end_frame: int | None = None,
    keys: list[str] | None = None,
    log_filter: str | None = None,
    max_entries: int = 80,
) -> dict[str, Any]:
    """
    Query a CherryVis trace.json (from a run_id or direct file path) over a frame range,
    filtering specific board keys or log messages without loading the entire raw trace.
    """
    resolved_path: Path | None = None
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
    player_name: str | None = None,
    window_start_frame: int | None = None,
    window_end_frame: int | None = None,
    screp_exe: str | None = None,
    full: bool = False,
) -> dict[str, Any]:
    """
    Play any StarCraft: Brood War .rep replay with a port of OpenBW and tell what really happened:
    for both players the opening, buildings, research, losses with their killers, and supply, workers,
    money and army every 2,000 frames. With a window, only the units started and lost in those frames.
    Hundreds of `missing_units` mean that the engine lost track after `first_missing_unit_frame`.

    `full` gives the orders instead, as screp reads them: APM, chat, unit totals, bot micro forensics
    (scout oscillation, Move/AttackMove ping-pong, Stop/Build/Cancel spam) and the raw commands of the
    window. It is also what you get when replay-engine is not installed (see the README).
    """
    cfg = resolve_config(screp_exe=screp_exe)
    screp = cfg.resolved_screp_exe
    if not screp or not screp.exists():
        raise FileNotFoundError(
            "screp.exe not found. Set SCREP_EXE env var, add screp to PATH, or call configure_environment."
        )
    window = None
    if window_start_frame is not None or window_end_frame is not None:
        window = (window_start_frame or 0, sys.maxsize if window_end_frame is None else window_end_frame)
    facts, engine_error = None, {}
    if not full:
        try:
            facts = run_replay_engine(Path(replay_path), window)
        except (RuntimeError, ValueError, subprocess.TimeoutExpired) as exc:
            engine_error = {"engine_error": str(exc)}
    if facts and window:
        return facts
    orders = analyze_replay_file(
        screp_exe=screp,
        replay_path=Path(replay_path),
        player_name=player_name,
        commands_window=window,
    )
    return merge_replay_facts(facts, orders) if facts else {**orders, **engine_error}


@mcp.tool()
def list_sscait_bots(
    race: str | None = None,
    bot_type: str | None = None,
    name_filter: str | None = None,
    enabled_only: bool = False,
    limit: int = 40,
) -> dict[str, Any]:
    """Query the SSCAIT bot catalog filtered by race (Terran/Protoss/Zerg/Random), bot_type (AI_MODULE/JAVA_JNI/EXE), or name."""
    return _list_sscait_bots(
        race=race,
        bot_type=bot_type,
        name_filter=name_filter,
        enabled_only=enabled_only,
        limit=limit,
    )


@mcp.tool()
def download_sscait_bot(
    bot_name: str,
    force: bool = False,
) -> dict[str, Any]:
    """
    Download an opponent bot (binary + required BWAPI.dll) from SSCAIT into tools/bw-test-mcp/bots/<bot_name>/
    so it can be used immediately via run_scenario(opponent_bot='<bot_name>').
    """
    return _download_sscait_bot(bot_name=bot_name, force=force)


@mcp.tool()
def list_local_bots() -> list[dict[str, Any]]:
    """List opponent bots already installed locally in tools/bw-test-mcp/bots/."""
    return _list_installed_bots()


@mcp.tool()
def install_local_bot(
    name: str,
    race: str,
    binary_path: str,
    bwapi_dll_path: str | None = None,
    bot_type: str | None = None,
) -> dict[str, Any]:
    """Register a local bot binary (.dll, .jar, or .exe) and optional BWAPI.dll as an opponent bot for run_scenario."""
    return _install_local_bot(
        name=name,
        race=race,
        binary_path=binary_path,
        bwapi_dll_path=bwapi_dll_path,
        bot_type=bot_type,
    )


@mcp.tool()
def list_basil_games(
    bot_name: str = "Ecgberht",
    opponent: str | None = None,
    race: str | None = None,
    days: int = 7,
    only_losses: bool = False,
    only_crashes: bool = False,
    limit: int = 30,
) -> dict[str, Any]:
    """
    List recent BASIL ladder games (1-14 days before the bot's latest game) for Ecgberht (or any bot) with winrates by race,
    crash/timeout flags, opponent ratings, and gameHash IDs ready for replay download & analysis.
    """
    return _fetch_basil_games(
        bot_name=bot_name,
        opponent=opponent,
        race=race,
        days=days,
        only_losses=only_losses,
        only_crashes=only_crashes,
        limit=limit,
    )


@mcp.tool()
def download_basil_replays(
    bot_name: str = "Ecgberht",
    game_hashes: list[str] | None = None,
    opponent: str | None = None,
    race: str | None = None,
    days: int = 3,
    only_losses: bool = False,
    only_crashes: bool = False,
    limit: int = 5,
    include_logs: bool = True,
) -> dict[str, Any]:
    """
    Download recent BASIL ladder replays (.rep) and matching bot logs (_bot.log) for Ecgberht
    into tools/bw-test-mcp/basil_replays/<bot_name>/.
    """
    return _download_basil_replays(
        bot_name=bot_name,
        game_hashes=game_hashes,
        opponent=opponent,
        race=race,
        days=days,
        only_losses=only_losses,
        only_crashes=only_crashes,
        limit=limit,
        include_logs=include_logs,
    )


@mcp.tool()
def analyze_basil_games(
    bot_name: str = "Ecgberht",
    game_hashes: list[str] | None = None,
    opponent: str | None = None,
    race: str | None = None,
    days: int = 3,
    only_losses: bool = True,
    only_crashes: bool = False,
    limit: int = 5,
    include_logs: bool = True,
    use_cache: bool = True,
    screp_exe: str | None = None,
) -> dict[str, Any]:
    """
    Download and automatically analyze recent BASIL ladder replays (.rep via screp, cached by game_hash)
    + bot logs (_bot.log Java exceptions) for Ecgberht: both-player openings, tech/upgrades,
    unit production, chat highlights, bot micro forensics, and cross-game opening/matchup aggregation.
    """
    cfg = resolve_config(screp_exe=screp_exe)
    return _analyze_basil_games(
        screp_exe=cfg.resolved_screp_exe,
        bot_name=bot_name,
        game_hashes=game_hashes,
        opponent=opponent,
        race=race,
        days=days,
        only_losses=only_losses,
        only_crashes=only_crashes,
        limit=limit,
        include_logs=include_logs,
        use_cache=use_cache,
    )


@mcp.tool()
def fetch_basil_read_archive(
    bot_name: str = "Ecgberht",
    force_refresh: bool = False,
    include_trace_summaries: bool = True,
    match_recent_days: int = 7,
) -> dict[str, Any]:
    """
    Download and extract BASIL's published bwapi-data/read archive
    (`https://data.basil-ladder.net/bots/<bot_name>/read.7z`, cached by ETag),
    summarizing all saved CherryVis slots (with trace_path ready for `query_cherryvis`),
    disk budget vs BASIL's 100 MB limit, learning JSON count, and matched BASIL game hashes.
    """
    return _fetch_basil_read_archive(
        bot_name=bot_name,
        force_refresh=force_refresh,
        include_trace_summaries=include_trace_summaries,
        match_recent_days=match_recent_days,
    )


@mcp.tool()
def run_scdocker_match(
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
    nostart_retries: int = 1,
    screp_exe: str | None = None,
) -> dict[str, Any]:
    """
    Launch a fast 2-bot StarCraft match in ByteKeeper/sc-docker (BASIL Linux/Wine Docker containers via WSL or Linux),
    importing replay.rep, CherryVis trace.json, TM scores.json, frames.csv, unit_events.csv, and bot.log
    into tools/bw-test-mcp/runs/ and returning a complete diagnostic analysis.
    Supports standard maps, compiled bw-map-mcp maps (auto-synced from tools/bw-map-mcp/dist/), named scenarios,
    and --game_type (e.g. FREE_FOR_ALL, MELEE, USE_MAP_SETTINGS).
    Automatically retries up to `nostart_retries` times if TM flags `is_nostart`.
    """
    cfg = resolve_config(screp_exe=screp_exe)
    return _run_scdocker_match(
        cfg=cfg,
        opponent_bot=opponent_bot,
        map_path=map_path,
        scenario=scenario,
        game_type=game_type,
        force_strat=force_strat,
        test_scenario_mode=test_scenario_mode,
        build_jar=build_jar,
        timeout_seconds=timeout_seconds,
        max_frames=max_frames,
        persist_learning=persist_learning,
        clean_learning=clean_learning,
        enable_cherryvis=enable_cherryvis,
        game_speed=game_speed,
        seed_override=seed_override,
        nostart_retries=nostart_retries,
    )


@mcp.tool()
def run_scdocker_batch(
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
    screp_exe: str | None = None,
) -> dict[str, Any]:
    """
    Run a batch of N matches against an opponent bot in ByteKeeper/sc-docker (up to 6 parallel container pairs
    when persist_learning=False, or sequential with --read_overwrite when persist_learning=True for BASIL UCB learning).
    Supports standard maps, compiled bw-map-mcp maps (auto-synced from tools/bw-map-mcp/dist/), named scenarios,
    and --game_type (e.g. FREE_FOR_ALL, MELEE, USE_MAP_SETTINGS).
    Staggers parallel launches by `stagger_seconds` and retries `is_nostart` games up to `nostart_retries` times.
    Returns winrate, crash/timeout/nostart stats, strategy breakdown, CherryVis telemetry, and per-game replay summaries.
    """
    cfg = resolve_config(screp_exe=screp_exe)
    return _run_scdocker_batch(
        cfg=cfg,
        opponent_bot=opponent_bot,
        map_path=map_path,
        scenario=scenario,
        game_type=game_type,
        games=games,
        force_strat=force_strat,
        test_scenario_mode=test_scenario_mode,
        parallel=parallel,
        persist_learning=persist_learning,
        clean_learning=clean_learning,
        enable_cherryvis=enable_cherryvis,
        build_jar=build_jar,
        timeout_seconds=timeout_seconds,
        max_frames=max_frames,
        game_speed=game_speed,
        stagger_seconds=stagger_seconds,
        nostart_retries=nostart_retries,
    )


@mcp.tool()
def compare_scdocker_versions(
    opponent_bot: str,
    baseline_jar: str,
    opponent_settings: list[str] | None = None,
    settings_file: str = "Configuration.txt",
    map_path: str | None = None,
    games: int = 1,
    parallel: int = 3,
    max_frames: int = 24_000,
    timeout_seconds: int = 600,
    build_jar: bool = False,
) -> dict[str, Any]:
    """
    Compare another Ecgberht jar (`baseline_jar`) with the current one in sc-docker, game by game.
    Both versions play the same seeds. Each text of `opponent_settings` is written to `AI/<settings_file>` of the
    opponent, for example to fix its opening. Returns the result, the supply, the base times and the workers of both
    sides. Games that reach `max_frames` count as ahead, behind or even by their share of supply.
    `first_difference` is the first frame where the units of a pair differ. A pair that differs before
    the change can act proves nothing, because many opponents play another game with the same seed.
    """
    return _compare_scdocker_versions(
        cfg=resolve_config(),
        opponent_bot=opponent_bot,
        baseline_jar=Path(baseline_jar).expanduser(),
        opponent_settings=opponent_settings,
        settings_file=settings_file,
        map_path=map_path,
        games=games,
        parallel=parallel,
        max_frames=max_frames,
        timeout_seconds=timeout_seconds,
        build_jar=build_jar,
    )


@mcp.tool()
def compare_scdocker_panel(
    baseline_jar: str,
    candidate_jar: str | None = None,
    rivals: list[dict[str, str]] | None = None,
    games: int = 2,
    parallel: int = 3,
    max_frames: int = 14_000,
    timeout_seconds: int = 900,
) -> dict[str, Any]:
    """
    Compare two Ecgberht jars against several opponents, with the same seeds for both.

    `rivals` holds `{"bot": name, "map": path}` items, by default the `rivals` of `local_config.json`.
    Returns for each rival the score, the first Tank, the second base, the lost SCVs, the unspent
    minerals and the slowest frame, and warns when a change helps against some rivals and hurts others.
    """
    rivals = rivals or load_local_config().get("rivals")
    if not rivals:
        raise ValueError("Pass `rivals`, or add them to local_config.json")
    return _compare_scdocker_panel(
        cfg=resolve_config(),
        baseline_jar=Path(baseline_jar).expanduser(),
        rivals=rivals,
        candidate_jar=Path(candidate_jar).expanduser() if candidate_jar else None,
        games=games,
        parallel=parallel,
        max_frames=max_frames,
        timeout_seconds=timeout_seconds,
    )


@mcp.tool()
def list_scdocker_games(limit: int = 20) -> list[dict[str, Any]]:
    """List recent games recorded in ByteKeeper/sc-docker (~/.scbw/games/) with winner and score metadata."""
    cfg = resolve_config()
    return _list_scdocker_games(cfg=cfg, limit=limit)


@mcp.tool()
def analyze_scdocker_game(
    game_id_or_run_id: str,
    screp_exe: str | None = None,
) -> dict[str, Any]:
    """
    Analyze any ByteKeeper/sc-docker game (either a recorded run_id in tools/bw-test-mcp/runs/
    or a raw GAME_XXXXXXXX ID in ~/.scbw/games/), combining TM scores.json, frames.csv,
    unit_events.csv, bot.log Java exceptions, and screp.exe replay parsing.
    """
    cfg = resolve_config(screp_exe=screp_exe)
    return _analyze_scdocker_game(cfg=cfg, game_id_or_run_id=game_id_or_run_id)


def main() -> None:
    mcp.run(transport="stdio")


if __name__ == "__main__":
    main()
