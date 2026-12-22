from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any

try:
    from mcp.server.mcpserver import MCPServer as _MCPServer
except ImportError:
    from mcp.server.fastmcp import FastMCP as _MCPServer  # type: ignore[no-redef]

from .catalog import query_catalog
from .chk import ChkMap, parse_chk, serialize_chk
from .config import (
    LOCAL_CONFIG_PATH,
    MapEnvConfig,
    atomic_write_text,
    resolve_map_config,
    save_local_config,
    validate_directory_path,
    validate_scenario_name,
)
from .editor_bridge import detect_visual_editor, open_map_in_visual_editor, validate_editor_executable
from .formations import place_units_from_spec, remove_units_matching
from .mpq import read_extra_files, read_scx_chk, write_scx
from .openbw import (
    check_openbw_environment,
    run_openbw_scenario,
    validate_openbw_bridge_lib,
    validate_openbw_launcher,
)
from .presets import apply_location_specs, apply_upgrades_and_tech, configure_players
from .regression import evaluate_regression_assertions
from .renderer import render_ascii_minimap, render_map_svg
from .spec_compiler import (
    build_scenario_suite as _build_scenario_suite,
)
from .spec_compiler import (
    compile_spec,
    inspect_chk_map,
    inspect_scx_file,
    list_specs,
    load_spec_file,
)
from .terrain import apply_terrain_operations, ensure_start_locations
from .triggers import apply_trigger_specs
from .validator import validate_chk_map

mcp = _MCPServer("bw-map-mcp")

_MAP_EXTS = frozenset({".scx", ".scm"})
_SVG_EXTS = frozenset({".svg"})


def _allowed_map_roots(cfg: MapEnvConfig) -> list[Path]:
    roots: list[Path] = [cfg.dist_dir.resolve(), cfg.repo_dir.resolve()]
    if cfg.starcraft_generated_maps_dir is not None:
        roots.append(cfg.starcraft_generated_maps_dir.resolve())
    if cfg.starcraft_dir is not None:
        roots.append(cfg.starcraft_dir.resolve())
    if cfg.openbw_generated_maps_dir is not None:
        roots.append(cfg.openbw_generated_maps_dir.resolve())
    if cfg.openbw_dir is not None:
        roots.append(cfg.openbw_dir.resolve())
    return roots


def _writable_map_roots(cfg: MapEnvConfig) -> list[Path]:
    roots: list[Path] = [cfg.dist_dir.resolve()]
    if cfg.starcraft_generated_maps_dir is not None:
        roots.append(cfg.starcraft_generated_maps_dir.resolve())
    if cfg.openbw_generated_maps_dir is not None:
        roots.append(cfg.openbw_generated_maps_dir.resolve())
    return roots


def _resolve_existing_map_path(cfg: MapEnvConfig, map_path: str) -> Path:
    """Resolve an existing `.scx`/`.scm` file strictly confined to allowed map roots."""
    roots = _allowed_map_roots(cfg)
    raw = Path(map_path)
    candidates: list[Path] = []
    if raw.is_absolute():
        candidates.append(raw)
    else:
        for base in (
            cfg.dist_dir,
            cfg.starcraft_generated_maps_dir,
            cfg.starcraft_dir,
            cfg.openbw_generated_maps_dir,
            cfg.openbw_dir,
            cfg.repo_dir,
        ):
            if base is not None:
                candidates.append(base / raw)

    for cand in candidates:
        resolved = cand.resolve()
        if not resolved.is_file():
            continue
        if resolved.suffix.lower() not in _MAP_EXTS:
            raise ValueError(f"Only .scx/.scm map files are supported, got: {resolved.name}")
        if not any(resolved.is_relative_to(root) for root in roots):
            raise ValueError(f"Map path escapes allowed workspace/StarCraft directories: {map_path!r}")
        return resolved

    raise FileNotFoundError(f"Map file not found in allowed directories: {map_path}")


