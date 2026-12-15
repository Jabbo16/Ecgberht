from __future__ import annotations

import re
from html import escape
from pathlib import Path

from .catalog import (
    BUILDING_UNIT_IDS,
    MAP_REVEALER_UNIT_ID,
    RESOURCE_UNIT_IDS,
    START_LOCATION_UNIT_ID,
    resolve_tileset,
    unit_name,
)
from .chk import ANYWHERE_LOCATION_ID, ChkMap
from .config import atomic_write_text

_XML_ILLEGAL_CTRL_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")
_MAX_RENDERED_UNITS = 2500

_PLAYER_COLORS: dict[int, str] = {
    0: "#ef4444",
    1: "#3b82f6",
    2: "#14b8a6",
    3: "#a855f7",
    4: "#f97316",
    5: "#92400e",
    6: "#f8fafc",
    7: "#eab308",
    11: "#94a3b8",
}


def _xml_text(text: str) -> str:
    """Strip XML 1.0 illegal control characters (including SC color codes) and escape entities."""
    cleaned = _XML_ILLEGAL_CTRL_RE.sub("", text)
    return escape(cleaned, quote=True)


def _classify_tile_color(tile_id: int, tileset_id: int) -> str:
    palette = resolve_tileset(tileset_id)
    group = tile_id & 0xFFF0
    if group == (palette.unwalkable & 0xFFF0):
        return "#1e293b" if tileset_id == 1 else "#1d4ed8"
    if group == (palette.high_ground & 0xFFF0):
        return "#9a7b4f" if tileset_id == 0 else "#64748b"
    if group == (palette.unbuildable & 0xFFF0):
        return "#57534e"
    if group == (palette.low_ground & 0xFFF0):
        return "#6b5b3e" if tileset_id == 0 else "#475569"
    return "#5b6254"


def _render_terrain_svg_rects(chk_map: ChkMap, tile_px: int) -> list[str]:
    rects: list[str] = []
    expected = chk_map.width * chk_map.height
    mtxm = chk_map.mtxm if len(chk_map.mtxm) >= expected else (chk_map.mtxm + [0x0020] * expected)
    for ty in range(chk_map.height):
        row_start = ty * chk_map.width
        run_x = 0
        run_color = _classify_tile_color(mtxm[row_start], chk_map.tileset)
        for tx in range(1, chk_map.width + 1):
            col = _classify_tile_color(mtxm[row_start + tx], chk_map.tileset) if tx < chk_map.width else ""
            if col != run_color:
                w = (tx - run_x) * tile_px
                rects.append(
                    f'    <rect x="{run_x * tile_px}" y="{ty * tile_px}" width="{w}" height="{tile_px}" fill="{run_color}"/>'
                )
                run_x = tx
                run_color = col
    return rects


def _render_units_svg(chk_map: ChkMap, tile_px: int, px_to_svg: float) -> list[str]:
    elems: list[str] = []
    for u in chk_map.units[:_MAX_RENDERED_UNITS]:
        if u.unit_type == MAP_REVEALER_UNIT_ID:
            continue
        ux = u.x * px_to_svg
        uy = u.y * px_to_svg
        if u.unit_type in (176, 177, 178):
            r = max(2.2, tile_px * 0.42)
            elems.append(
                f'    <rect x="{ux - r:.1f}" y="{uy - r * 0.7:.1f}" width="{r * 2:.1f}" height="{r * 1.4:.1f}" '
                'fill="#22d3ee" stroke="#083344" stroke-width="0.6"/>'
            )
        elif u.unit_type == 188:
            r = max(3.0, tile_px * 0.6)
            elems.append(
                f'    <rect x="{ux - r:.1f}" y="{uy - r * 0.75:.1f}" width="{r * 2:.1f}" height="{r * 1.5:.1f}" '
                'fill="#4ade80" stroke="#052e16" stroke-width="0.8"/>'
            )
        elif u.unit_type == START_LOCATION_UNIT_ID:
            color = _PLAYER_COLORS.get(u.owner, "#ffffff")
            r = max(5.0, tile_px * 0.9)
            elems.append(
                f'    <circle cx="{ux:.1f}" cy="{uy:.1f}" r="{r:.1f}" fill="none" stroke="{color}" stroke-width="1.4" stroke-dasharray="2,2"/>'
            )
            elems.append(
                f'    <text x="{ux - 5:.1f}" y="{uy + 3:.1f}" fill="{color}" font-family="monospace" font-size="8" font-weight="bold">P{u.owner + 1}</text>'
            )
        elif u.unit_type in BUILDING_UNIT_IDS:
            color = _PLAYER_COLORS.get(u.owner, "#e2e8f0")
            s = max(4.5, tile_px * 0.85)
            elems.append(
                f'    <rect x="{ux - s:.1f}" y="{uy - s:.1f}" width="{s * 2:.1f}" height="{s * 2:.1f}" '
                f'fill="{color}" fill-opacity="0.85" stroke="#0f172a" stroke-width="0.8">'
                f"<title>P{u.owner + 1} {_xml_text(unit_name(u.unit_type))}</title></rect>"
            )
        else:
            color = _PLAYER_COLORS.get(u.owner, "#e2e8f0")
            r = max(2.0, tile_px * 0.38)
            elems.append(
                f'    <circle cx="{ux:.1f}" cy="{uy:.1f}" r="{r:.1f}" fill="{color}" stroke="#0f172a" stroke-width="0.6">'
                f"<title>P{u.owner + 1} {_xml_text(unit_name(u.unit_type))}</title></circle>"
            )
    return elems


