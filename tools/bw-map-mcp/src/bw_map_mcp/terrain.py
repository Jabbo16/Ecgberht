from __future__ import annotations

from typing import Any

from .catalog import (
    MAP_REVEALER_UNIT_ID,
    RESOURCE_UNIT_IDS,
    START_LOCATION_UNIT_ID,
    TilesetPalette,
    resolve_tileset,
    resolve_unit_id,
)
from .chk import SLOT_COMPUTER, SLOT_HUMAN, ChkMap, PlacedUnit

# Resource offsets from the top-left tile of the 4x3 Command Center.
# The game needs 3 free tiles between a Command Center and its resources.
# Mineral Field footprint is 2x1 tiles (center = tx*32 + 32, ty*32 + 16).
# Vespene Geyser footprint is 4x2 tiles (center = gx*32 + 64, gy*32 + 32).
_MINERAL_OFFSETS_BY_SIDE: dict[str, list[tuple[int, int]]] = {
    "west": [(-5, -2), (-5, -1), (-5, 0), (-5, 1), (-5, 2), (-5, 3), (-6, -3), (-6, 4)],
    "east": [(7, -2), (7, -1), (7, 0), (7, 1), (7, 2), (7, 3), (8, -3), (8, 4)],
    "north": [(1, -4), (-1, -4), (3, -4), (-3, -4), (5, -4), (-5, -3), (7, -3), (-5, -2)],
    "south": [(1, 6), (-1, 6), (3, 6), (-3, 6), (5, 6), (-5, 5), (7, 5), (-5, 4)],
}
_GEYSER_OFFSET_BY_SIDE: dict[str, tuple[int, int]] = {
    "west": (0, -5),
    "east": (0, -5),
    "north": (7, 0),
    "south": (7, 1),
}


def _set_tile(chk_map: ChkMap, tx: int, ty: int, tile_id: int) -> None:
    if 0 <= tx < chk_map.width and 0 <= ty < chk_map.height:
        idx = ty * chk_map.width + tx
        chk_map.mtxm[idx] = tile_id & 0xFFFF
        chk_map.tile[idx] = tile_id & 0xFFFF


def resolve_terrain_tile(palette: TilesetPalette, terrain_kind: str | int) -> int:
    if isinstance(terrain_kind, int) and not isinstance(terrain_kind, bool):
        return terrain_kind & 0xFFFF
    key = str(terrain_kind).strip().lower().replace("-", "_").replace(" ", "_")
    if key.startswith("0x"):
        return int(key, 16) & 0xFFFF
    if key.isdigit():
        return int(key) & 0xFFFF
    mapping = {
        "low": palette.low_ground,
        "low_ground": palette.low_ground,
        "flat": palette.low_ground,
        "dirt": palette.low_ground,
        "ground": palette.low_ground,
        "high": palette.high_ground,
        "high_ground": palette.high_ground,
        "plateau": palette.high_ground,
        "ramp": palette.ramp,
        "void": palette.unwalkable,
        "water": palette.unwalkable,
        "space": palette.unwalkable,
        "wall": palette.unwalkable,
        "unwalkable": palette.unwalkable,
        "unbuildable": palette.unbuildable,
        "mud": palette.unbuildable,
    }
    if key not in mapping:
        raise ValueError(f"Unknown terrain kind {terrain_kind!r}. Valid: {sorted(mapping.keys())} or hex tile ID")
    return mapping[key]


def fill_terrain(chk_map: ChkMap, terrain_kind: str | int = "low_ground") -> None:
    palette = resolve_tileset(chk_map.tileset)
    tile_id = resolve_terrain_tile(palette, terrain_kind)
    total = chk_map.width * chk_map.height
    chk_map.mtxm = [tile_id] * total
    chk_map.tile = [tile_id] * total


def paint_rect(
    chk_map: ChkMap,
    x: int,
    y: int,
    width: int,
    height: int,
    terrain_kind: str | int = "high_ground",
) -> None:
    """Paint a rectangle of build tiles clamped safely to map bounds."""
    if width <= 0 or height <= 0:
        return
    palette = resolve_tileset(chk_map.tileset)
    tile_id = resolve_terrain_tile(palette, terrain_kind)
    x0 = max(0, int(x))
    y0 = max(0, int(y))
    x1 = min(chk_map.width, int(x) + int(width))
    y1 = min(chk_map.height, int(y) + int(height))
    for ty in range(y0, y1):
        row = ty * chk_map.width
        for tx in range(x0, x1):
            chk_map.mtxm[row + tx] = tile_id
            chk_map.tile[row + tx] = tile_id


