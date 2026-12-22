from __future__ import annotations

from typing import Any

KNOWN_ASSERTIONS = {
    "require_ok",
    "max_exceptions",
    "expected_win",
    "min_duration_frames",
    "max_duration_frames",
    "max_supply_block_frames",
    "forbidden_anomalies",
    "min_units_produced",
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