def _resolve_confined_output_path(
    base_dir: Path,
    output_path: str | None,
    default_path: Path,
    allowed_exts: frozenset[str],
    extra_allowed_roots: list[Path] | None = None,
) -> Path:
    """Resolve an output path strictly inside `base_dir` (or explicit allowed roots) with allowed suffix."""
    allowed_roots = [base_dir.resolve(), *(r.resolve() for r in (extra_allowed_roots or []))]
    if output_path is None:
        resolved = default_path.resolve()
    else:
        raw = Path(output_path)
        resolved = raw.resolve() if raw.is_absolute() else (base_dir / raw).resolve()

    if not any(resolved.is_relative_to(root) for root in allowed_roots):
        raise ValueError(
            f"Output path escapes allowed writable directories ({base_dir}): {output_path or default_path!r}"
        )
    if resolved.suffix.lower() not in allowed_exts:
        raise ValueError(f"Output path must have extension in {sorted(allowed_exts)}, got: {resolved.name}")
    return resolved


def _apply_remove_specs(chk_map: ChkMap, remove_specs: list[dict[str, Any]] | None) -> int:
    removed_total = 0
    for rem in remove_specs or []:
        unknown = set(rem) - {"owner", "unit", "class_ids", "region_px"}
        if unknown:
            raise ValueError(
                f"Unknown unit removal filters {sorted(unknown)}. Valid: owner, unit, class_ids, region_px"
            )
        raw_region = rem.get("region_px")
        region: tuple[int, int, int, int] | None = None
        if raw_region is not None:
            if not isinstance(raw_region, list | tuple) or len(raw_region) != 4:
                raise ValueError("region_px must be a 4-element [left, top, right, bottom] list")
            region = (int(raw_region[0]), int(raw_region[1]), int(raw_region[2]), int(raw_region[3]))
        removed_total += remove_units_matching(
            chk_map,
            owner=int(rem["owner"]) if rem.get("owner") is not None else None,
            unit=rem.get("unit"),
            class_ids=rem.get("class_ids"),
            region_px=region,
        )
    return removed_total


def _validate_and_write_scx(chk_map: ChkMap, dest: Path, src: Path) -> dict[str, Any]:
    pre_val = validate_chk_map(chk_map)
    if not pre_val["valid"]:
        raise ValueError(f"Edited map failed StarCraft 1.16.1 validation (not written): {pre_val['errors']}")
    extra_files, unnamed_count = read_extra_files(src)
    write_scx(dest, serialize_chk(chk_map), extra_files)
    validation = validate_chk_map(chk_map, scx_path=dest)
    if unnamed_count:
        validation["warnings"].append(
            f"{unnamed_count} file(s) of the source map were not copied, because their name is unknown "
            "or their compression is not supported (common for sounds)."
        )
    return validation


def _find_spec_file_for_scenario(cfg: MapEnvConfig, safe_name: str) -> Path:
    direct = (cfg.specs_dir / f"{safe_name}.json").resolve()
    if direct.is_relative_to(cfg.specs_dir.resolve()) and direct.is_file():
        return direct
    if cfg.specs_dir.is_dir():
        for cand in sorted(cfg.specs_dir.glob("*.json")):
            try:
                spec = load_spec_file(cand)
                if str(spec.get("scenario_name") or cand.stem) == safe_name:
                    return cand.resolve()
            except Exception:
                continue
    raise FileNotFoundError(f"Scenario spec not found: {safe_name}")


@mcp.tool()
def check_map_environment() -> dict[str, Any]:
    """Verify configured bw-map-mcp paths, StarCraft 1.16.1 maps directory, optional OpenBW runtime, specs count, and visual editor."""
    cfg = resolve_map_config()
    specs = list_specs(cfg)
    return {
        "local_config_path": str(LOCAL_CONFIG_PATH),
        "specs_dir": {"path": str(cfg.specs_dir), "exists": cfg.specs_dir.exists(), "spec_count": len(specs)},
        "dist_dir": str(cfg.dist_dir),
        "previews_dir": str(cfg.previews_dir),
        "starcraft_dir": {
            "path": str(cfg.starcraft_dir) if cfg.starcraft_dir else None,
            "exists": bool(cfg.starcraft_dir and cfg.starcraft_dir.exists()),
            "generated_maps_dir": str(cfg.starcraft_generated_maps_dir) if cfg.starcraft_generated_maps_dir else None,
        },
        "openbw": check_openbw_environment(cfg),
        "bw_test_mcp_scenarios": {
            "path": str(cfg.bw_test_mcp_scenarios),
            "exists": cfg.bw_test_mcp_scenarios.exists(),
        },
        "visual_editor": detect_visual_editor(cfg),
    }


