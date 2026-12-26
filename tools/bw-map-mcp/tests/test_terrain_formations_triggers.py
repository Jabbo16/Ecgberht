from __future__ import annotations

import pytest

from bw_map_mcp.catalog import (
    TILE_SIZES,
    query_catalog,
    resolve_ai_script_code,
    resolve_slot_type,
    resolve_tech_id,
    resolve_tileset,
    resolve_unit_id,
    resolve_upgrade_id,
)
from bw_map_mcp.chk import UNIT_STATE_BURROW, ChkMap
from bw_map_mcp.formations import place_units_from_spec, remove_units_matching
from bw_map_mcp.presets import build_map_from_spec
from bw_map_mcp.terrain import (
    apply_terrain_operations,
    ensure_start_locations,
    paint_choke_wall,
    paint_plateau_with_ramp,
    place_base_resources,
)
from bw_map_mcp.triggers import (
    CMP_AT_MOST,
    COND_BRING,
    apply_trigger_specs,
    make_order_units_trigger,
    make_set_alliance_trigger,
    make_set_resources_trigger,
    summarize_triggers,
)


def test_catalog_resolution_bool_guard_and_limit() -> None:
    assert resolve_unit_id("marine") == 0
    assert resolve_unit_id("Zerg Lurker") == 103
    assert resolve_unit_id("Start Location") == 214
    assert resolve_upgrade_id("u238") == 16
    assert resolve_tech_id("stim") == 0
    assert resolve_tileset("space platform").tileset_id == 1
    assert resolve_ai_script_code("suicide_random") == b"Suic"

    with pytest.raises(ValueError):
        resolve_unit_id(True)  # type: ignore[arg-type]
    with pytest.raises(ValueError):
        resolve_slot_type(8)

    cat = query_catalog(category="all", search="siege", limit=1)
    assert len(cat["units"]) == 1  # type: ignore[arg-type]
    cat_zero = query_catalog(category="presets", limit=0)
    assert cat_zero["presets"] == []


def test_terrain_ramps_chokes_and_32px_aligned_resources() -> None:
    chk = ChkMap(width=64, height=64, tileset=0)
    for side in ("west", "east", "north", "south"):
        ramp = paint_plateau_with_ramp(chk, x=24, y=20, width=16, height=16, ramp_side=side, ramp_width_tiles=3)
        assert ramp["ramp_center_x_px"] > 0 and ramp["ramp_center_y_px"] > 0

    chk2 = ChkMap(width=64, height=64, tileset=1)
    choke_v = paint_choke_wall(chk2, orientation="vertical", position_tile=30, thickness_tiles=3, gap_width_tiles=2)
    assert choke_v["gap_walktiles"] == 8
    choke_h = paint_choke_wall(
        chk2, orientation="horizontal", position_tile=30, thickness_tiles=2, gap_width_tiles=2, high_ground_side="north"
    )
    assert choke_h["gap_walktiles"] == 8

    # Verify exact 32px build-tile alignment for Mineral Fields (2x1) and Vespene Geysers (4x2)
    added = place_base_resources(chk2, center_tile_x=16, center_tile_y=32, mineral_side="west", owner_start_location=0)
    assert len(added) == 10
    minerals = [u for u in added if u.unit_type in (176, 177, 178)]
    geysers = [u for u in added if u.unit_type == 188]
    assert len(minerals) == 8
    assert len(geysers) == 1
    assert all(m.x % 32 == 0 and m.y % 32 == 16 for m in minerals)
    assert geysers[0].x % 32 == 0 and geysers[0].y % 32 == 0

    ops_res = apply_terrain_operations(
        chk2,
        [{"op": "islands", "islands": [{"x": 4, "y": 4, "width": 20, "height": 20}]}],
    )
    assert ops_res[0]["count"] == 1
    assert chk2.mtxm[0] == 0x0020
    assert chk2.mtxm[10 * 64 + 10] == 0x00E0


def test_elimination_and_order_triggers_run_on_both_engines() -> None:
    chk = build_map_from_spec({"preset": "micro_arena"})
    order, win, lose = chk.triggers
    assert order.owners[:2] == [1, 1]
    assert [t.conditions[-1].comparison for t in (win, lose)] == [CMP_AT_MOST, CMP_AT_MOST]


def test_formations_caps_and_unit_removal() -> None:
    chk = ChkMap(width=64, height=64, tileset=0)
    for form in ("line", "grid", "arc", "concave", "cluster"):
        units = place_units_from_spec(
            chk,
            {
                "unit": "Terran Marine",
                "owner": 0,
                "count": 6,
                "tile_x": 20,
                "tile_y": 32,
                "formation": form,
                "facing_tile_x": 44,
                "facing_tile_y": 32,
            },
        )
        assert len(units) == 6
        assert len({(u.x, u.y) for u in units}) == 6

    with pytest.raises(ValueError, match="between 1 and 1700"):
        place_units_from_spec(chk, {"unit": "marine", "owner": 0, "count": 50000, "tile_x": 20, "tile_y": 32})

    lurkers = place_units_from_spec(
        chk,
        {"unit": "lurker", "owner": 1, "count": 2, "tile_x": 44, "tile_y": 32, "burrowed": True},
    )
    assert all(u.state_flags & UNIT_STATE_BURROW for u in lurkers)
    assert ensure_start_locations(chk) == 2
    assert remove_units_matching(chk, owner=1, unit="lurker") == 2


