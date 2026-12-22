from __future__ import annotations

from typing import Any

from .catalog import (
    resolve_race,
    resolve_slot_type,
    resolve_tech_id,
    resolve_tileset,
    resolve_upgrade_id,
)
from .chk import (
    CHK_VER_BROODWAR,
    FORCE_FLAG_ALLIES,
    FORCE_FLAG_SHARED_VISION,
    RACE_INACTIVE,
    RACE_NEUTRAL,
    SLOT_INACTIVE,
    ChkMap,
)
from .formations import place_units_from_spec
from .terrain import (
    apply_terrain_operations,
    ensure_start_locations,
    fill_terrain,
    paint_choke_wall,
    paint_islands,
    paint_plateau_with_ramp,
    place_base_resources,
)
from .triggers import (
    apply_trigger_specs,
    make_end_on_elimination_triggers,
    make_order_units_trigger,
    make_set_resources_trigger,
    place_map_revealers,
)

PRESET_DESCRIPTIONS: dict[str, str] = {
    "micro_arena": "Flat 64x64 combat arena with pre-placed P1 vs P2 armies, upgrades/techs, optional revealers, and instant win/loss triggers on Men elimination.",
    "ramp_push": "Elevated high-ground plateau with walkable ramp for testing high-ground vision, Siege Tanks, and ramp engagements.",
    "choke_defense": "Terran base layout behind a narrow choke wall (configurable walktile width) with incoming enemy attack to test wall-in and defense.",
    "base_defense": "Mineral/geyser base layout with timed enemy attack triggers (add starting CC/SCVs/defenders via `units`) to test worker & perimeter defense.",
    "economy_bench": "Clean 1- or 2-base Terran macro map with minerals and geysers to benchmark build orders, supply blocks, and saturation.",
    "island_drop": "Two walkable islands separated by unwalkable Space/Water void to test Dropship transport, island expansion, and air units.",
}


def apply_location_specs(chk_map: ChkMap, locations: list[dict[str, Any]]) -> None:
    """Add or update named locations from declarative pixel or tile coordinates."""
    for loc in locations:
        if "tile_left" in loc:
            chk_map.add_location(
                str(loc["name"]),
                int(loc["tile_left"]) * 32,
                int(loc["tile_top"]) * 32,
                int(loc["tile_right"]) * 32,
                int(loc["tile_bottom"]) * 32,
            )
        else:
            chk_map.add_location(
                str(loc["name"]),
                int(loc["left"]),
                int(loc["top"]),
                int(loc["right"]),
                int(loc["bottom"]),
            )


def configure_players(
    chk_map: ChkMap,
    players: list[dict[str, Any]],
    forces: list[dict[str, Any]] | None = None,
    replace_all: bool = True,
) -> None:
    """Configure `OWNR`, `IOWN`, `SIDE`, `COLR`, and `FORC` from declarative player specs."""
    if replace_all:
        chk_map.ownr = [SLOT_INACTIVE] * 12
        chk_map.iown = [SLOT_INACTIVE] * 12
        chk_map.side = [RACE_INACTIVE] * 11 + [RACE_NEUTRAL]

    for p in players:
        pid = int(p["id"])
        if not (0 <= pid < 8):
            raise ValueError(f"Player id must be in 0..7, got {pid}")
        if "owner" in p or replace_all:
            slot = resolve_slot_type(p.get("owner", "human" if pid == 0 else "computer"))
            chk_map.ownr[pid] = slot
            chk_map.iown[pid] = slot
        if "race" in p or replace_all:
            race = resolve_race(p.get("race", "terran" if pid == 0 else "zerg"))
            chk_map.side[pid] = race
        if "force" in p:
            chk_map.forces.player_forces[pid] = max(0, min(3, int(p["force"])))
        elif replace_all:
            chk_map.forces.player_forces[pid] = 0 if pid == 0 else 1
        if "color" in p:
            chk_map.colors[pid] = int(p["color"]) & 0xFF

    if forces:
        for idx, fspec in enumerate(forces[:4]):
            if "name" in fspec:
                chk_map.forces.force_string_ids[idx] = chk_map.strings.add(str(fspec["name"]))
            flags = 0
            if fspec.get("allies"):
                flags |= FORCE_FLAG_ALLIES
            if fspec.get("shared_vision"):
                flags |= FORCE_FLAG_SHARED_VISION
            if "flags" in fspec:
                flags = int(fspec["flags"])
            chk_map.forces.force_flags[idx] = flags