@mcp.tool()
def configure_map_environment(
    starcraft_dir: str | None = None,
    generated_maps_subdir: str | None = None,
    bw_test_mcp_scenarios: str | None = None,
    map_editor_exe: str | None = None,
    openbw_dir: str | None = None,
    openbw_launcher: str | None = None,
    openbw_bridge_lib: str | None = None,
) -> dict[str, Any]:
    """Persist validated canonical bw-map-mcp paths (including optional OpenBW runtime) into tools/bw-map-mcp/local_config.json."""
    existing_cfg = resolve_map_config()
    canonical_updates: dict[str, Any] = {
        "generated_maps_subdir": generated_maps_subdir,
        "bw_test_mcp_scenarios": bw_test_mcp_scenarios,
    }
    if starcraft_dir is not None:
        canonical_updates["starcraft_dir"] = str(validate_directory_path(starcraft_dir, "starcraft_dir"))
    effective_openbw_dir = existing_cfg.openbw_dir
    if openbw_dir is not None:
        effective_openbw_dir = validate_directory_path(openbw_dir, "openbw_dir")
        canonical_updates["openbw_dir"] = str(effective_openbw_dir)
    if map_editor_exe is not None:
        canonical_updates["map_editor_exe"] = str(validate_editor_executable(Path(map_editor_exe)))
    if openbw_launcher is not None:
        if effective_openbw_dir is None:
            raise ValueError("openbw_dir must be configured before setting openbw_launcher")
        canonical_updates["openbw_launcher"] = str(
            validate_openbw_launcher(Path(openbw_launcher), openbw_dir=effective_openbw_dir)
        )
    if openbw_bridge_lib is not None:
        if effective_openbw_dir is None:
            raise ValueError("openbw_dir must be configured before setting openbw_bridge_lib")
        canonical_updates["openbw_bridge_lib"] = str(
            validate_openbw_bridge_lib(Path(openbw_bridge_lib), openbw_dir=effective_openbw_dir)
        )

    saved = save_local_config(canonical_updates)
    return {"saved_to": str(LOCAL_CONFIG_PATH), "config": saved}


@mcp.tool()
def list_map_catalog(
    category: str = "all",
    search: str | None = None,
    limit: int = 80,
) -> dict[str, Any]:
    """
    Search StarCraft: Brood War 1.16.1 IDs and names for `units`, `upgrades`, `techs`,
    `tilesets`, `ai_scripts`, `presets`, or `all`.
    """
    return query_catalog(category=category, search=search, limit=limit)


@mcp.tool()
def inspect_map(map_path: str) -> dict[str, Any]:
    """
    Inspect any StarCraft: Brood War `.scx`/`.scm` map in configured directories:
    dimensions, tileset, players, units by player, locations, upgrades/techs, triggers,
    1.16.1 + OpenBW validation, and ASCII minimap.
    """
    cfg = resolve_map_config()
    resolved = _resolve_existing_map_path(cfg, map_path)
    return inspect_scx_file(resolved)


@mcp.tool()
def list_scenario_specs() -> dict[str, Any]:
    """List all Git-versioned declarative scenario specs in tools/bw-map-mcp/specs/."""
    cfg = resolve_map_config()
    specs = list_specs(cfg)
    return {"specs_dir": str(cfg.specs_dir), "count": len(specs), "specs": specs}


