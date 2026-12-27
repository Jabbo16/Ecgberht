"""Plays two versions of Ecgberht against the same openings of an opponent and compares them game by game."""

from __future__ import annotations

import csv
import os
import shlex
from collections import Counter
from collections.abc import Iterator
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from pathlib import Path
from statistics import mean
from typing import Any

from .config import RUNS_DIR, EnvConfig
from .scdocker import (
    DEFAULT_SCDOCKER_MAP,
    _LaunchStagger,
    _run_linux,
    _sanitize_name,
    run_scdocker_match,
    sync_ecgberht_to_scdocker,
    sync_opponent_and_map_to_scdocker,
)

WORKERS = {"Terran_SCV", "Protoss_Probe", "Zerg_Drone"}
BASES = {"Terran_Command_Center", "Protoss_Nexus", "Zerg_Hatchery"}
CHECK_FRAME = 12_000
MIN_GAIN = 0.05  # smaller changes of the score are noise
# Names of another length change the order of the first SCVs, and so the whole game
PROFILES = {"baseline": "Ecgberht_base", "candidate": "Ecgberht_cand"}


def _rows(path: Path) -> list[dict[str, str]]:
    if not path.exists():
        return []
    with path.open(encoding="utf-8", errors="replace", newline="") as f:
        return list(csv.DictReader(f))


def economy(events_csv: Path, final_frame: int) -> dict[str, Any]:
    """Frames of each base and of the first Tank, and the workers alive at `CHECK_FRAME` and lost."""
    types: dict[str, str] = {}
    bases: dict[str, int] = {}
    workers: int | None = None
    workers_lost = 0
    first_tank: int | None = None
    for row in _rows(events_csv):
        if row["player_owned"] != "true":
            continue
        frame, event, uid, utype = int(row["frame_number"]), row["event_type"], row["unit_id"], row["unit_type"]
        if workers is None and frame > CHECK_FRAME:
            workers = sum(t in WORKERS for t in types.values())
        if event == "unitDestroy":
            workers_lost += types.pop(uid, None) in WORKERS
        elif event in ("unitComplete", "unitMorph"):
            types[uid] = utype
            if event == "unitComplete" and utype in BASES:
                bases.setdefault(uid, frame)
            if first_tank is None and utype.startswith("Terran_Siege_Tank"):
                first_tank = frame
    if workers is None and final_frame >= CHECK_FRAME:
        workers = sum(t in WORKERS for t in types.values())
    return {
        "base_frames": sorted(bases.values()),
        f"workers_at_{CHECK_FRAME}": workers,
        "workers_lost": workers_lost,
        "first_tank": first_tank,
    }


def first_difference(run_ids: list[str]) -> int | None:
    """First frame where the units of either side differ between 2 games, or None when they never do."""
    frames: list[int] = []
    for side in (0, 1):
        a, b = (
            Counter(
                (int(row["frame_number"]), row["event_type"], row["unit_type"], row["unit_position"])
                for row in _rows(RUNS_DIR / run_id / f"unit_events_{side}.csv")
                if row["player_owned"] == "true"
            )
            for run_id in run_ids
        )
        frames += [event[0] for event in (a - b) + (b - a)] if a and b else [0]  # no events, so nothing is proven
    return min(frames, default=None)


def _outcome(scores: dict[str, Any], supply: list[int]) -> str:
    """Games that reach the frame limit have no winner, so the share of supply tells who was ahead."""
    if (scores.get("ecgberht") or {}).get("is_winner"):
        return "win"
    if (scores.get("opponent") or {}).get("is_winner"):
        return "loss"
    share = supply[0] / max(1, sum(supply))
    return "ahead" if share > 0.6 else "behind" if share < 0.4 else "even"


