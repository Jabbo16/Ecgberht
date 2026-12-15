from __future__ import annotations

import json
from pathlib import Path

import pytest

from bw_map_mcp import server
from bw_map_mcp.config import MapEnvConfig, save_local_config, validate_relative_subdir, validate_scenario_name


def _patch_cfg(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> MapEnvConfig:
    sc_dir = tmp_path / "StarCraft"
    sc_dir.mkdir(exist_ok=True)
    scenarios_json = tmp_path / "scenarios.json"
    if not scenarios_json.exists():
        scenarios_json.write_text(json.dumps({"scenarios": {}}), encoding="utf-8")

    cfg = MapEnvConfig(
        repo_dir=tmp_path,
        specs_dir=tmp_path / "specs",
        dist_dir=tmp_path / "dist",
        previews_dir=tmp_path / "previews",
        starcraft_dir=sc_dir,
        bw_test_mcp_scenarios=scenarios_json,
    )
    monkeypatch.setattr(server, "resolve_map_config", lambda **_kwargs: cfg)
    return cfg


def test_mcp_create_inspect_edit_clone_validate_render_and_evaluate(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    cfg = _patch_cfg(monkeypatch, tmp_path)

    env = server.check_map_environment()
    assert env["starcraft_dir"]["exists"] is True

    catalog = server.list_map_catalog(category="presets")
    assert len(catalog["presets"]) == 6

    created = server.create_scenario_spec(
        scenario_name="reg_custom_vultures",
        map_spec={
            "name": "Custom Vultures vs Zealots",
            "width": 64,
            "height": 64,
            "tileset": "Badlands",
            "preset": "micro_arena",
            "units": [
                {"unit": "vulture", "owner": 0, "count": 4, "tile_x": 20, "tile_y": 32, "formation": "line"},
                {"unit": "zealot", "owner": 1, "count": 6, "tile_x": 42, "tile_y": 32, "formation": "arc"},
            ],
            "upgrades": [{"player": 0, "upgrade": "Ion Thrusters", "level": 1}],
            "techs": [{"player": 0, "tech": "Spider Mines", "researched": True}],
        },
        assertions={"max_exceptions": 0, "expected_win": True},
    )
    assert created["validation"]["valid"] is True
    assert Path(created["spec_path"]).exists()
    assert Path(created["dist_scx_path"]).exists()
    assert Path(created["starcraft_scx_path"]).exists()
    assert Path(created["preview_svg_path"]).exists()

    specs_list = server.list_scenario_specs()
    assert specs_list["count"] == 1

    inspected = server.inspect_map(created["dist_scx_path"])
    assert inspected["units_by_player"]["P1"]["Terran Vulture"] == 4
    assert inspected["units_by_player"]["P2"]["Protoss Zealot"] == 6

    # Partial players update in clone_and_edit_map must preserve P2
    cloned = server.clone_and_edit_map(
        source_map_path=created["dist_scx_path"],
        output_path="reg_custom_vultures_v2.scx",
        players=[{"id": 0, "race": "terran"}],
        add_units=[{"unit": "medic", "owner": 0, "count": 2, "tile_x": 18, "tile_y": 32}],
    )
    v2_path = cloned["output_map"]
    assert cloned["inspection"]["units_by_player"]["P1"]["Terran Medic"] == 2
    assert len(cloned["inspection"]["players"]) == 2

    terr = server.edit_map_terrain(
        map_path=v2_path,
        operations=[{"op": "rect", "x": 30, "y": 28, "width": 4, "height": 8, "terrain": "high_ground"}],
    )
    assert terr["validation"]["valid"] is True

    u_edit = server.edit_map_units(
        map_path=v2_path,
        remove=[{"owner": 0, "unit": "medic"}],
        add=[{"unit": "marine", "owner": 0, "count": 4, "tile_x": 18, "tile_y": 32}],
    )
    assert u_edit["units_removed"] == 2
    assert u_edit["units_added"] == 4

    up_edit = server.edit_map_upgrades_tech(
        map_path=v2_path,
        upgrades=[{"player": 0, "upgrade": "U-238 Shells", "level": 1}],
        techs=[{"player": 0, "tech": "Stim Packs", "researched": True}],
    )
    assert up_edit["upgrades_applied"] == 1 and up_edit["techs_applied"] == 1

    tr_edit = server.edit_map_triggers(
        map_path=v2_path,
        triggers=[{"type": "set_resources", "player": 0, "minerals": 500, "gas": 200}],
    )
    assert tr_edit["triggers_added"] == 1

    assert server.validate_map(v2_path)["valid"] is True
    prev = server.render_map_preview(v2_path)
    assert Path(prev["svg_path"]).exists()

    verdict = server.evaluate_regression_run(
        scenario_name="reg_custom_vultures",
        run_result={
            "ok": True,
            "bot_log_errors": {"exception_count": 0},
            "cherryvis_summary": {"game_values": {"win": True}},
        },
    )
    assert verdict["passed"] is True

    # Dry-run visual editor allowlist check ONLY (never launches any external GUI process)
    allowed_editor = tmp_path / "Chkdraft.exe"
    allowed_editor.write_text("", encoding="utf-8")
    dry = server.open_map_in_editor(map_path=v2_path, editor_exe=str(allowed_editor), dry_run=True)
    assert dry["launched"] is False
    assert dry["dry_run"] is True
    assert Path(dry["command"][0]).name == "Chkdraft.exe"
    assert cfg.dist_dir.exists()


def test_security_path_traversal_and_editor_allowlist_blocked(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    cfg = _patch_cfg(monkeypatch, tmp_path)

    # Path traversal in scenario_name
    for bad_name in ("../evil", "a/b", "foo\\bar", "bad\nname", "has space"):
        with pytest.raises(ValueError, match="Invalid scenario_name"):
            validate_scenario_name(bad_name)

    with pytest.raises(ValueError, match="Invalid scenario_name"):
        server.create_scenario_spec(scenario_name="../escape", map_spec={"preset": "micro_arena"})

    with pytest.raises(ValueError, match="Invalid scenario_name"):
        server.evaluate_regression_run(scenario_name="../../etc/passwd", run_result={})

    # Path traversal in generated_maps_subdir and malformed local_config.json
    with pytest.raises(ValueError):
        validate_relative_subdir("maps/../../evil")
    with pytest.raises(ValueError):
        validate_relative_subdir("C:/Windows/System32")
    with pytest.raises(ValueError):
        validate_relative_subdir("maps/bad\nline")

    corrupt_cfg = tmp_path / "corrupt_local.json"
    corrupt_cfg.write_text("{not valid json", encoding="utf-8")
    with pytest.raises(ValueError, match="Malformed JSON"):
        save_local_config({"starcraft_dir": str(tmp_path)}, config_path=corrupt_cfg)

    # Create a valid map, then test traversal in output_path, output_svg_path, and non-allowlisted editor_exe
    created = server.create_scenario_spec(scenario_name="safe_map", map_spec={"preset": "micro_arena"})
    scx = created["dist_scx_path"]

    with pytest.raises(ValueError, match="escapes allowed writable directories"):
        server.clone_and_edit_map(source_map_path=scx, output_path="../../outside.scx")

    with pytest.raises(ValueError, match="escapes allowed writable directories"):
        server.render_map_preview(map_path=scx, output_svg_path="../../outside.svg")

    # In-place edit without output_path must refuse overwriting a read-only map outside writable dirs
    readonly_map = tmp_path / "readonly.scx"
    readonly_map.write_bytes(Path(scx).read_bytes())
    with pytest.raises(ValueError, match="escapes allowed writable directories"):
        server.edit_map_terrain(map_path=str(readonly_map), operations=[{"op": "fill", "terrain": "low_ground"}])

    with pytest.raises(ValueError, match="extension"):
        server.render_map_preview(map_path=scx, output_svg_path="evil.html")

    # Non-allowlisted executable rejected
    evil_exe = tmp_path / "python3"
    evil_exe.write_text("", encoding="utf-8")
    with pytest.raises(ValueError, match="Unsupported map editor binary"):
        server.open_map_in_editor(map_path=scx, editor_exe=str(evil_exe), dry_run=True)

    # Non-.scx file rejected by inspect_map
    secret = cfg.dist_dir / "secret.txt"
    secret.write_text("secret", encoding="utf-8")
    with pytest.raises(ValueError, match="Only .scx/.scm"):
        server.inspect_map(str(secret))