@mcp.tool()
def create_scenario_spec(
    scenario_name: str,
    map_spec: dict[str, Any],
    scenario_config: dict[str, Any] | None = None,
    assertions: dict[str, Any] | None = None,
    save_spec_json: bool = True,
    sync_to_starcraft: bool = True,
    sync_to_openbw: bool = True,
    sync_scenarios_json: bool = True,
    render_preview: bool = True,
) -> dict[str, Any]:
    """
    Create or update a declarative scenario spec JSON (versioned in tools/bw-map-mcp/specs/),
    compile it deterministically into a StarCraft 1.16.1 `.scx`, validate it, render an SVG preview,
    and optionally sync to STARCRAFT_DIR, OPENBW_DIR, and tools/bw-test-mcp/scenarios.json.
    """
    safe_name = validate_scenario_name(scenario_name)
    cfg = resolve_map_config()
    eff_scenario = (
        dict(scenario_config)
        if scenario_config is not None
        else {
            "description": map_spec.get("description") or f"Generated scenario {safe_name}",
            "game_type": "USE_MAP_SETTINGS",
            "mode": "SINGLE_PLAYER",
            "opponent": "blizzard",
            "enemy_race": "Zerg",
            "enemy_count": 1,
            "max_frames": 3600,
            "timeout_seconds": 120,
            "bot_config_overrides": {"ecgConfig": {"testScenarioMode": True}},
        }
    )
    eff_assertions = dict(assertions) if assertions is not None else {"max_exceptions": 0}
    full_spec: dict[str, Any] = {
        "scenario_name": safe_name,
        "map": map_spec,
        "scenario": eff_scenario,
        "assertions": eff_assertions,
    }

    spec_path = (cfg.specs_dir / f"{safe_name}.json") if save_spec_json else None
    result = compile_spec(
        cfg=cfg,
        spec=full_spec,
        scenario_name=safe_name,
        spec_path=spec_path,
        sync_to_starcraft=sync_to_starcraft,
        sync_to_openbw=sync_to_openbw,
        sync_scenarios_json=sync_scenarios_json,
        render_preview=render_preview,
    )
    if spec_path is not None:
        atomic_write_text(spec_path, json.dumps(full_spec, indent=2) + "\n")
    result["spec_path"] = str(spec_path) if spec_path else None
    return result


@mcp.tool()
def build_scenario_suite(
    names: list[str] | None = None,
    sync_to_starcraft: bool = True,
    sync_to_openbw: bool = True,
    sync_scenarios_json: bool = True,
    render_preview: bool = True,
) -> dict[str, Any]:
    """
    Deterministically compile all (or selected) Git-versioned specs in tools/bw-map-mcp/specs/
    into StarCraft 1.16.1 `.scx` files, syncing maps to STARCRAFT_DIR / OPENBW_DIR and managed
    entries in tools/bw-test-mcp/scenarios.json.
    """
    cfg = resolve_map_config()
    return _build_scenario_suite(
        cfg=cfg,
        names=names,
        sync_to_starcraft=sync_to_starcraft,
        sync_to_openbw=sync_to_openbw,
        sync_scenarios_json=sync_scenarios_json,
        render_preview=render_preview,
    )