def apply_upgrades_and_tech(
    chk_map: ChkMap,
    upgrades: list[dict[str, Any]] | None = None,
    techs: list[dict[str, Any]] | None = None,
) -> dict[str, int]:
    """Apply `PUPx` upgrade levels and `PTEx` researched/available flags."""
    u_count = 0
    for u in upgrades or []:
        player = int(u.get("player", 0))
        uid = resolve_upgrade_id(u["upgrade"])
        level = int(u.get("level", u.get("start_level", 1)))
        max_level = u.get("max_level")
        chk_map.pupx.set_player_upgrade(
            player=player,
            upgrade_id=uid,
            start_level=level,
            max_level=int(max_level) if max_level is not None else None,
        )
        u_count += 1

    t_count = 0
    for t in techs or []:
        player = int(t.get("player", 0))
        tid = resolve_tech_id(t["tech"])
        available = bool(t.get("available", True))
        researched = bool(t.get("researched", available))
        chk_map.ptex.set_player_tech(player=player, tech_id=tid, researched=researched, available=available)
        t_count += 1

    return {"upgrades_applied": u_count, "techs_applied": t_count}


def _preset_micro_arena(chk_map: ChkMap, params: dict[str, Any]) -> None:
    p1_loc = chk_map.add_location("P1_Spawn", 14 * 32, 24 * 32, 26 * 32, 40 * 32)
    p2_loc = chk_map.add_location("P2_Spawn", 38 * 32, 24 * 32, 50 * 32, 40 * 32)
    if params.get("reveal_map", False):
        place_map_revealers(chk_map, players=[0, 1], spacing_tiles=16)
    if params.get("enemy_auto_attack", True):
        chk_map.triggers.append(
            make_order_units_trigger(
                player=1,
                unit="Men",
                source_location_id=p2_loc,
                target_location_id=p1_loc,
                order="attack",
                elapsed_seconds=int(params.get("enemy_attack_delay_seconds", 1)),
                preserve=False,
            )
        )
    if params.get("end_on_elimination", True):
        # Use "Men" (230) instead of "Any Unit" (229) so invincible Map Revealers (101) never block victory/defeat
        chk_map.triggers.extend(
            make_end_on_elimination_triggers(
                player=0,
                enemy_player=1,
                grace_seconds=int(params.get("grace_seconds", 2)),
                check_unit=params.get("check_unit", "Men"),
            )
        )


def _preset_ramp_push(chk_map: ChkMap, params: dict[str, Any]) -> None:
    plat_x = int(params.get("plateau_x", 34))
    plat_y = int(params.get("plateau_y", 18))
    plat_w = int(params.get("plateau_width", 22))
    plat_h = int(params.get("plateau_height", 28))
    ramp_info = paint_plateau_with_ramp(
        chk_map,
        x=plat_x,
        y=plat_y,
        width=plat_w,
        height=plat_h,
        ramp_side=str(params.get("ramp_side", "west")),
        ramp_width_tiles=int(params.get("ramp_width_tiles", 3)),
    )
    rx, ry = ramp_info["ramp_center_x_px"], ramp_info["ramp_center_y_px"]
    chk_map.add_location("Ramp_Center", rx - 96, ry - 96, rx + 96, ry + 96)
    chk_map.add_location("High_Ground", plat_x * 32, plat_y * 32, (plat_x + plat_w) * 32, (plat_y + plat_h) * 32)
    chk_map.add_location("Low_Ground", 8 * 32, 18 * 32, 28 * 32, 46 * 32)
    reveal = bool(params.get("reveal_map", False))
    if reveal:
        place_map_revealers(chk_map, players=[0, 1], spacing_tiles=16)
    if params.get("end_on_elimination", True):
        chk_map.triggers.extend(
            make_end_on_elimination_triggers(
                player=0,
                enemy_player=1,
                grace_seconds=2,
                check_unit=params.get("check_unit", "Men" if reveal else "Any Unit"),
            )
        )


