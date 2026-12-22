from __future__ import annotations

import hashlib
import json
from collections import Counter
from pathlib import Path
from typing import Any

from .catalog import (
    RACE_ID_TO_NAME,
    SLOT_ID_TO_NAME,
    TECH_NAMES,
    TILESETS,
    UPGRADE_NAMES,
    unit_name,
)
from .chk import ChkMap, parse_chk, serialize_chk
from .config import (
    MapEnvConfig,
    atomic_write_bytes,
    atomic_write_text,
    validate_relative_subdir,
    validate_scenario_name,
)
from .mpq import read_scx_chk, write_scx
from .presets import build_map_from_spec
from .renderer import render_ascii_minimap, render_map_svg
from .triggers import summarize_triggers
from .validator import validate_chk_map

MANAGED_TAG = "bw-map-mcp"


def _sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def inspect_chk_map(chk_map: ChkMap, scx_path: Path | None = None) -> dict[str, Any]:
    """Produce a comprehensive inspection summary of a parsed `ChkMap`."""
    players = []
    for p in range(8):
        if chk_map.ownr[p] != 0 or any(u.owner == p for u in chk_map.units):
            players.append(
                {
                    "id": p,
                    "owner": SLOT_ID_TO_NAME.get(chk_map.ownr[p], str(chk_map.ownr[p])),
                    "race": RACE_ID_TO_NAME.get(chk_map.side[p], str(chk_map.side[p])),
                    "force": chk_map.forces.player_forces[p],
                }
            )

    unit_counts: dict[str, Counter[str]] = {}
    for u in chk_map.units:
        pkey = f"P{u.owner + 1}" if u.owner < 8 else "Neutral"
        uname = unit_name(u.unit_type)
        unit_counts.setdefault(pkey, Counter())[uname] += 1
    unit_summary = {p: dict(sorted(c.items())) for p, c in sorted(unit_counts.items())}

    custom_upgrades = [
        {
            "player": p,
            "upgrade": UPGRADE_NAMES.get(uid, f"Upgrade#{uid}"),
            "start_level": chk_map.pupx.player_start[p][uid],
            "max_level": chk_map.pupx.player_max[p][uid],
        }
        for p in range(8)
        for uid in range(61)
        if chk_map.pupx.uses_default[p][uid] == 0
    ]

    custom_techs = [
        {
            "player": p,
            "tech": TECH_NAMES.get(tid, f"Tech#{tid}"),
            "researched": bool(chk_map.ptex.player_researched[p][tid]),
            "available": bool(chk_map.ptex.player_available[p][tid]),
        }
        for p in range(8)
        for tid in range(44)
        if chk_map.ptex.uses_default[p][tid] == 0
    ]

    return {
        "name": chk_map.strings.get(chk_map.name_string_id) or "",
        "description": chk_map.strings.get(chk_map.description_string_id) or "",
        "version": chk_map.version,
        "dimensions": {"width": chk_map.width, "height": chk_map.height},
        "tileset": {
            "id": chk_map.tileset,
            "name": TILESETS[chk_map.tileset].name if chk_map.tileset in TILESETS else f"Tileset#{chk_map.tileset}",
        },
        "players": players,
        "units_total": len(chk_map.units),
        "units_by_player": unit_summary,
        "locations": chk_map.list_named_locations(),
        "custom_upgrades": custom_upgrades,
        "custom_techs": custom_techs,
        "triggers": summarize_triggers(chk_map),
        "validation": validate_chk_map(chk_map, scx_path=scx_path),
        "ascii_minimap": render_ascii_minimap(chk_map),
    }


def inspect_scx_file(map_path: Path) -> dict[str, Any]:
    """Read and inspect an existing `.scx` or `.scm` file."""
    chk_bytes = read_scx_chk(map_path)
    chk_map = parse_chk(chk_bytes)
    info = inspect_chk_map(chk_map, scx_path=map_path)
    info["path"] = str(map_path)
    info["file_size_bytes"] = map_path.stat().st_size
    info["chk_sha256"] = _sha256_bytes(chk_bytes)
    return info