@mcp.tool()
def clone_and_edit_map(
    source_map_path: str,
    output_path: str,
    players: list[dict[str, Any]] | None = None,
    terrain_ops: list[dict[str, Any]] | None = None,
    remove_units: list[dict[str, Any]] | None = None,
    add_units: list[dict[str, Any]] | None = None,
    locations: list[dict[str, Any]] | None = None,
    upgrades: list[dict[str, Any]] | None = None,
    techs: list[dict[str, Any]] | None = None,
    clear_triggers: bool = False,
    add_triggers: list[dict[str, Any]] | None = None,
    name: str | None = None,
    description: str | None = None,
) -> dict[str, Any]:
    """
    Losslessly clone any existing `.scx`/`.scm` map (preserving untouched CHK sections) and apply
    batch edits to players, terrain, units, locations, upgrades/techs, and triggers.
    """
    cfg = resolve_map_config()
    src = _resolve_existing_map_path(cfg, source_map_path)
    dest = _resolve_confined_output_path(
        cfg.dist_dir,
        output_path,
        cfg.dist_dir / f"{src.stem}_edited.scx",
        allowed_exts=_MAP_EXTS,
        extra_allowed_roots=_writable_map_roots(cfg),
    )
    chk_map = parse_chk(read_scx_chk(src))

    if name is not None or description is not None:
        cur_name = chk_map.strings.get(chk_map.name_string_id)
        cur_desc = chk_map.strings.get(chk_map.description_string_id)
        chk_map.set_name_and_description(
            name if name is not None else cur_name,
            description if description is not None else cur_desc,
        )
    if players:
        configure_players(chk_map, players=players, replace_all=False)
    if terrain_ops:
        apply_terrain_operations(chk_map, terrain_ops)
    _apply_remove_specs(chk_map, remove_units)
    if locations:
        apply_location_specs(chk_map, locations)
    for uspec in add_units or []:
        place_units_from_spec(chk_map, uspec)
    if upgrades or techs:
        apply_upgrades_and_tech(chk_map, upgrades=upgrades, techs=techs)
    if clear_triggers:
        chk_map.triggers.clear()
    if add_triggers:
        apply_trigger_specs(chk_map, add_triggers)

    ensure_start_locations(chk_map)
    validation = _validate_and_write_scx(chk_map, dest, src)
    return {
        "warnings": validation["warnings"],
        "source_map": str(src),
        "output_map": str(dest),
        "inspection": inspect_chk_map(chk_map, scx_path=dest),
    }


@mcp.tool()
def edit_map_terrain(
    map_path: str,
    operations: list[dict[str, Any]],
    output_path: str | None = None,
) -> dict[str, Any]:
    """Apply terrain primitives (`fill`, `rect`, `plateau_with_ramp`, `choke_wall`, `islands`, `base_resources`) to a map.

    Overwrites the map unless `output_path` is given.
    """
    cfg = resolve_map_config()
    src = _resolve_existing_map_path(cfg, map_path)
    dest = _resolve_confined_output_path(
        cfg.dist_dir,
        output_path,
        src,
        allowed_exts=_MAP_EXTS,
        extra_allowed_roots=_writable_map_roots(cfg),
    )
    chk_map = parse_chk(read_scx_chk(src))
    applied = apply_terrain_operations(chk_map, operations)
    ensure_start_locations(chk_map)
    validation = _validate_and_write_scx(chk_map, dest, src)
    return {
        "output_map": str(dest),
        "operations_applied": applied,
        "validation": validation,
        "ascii_minimap": render_ascii_minimap(chk_map),
    }


@mcp.tool()
def edit_map_units(
    map_path: str,
    add: list[dict[str, Any]] | None = None,
    remove: list[dict[str, Any]] | None = None,
    output_path: str | None = None,
) -> dict[str, Any]:
    """Add (single or formation: line/grid/arc/concave/cluster) or remove units/buildings in a map.

    For buildings and resources, `tile_x`/`tile_y` is the top-left tile.
    Overwrites the map unless `output_path` is given.
    """
    cfg = resolve_map_config()
    src = _resolve_existing_map_path(cfg, map_path)
    dest = _resolve_confined_output_path(
        cfg.dist_dir,
        output_path,
        src,
        allowed_exts=_MAP_EXTS,
        extra_allowed_roots=_writable_map_roots(cfg),
    )
    chk_map = parse_chk(read_scx_chk(src))
    removed_total = _apply_remove_specs(chk_map, remove)
    added_total = sum(len(place_units_from_spec(chk_map, uspec)) for uspec in (add or []))
    ensure_start_locations(chk_map)
    validation = _validate_and_write_scx(chk_map, dest, src)
    return {
        "output_map": str(dest),
        "units_removed": removed_total,
        "units_added": added_total,
        "units_total": len(chk_map.units),
        "validation": validation,
    }