def _preset_choke_defense(chk_map: ChkMap, params: dict[str, Any]) -> None:
    wall_pos = int(params.get("wall_tile", chk_map.width // 2))
    info = paint_choke_wall(
        chk_map,
        orientation=str(params.get("orientation", "vertical")),
        position_tile=wall_pos,
        thickness_tiles=int(params.get("thickness_tiles", 3)),
        gap_width_tiles=int(params.get("gap_width_tiles", 2)),
        high_ground_side=params.get("high_ground_side", "west"),
    )
    cx, cy = info["choke_x_px"], info["choke_y_px"]
    chk_map.add_location("Choke", cx - 96, cy - 96, cx + 96, cy + 96)
    p1_base_loc = chk_map.add_location("P1_Base", 8 * 32, 20 * 32, max(16, wall_pos - 2) * 32, 44 * 32)
    stage_left = min(chk_map.width - 8, wall_pos + 6)
    stage_right = max(stage_left + 4, chk_map.width - 4)
    p2_stage_loc = chk_map.add_location("P2_Attack", stage_left * 32, 20 * 32, stage_right * 32, 44 * 32)
    if params.get("include_base_resources", True):
        place_base_resources(
            chk_map, center_tile_x=14, center_tile_y=chk_map.height // 2, mineral_side="west", owner_start_location=0
        )
    if params.get("enemy_auto_attack", True):
        chk_map.triggers.append(
            make_order_units_trigger(
                player=1,
                unit="Any Unit",
                source_location_id=p2_stage_loc,
                target_location_id=p1_base_loc,
                order="attack",
                elapsed_seconds=int(params.get("enemy_attack_delay_seconds", 3)),
            )
        )
    if params.get("end_on_elimination", True):
        chk_map.triggers.extend(make_end_on_elimination_triggers(player=0, enemy_player=1, grace_seconds=3))


def _preset_base_defense(chk_map: ChkMap, params: dict[str, Any]) -> None:
    base_x = int(params.get("base_tile_x", 16))
    base_y = int(params.get("base_tile_y", chk_map.height // 2))
    place_base_resources(
        chk_map,
        center_tile_x=base_x,
        center_tile_y=base_y,
        mineral_side=str(params.get("mineral_side", "west")),
        owner_start_location=0,
    )
    p1_base_loc = chk_map.add_location(
        "P1_Base",
        max(0, base_x - 8) * 32,
        max(0, base_y - 8) * 32,
        min(chk_map.width, base_x + 10) * 32,
        min(chk_map.height, base_y + 8) * 32,
    )
    enemy_x = int(params.get("enemy_tile_x", chk_map.width - 14))
    enemy_y = int(params.get("enemy_tile_y", chk_map.height // 2))
    p2_loc = chk_map.add_location(
        "Enemy_Staging",
        max(0, enemy_x - 6) * 32,
        max(0, enemy_y - 8) * 32,
        min(chk_map.width, enemy_x + 6) * 32,
        min(chk_map.height, enemy_y + 8) * 32,
    )
    if params.get("enemy_auto_attack", True):
        chk_map.triggers.append(
            make_order_units_trigger(
                player=1,
                unit="Any Unit",
                source_location_id=p2_loc,
                target_location_id=p1_base_loc,
                order="attack",
                elapsed_seconds=int(params.get("enemy_attack_delay_seconds", 4)),
            )
        )
    if params.get("end_on_elimination", True):
        chk_map.triggers.extend(make_end_on_elimination_triggers(player=0, enemy_player=1, grace_seconds=5))


def _preset_economy_bench(chk_map: ChkMap, params: dict[str, Any]) -> None:
    place_base_resources(chk_map, center_tile_x=16, center_tile_y=16, mineral_side="west", owner_start_location=0)
    if params.get("include_natural", True) and chk_map.width >= 64:
        place_base_resources(
            chk_map, center_tile_x=16, center_tile_y=44, mineral_side="west", owner_start_location=None
        )
    if params.get("include_enemy_base", True):
        place_base_resources(
            chk_map,
            center_tile_x=chk_map.width - 16,
            center_tile_y=chk_map.height - 16,
            mineral_side="east",
            owner_start_location=1,
        )


def _preset_island_drop(chk_map: ChkMap, params: dict[str, Any]) -> None:
    w, h = chk_map.width, chk_map.height
    pad = 6
    isl_w = max(18, w // 2 - 12)
    isl_h = max(24, h - pad * 2)
    paint_islands(
        chk_map,
        [
            {"x": pad, "y": pad, "width": isl_w, "height": isl_h, "terrain": "low_ground"},
            {"x": w - pad - isl_w, "y": pad, "width": isl_w, "height": isl_h, "terrain": "low_ground"},
        ],
    )
    place_base_resources(
        chk_map, center_tile_x=pad + isl_w // 2, center_tile_y=h // 2, mineral_side="west", owner_start_location=0
    )
    place_base_resources(
        chk_map, center_tile_x=w - pad - isl_w // 2, center_tile_y=h // 2, mineral_side="east", owner_start_location=1
    )
    chk_map.add_location("West_Island", pad * 32, pad * 32, (pad + isl_w) * 32, (pad + isl_h) * 32)
    chk_map.add_location("East_Island", (w - pad - isl_w) * 32, pad * 32, (w - pad) * 32, (pad + isl_h) * 32)
    # Do not place Map Revealers on P1/P2 by default because island_drop checks Any Unit (buildings + men)
    if params.get("reveal_map", False):
        place_map_revealers(chk_map, players=[0], spacing_tiles=20)
    if params.get("end_on_elimination", True):
        check_unit = "Men" if params.get("reveal_map", False) else "Any Unit"
        chk_map.triggers.extend(
            make_end_on_elimination_triggers(player=0, enemy_player=1, grace_seconds=5, check_unit=check_unit)
        )


_PRESET_HANDLERS = {
    "micro_arena": _preset_micro_arena,
    "ramp_push": _preset_ramp_push,
    "choke_defense": _preset_choke_defense,
    "base_defense": _preset_base_defense,
    "economy_bench": _preset_economy_bench,
    "island_drop": _preset_island_drop,
}


def build_map_from_spec(map_spec: dict[str, Any]) -> ChkMap:
    """Build a complete StarCraft: Brood War 1.16.1 `ChkMap` deterministically from a declarative dict spec."""
    width = int(map_spec.get("width", 64))
    height = int(map_spec.get("height", 64))
    palette = resolve_tileset(map_spec.get("tileset", "Badlands"))

    chk_map = ChkMap(width=width, height=height, tileset=palette.tileset_id, version=CHK_VER_BROODWAR)
    fill_terrain(chk_map, map_spec.get("base_terrain", "low_ground"))
    chk_map.set_name_and_description(
        str(map_spec.get("name", "Ecgberht Test Scenario")),
        str(map_spec.get("description", "Generated by bw-map-mcp for StarCraft: Brood War 1.16.1")),
    )

    players = map_spec.get("players") or [
        {"id": 0, "owner": "human", "race": "terran", "force": 0},
        {"id": 1, "owner": "computer", "race": "zerg", "force": 1},
    ]
    configure_players(chk_map, players=players, forces=map_spec.get("forces"), replace_all=True)

    preset = map_spec.get("preset")
    if preset:
        key = str(preset).strip().lower()
        handler = _PRESET_HANDLERS.get(key)
        if handler is None:
            raise ValueError(f"Unknown preset {preset!r}. Valid: {sorted(_PRESET_HANDLERS.keys())}")
        handler(chk_map, dict(map_spec.get("preset_params", {})))

    if map_spec.get("terrain"):
        apply_terrain_operations(chk_map, list(map_spec["terrain"]))
    if map_spec.get("locations"):
        apply_location_specs(chk_map, list(map_spec["locations"]))

    for res in map_spec.get("starting_resources", []):
        chk_map.triggers.append(
            make_set_resources_trigger(player=res.get("player", 0), minerals=res.get("minerals"), gas=res.get("gas"))
        )
    for unit_spec in map_spec.get("units", []):
        place_units_from_spec(chk_map, unit_spec)

    apply_upgrades_and_tech(chk_map, upgrades=map_spec.get("upgrades"), techs=map_spec.get("techs"))
    if map_spec.get("triggers"):
        apply_trigger_specs(chk_map, list(map_spec["triggers"]))

    ensure_start_locations(chk_map)
    return chk_map