def _summary(result: dict[str, Any]) -> dict[str, Any]:
    if not result.get("ok"):
        return {"outcome": "error", "error": result.get("error")}
    run_id = result["meta"]["run_id"]
    frames = [_rows(RUNS_DIR / run_id / f"frames_{side}.csv") for side in (0, 1)]
    failed = [flag for flag in ("crashed", "opponent_crashed", "nostart", "opponent_nostart") if result.get(flag)]
    if failed or not all(frames):
        return {"outcome": "error", "error": ", ".join(failed) or "no frame data", "run_id": run_id}
    supply = [int(float(rows[-1]["supply_used"])) // 2 for rows in frames]
    final_frame = int(frames[0][-1]["frame_count"])
    return {
        "outcome": _outcome(result.get("scores") or {}, supply),
        "run_id": run_id,
        "final_frame": final_frame,
        "supply": supply,
        "unspent_minerals": sum(
            int(row.get("minerals_gathered") or 0) - int(row.get("minerals_spent") or 0) for row in frames[0]
        ),
        "slowest_frame_ms": max(int(row.get("frame_time_max") or 0) for row in frames[0]),
        "exceptions": (result.get("bot_log_errors") or {}).get("exception_count", 0),
        "ours": economy(RUNS_DIR / run_id / "unit_events_0.csv", final_frame),
        "theirs": economy(RUNS_DIR / run_id / "unit_events_1.csv", final_frame),
    }


def run_linux_script(script: str, cfg: EnvConfig) -> None:
    proc = _run_linux(script, wsl_distro=cfg.wsl_distro, timeout=60)
    if proc.returncode != 0:
        raise RuntimeError(f"Failed to prepare the opponent:\n{proc.stderr or proc.stdout}")


def _opponent_with_settings(cfg: EnvConfig, opponent: str, index: int, settings_file: str, settings: str) -> str:
    """Copy the opponent under another name, so parallel games can use different settings."""
    name = f"{_sanitize_name(opponent)[:20]}_v{index}"
    script = f"""
set -euo pipefail
SCBW_DIR={shlex.quote(cfg.scbw_dir)}
cd "${{SCBW_DIR/#~/$HOME}}/bots"
mkdir -p {name}
cp -r {shlex.quote(opponent)}/. {name}/
sed -i 's/"name": *"[^"]*"/"name": "{name}"/' {name}/bot.json
printf '%s\\n' {shlex.quote(settings)} > {name}/AI/{shlex.quote(settings_file)}
"""
    run_linux_script(script, cfg)
    return name


@contextmanager
def _only_comparison() -> Iterator[None]:
    """All comparisons use the same bot folders, so a second one would change the jars of the first."""
    if os.name == "nt":  # shortcut: no lock on Windows, add one if two comparisons ever run there
        yield
        return
    import fcntl

    RUNS_DIR.mkdir(parents=True, exist_ok=True)
    fd = os.open(RUNS_DIR, os.O_RDONLY)
    try:
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as exc:
            raise RuntimeError("Another comparison is running. Wait until it ends.") from exc
        yield
    finally:
        os.close(fd)


@_only_comparison()
def compare_scdocker_versions(
    cfg: EnvConfig,
    opponent_bot: str,
    baseline_jar: Path,
    opponent_settings: list[str] | None = None,
    settings_file: str = "Configuration.txt",
    map_path: str | None = None,
    games: int = 1,
    parallel: int = 3,
    max_frames: int = 24_000,
    timeout_seconds: int = 600,
    build_jar: bool = False,
    candidate_jar: Path | None = None,
) -> dict[str, Any]:
    """
    Play `baseline_jar` and `candidate_jar` (by default the current jar) against each text of `opponent_settings`, `games` times,
    with the same seed in each pair of games.
    """
    if not baseline_jar.is_file():
        raise FileNotFoundError(f"Baseline jar not found: {baseline_jar}")
    if Path(settings_file).name != settings_file:
        raise ValueError(f"settings_file must be a plain file name, not {settings_file!r}")

    sync_ecgberht_to_scdocker(
        cfg=cfg, bot_name=PROFILES["baseline"], jar=baseline_jar, clean_learning=True, enable_cherryvis=False
    )
    sync_ecgberht_to_scdocker(
        cfg=cfg,
        bot_name=PROFILES["candidate"],
        jar=candidate_jar,
        build_jar=build_jar,
        clean_learning=True,
        enable_cherryvis=False,
    )
    synced = sync_opponent_and_map_to_scdocker(
        cfg=cfg, opponent_bot=opponent_bot, map_path=map_path or DEFAULT_SCDOCKER_MAP
    )
    opponents = [
        (settings, _opponent_with_settings(cfg, synced["opponent_bot"], i, settings_file, settings))
        for i, settings in enumerate(opponent_settings or [], 1)
    ] or [(None, synced["opponent_bot"])]
    stagger = _LaunchStagger(3.0)

    def play(job: tuple[str, str, int]) -> dict[str, Any]:
        version, opponent, seed = job
        try:
            return _summary(
                run_scdocker_match(
                    cfg=cfg,
                    opponent_bot=opponent,
                    bot_profile_name=PROFILES[version],
                    skip_sync=True,
                    scbw_map_rel_override=synced["scbw_map_rel"],
                    seed_override=seed,
                    max_frames=max_frames,
                    timeout_seconds=timeout_seconds,
                    before_launch=stagger.wait_for_slot,
                )
            )
        except Exception as exc:  # One failed game must not lose the results of the others
            return {"outcome": "error", "error": f"{type(exc).__name__}: {exc}"}

    pairs = [(settings, opponent, seed) for settings, opponent in opponents for seed in range(1, games + 1)]
    jobs = [(version, opponent, seed) for _, opponent, seed in pairs for version in PROFILES]
    with ThreadPoolExecutor(max_workers=max(1, min(parallel, 6))) as pool:
        results = dict(zip(jobs, pool.map(play, jobs), strict=True))
    # A failed game leaves out its pair, so both totals cover the same games
    complete = [
        (opponent, seed)
        for _, opponent, seed in pairs
        if all(results[v, opponent, seed]["outcome"] != "error" for v in PROFILES)
    ]
    return {
        "map": synced["scbw_map_rel"],
        "totals": {v: dict(Counter(results[v, o, s]["outcome"] for o, s in complete)) for v in PROFILES},
        "failed_pairs": len(pairs) - len(complete),
        "pairs": [
            {
                "opponent_settings": settings,
                "seed": seed,
                "first_difference": first_difference([results[v, opponent, seed]["run_id"] for v in PROFILES])
                if (opponent, seed) in complete
                else None,
                **{v: results[v, opponent, seed] for v in PROFILES},
            }
            for settings, opponent, seed in pairs
        ],
    }


def _score(game: dict[str, Any]) -> float:
    """1 for a win and 0 for a loss, or our share of the supply in an unfinished game."""
    if game["outcome"] in ("win", "loss"):
        return float(game["outcome"] == "win")
    return game["supply"][0] / max(1, sum(game["supply"]))


def _averages(games: list[dict[str, Any]]) -> dict[str, float | None]:
    values = {
        "score": [_score(g) for g in games],
        "first_tank": [g["ours"]["first_tank"] for g in games],
        "second_base": [g["ours"]["base_frames"][1] for g in games if len(g["ours"]["base_frames"]) > 1],
        "workers_lost": [g["ours"]["workers_lost"] for g in games],
        "unspent_minerals": [g["unspent_minerals"] for g in games],
        "slowest_frame_ms": [g["slowest_frame_ms"] for g in games],
    }
    known = {name: [x for x in found if x is not None] for name, found in values.items()}
    return {name: round(mean(found), 2) if found else None for name, found in known.items()}


def compare_scdocker_panel(
    cfg: EnvConfig, baseline_jar: Path, rivals: list[dict[str, str]], **options: Any
) -> dict[str, Any]:
    """
    Compare both versions against each rival `{"bot": name, "map": path}`, one rival after another.

    The averages leave out the pairs with a failed game. `options` go to `compare_scdocker_versions`.
    """
    rows: list[dict[str, Any]] = []
    for rival in rivals:
        row: dict[str, Any] = {"bot": rival["bot"]}
        rows.append(row)
        try:
            result = compare_scdocker_versions(
                cfg=cfg, baseline_jar=baseline_jar, opponent_bot=rival["bot"], map_path=rival.get("map"), **options
            )
        except Exception as exc:  # One missing rival must not lose the results of the others
            row["error"] = f"{type(exc).__name__}: {exc}"
            continue
        complete = [p for p in result["pairs"] if all(p[v]["outcome"] != "error" for v in PROFILES)]
        row.update(map=result["map"], failed_pairs=result["failed_pairs"], pairs=result["pairs"])
        row.update({v: _averages([p[v] for p in complete]) for v in PROFILES})
        if complete:
            row["gain"] = round(row["candidate"]["score"] - row["baseline"]["score"], 2)
    better = [r["bot"] for r in rows if r.get("gain", 0) >= MIN_GAIN]
    worse = [r["bot"] for r in rows if r.get("gain", 0) <= -MIN_GAIN]
    warning = "The change helps against some rivals and hurts against others." if better and worse else None
    return {"better_against": better, "worse_against": worse, "warning": warning, "rivals": rows}