@mcp.tool()
def edit_map_upgrades_tech(
    map_path: str,
    upgrades: list[dict[str, Any]] | None = None,
    techs: list[dict[str, Any]] | None = None,
    output_path: str | None = None,
) -> dict[str, Any]:
    """Configure pre-researched or restricted Brood War upgrades (`PUPx`) and technologies (`PTEx`) per player.

    Overwrites the map unless `output_path` is given.
    """
    cfg = resolve_map_config()
    src = _resolve_existing_map_path(cfg, map_path)
    dest = _resolve_confined_output_path(
        cfg.dist_dir,
        output_path,
        src,
        allowed_exts=_MAP_EXTS,
        extra_allowed_roots=_writable_map_roots(cfg),
    )
    chk_map = parse_chk(read_scx_chk(src))
    counts = apply_upgrades_and_tech(chk_map, upgrades=upgrades, techs=techs)
    validation = _validate_and_write_scx(chk_map, dest, src)
    return {
        "output_map": str(dest),
        **counts,
        "validation": validation,
    }


@mcp.tool()
def edit_map_triggers(
    map_path: str,
    triggers: list[dict[str, Any]],
    locations: list[dict[str, Any]] | None = None,
    replace_existing: bool = False,
    output_path: str | None = None,
) -> dict[str, Any]:
    """Add or replace declarative UMS triggers (`set_resources`, `order_units`, `ai_script`, `end_on_elimination`, `spawn_wave`, `reveal_map`).

    Overwrites the map unless `output_path` is given.
    """
    cfg = resolve_map_config()
    src = _resolve_existing_map_path(cfg, map_path)
    dest = _resolve_confined_output_path(
        cfg.dist_dir,
        output_path,
        src,
        allowed_exts=_MAP_EXTS,
        extra_allowed_roots=_writable_map_roots(cfg),
    )
    chk_map = parse_chk(read_scx_chk(src))
    if locations:
        apply_location_specs(chk_map, locations)
    if replace_existing:
        chk_map.triggers.clear()
    added = apply_trigger_specs(chk_map, triggers)
    validation = _validate_and_write_scx(chk_map, dest, src)
    return {
        "output_map": str(dest),
        "triggers_added": added,
        "triggers_total": len(chk_map.triggers),
        "validation": validation,
    }


@mcp.tool()
def validate_map(map_path: str) -> dict[str, Any]:
    """Run strict StarCraft: Brood War 1.16.1 + OpenBW + BWAPI + ScenarioDetector validation on an `.scx`/`.scm` file."""
    cfg = resolve_map_config()
    resolved = _resolve_existing_map_path(cfg, map_path)
    chk_map = parse_chk(read_scx_chk(resolved))
    return validate_chk_map(chk_map, scx_path=resolved)


@mcp.tool()
def render_map_preview(
    map_path: str,
    output_svg_path: str | None = None,
    scale: int = 8,
) -> dict[str, Any]:
    """Render an SVG overview and inline ASCII minimap of terrain, resources, locations, and units."""
    cfg = resolve_map_config()
    resolved = _resolve_existing_map_path(cfg, map_path)
    chk_map = parse_chk(read_scx_chk(resolved))
    svg_path = _resolve_confined_output_path(
        cfg.previews_dir,
        output_svg_path,
        cfg.previews_dir / f"{resolved.stem}.svg",
        allowed_exts=_SVG_EXTS,
    )
    svg_text = render_map_svg(chk_map, output_path=svg_path, scale=scale)
    return {
        "map_path": str(resolved),
        "svg_path": str(svg_path),
        "svg_bytes": len(svg_text.encode("utf-8")),
        "ascii_minimap": render_ascii_minimap(chk_map),
    }


@mcp.tool()
def evaluate_regression_run(
    scenario_name: str,
    run_result: dict[str, Any],
) -> dict[str, Any]:
    """Evaluate a `bw-test-mcp` or `openbw` run payload against the regression assertions in `specs/<scenario_name>.json`."""
    safe_name = validate_scenario_name(scenario_name)
    cfg = resolve_map_config()
    spec_path = _find_spec_file_for_scenario(cfg, safe_name)
    spec = load_spec_file(spec_path)
    raw_assertions = spec.get("assertions")
    assertions = dict(raw_assertions) if isinstance(raw_assertions, dict) else {"max_exceptions": 0}
    verdict = evaluate_regression_assertions(assertions=assertions, run_result=run_result)
    return {"scenario_name": safe_name, "spec_path": str(spec_path), **verdict}