def render_map_svg(chk_map: ChkMap, output_path: Path | None = None, scale: int = 8) -> str:
    """Render a zero-dependency valid XML SVG overview of terrain, resources, locations, and units."""
    if chk_map.width <= 0 or chk_map.height <= 0:
        raise ValueError(f"Cannot render map with non-positive dimensions: {chk_map.width}x{chk_map.height}")
    tile_px = max(3, min(16, int(scale)))
    map_w_px = chk_map.width * tile_px
    map_h_px = chk_map.height * tile_px
    header_h = 34
    legend_h = 28
    total_w = max(map_w_px, 420)
    total_h = header_h + map_h_px + legend_h
    palette = resolve_tileset(chk_map.tileset)
    map_title = chk_map.strings.get(chk_map.name_string_id) or "Untitled SC:BW Map"

    lines: list[str] = [
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{total_w}" height="{total_h}" viewBox="0 0 {total_w} {total_h}">',
        f'  <rect width="{total_w}" height="{total_h}" fill="#0f172a"/>',
        f'  <text x="10" y="22" fill="#f8fafc" font-family="monospace" font-size="13" font-weight="bold">'
        f"{_xml_text(map_title)} ({chk_map.width}x{chk_map.height} {_xml_text(palette.name)})</text>",
        f'  <g transform="translate(0,{header_h})">',
    ]
    lines.extend(_render_terrain_svg_rects(chk_map, tile_px))

    px_to_svg = tile_px / 32.0
    for loc in chk_map.list_named_locations():
        if loc["id"] == ANYWHERE_LOCATION_ID:
            continue
        lx = float(loc["left"]) * px_to_svg
        ly = float(loc["top"]) * px_to_svg
        lw = max(4.0, (float(loc["right"]) - float(loc["left"])) * px_to_svg)
        lh = max(4.0, (float(loc["bottom"]) - float(loc["top"])) * px_to_svg)
        lines.append(
            f'    <rect x="{lx:.1f}" y="{ly:.1f}" width="{lw:.1f}" height="{lh:.1f}" '
            'fill="#38bdf8" fill-opacity="0.12" stroke="#38bdf8" stroke-width="1" stroke-dasharray="3,2"/>'
        )
        lines.append(
            f'    <text x="{lx + 3:.1f}" y="{ly + 11:.1f}" fill="#bae6fd" font-family="monospace" font-size="9">'
            f"{_xml_text(str(loc['name']))}</text>"
        )

    lines.extend(_render_units_svg(chk_map, tile_px, px_to_svg))
    lines.append("  </g>")
    ly_text = header_h + map_h_px + 19
    lines.append(
        f'  <text x="10" y="{ly_text}" fill="#cbd5e1" font-family="monospace" font-size="10">'
        "Legend: P1=Red | P2=Blue | Minerals=Cyan | Geyser=Green | High Ground=Lighter | Void/Water=Dark | Dashed=Locations"
        "</text>"
    )
    lines.append("</svg>")
    svg = "\n".join(lines) + "\n"
    if output_path is not None:
        atomic_write_text(output_path, svg)
    return svg


def render_ascii_minimap(chk_map: ChkMap, cols: int = 32, rows: int = 16) -> str:
    """Compact ASCII spatial overview for quick inline inspection by LLM agents."""
    if chk_map.width <= 0 or chk_map.height <= 0 or cols <= 0 or rows <= 0:
        return ""
    palette = resolve_tileset(chk_map.tileset)
    expected = chk_map.width * chk_map.height
    mtxm = chk_map.mtxm if len(chk_map.mtxm) >= expected else (chk_map.mtxm + [0x0020] * expected)
    grid: list[list[str]] = [["." for _ in range(cols)] for _ in range(rows)]

    for r in range(rows):
        ty = min(chk_map.height - 1, int((r + 0.5) * chk_map.height / rows))
        for c in range(cols):
            tx = min(chk_map.width - 1, int((c + 0.5) * chk_map.width / cols))
            tid = mtxm[ty * chk_map.width + tx] & 0xFFF0
            if tid == (palette.unwalkable & 0xFFF0):
                grid[r][c] = "#"
            elif tid == (palette.high_ground & 0xFFF0):
                grid[r][c] = "^"
            else:
                grid[r][c] = "."

    for u in chk_map.units[:_MAX_RENDERED_UNITS]:
        if u.unit_type == MAP_REVEALER_UNIT_ID:
            continue
        c = min(cols - 1, max(0, int((u.x / max(1, chk_map.width * 32)) * cols)))
        r = min(rows - 1, max(0, int((u.y / max(1, chk_map.height * 32)) * rows)))
        if u.unit_type in (176, 177, 178):
            grid[r][c] = "M"
        elif u.unit_type == 188:
            grid[r][c] = "G"
        elif u.unit_type == START_LOCATION_UNIT_ID:
            grid[r][c] = "S"
        elif u.owner == 0:
            grid[r][c] = "1"
        elif u.owner == 1:
            grid[r][c] = "2"
        elif u.unit_type not in RESOURCE_UNIT_IDS:
            grid[r][c] = "*"

    return "\n".join("".join(row) for row in grid)
