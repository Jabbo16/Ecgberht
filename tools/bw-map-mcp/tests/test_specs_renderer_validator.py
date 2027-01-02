from __future__ import annotations

import json
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

from bw_map_mcp.chk import CHK_VER_BROODWAR, ChkMap, parse_chk
from bw_map_mcp.config import SPECS_DIR, MapEnvConfig
from bw_map_mcp.mpq import read_scx_chk
from bw_map_mcp.presets import build_map_from_spec
from bw_map_mcp.regression import evaluate_regression_assertions
from bw_map_mcp.renderer import render_ascii_minimap, render_map_svg
from bw_map_mcp.spec_compiler import MANAGED_TAG, build_scenario_suite, sync_scenario_entry
from bw_map_mcp.validator import validate_chk_map


def test_all_versioned_specs_compile_deterministically_and_pass_1161_validation(tmp_path: Path) -> None:
    sc_dir = tmp_path / "StarCraft"
    sc_dir.mkdir()
    scenarios_json = tmp_path / "scenarios.json"
    scenarios_json.write_text(
        json.dumps({"scenarios": {"manual_ladder_test": {"map": "maps/BroodWar/sscait/(2)Benzene.scx"}}}),
        encoding="utf-8",
    )

    cfg = MapEnvConfig(
        repo_dir=tmp_path,
        specs_dir=SPECS_DIR,
        dist_dir=tmp_path / "dist",
        previews_dir=tmp_path / "previews",
        starcraft_dir=sc_dir,
        bw_test_mcp_scenarios=scenarios_json,
    )

    run1 = build_scenario_suite(cfg, sync_to_starcraft=True, sync_scenarios_json=True, render_preview=True)
    run2 = build_scenario_suite(cfg, sync_to_starcraft=True, sync_scenarios_json=True, render_preview=True)

    spec_count = len(list(SPECS_DIR.glob("*.json")))
    assert run1["count"] == spec_count
    assert run1["starcraft_dir_synced"] is True

    for item1, item2 in zip(run1["compiled"], run2["compiled"], strict=True):
        assert item1["chk_sha256"] == item2["chk_sha256"]
        assert item1["scx_sha256"] == item2["scx_sha256"]
        assert item1["validation"]["valid"] is True
        assert item1["validation"]["errors"] == []

        scx_file = Path(item1["dist_scx_path"])
        synced_file = Path(item1["starcraft_scx_path"])
        svg_file = Path(item1["preview_svg_path"])
        assert scx_file.read_bytes() == synced_file.read_bytes()

        # Verify SVG is well-formed XML
        svg_text = svg_file.read_text(encoding="utf-8")
        root = ET.fromstring(svg_text)
        assert root.tag.endswith("svg")

        parsed = parse_chk(read_scx_chk(scx_file))
        assert parsed.version == CHK_VER_BROODWAR
        assert validate_chk_map(parsed, scx_path=scx_file)["valid"] is True
        assert len(render_ascii_minimap(parsed).splitlines()) == 16

    merged = json.loads(scenarios_json.read_text(encoding="utf-8"))["scenarios"]
    assert "manual_ladder_test" in merged
    assert len([k for k, v in merged.items() if v.get("managed_by") == MANAGED_TAG]) == spec_count


def test_sync_scenario_entry_preserves_extra_keys_and_protects_manual_entries(tmp_path: Path) -> None:
    scenarios_json = tmp_path / "scenarios.json"
    scenarios_json.write_text(json.dumps({"scenarios": {"melee_vs_zerg": {"map": "x.scx"}}}), encoding="utf-8")

    with pytest.raises(ValueError, match="manually maintained"):
        sync_scenario_entry(scenarios_json, "melee_vs_zerg", "maps/generated/x.scx", {})

    entry = sync_scenario_entry(
        scenarios_json,
        "reg_vs_bot",
        "maps/BroodWar/test/generated/reg_vs_bot.scx",
        {"opponent_bot": "BananaBrain", "max_frames": None, "bot_config_overrides": None},
    )
    assert entry["opponent_bot"] == "BananaBrain"
    assert entry["managed_by"] == MANAGED_TAG