@mcp.tool()
def run_openbw_regression(
    scenario_name: str,
    timeout_seconds: int | None = None,
) -> dict[str, Any]:
    """
    Compile `specs/<scenario_name>.json`, execute it headlessly on the configured OpenBW runtime
    (alternative backend to bwheadless), and evaluate the spec's regression assertions.

    OpenBW runs have no trace or replay yet, so win, duration, supply and anomaly checks always fail here.
    `run.ignored_settings` lists the scenario settings that this backend does not apply.
    """
    safe_name = validate_scenario_name(scenario_name)
    cfg = resolve_map_config()
    spec_path = _find_spec_file_for_scenario(cfg, safe_name)
    spec = load_spec_file(spec_path)
    compiled = compile_spec(
        cfg=cfg,
        spec=spec,
        scenario_name=safe_name,
        spec_path=spec_path,
        sync_to_starcraft=False,
        sync_to_openbw=False,  # run_openbw_scenario syncs once atomically
        sync_scenarios_json=False,
        render_preview=False,
    )
    scenario_cfg = dict(spec.get("scenario") or {})
    run_res = run_openbw_scenario(
        cfg=cfg,
        scenario_name=safe_name,
        map_scx_path=Path(compiled["dist_scx_path"]),
        scenario_cfg=scenario_cfg,
        timeout_seconds=timeout_seconds,
    )
    raw_assertions = spec.get("assertions")
    assertions = dict(raw_assertions) if isinstance(raw_assertions, dict) else {"max_exceptions": 0}
    verdict = evaluate_regression_assertions(assertions=assertions, run_result=run_res)
    return {
        "scenario_name": safe_name,
        "openbw_compatibility": compiled["validation"]["openbw_compatibility"],
        "run": run_res,
        "verdict": verdict,
    }


@mcp.tool()
def open_map_in_editor(
    map_path: str,
    editor_exe: str | None = None,
    dry_run: bool = False,
) -> dict[str, Any]:
    """Open a `.scx`/`.scm` map in an allowlisted external visual editor (SCMDraft 2, Chkdraft, or scmJS)."""
    cfg = resolve_map_config(map_editor_exe=editor_exe)
    resolved = _resolve_existing_map_path(cfg, map_path)
    return open_map_in_visual_editor(cfg=cfg, map_path=resolved, editor_exe=editor_exe, dry_run=dry_run)


def main(argv: list[str] | None = None) -> None:
    args = sys.argv[1:] if argv is None else argv
    if not args:
        mcp.run(transport="stdio")
        return

    parser = argparse.ArgumentParser(prog="bw-map-mcp", description="StarCraft: Brood War 1.16.1 Map Editor MCP & CLI")
    sub = parser.add_subparsers(dest="command")
    build_cmd = sub.add_parser("build-all", help="Compile all Git-versioned scenario specs into 1.16.1 .scx maps")
    build_cmd.add_argument(
        "--no-sync-starcraft", action="store_true", help="Do not copy compiled .scx files into STARCRAFT_DIR"
    )
    build_cmd.add_argument(
        "--no-sync-openbw", action="store_true", help="Do not copy compiled .scx files into OPENBW_DIR"
    )
    build_cmd.add_argument(
        "--no-sync-scenarios", action="store_true", help="Do not update tools/bw-test-mcp/scenarios.json"
    )
    build_cmd.add_argument("--names", nargs="*", help="Optional subset of scenario spec names to compile")
    sub.add_parser("serve", help="Run the FastMCP stdio server (default when no subcommand is given)")

    parsed = parser.parse_args(args)
    if parsed.command == "build-all":
        cfg = resolve_map_config()
        res = _build_scenario_suite(
            cfg=cfg,
            names=parsed.names,
            sync_to_starcraft=not parsed.no_sync_starcraft,
            sync_to_openbw=not parsed.no_sync_openbw,
            sync_scenarios_json=not parsed.no_sync_scenarios,
        )
        print(json.dumps(res, indent=2))
        if res["errors"]:
            sys.exit(1)
        return
    mcp.run(transport="stdio")


if __name__ == "__main__":
    main()
