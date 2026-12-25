from __future__ import annotations

from pathlib import Path
from typing import Any

from bw_test_mcp.cherryvis import load_trace_json

from .catalog import _norm, resolve_unit_id, unit_name

FRAMES_PER_MINUTE = 24 * 60

KNOWN_ASSERTIONS = {
    "require_ok",
    "max_exceptions",
    "expected_win",
    "expected_end_strat",
    "buildings",
    "forbidden_losses",
    "min_duration_frames",
    "max_duration_frames",
    "max_supply_block_frames",
    "forbidden_anomalies",
    "min_units_produced",
    "scout_score",
}


def _extract_anomalies(
    run_result: dict[str, Any], cvis: dict[str, Any], replay: dict[str, Any]
) -> tuple[bool, set[str]]:
    """Return `(has_telemetry_source, observed_anomaly_types)`."""
    has_source = False
    observed: set[str] = set()
    for container in (
        run_result.get("combined_anomalies"),
        run_result.get("anomalies"),
        cvis.get("anomalies"),
        replay.get("anomalies"),
    ):
        if isinstance(container, list):
            # Recorded runs always have `combined_anomalies`, even without a trace or replay
            has_source = has_source or container is not run_result.get("combined_anomalies")
            for anom in container:
                if isinstance(anom, dict) and anom.get("type"):
                    observed.add(str(anom["type"]))
    return has_source, observed


def _extract_produced_units(replay: dict[str, Any]) -> dict[str, int]:
    target_build = replay.get("target_build")
    if isinstance(target_build, dict) and isinstance(target_build.get("units_produced"), dict):
        return {str(k): int(v) for k, v in target_build["units_produced"].items()}
    for key in ("unit_production", "units_trained", "units_produced"):
        val = replay.get(key)
        if isinstance(val, dict):
            return {str(k): int(v) for k, v in val.items()}
    return {}


def _count_buildings(trace: dict[str, Any], rule: dict[str, Any], unit_id: int) -> int:
    """Count the units of a type that appear in `region_tiles` (left, top, right, bottom) up to `max_frame`."""
    left, top, right, bottom = rule.get("region_tiles") or (0, 0, 256, 256)
    return sum(
        unit["type"] == unit_id and left <= unit["x"] / 32 < right and top <= unit["y"] / 32 < bottom
        for frame, units in (trace.get("units_first_seen") or {}).items()
        if int(frame) <= int(rule.get("max_frame", 1_000_000))
        for unit in units
    )


def _scout_score(trace: dict[str, Any], rule: dict[str, Any]) -> int:
    """Points for the enemy buildings seen up to `max_frame` and for each minute that the first scout lives."""
    score = sum(b["points"] for b in rule["buildings"] if _count_buildings(trace, b, resolve_unit_id(b["unit"])))
    lives = []
    for log in (trace.get("units_logs") or {}).values():
        start = next((e["frame"] for e in log if e["message"] == "TASK -> Scout"), None)
        if start is not None:
            death = next((e["frame"] for e in log if e["message"].startswith("DESTROYED")), None)
            lives.append((start, death or int(trace["game_values"]["durationFrames"])))
    if not lives:
        return 0
    start, end = min(lives)
    return round(score + rule["points_per_minute"] * (end - start) / FRAMES_PER_MINUTE)


