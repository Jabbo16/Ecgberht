from __future__ import annotations

import math
from typing import Any

from .catalog import RESOURCE_UNIT_IDS, TILE_SIZES, resolve_unit_id
from .chk import (
    UNIT_STATE_BURROW,
    UNIT_STATE_CLOAK,
    UNIT_STATE_HALLUCINATED,
    UNIT_STATE_IN_TRANSIT,
    UNIT_STATE_INVINCIBLE,
    ChkMap,
    PlacedUnit,
)


def _coords_to_pixels(spec: dict[str, Any], unit_id: int) -> tuple[int, int]:
    """Center of the unit. For buildings and resources, (tile_x, tile_y) is the top-left tile."""
    if "x" in spec and "y" in spec:
        return int(spec["x"]), int(spec["y"])
    if "tile_x" in spec and "tile_y" in spec:
        width, height = TILE_SIZES.get(unit_id, (1, 1))
        return int(float(spec["tile_x"]) * 32 + width * 16), int(float(spec["tile_y"]) * 32 + height * 16)
    raise ValueError("Unit/formation spec must specify either (x, y) in pixels or (tile_x, tile_y) in build tiles")


def _compute_positions(
    center_x: int,
    center_y: int,
    count: int,
    formation: str = "grid",
    spacing_px: int = 36,
    facing_x: int | None = None,
    facing_y: int | None = None,
) -> list[tuple[int, int]]:
    if count <= 1:
        return [(center_x, center_y)]

    # Base angle pointing toward facing target (default: right / +X)
    angle = 0.0
    if facing_x is not None and facing_y is not None:
        dx = facing_x - center_x
        dy = facing_y - center_y
        if dx != 0 or dy != 0:
            angle = math.atan2(dy, dx)

    # Perpendicular direction (front line) and forward direction
    fwd_x, fwd_y = math.cos(angle), math.sin(angle)
    perp_x, perp_y = -fwd_y, fwd_x

    form = formation.strip().lower()
    pts: list[tuple[int, int]] = []

    if form == "line":
        half = (count - 1) / 2.0
        for i in range(count):
            offset = (i - half) * spacing_px
            pts.append((round(center_x + perp_x * offset), round(center_y + perp_y * offset)))
        return pts

    if form in ("concave", "arc"):
        radius = max(spacing_px * 2.0, count * spacing_px / 2.4)
        spread = min(math.pi * 0.75, max(0.35, (count - 1) * spacing_px / radius))
        for i in range(count):
            t = -0.5 + (i / (count - 1))
            theta = t * spread
            # Concave bows backward at center and forward at flanks toward facing target
            lateral = math.sin(theta) * radius
            depth = (1.0 - math.cos(theta)) * radius * (0.85 if form == "concave" else -0.85)
            px = center_x + perp_x * lateral + fwd_x * depth
            py = center_y + perp_y * lateral + fwd_y * depth
            pts.append((round(px), round(py)))
        return pts

    if form == "cluster":
        pts.append((center_x, center_y))
        ring = 1
        while len(pts) < count:
            ring_slots = max(6, ring * 6)
            for k in range(ring_slots):
                if len(pts) >= count:
                    break
                theta = (2.0 * math.pi * k) / ring_slots
                r = ring * spacing_px
                pts.append((round(center_x + math.cos(theta) * r), round(center_y + math.sin(theta) * r)))
            ring += 1
        return pts

    # Default: compact grid oriented along facing vector
    cols = math.ceil(math.sqrt(count))
    rows = math.ceil(count / cols)
    for idx in range(count):
        r = idx // cols
        c = idx % cols
        lat = (c - (cols - 1) / 2.0) * spacing_px
        dep = ((rows - 1) / 2.0 - r) * spacing_px
        px = center_x + perp_x * lat + fwd_x * dep
        py = center_y + perp_y * lat + fwd_y * dep
        pts.append((round(px), round(py)))
    return pts


def _build_state_flags(spec: dict[str, Any]) -> int:
    flags = int(spec.get("state_flags", 0))
    if spec.get("cloaked"):
        flags |= UNIT_STATE_CLOAK
    if spec.get("burrowed"):
        flags |= UNIT_STATE_BURROW
    if spec.get("in_transit") or spec.get("lifted"):
        flags |= UNIT_STATE_IN_TRANSIT
    if spec.get("hallucinated"):
        flags |= UNIT_STATE_HALLUCINATED
    if spec.get("invincible"):
        flags |= UNIT_STATE_INVINCIBLE
    return flags