def test_validator_rejects_remastered_version_and_missing_start_location() -> None:
    bad = ChkMap(width=64, height=64, version=206)
    bad.extra_sections.append((b"STRx", b"\x00\x00"))
    res = validate_chk_map(bad)
    assert res["valid"] is False
    joined = " ".join(res["errors"])
    assert "206" in joined
    assert "STRx" in joined
    assert "Start Location" in joined


def test_svg_renderer_strips_starcraft_color_control_codes() -> None:
    chk = build_map_from_spec(
        {
            "name": "\x04Mini \x03<Test>\x00",
            "preset": "micro_arena",
            "units": [{"unit": "marine", "owner": 0, "tile_x": 20, "tile_y": 32}],
        }
    )
    svg = render_map_svg(chk)
    assert "Mini &lt;Test&gt;" in svg
    # Must parse strictly as XML without illegal control-char errors
    ET.fromstring(svg)


def test_regression_evaluator_fails_recorded_runs_with_exceptions() -> None:
    run = {"meta": {"timed_out": False, "has_trace": True}, "bot_log_errors": {"exists": True, "exception_count": 3}}
    assert [f["check"] for f in evaluate_regression_assertions({}, run)["failures"]] == ["run_ok"]


def test_regression_evaluator_fails_runs_without_proof_of_success() -> None:
    timed_out = {
        "meta": {"timed_out": True, "has_trace": False},
        "bot_log_errors": {"exists": False, "exception_count": 0},
        "combined_anomalies": [],
        "cherryvis": None,
        "replay": None,
    }
    verdict = evaluate_regression_assertions(
        {"max_exceptions": 0, "forbidden_anomalies": ["command_spam_spike"], "expect_win": True}, timed_out
    )
    assert [f["check"] for f in verdict["failures"]] == [
        "run_ok",
        "unknown_assertion:expect_win",
        "max_exceptions",
        "forbidden_anomalies",
    ]


@pytest.mark.parametrize(("dies", "score"), [(True, 20), (False, 32)])
def test_scout_score_adds_buildings_seen_in_time_and_life(tmp_path: Path, dies: bool, score: int) -> None:
    trace = tmp_path / "trace.json"
    seen = {"3000": [{"id": 9, "type": 160, "x": 640, "y": 320}], "5000": [{"id": 8, "type": 163, "x": 640, "y": 320}]}
    log = [{"frame": 1000, "message": "TASK -> Scout"}]
    if dies:
        log.append({"frame": 1000 + 2 * 1440, "message": "DESTROYED Terran_SCV"})
    trace.write_text(
        json.dumps({"units_first_seen": seen, "units_logs": {"5": log}, "game_values": {"durationFrames": 7200}}),
        encoding="utf-8",
    )
    buildings = [
        {"unit": "Protoss Gateway", "max_frame": 3500, "points": 10},
        {"unit": "Protoss Citadel of Adun", "max_frame": 4500, "points": 30},
    ]
    rule = {"min": score, "points_per_minute": 5, "buildings": buildings}
    run = {"ok": True, "cherryvis_summary": {"trace_path": str(trace), "game_values": {}}}

    verdict = evaluate_regression_assertions({"scout_score": rule}, run)

    assert verdict["passed"] is True
    assert verdict["checks"][-1]["actual"] == score
    too_high = {"scout_score": {**rule, "min": score + 1}}
    assert evaluate_regression_assertions(too_high, run)["passed"] is False
    trace.write_text(json.dumps({"units_first_seen": seen, "units_logs": {}, "game_values": {}}), encoding="utf-8")
    assert evaluate_regression_assertions({"scout_score": rule}, run)["checks"][-1]["actual"] == 0, "no scout"
    trace.unlink()
    assert evaluate_regression_assertions({"scout_score": rule}, run)["passed"] is False