def evaluate_regression_assertions(
    assertions: dict[str, Any],
    run_result: dict[str, Any],
) -> dict[str, Any]:
    """
    Evaluate declarative regression assertions from a scenario spec against real
    `bw-test-mcp` or `openbw` execution/analysis payloads.
    Fails explicitly when an assertion requires telemetry (CherryVis/replay) that is absent.
    """
    checks: list[dict[str, Any]] = []

    def _record(name: str, passed: bool, expected: Any, actual: Any) -> None:
        checks.append({"check": name, "passed": bool(passed), "expected": expected, "actual": actual})

    if assertions.get("require_ok", True):
        ok_val = run_result.get("ok")
        if ok_val is None:  # Recorded runs only have `meta`
            meta = run_result.get("meta") or {}
            exceptions = (run_result.get("bot_log_errors") or {}).get("exception_count")
            played = bool(meta.get("has_trace") or meta.get("has_replay"))
            ok_val = meta.get("timed_out") is False and played and not exceptions
        _record("run_ok", bool(ok_val), True, ok_val)

    for key in sorted(set(assertions) - KNOWN_ASSERTIONS):
        _record(f"unknown_assertion:{key}", False, sorted(KNOWN_ASSERTIONS), key)

    bot_log = run_result.get("bot_log_errors") or run_result.get("bot_log") or {}
    cvis_raw = run_result.get("cherryvis_summary") or run_result.get("cherryvis")
    cvis = cvis_raw if isinstance(cvis_raw, dict) else {}
    replay_raw = run_result.get("replay_summary") or run_result.get("replay")
    replay = replay_raw if isinstance(replay_raw, dict) else {}

    if "max_exceptions" in assertions:
        limit = int(assertions["max_exceptions"])
        if not isinstance(bot_log, dict) or bot_log.get("exists") is False or "exception_count" not in bot_log:
            _record("max_exceptions", False, f"<= {limit}", "bot_log_missing")
        else:
            exc_count = int(bot_log["exception_count"])
            _record("max_exceptions", exc_count <= limit, f"<= {limit}", exc_count)

    game_values = cvis.get("game_values") if isinstance(cvis.get("game_values"), dict) else {}
    duration = cvis.get("duration_frames")
    if duration is None:
        duration = replay.get("duration_frames") if replay.get("duration_frames") is not None else replay.get("frames")

    if "expected_win" in assertions and assertions["expected_win"] is not None:
        expected_win = bool(assertions["expected_win"])
        actual_win = game_values.get("win")
        _record("expected_win", actual_win is expected_win, expected_win, actual_win)

    if "expected_end_strat" in assertions:
        end_strat = game_values.get("endStrat")
        _record(
            "expected_end_strat",
            end_strat == assertions["expected_end_strat"],
            assertions["expected_end_strat"],
            end_strat,
        )

    building_rules = assertions.get("buildings") or []
    trace_path = Path(cvis.get("trace_path") or "")
    scout_rule = assertions.get("scout_score")
    trace = load_trace_json(trace_path) if (building_rules or scout_rule) and trace_path.is_file() else None
    for rule in building_rules:
        unit_id = resolve_unit_id(rule["unit"])
        count = _count_buildings(trace, rule, unit_id) if trace is not None else None
        low, high = int(rule.get("min_count", 1)), int(rule.get("max_count", 1000))
        _record(f"buildings:{rule['unit']}", count is not None and low <= count <= high, rule, count)

    if scout_rule:
        score = _scout_score(trace, scout_rule) if trace is not None else None
        _record("scout_score", score is not None and score >= scout_rule["min"], f">= {scout_rule['min']}", score)

    forbidden_losses = {u: _norm(unit_name(resolve_unit_id(u))) for u in assertions.get("forbidden_losses") or []}
    if forbidden_losses:
        own_losses = game_values.get("ownLossesByType")
        lost_types = {_norm(t) for t in own_losses or {}}
        lost = [u for u, name in forbidden_losses.items() if name in lost_types]
        _record("forbidden_losses", own_losses is not None and not lost, f"none of {list(forbidden_losses)}", lost)

    if "min_duration_frames" in assertions:
        min_f = int(assertions["min_duration_frames"])
        _record("min_duration_frames", duration is not None and int(duration) >= min_f, f">= {min_f}", duration)

    if "max_duration_frames" in assertions:
        max_f = int(assertions["max_duration_frames"])
        _record("max_duration_frames", duration is not None and int(duration) <= max_f, f"<= {max_f}", duration)

    if "max_supply_block_frames" in assertions:
        max_sb = int(assertions["max_supply_block_frames"])
        actual_sb = game_values.get("supplyBlockedFrames")
        if actual_sb is None:
            actual_sb = cvis.get("supply_block_frames")
        if actual_sb is None:
            _record("max_supply_block_frames", False, f"<= {max_sb}", "telemetry_missing")
        else:
            _record("max_supply_block_frames", int(actual_sb) <= max_sb, f"<= {max_sb}", int(actual_sb))

    forbidden = [str(a) for a in assertions.get("forbidden_anomalies", [])]
    if forbidden:
        has_source, observed = _extract_anomalies(run_result, cvis, replay)
        if not has_source:
            _record("forbidden_anomalies", False, f"none of {forbidden}", "telemetry_missing")
        else:
            violated = sorted(set(forbidden) & observed)
            _record("forbidden_anomalies", len(violated) == 0, f"none of {forbidden}", violated)

    req_units: dict[str, int] = assertions.get("min_units_produced") or {}
    if req_units:
        produced = _extract_produced_units(replay)
        for uname, min_cnt in req_units.items():
            actual_cnt = produced.get(uname, 0)
            _record(f"min_units_produced:{uname}", actual_cnt >= int(min_cnt), f">= {min_cnt}", actual_cnt)

    failures = [c for c in checks if not c["passed"]]
    return {
        "passed": len(failures) == 0,
        "total_checks": len(checks),
        "failed_checks": len(failures),
        "checks": checks,
        "failures": failures,
    }
