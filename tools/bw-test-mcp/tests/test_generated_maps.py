from __future__ import annotations

import json
import os
from pathlib import Path

import pytest

from bw_test_mcp.config import EnvConfig
from bw_test_mcp.generated_maps import (
    discover_bw_map_specs,
    discover_generated_maps,
    resolve_map_for_scdocker,
    resolve_map_for_starcraft,
)
from bw_test_mcp.runner import load_scenarios, scan_maps


def _make_repo(tmp_path: Path) -> tuple[Path, Path, EnvConfig]:
    repo = tmp_path / "repo"
    specs_dir = repo / "tools" / "bw-map-mcp" / "specs"
    dist_dir = repo / "tools" / "bw-map-mcp" / "dist"
    sc_dir = tmp_path / "StarCraft"
    specs_dir.mkdir(parents=True)
    dist_dir.mkdir(parents=True)
    (sc_dir / "maps" / "BroodWar" / "sscait").mkdir(parents=True)
    cfg = EnvConfig(repo_dir=repo, starcraft_dir=sc_dir)
    return repo, sc_dir, cfg


def test_discover_bw_map_specs_and_merge_with_scenarios_json(tmp_path: Path) -> None:
    repo, _sc_dir, cfg = _make_repo(tmp_path)
    (cfg.bw_map_specs_dir / "reg_custom_ums.json").write_text(
        json.dumps(
            {
                "scenario_name": "reg_custom_ums",
                "map": {"name": "Custom UMS", "description": "Custom UMS description"},
                "scenario": {
                    "description": "Custom generated UMS test",
                    "game_type": "USE_MAP_SETTINGS",
                    "mode": "SINGLE_PLAYER",
                    "opponent": "blizzard",
                    "enemy_race": "Protoss",
                    "max_frames": 1800,
                    "timeout_seconds": 90,
                    "bot_config_overrides": {"ecgConfig": {"testScenarioMode": True}},
                },
            }
        ),
        encoding="utf-8",
    )
    (cfg.bw_map_dist_dir / "reg_custom_ums.scx").write_bytes(b"MPQ_DATA")

    specs = discover_bw_map_specs(cfg)
    assert "reg_custom_ums" in specs
    entry = specs["reg_custom_ums"]
    assert entry["game_type"] == "USE_MAP_SETTINGS"
    assert entry["mode"] == "SINGLE_PLAYER"
    assert entry["opponent"] == "blizzard"
    assert entry["dist_compiled"] is True
    assert entry["synced_to_starcraft"] is False
    assert entry["map"] == "maps/BroodWar/test/generated/reg_custom_ums.scx"

    scenarios_json = tmp_path / "scenarios.json"
    scenarios_json.write_text(
        json.dumps({"scenarios": {"manual_case": {"map": "maps/BroodWar/sscait/(2)Benzene.scx"}}}),
        encoding="utf-8",
    )
    merged = load_scenarios(scenarios_path=scenarios_json, cfg=cfg)
    assert "manual_case" in merged
    assert "reg_custom_ums" in merged
    assert merged["reg_custom_ums"]["dist_compiled"] is True

    maps = scan_maps(cfg.starcraft_dir, cfg=cfg)
    assert "maps/BroodWar/test/generated/reg_custom_ums.scx" in maps


def test_resolve_map_for_starcraft_stages_and_refreshes_dist_map(tmp_path: Path) -> None:
    _repo, sc_dir, cfg = _make_repo(tmp_path)
    dist_scx = cfg.bw_map_dist_dir / "reg_micro_test.scx"
    dist_scx.write_bytes(b"V1_MAP_BYTES")

    staged, rel_str, is_gen = resolve_map_for_starcraft(cfg, "maps/BroodWar/test/generated/reg_micro_test.scx")
    expected_dest = sc_dir / "maps" / "BroodWar" / "test" / "generated" / "reg_micro_test.scx"
    assert staged == expected_dest.resolve()
    assert staged.read_bytes() == b"V1_MAP_BYTES"
    assert rel_str == r"maps\BroodWar\test\generated\reg_micro_test.scx"
    assert is_gen is True

    # Also resolves by bare map stem without extension
    staged2, rel_str2, is_gen2 = resolve_map_for_starcraft(cfg, "reg_micro_test")
    assert staged2 == expected_dest.resolve()
    assert rel_str2 == rel_str
    assert is_gen2 is True

    # Recompile in dist with newer mtime -> automatically refreshes staged copy in STARCRAFT_DIR
    dist_scx.write_bytes(b"V2_UPDATED_MAP_BYTES")
    newer_ts = expected_dest.stat().st_mtime + 10.0
    os.utime(dist_scx, (newer_ts, newer_ts))
    staged3, _, _ = resolve_map_for_starcraft(cfg, "maps/BroodWar/test/generated/reg_micro_test.scx")
    assert staged3.read_bytes() == b"V2_UPDATED_MAP_BYTES"

    gen_list = discover_generated_maps(cfg)
    assert len(gen_list) == 1
    assert gen_list[0]["synced_to_starcraft"] is True
    assert gen_list[0]["dist_compiled"] is True


def test_resolve_map_for_starcraft_reports_uncompiled_spec(tmp_path: Path) -> None:
    _repo, _sc_dir, cfg = _make_repo(tmp_path)
    (cfg.bw_map_specs_dir / "reg_uncompiled.json").write_text(
        json.dumps({"scenario_name": "reg_uncompiled", "scenario": {"game_type": "USE_MAP_SETTINGS"}}),
        encoding="utf-8",
    )
    with pytest.raises(FileNotFoundError, match="bw-map-mcp"):
        resolve_map_for_starcraft(cfg, "maps/BroodWar/test/generated/reg_uncompiled.scx")


def test_resolve_map_for_scdocker_handles_dist_and_standard_maps(tmp_path: Path) -> None:
    _repo, _sc_dir, cfg = _make_repo(tmp_path)
    dist_scx = cfg.bw_map_dist_dir / "reg_arena.scx"
    dist_scx.write_bytes(b"ARENA")

    host_file, scbw_rel = resolve_map_for_scdocker(cfg, "maps/BroodWar/test/generated/reg_arena.scx")
    assert host_file == dist_scx.resolve()
    assert scbw_rel == "test/generated/reg_arena.scx"

    host_abs, scbw_rel_abs = resolve_map_for_scdocker(cfg, str(dist_scx))
    assert host_abs == dist_scx.resolve()
    assert scbw_rel_abs == "test/generated/reg_arena.scx"

    host_bare, scbw_rel_bare = resolve_map_for_scdocker(cfg, "reg_arena")
    assert host_bare == dist_scx.resolve()
    assert scbw_rel_bare == "test/generated/reg_arena.scx"

    # Standard sc-docker map not on host still normalizes relative path cleanly
    host_std, scbw_rel_std = resolve_map_for_scdocker(cfg, "maps/BroodWar/sscait/(2)Benzene.scx")
    assert host_std is None
    assert scbw_rel_std == "sscait/(2)Benzene.scx"