def test_regression_evaluator_checks_buildings_losses_and_final_strategy(tmp_path: Path) -> None:
    trace = tmp_path / "trace.json"
    trace.write_text(
        json.dumps(
            {
                "units_first_seen": {"3400": [{"id": 1, "type": 125, "x": 640, "y": 320}]},
            }
        ),
        encoding="utf-8",
    )
    values = {"endStrat": "BioMech", "ownLossesByType": {"Terran_Bunker": 1, "Terran_Siege_Tank_Siege_Mode": 1}}
    run = {"ok": True, "cherryvis_summary": {"trace_path": str(trace), "game_values": values}}
    in_main = {"unit": "Terran Bunker", "region_tiles": [0, 0, 40, 40], "max_frame": 3600}

    good = {"expected_end_strat": "BioMech", "buildings": [in_main], "forbidden_losses": ["Terran Command Center"]}
    assert evaluate_regression_assertions(good, run)["passed"] is True

    bad = {
        "expected_end_strat": "FullMech",
        "buildings": [{**in_main, "max_frame": 3000}, {**in_main, "min_count": 0, "max_count": 0}],
        "forbidden_losses": ["Terran Siege Tank (Siege Mode)"],
    }
    assert evaluate_regression_assertions(bad, run)["failed_checks"] == 4
    # Without a trace they fail too
    assert evaluate_regression_assertions(good, {"ok": True})["failed_checks"] == 3
    trace.unlink()
    assert evaluate_regression_assertions(good, run)["failed_checks"] == 1
    for typo in ({"forbidden_losses": ["Terran Bunkr"]}, {"buildings": [{"unit": "Terran Bunkr", "max_count": 0}]}):
        with pytest.raises(ValueError, match="Bunkr"):
            evaluate_regression_assertions(typo, run)


def test_suite_reports_unknown_names_and_keeps_maps_of_manual_scenarios(tmp_path: Path) -> None:
    scenarios_json = tmp_path / "scenarios.json"
    scenarios_json.write_text(
        json.dumps({"scenarios": {"reg_eco_terran_benchmark": {"map": "mine.scx"}}}), encoding="utf-8"
    )
    cfg = MapEnvConfig(
        repo_dir=tmp_path,
        specs_dir=SPECS_DIR,
        dist_dir=tmp_path / "dist",
        previews_dir=tmp_path / "previews",
        bw_test_mcp_scenarios=scenarios_json,
    )
    result = build_scenario_suite(cfg, names=["reg_eco_terran_benchmark", "typo"])
    assert result["count"] == 0
    assert "manually maintained" in result["errors"][0]["error"]
    assert "typo" in result["errors"][1]["error"]
    assert not (tmp_path / "dist").exists()


def test_regression_evaluator_matches_real_bw_test_mcp_payload_schemas() -> None:
    # Real shape emitted by tools/bw-test-mcp/src/bw_test_mcp/runner.py:run_headless_scenario
    live_run_payload = {
        "ok": True,
        "run_id": "20261215_120000_reg_bio",
        "bot_log_errors": {"exists": True, "exception_count": 0, "samples": []},
        "cherryvis_summary": {
            "duration_frames": 980,
            "game_values": {"win": True, "supplyBlockedFrames": 24},
            "anomalies": [],
        },
        "replay_summary": {
            "duration_frames": 980,
            "target_build": {"units_produced": {"SCV": 12, "Marine": 8}},
            "anomalies": [],
        },
    }
    verdict = evaluate_regression_assertions(
        {
            "max_exceptions": 0,
            "expected_win": True,
            "max_duration_frames": 2400,
            "max_supply_block_frames": 100,
            "forbidden_anomalies": ["squad_state_oscillation", "command_spam_spike"],
            "min_units_produced": {"SCV": 10},
        },
        live_run_payload,
    )
    assert verdict["passed"] is True
    assert verdict["failed_checks"] == 0

    # Real failing payload from analyze_recorded_run (bot_log_errors + combined_anomalies + supplyBlockedFrames)
    failing_payload = {
        "ok": True,
        "bot_log_errors": {"exists": True, "exception_count": 2, "samples": ["NullPointerException"]},
        "cherryvis": {
            "duration_frames": 3000,
            "game_values": {"win": False, "supplyBlockedFrames": 500},
            "anomalies": [],
        },
        "combined_anomalies": [{"source": "cherryvis", "type": "squad_state_oscillation"}],
    }
    verdict2 = evaluate_regression_assertions(
        {
            "max_exceptions": 0,
            "expected_win": True,
            "max_supply_block_frames": 100,
            "forbidden_anomalies": ["squad_state_oscillation"],
        },
        failing_payload,
    )
    assert verdict2["passed"] is False
    assert verdict2["failed_checks"] == 4