def load_spec_file(spec_path: Path) -> dict[str, Any]:
    data = json.loads(spec_path.read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise ValueError(f"Spec file must contain a JSON object: {spec_path}")
    return data


def list_specs(cfg: MapEnvConfig) -> list[dict[str, Any]]:
    """List all Git-versioned scenario specs in `cfg.specs_dir`."""
    if not cfg.specs_dir.exists():
        return []
    entries: list[dict[str, Any]] = []
    for path in sorted(cfg.specs_dir.glob("*.json")):
        try:
            spec = load_spec_file(path)
            scenario_name = validate_scenario_name(str(spec.get("scenario_name") or path.stem))
            scenario_block = spec.get("scenario") if isinstance(spec.get("scenario"), dict) else {}
            map_block = spec.get("map") if isinstance(spec.get("map"), dict) else {}
            dist_scx = cfg.dist_dir / f"{scenario_name}.scx"
            sc_scx = (
                (cfg.starcraft_generated_maps_dir / f"{scenario_name}.scx")
                if cfg.starcraft_generated_maps_dir
                else None
            )
            obw_scx = (
                (cfg.openbw_generated_maps_dir / f"{scenario_name}.scx") if cfg.openbw_generated_maps_dir else None
            )
            entries.append(
                {
                    "scenario_name": scenario_name,
                    "spec_path": str(path),
                    "description": scenario_block.get("description") or map_block.get("description", ""),
                    "preset": map_block.get("preset"),
                    "has_assertions": bool(spec.get("assertions")),
                    "dist_compiled": dist_scx.exists(),
                    "synced_to_starcraft": bool(sc_scx and sc_scx.exists()),
                    "synced_to_openbw": bool(obw_scx and obw_scx.exists()),
                }
            )
        except Exception as exc:
            entries.append({"spec_path": str(path), "error": str(exc)})
    return entries


def _load_scenarios(scenarios_json_path: Path, safe_name: str) -> dict[str, Any]:
    """Read `scenarios.json`, and fail if `safe_name` is an entry that the user maintains."""
    raw: dict[str, Any] = {"scenarios": {}}
    if scenarios_json_path.exists():
        raw = json.loads(scenarios_json_path.read_text(encoding="utf-8"))
    existing = raw.setdefault("scenarios", {}).get(safe_name)
    if existing is not None and existing.get("managed_by") != MANAGED_TAG:
        raise ValueError(
            f"Scenario '{safe_name}' already exists in {scenarios_json_path} and is manually maintained "
            f"(not managed_by='{MANAGED_TAG}'). Choose a different scenario_name to avoid overwriting it."
        )
    return raw


def sync_scenario_entry(
    scenarios_json_path: Path,
    scenario_name: str,
    relative_map_path: str,
    scenario_cfg: dict[str, Any],
    spec_rel_path: str | None = None,
) -> dict[str, Any]:
    """
    Insert or update a single managed scenario in `tools/bw-test-mcp/scenarios.json`.
    Never modifies scenarios that are not owned by `bw-map-mcp` unless updating the exact same managed key.
    """
    safe_name = validate_scenario_name(scenario_name)
    raw = _load_scenarios(scenarios_json_path, safe_name)
    scenarios = raw["scenarios"]

    # Allowlist scenario fields propagated to bw-test-mcp/scenarios.json (never forward arbitrary DLL paths)
    entry: dict[str, Any] = {}
    if scenario_cfg.get("opponent_bot"):
        entry["opponent_bot"] = str(scenario_cfg["opponent_bot"]).strip()
    entry["description"] = str(scenario_cfg.get("description") or f"Generated E2E regression scenario: {safe_name}")
    entry["map"] = relative_map_path.replace("\\", "/")
    entry["game_type"] = str(scenario_cfg.get("game_type") or "USE_MAP_SETTINGS")
    entry["mode"] = str(scenario_cfg.get("mode") or "SINGLE_PLAYER")
    if not entry.get("opponent_bot"):
        entry["opponent"] = str(scenario_cfg.get("opponent") or "blizzard")
    elif "opponent" in scenario_cfg and scenario_cfg["opponent"] is not None:
        entry["opponent"] = str(scenario_cfg["opponent"])
    entry["enemy_race"] = str(scenario_cfg.get("enemy_race") or "Zerg")
    entry["enemy_count"] = int(scenario_cfg["enemy_count"]) if scenario_cfg.get("enemy_count") is not None else 1
    if scenario_cfg.get("max_frames") is not None:
        entry["max_frames"] = int(scenario_cfg["max_frames"])
    else:
        entry.setdefault("max_frames", 3600)
    entry["timeout_seconds"] = (
        int(scenario_cfg["timeout_seconds"]) if scenario_cfg.get("timeout_seconds") is not None else 120
    )
    overrides = scenario_cfg.get("bot_config_overrides")
    entry["bot_config_overrides"] = (
        dict(overrides) if isinstance(overrides, dict) else {"ecgConfig": {"testScenarioMode": True}}
    )
    entry["managed_by"] = MANAGED_TAG
    if spec_rel_path:
        entry["spec_file"] = spec_rel_path.replace("\\", "/")

    scenarios[safe_name] = entry
    atomic_write_text(scenarios_json_path, json.dumps(raw, indent=2) + "\n")
    return entry


def compile_spec(
    cfg: MapEnvConfig,
    spec: dict[str, Any],
    scenario_name: str | None = None,
    spec_path: Path | None = None,
    sync_to_starcraft: bool = True,
    sync_to_openbw: bool = True,
    sync_scenarios_json: bool = True,
    render_preview: bool = True,
) -> dict[str, Any]:
    """Compile a declarative spec into a 1.16.1 `.scx`, validate before write, and optionally preview & sync."""
    raw_name = str(scenario_name or spec.get("scenario_name") or (spec_path.stem if spec_path else "custom_scenario"))
    name = validate_scenario_name(raw_name)
    map_spec = dict(spec.get("map") if isinstance(spec.get("map"), dict) else spec)
    chk_map = build_map_from_spec(map_spec)

    # Validate in-memory BEFORE touching disk so invalid specs never leave partial files behind
    pre_validation = validate_chk_map(chk_map)
    if not pre_validation["valid"]:
        raise ValueError(f"Generated map '{name}' failed StarCraft 1.16.1 validation: {pre_validation['errors']}")

    scenario_block = spec.get("scenario")
    if sync_scenarios_json and isinstance(scenario_block, dict):
        _load_scenarios(cfg.bw_test_mcp_scenarios, name)  # Fail before any map is replaced

    chk_bytes = serialize_chk(chk_map)
    dist_scx = cfg.dist_dir / f"{name}.scx"
    write_scx(dist_scx, chk_bytes)

    validation = validate_chk_map(chk_map, scx_path=dist_scx)
    if not validation["valid"]:
        dist_scx.unlink(missing_ok=True)
        raise ValueError(f"Generated map '{name}' failed MPQ container validation: {validation['errors']}")

    scx_raw_bytes = dist_scx.read_bytes()
    synced_path: Path | None = None
    if (
        sync_to_starcraft
        and cfg.starcraft_generated_maps_dir is not None
        and cfg.starcraft_dir
        and cfg.starcraft_dir.exists()
    ):
        cand_sc = (cfg.starcraft_generated_maps_dir / f"{name}.scx").resolve()
        if not cand_sc.is_relative_to(cfg.starcraft_dir.resolve()):
            raise ValueError(f"StarCraft sync target escapes starcraft_dir: {cand_sc}")
        atomic_write_bytes(cand_sc, scx_raw_bytes)
        synced_path = cand_sc

    openbw_synced_path: Path | None = None
    if sync_to_openbw and cfg.openbw_generated_maps_dir is not None and cfg.openbw_dir and cfg.openbw_dir.is_dir():
        cand_obw = (cfg.openbw_generated_maps_dir / f"{name}.scx").resolve()
        if not cand_obw.is_relative_to(cfg.openbw_dir.resolve()):
            raise ValueError(f"OpenBW sync target escapes openbw_dir: {cand_obw}")
        atomic_write_bytes(cand_obw, scx_raw_bytes)
        openbw_synced_path = cand_obw

    safe_subdir = validate_relative_subdir(cfg.generated_maps_subdir)
    rel_map = f"{safe_subdir}/{name}.scx"
    synced_entry: dict[str, Any] | None = None
    if sync_scenarios_json and isinstance(scenario_block, dict):
        spec_rel: str | None = None
        if spec_path is not None:
            try:
                spec_rel = str(spec_path.resolve().relative_to(cfg.repo_dir.resolve())).replace("\\", "/")
            except ValueError:
                spec_rel = None
        synced_entry = sync_scenario_entry(
            scenarios_json_path=cfg.bw_test_mcp_scenarios,
            scenario_name=name,
            relative_map_path=rel_map,
            scenario_cfg=scenario_block,
            spec_rel_path=spec_rel,
        )

    preview_path: Path | None = None
    if render_preview:
        preview_path = cfg.previews_dir / f"{name}.svg"
        render_map_svg(chk_map, output_path=preview_path)

    return {
        "scenario_name": name,
        "dist_scx_path": str(dist_scx),
        "starcraft_scx_path": str(synced_path) if synced_path else None,
        "openbw_scx_path": str(openbw_synced_path) if openbw_synced_path else None,
        "relative_map_path": rel_map,
        "preview_svg_path": str(preview_path) if preview_path else None,
        "chk_sha256": _sha256_bytes(chk_bytes),
        "scx_sha256": _sha256_bytes(dist_scx.read_bytes()),
        "file_size_bytes": dist_scx.stat().st_size,
        "validation": validation,
        "synced_scenario_entry": synced_entry,
        "ascii_minimap": render_ascii_minimap(chk_map),
    }


def build_scenario_suite(
    cfg: MapEnvConfig,
    names: list[str] | None = None,
    sync_to_starcraft: bool = True,
    sync_to_openbw: bool = True,
    sync_scenarios_json: bool = True,
    render_preview: bool = True,
) -> dict[str, Any]:
    """Deterministically compile all (or selected) specs in `cfg.specs_dir`. Failed specs are listed in `errors`."""
    selected = {validate_scenario_name(n) for n in names} if names else None
    compiled: list[dict[str, Any]] = []
    errors: list[dict[str, str]] = []
    found: set[str] = set()
    for path in sorted(cfg.specs_dir.glob("*.json")):
        try:
            spec = load_spec_file(path)
            sname = validate_scenario_name(str(spec.get("scenario_name") or path.stem))
            found |= {sname, path.stem}
            if selected is not None and sname not in selected and path.stem not in selected:
                continue
            compiled.append(
                compile_spec(
                    cfg=cfg,
                    spec=spec,
                    scenario_name=sname,
                    spec_path=path,
                    sync_to_starcraft=sync_to_starcraft,
                    sync_to_openbw=sync_to_openbw,
                    sync_scenarios_json=sync_scenarios_json,
                    render_preview=render_preview,
                )
            )
        except Exception as exc:
            found.add(path.stem)
            errors.append({"spec_path": str(path), "error": str(exc)})
    errors.extend(
        {"spec_path": "", "error": f"Scenario spec not found: {n}"} for n in sorted((selected or set()) - found)
    )
    return {
        "errors": errors,
        "count": len(compiled),
        "starcraft_dir_synced": bool(sync_to_starcraft and cfg.starcraft_dir and cfg.starcraft_dir.exists()),
        "openbw_dir_synced": bool(sync_to_openbw and cfg.openbw_dir and cfg.openbw_dir.is_dir()),
        "scenarios_json": str(cfg.bw_test_mcp_scenarios) if sync_scenarios_json else None,
        "compiled": compiled,
    }