def test_unit_removal_needs_a_filter() -> None:
    chk = ChkMap(width=64, height=64, tileset=0)
    place_units_from_spec(chk, {"unit": "marine", "owner": 0, "tile_x": 20, "tile_y": 32})
    with pytest.raises(ValueError, match="at least one filter"):
        remove_units_matching(chk)
    assert remove_units_matching(chk, class_ids=[]) == 0
    assert len(chk.units) == 1


def test_buildings_sit_on_the_build_grid() -> None:
    chk = ChkMap(width=64, height=64, tileset=0)
    cc = place_units_from_spec(chk, {"unit": "Terran Command Center", "tile_x": 16, "tile_y": 32})[0]
    assert (cc.x, cc.y) == (16 * 32 + 64, 32 * 32 + 48)


@pytest.mark.parametrize("side", ["west", "east", "north", "south"])
def test_resources_leave_room_for_the_command_center(side: str) -> None:
    added = place_base_resources(ChkMap(width=64, height=64), center_tile_x=30, center_tile_y=30, mineral_side=side)
    boxes = []
    for u in added:
        w, h = TILE_SIZES[u.unit_type]
        boxes.append(((u.x - w * 16) // 32, (u.y - h * 16) // 32, w, h))
    for x, y, w, h in boxes:
        assert x + w <= 27 or x >= 37 or y + h <= 27 or y >= 36
    tiles = [(x + i, y + j) for x, y, w, h in boxes for i in range(w) for j in range(h)]
    assert len(tiles) == len(set(tiles))


def test_start_locations_are_distinct_for_8_players() -> None:
    chk = ChkMap(width=64, height=64)
    chk.ownr = [6] * 8 + [0] * 4
    assert ensure_start_locations(chk) == 8
    assert len({(u.x, u.y) for u in chk.units}) == 8


def test_triggers_validation_and_micro_arena_men_elimination() -> None:
    chk = ChkMap(width=64, height=64, tileset=0)
    chk.add_location("Spawn", 10 * 32, 10 * 32, 20 * 32, 20 * 32)
    chk.add_location("Target", 40 * 32, 40 * 32, 50 * 32, 50 * 32)

    added = apply_trigger_specs(
        chk,
        [
            {"type": "set_resources", "player": 0, "minerals": 250, "gas": 100},
            {
                "type": "order_units",
                "player": 1,
                "source_location": "Spawn",
                "target_location": "Target",
                "elapsed_seconds": 3,
            },
            {
                "type": "spawn_wave",
                "player": 1,
                "unit": "zergling",
                "count": 6,
                "spawn_location": "Spawn",
                "attack_location": "Target",
                "elapsed_seconds": 10,
            },
            {"type": "ai_script", "player": 1, "script": "suicide_random", "elapsed_seconds": 5},
            {"type": "set_alliance", "player": 0, "target_player": 1, "status": "enemy"},
            {"type": "end_on_elimination", "player": 0, "enemy_player": 1, "grace_seconds": 2, "check_unit": "Men"},
            {"type": "reveal_map", "players": ["p1"], "spacing_tiles": 32},
        ],
    )
    assert added == 7
    summary = summarize_triggers(chk)
    act_types = {a["type"] for t in summary for a in t["actions"]}
    assert {"SetResources", "Order", "CreateUnit", "RunAiScript", "SetAlliance", "Victory", "Defeat"} <= act_types

    with pytest.raises(ValueError, match="Invalid resource modifier"):
        make_set_resources_trigger(0, minerals=100, modifier="bogus")
    with pytest.raises(ValueError, match="Invalid order"):
        make_order_units_trigger(1, order="dance")
    with pytest.raises(ValueError, match="Invalid alliance status"):
        make_set_alliance_trigger(0, 1, status="truce")

    # Verify micro_arena checks "Men" (230) so Map Revealers (101) do NOT block end_on_elimination
    arena = build_map_from_spec(
        {"preset": "micro_arena", "units": [{"unit": "marine", "owner": 0, "tile_x": 20, "tile_y": 32}]}
    )
    trig_summary = summarize_triggers(arena)
    win_trigs = [t for t in trig_summary if any(a["type"] == "Victory" for a in t["actions"])]
    assert len(win_trigs) == 1
    assert any(c["unit"] == "Men" for c in win_trigs[0]["conditions"])


def test_order_units_waits_for_units_in_a_location() -> None:
    chk = ChkMap(width=64, height=64, tileset=0)
    chk.add_location("Base", 0, 0, 320, 320)
    when = {"player": 0, "unit": "Terran Vulture", "location": "Base"}
    order = {"type": "order_units", "player": 1, "unit": "Protoss Dragoon", "target_location": "Base"}
    apply_trigger_specs(
        chk, [{**order, "when": {**when, "at_least": 2}}, {**order, "when": {**when, "at_most": 0}}]
    )
    arrive, leave = (t.conditions[-1] for t in chk.triggers)
    assert (arrive.condition_type, arrive.amount, arrive.location_id) == (COND_BRING, 2, chk.find_location_id("Base"))
    assert (leave.amount, leave.comparison) == (0, CMP_AT_MOST)