MAX_FORMATION_UNITS = 1700


def place_units_from_spec(chk_map: ChkMap, unit_spec: dict[str, Any]) -> list[PlacedUnit]:
    """Place one or more units (optionally in a formation) onto `chk_map`."""
    uid = resolve_unit_id(unit_spec["unit"])
    owner = int(unit_spec.get("owner", 11 if uid in RESOURCE_UNIT_IDS else 0))
    count = int(unit_spec.get("count", 1))
    if count < 1 or count > MAX_FORMATION_UNITS:
        raise ValueError(f"Unit count must be between 1 and {MAX_FORMATION_UNITS}, got {count}")
    cx, cy = _coords_to_pixels(unit_spec, uid)
    formation = str(unit_spec.get("formation", "grid"))
    spacing_px = int(unit_spec.get("spacing_px", 36))

    facing_x: int | None = None
    facing_y: int | None = None
    if "facing_x" in unit_spec and "facing_y" in unit_spec:
        facing_x, facing_y = int(unit_spec["facing_x"]), int(unit_spec["facing_y"])
    elif "facing_tile_x" in unit_spec and "facing_tile_y" in unit_spec:
        facing_x = int(float(unit_spec["facing_tile_x"]) * 32 + 16)
        facing_y = int(float(unit_spec["facing_tile_y"]) * 32 + 16)

    positions = _compute_positions(
        center_x=cx,
        center_y=cy,
        count=count,
        formation=formation,
        spacing_px=spacing_px,
        facing_x=facing_x,
        facing_y=facing_y,
    )

    state_flags = _build_state_flags(unit_spec)
    hp_pct = int(unit_spec.get("hp_percent", 100))
    sh_pct = int(unit_spec.get("shield_percent", 100))
    en_pct = int(unit_spec.get("energy_percent", 100))
    default_res = 1500 if uid in (176, 177, 178) else (5000 if uid == 188 else 0)
    res_amt = int(unit_spec.get("resource_amount", default_res))
    hangar = int(unit_spec.get("hangar_amount", 0))

    max_x = chk_map.width * 32 - 16
    max_y = chk_map.height * 32 - 16
    next_id = chk_map.next_unit_class_id()
    placed: list[PlacedUnit] = []
    for px, py in positions:
        clamped_x = max(16, min(max_x, px))
        clamped_y = max(16, min(max_y, py))
        unit = PlacedUnit(
            class_id=next_id,
            x=clamped_x,
            y=clamped_y,
            unit_type=uid,
            owner=owner,
            hp_percent=hp_pct,
            shield_percent=sh_pct,
            energy_percent=en_pct,
            resource_amount=res_amt,
            hangar_amount=hangar,
            state_flags=state_flags,
        )
        next_id += 1
        chk_map.units.append(unit)
        placed.append(unit)
    return placed


def remove_units_matching(
    chk_map: ChkMap,
    owner: int | None = None,
    unit: str | int | None = None,
    class_ids: list[int] | None = None,
    region_px: tuple[int, int, int, int] | None = None,
) -> int:
    """Remove units matching all supplied filters; returns count removed."""
    target_uid = resolve_unit_id(unit) if unit is not None else None
    id_set = set(class_ids) if class_ids is not None else None
    if owner is None and target_uid is None and id_set is None and region_px is None:
        raise ValueError("Unit removal needs at least one filter: owner, unit, class_ids or region_px")

    kept: list[PlacedUnit] = []
    removed = 0
    for u in chk_map.units:
        match = True
        if owner is not None and u.owner != owner:
            match = False
        if target_uid is not None and u.unit_type != target_uid:
            match = False
        if id_set is not None and u.class_id not in id_set:
            match = False
        if region_px is not None:
            left, top, right, bottom = region_px
            if not (left <= u.x <= right and top <= u.y <= bottom):
                match = False
        if match:
            removed += 1
        else:
            kept.append(u)
    chk_map.units = kept
    return removed