def paint_plateau_with_ramp(
    chk_map: ChkMap,
    x: int,
    y: int,
    width: int,
    height: int,
    ramp_side: str = "west",
    ramp_width_tiles: int = 3,
    border_thickness: int = 2,
) -> dict[str, int]:
    """
    Build an elevated high-ground plateau surrounded by an unwalkable cliff/water barrier
    with a walkable ramp opening on `ramp_side` (`west`, `east`, `north`, `south`).
    """
    palette = resolve_tileset(chk_map.tileset)
    paint_rect(
        chk_map,
        x - border_thickness,
        y - border_thickness,
        width + border_thickness * 2,
        height + border_thickness * 2,
        palette.unwalkable,
    )
    paint_rect(chk_map, x, y, width, height, palette.high_ground)

    rw = max(1, int(ramp_width_tiles))
    side = ramp_side.strip().lower()
    if side == "west":
        ry = y + (height - rw) // 2
        paint_rect(chk_map, x - border_thickness, ry, border_thickness + 1, rw, palette.ramp)
        cx, cy = (x - border_thickness // 2) * 32, (ry + rw / 2) * 32
    elif side == "east":
        ry = y + (height - rw) // 2
        paint_rect(chk_map, x + width - 1, ry, border_thickness + 1, rw, palette.ramp)
        cx, cy = (x + width + border_thickness // 2) * 32, (ry + rw / 2) * 32
    elif side == "north":
        rx = x + (width - rw) // 2
        paint_rect(chk_map, rx, y - border_thickness, rw, border_thickness + 1, palette.ramp)
        cx, cy = (rx + rw / 2) * 32, (y - border_thickness // 2) * 32
    elif side == "south":
        rx = x + (width - rw) // 2
        paint_rect(chk_map, rx, y + height - 1, rw, border_thickness + 1, palette.ramp)
        cx, cy = (rx + rw / 2) * 32, (y + height + border_thickness // 2) * 32
    else:
        raise ValueError(f"Invalid ramp_side {ramp_side!r}; expected west|east|north|south")

    return {"ramp_center_x_px": int(cx), "ramp_center_y_px": int(cy)}


def paint_choke_wall(
    chk_map: ChkMap,
    orientation: str = "vertical",
    position_tile: int | None = None,
    thickness_tiles: int = 3,
    gap_center_tile: int | None = None,
    gap_width_tiles: int = 2,
    high_ground_side: str | None = None,
) -> dict[str, int]:
    """
    Paint a full-map unwalkable barrier with a narrow walkable choke opening.
    `gap_width_tiles=1` = 4 walktiles; `gap_width_tiles=2` = 8 walktiles.
    """
    palette = resolve_tileset(chk_map.tileset)
    orient = orientation.strip().lower()
    thick = max(1, int(thickness_tiles))
    gw = max(1, int(gap_width_tiles))

    if orient == "vertical":
        pos = position_tile if position_tile is not None else chk_map.width // 2
        gap_c = gap_center_tile if gap_center_tile is not None else chk_map.height // 2
        if high_ground_side == "west":
            paint_rect(chk_map, 0, 0, pos, chk_map.height, palette.high_ground)
        elif high_ground_side == "east":
            paint_rect(chk_map, pos + thick, 0, chk_map.width - (pos + thick), chk_map.height, palette.high_ground)
        paint_rect(chk_map, pos, 0, thick, chk_map.height, palette.unwalkable)
        gap_y = max(1, min(chk_map.height - gw - 1, gap_c - gw // 2))
        paint_rect(chk_map, pos, gap_y, thick, gw, palette.ramp)
        return {
            "choke_x_px": int((pos + thick / 2) * 32),
            "choke_y_px": int((gap_y + gw / 2) * 32),
            "gap_walktiles": gw * 4,
        }

    if orient == "horizontal":
        pos = position_tile if position_tile is not None else chk_map.height // 2
        gap_c = gap_center_tile if gap_center_tile is not None else chk_map.width // 2
        if high_ground_side == "north":
            paint_rect(chk_map, 0, 0, chk_map.width, pos, palette.high_ground)
        elif high_ground_side == "south":
            paint_rect(chk_map, 0, pos + thick, chk_map.width, chk_map.height - (pos + thick), palette.high_ground)
        paint_rect(chk_map, 0, pos, chk_map.width, thick, palette.unwalkable)
        gap_x = max(1, min(chk_map.width - gw - 1, gap_c - gw // 2))
        paint_rect(chk_map, gap_x, pos, gw, thick, palette.ramp)
        return {
            "choke_x_px": int((gap_x + gw / 2) * 32),
            "choke_y_px": int((pos + thick / 2) * 32),
            "gap_walktiles": gw * 4,
        }

    raise ValueError(f"Invalid orientation {orientation!r}; expected vertical|horizontal")


def paint_islands(chk_map: ChkMap, islands: list[dict[str, Any]]) -> None:
    """Fill the map with unwalkable void/water and carve walkable/buildable rectangular islands."""
    fill_terrain(chk_map, "unwalkable")
    for isl in islands:
        paint_rect(
            chk_map,
            x=int(isl["x"]),
            y=int(isl["y"]),
            width=int(isl["width"]),
            height=int(isl["height"]),
            terrain_kind=isl.get("terrain", "low_ground"),
        )


def place_base_resources(
    chk_map: ChkMap,
    center_tile_x: int,
    center_tile_y: int,
    mineral_side: str = "west",
    mineral_patches: int = 8,
    mineral_amount: int = 1500,
    include_geyser: bool = True,
    geyser_amount: int = 5000,
    owner_start_location: int | None = None,
) -> list[PlacedUnit]:
    """Place a 32px-tile-aligned BWEM-friendly mineral line + optional Vespene Geyser + optional Start Location."""
    side = mineral_side.strip().lower()
    if side not in _MINERAL_OFFSETS_BY_SIDE:
        raise ValueError(f"Invalid mineral_side {mineral_side!r}; expected west|east|north|south")

    added: list[PlacedUnit] = []
    next_id = chk_map.next_unit_class_id()

    offsets = _MINERAL_OFFSETS_BY_SIDE[side][: max(0, min(8, int(mineral_patches)))]
    for i, (dx, dy) in enumerate(offsets):
        # 2x1 Mineral Field top-left build tile (tx, ty) -> exact center (tx*32 + 32, ty*32 + 16)
        tx = max(1, min(chk_map.width - 3, center_tile_x + dx))
        ty = max(1, min(chk_map.height - 2, center_tile_y + dy))
        u = PlacedUnit(
            class_id=next_id,
            x=tx * 32 + 32,
            y=ty * 32 + 16,
            unit_type=176 + (i % 3),
            owner=11,
            resource_amount=int(mineral_amount),
        )
        next_id += 1
        chk_map.units.append(u)
        added.append(u)

    if include_geyser:
        # 4x2 Vespene Geyser top-left build tile (gx, gy) -> exact center (gx*32 + 64, gy*32 + 32)
        gx_off, gy_off = _GEYSER_OFFSET_BY_SIDE[side]
        gx = max(1, min(chk_map.width - 5, center_tile_x + gx_off))
        gy = max(1, min(chk_map.height - 3, center_tile_y + gy_off))
        geyser = PlacedUnit(
            class_id=next_id,
            x=gx * 32 + 64,
            y=gy * 32 + 32,
            unit_type=188,
            owner=11,
            resource_amount=int(geyser_amount),
        )
        next_id += 1
        chk_map.units.append(geyser)
        added.append(geyser)

    if owner_start_location is not None:
        # 4x3 Command Center / Start Location with its top-left at (center_tile_x, center_tile_y)
        sl = PlacedUnit(
            class_id=next_id,
            x=center_tile_x * 32 + 64,
            y=center_tile_y * 32 + 48,
            unit_type=START_LOCATION_UNIT_ID,
            owner=int(owner_start_location),
        )
        chk_map.units.append(sl)
        added.append(sl)

    return added


def apply_terrain_operations(chk_map: ChkMap, operations: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Apply a declarative list of terrain operations to `chk_map`."""
    results: list[dict[str, Any]] = []
    for op in operations:
        kind = str(op.get("op", op.get("type", ""))).strip().lower()
        if kind == "fill":
            fill_terrain(chk_map, op.get("terrain", "low_ground"))
            results.append({"op": "fill", "terrain": op.get("terrain", "low_ground")})
        elif kind == "rect":
            paint_rect(
                chk_map,
                x=int(op["x"]),
                y=int(op["y"]),
                width=int(op["width"]),
                height=int(op["height"]),
                terrain_kind=op.get("terrain", "high_ground"),
            )
            results.append({"op": "rect", "x": int(op["x"]), "y": int(op["y"])})
        elif kind in ("plateau", "plateau_with_ramp"):
            info = paint_plateau_with_ramp(
                chk_map,
                x=int(op["x"]),
                y=int(op["y"]),
                width=int(op["width"]),
                height=int(op["height"]),
                ramp_side=str(op.get("ramp_side", "west")),
                ramp_width_tiles=int(op.get("ramp_width_tiles", 3)),
                border_thickness=int(op.get("border_thickness", 2)),
            )
            results.append({"op": "plateau_with_ramp", **info})
        elif kind in ("choke", "choke_wall"):
            info = paint_choke_wall(
                chk_map,
                orientation=str(op.get("orientation", "vertical")),
                position_tile=op.get("position_tile"),
                thickness_tiles=int(op.get("thickness_tiles", 3)),
                gap_center_tile=op.get("gap_center_tile"),
                gap_width_tiles=int(op.get("gap_width_tiles", 2)),
                high_ground_side=op.get("high_ground_side"),
            )
            results.append({"op": "choke_wall", **info})
        elif kind == "islands":
            paint_islands(chk_map, list(op.get("islands", [])))
            results.append({"op": "islands", "count": len(op.get("islands", []))})
        elif kind in ("base", "base_resources"):
            added = place_base_resources(
                chk_map,
                center_tile_x=int(op["tile_x"]),
                center_tile_y=int(op["tile_y"]),
                mineral_side=str(op.get("mineral_side", "west")),
                mineral_patches=int(op.get("mineral_patches", 8)),
                mineral_amount=int(op.get("mineral_amount", 1500)),
                include_geyser=bool(op.get("include_geyser", True)),
                geyser_amount=int(op.get("geyser_amount", 5000)),
                owner_start_location=op.get("owner_start_location"),
            )
            results.append({"op": "base_resources", "units_added": len(added)})
        else:
            raise ValueError(
                f"Unknown terrain operation {kind!r}. Valid: fill, rect, plateau_with_ramp, choke_wall, islands, base_resources"
            )
    return results


def ensure_start_locations(chk_map: ChkMap) -> int:
    """Ensure every active Human/Computer player (0..7) has a Start Location (unit 214)."""
    existing_owners = {u.owner for u in chk_map.units if u.unit_type == START_LOCATION_UNIT_ID}
    ignored_types = RESOURCE_UNIT_IDS | {MAP_REVEALER_UNIT_ID, START_LOCATION_UNIT_ID}
    added = 0
    next_id = chk_map.next_unit_class_id()
    for p in range(8):
        if chk_map.ownr[p] not in (SLOT_COMPUTER, SLOT_HUMAN):
            continue
        if p in existing_owners:
            continue
        player_units = [u for u in chk_map.units if u.owner == p and u.unit_type not in ignored_types]
        if player_units:
            cx = sum(u.x for u in player_units) // len(player_units)
            cy = sum(u.y for u in player_units) // len(player_units)
        else:
            # Corners first, then the middle of each edge
            col, row = [(0, 0), (2, 0), (0, 2), (2, 2), (1, 0), (1, 2), (0, 1), (2, 1)][p]
            cx = (8 + col * (chk_map.width - 16) // 2) * 32
            cy = (8 + row * (chk_map.height - 16) // 2) * 32
        # Center of a 4x3 building on the build grid
        cx = max(96, min(chk_map.width * 32 - 96, cx)) // 32 * 32
        cy = max(96, min(chk_map.height * 32 - 96, cy)) // 32 * 32 + 16
        chk_map.units.append(
            PlacedUnit(
                class_id=next_id,
                x=cx,
                y=cy,
                unit_type=resolve_unit_id(START_LOCATION_UNIT_ID),
                owner=p,
            )
        )
        next_id += 1
        added += 1
    return added
