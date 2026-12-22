from __future__ import annotations

from pathlib import Path
from typing import Any

from .catalog import (
    BUILDING_UNIT_IDS,
    MAP_REVEALER_UNIT_ID,
    RESOURCE_UNIT_IDS,
    START_LOCATION_UNIT_ID,
    unit_name,
)
from .chk import (
    CHK_VER_BROODWAR,
    DEFAULT_VCOD_BYTES,
    SLOT_COMPUTER,
    SLOT_HUMAN,
    ChkMap,
)
from .mpq import (
    MPQ_FILE_COMPRESS,
    MPQ_FILE_IMPLODE,
    MPQ_FILE_SINGLE_UNIT,
    SCENARIO_CHK_NAME,
    MpqReader,
    read_bounded_bytes,
)
from .triggers import ACT_CREATE_UNIT, ACT_DEFEAT, ACT_ORDER, ACT_RUN_AI_SCRIPT, ACT_RUN_AI_SCRIPT_AT, ACT_VICTORY

VALID_1161_VERSIONS = {59, 63, 205}
_OPENBW_CAVEAT_ACTIONS: dict[int, str] = {
    ACT_RUN_AI_SCRIPT: "RunAiScript (Blizzard AI scripts may diverge in OpenBW)",
    ACT_RUN_AI_SCRIPT_AT: "RunAiScriptAt (Blizzard AI scripts may diverge in OpenBW)",
    ACT_ORDER: "Order (UMS trigger orders have limited parity in classic OpenBW)",
    ACT_CREATE_UNIT: "CreateUnit (dynamic UMS trigger spawns may require OpenBW trigger support)",
    ACT_VICTORY: "Victory (UMS victory trigger may not fire in classic OpenBW builds)",
    ACT_DEFEAT: "Defeat (UMS defeat trigger may not fire in classic OpenBW builds)",
}


def assess_openbw_compatibility(chk_map: ChkMap, has_1161_errors: bool = False) -> dict[str, Any]:
    """Assess whether this map runs cleanly on OpenBW or relies on UMS triggers with known OpenBW caveats."""
    if has_1161_errors:
        return {
            "compatible": False,
            "rating": "incompatible",
            "trigger_count": len(chk_map.triggers),
            "caveats": ["Map fails baseline StarCraft 1.16.1 validation."],
            "recommendation": "Fix 1.16.1 validation errors first.",
        }

    caveat_set: set[str] = set()
    for trig in chk_map.triggers:
        for act in trig.actions:
            desc = _OPENBW_CAVEAT_ACTIONS.get(act.action_type)
            if desc:
                caveat_set.add(desc)
    caveats = sorted(caveat_set)
    if not caveats:
        return {
            "compatible": True,
            "rating": "native",
            "trigger_count": len(chk_map.triggers),
            "caveats": [],
            "recommendation": "Fully suitable for OpenBW headless execution (Melee or trigger-free pre-placed scenarios).",
        }
    return {
        "compatible": True,
        "rating": "with_caveats",
        "trigger_count": len(chk_map.triggers),
        "caveats": caveats,
        "recommendation": (
            "Map loads in OpenBW, but uses UMS triggers that may behave differently than StarCraft.exe 1.16.1; "
            "for strict UMS trigger parity prefer bwheadless/sc-docker, or run bot-vs-bot / mirror in OpenBW."
        ),
    }


VALID_DIMENSIONS = {64, 96, 128, 192, 256}
MAX_UNITS_1161 = 1700
NEUTRAL_OWNER = 11
MAX_STRINGS_BYTES = 65535
WORKER_UNIT_IDS = {7, 41, 64}
COMMAND_CENTER_IDS = {106, 131, 132, 133, 154}
NON_COMBAT_UNIT_IDS = {
    15,
    35,
    36,
    42,
    59,
    69,
    84,
    97,
}  # Civilian, Larva, Egg, Overlord, Cocoon, Shuttle, Observer, LurkerEgg


def predict_ecgberht_scenario_detector(chk_map: ChkMap) -> dict[str, Any]:
    """Mirror Ecgberht's `ScenarioDetector.isCustomTestScenario(...)` heuristics for P1 (owner 0)."""
    p1_units = [
        u for u in chk_map.units if u.owner == 0 and u.unit_type not in (START_LOCATION_UNIT_ID, MAP_REVEALER_UNIT_ID)
    ]
    has_cc = any(u.unit_type in COMMAND_CENTER_IDS for u in p1_units)
    has_worker = any(u.unit_type in WORKER_UNIT_IDS for u in p1_units)
    has_combat = any(
        u.unit_type not in BUILDING_UNIT_IDS
        and u.unit_type not in WORKER_UNIT_IDS
        and u.unit_type not in RESOURCE_UNIT_IDS
        and u.unit_type not in NON_COMBAT_UNIT_IDS
        for u in p1_units
    )
    mineral_count = sum(1 for u in chk_map.units if u.unit_type in (176, 177, 178))
    approx_bases = mineral_count // 6
    is_small = chk_map.width <= 64 and chk_map.height <= 64
    auto_detected = (approx_bases < 2) or is_small or (has_combat and not has_cc and not has_worker)
    return {
        "map_tiles": f"{chk_map.width}x{chk_map.height}",
        "is_small_map_le_64": is_small,
        "p1_has_command_center": has_cc,
        "p1_has_worker": has_worker,
        "p1_has_prespawned_combat": has_combat,
        "approx_mineral_bases": approx_bases,
        "will_trigger_test_scenario_mode": auto_detected,
    }


def _validate_mpq_container(scx_path: Path, errors: list[str]) -> dict[str, Any] | None:
    try:
        reader = MpqReader(read_bounded_bytes(scx_path))
        flags = reader.get_file_flags(SCENARIO_CHK_NAME)
        mpq_info = {
            "format_version": reader.info.format_version,
            "sector_size": reader.info.sector_size,
            "chk_flags": f"0x{flags:08X}",
            "legacy_uncompressed": not bool(flags & (MPQ_FILE_COMPRESS | MPQ_FILE_IMPLODE | MPQ_FILE_SINGLE_UNIT)),
        }
        if reader.info.format_version != 0:
            errors.append(
                f"MPQ format version {reader.info.format_version} is incompatible with SC 1.16.1 (must be 0)."
            )
        if flags & MPQ_FILE_SINGLE_UNIT:
            errors.append("MPQ_FILE_SINGLE_UNIT flag on scenario.chk is not supported by SC 1.16.1 storm.dll.")
        return mpq_info
    except Exception as exc:
        errors.append(f"MPQ container validation failed: {exc}")
        return None


def validate_chk_map(chk_map: ChkMap, scx_path: Path | None = None) -> dict[str, Any]:
    """Validate strict StarCraft: Brood War 1.16.1 + BWAPI compatibility."""
    errors: list[str] = []
    warnings: list[str] = []

    if chk_map.version not in VALID_1161_VERSIONS:
        errors.append(
            f"Unsupported CHK version {chk_map.version} for StarCraft 1.16.1 "
            f"(expected {CHK_VER_BROODWAR} Brood War; Remastered 206 is rejected by 1.16.1)."
        )
    if any(tag == b"STRx" for tag, _ in chk_map.extra_sections):
        errors.append("Remastered-only `STRx` section detected; StarCraft 1.16.1 requires classic `STR `.")

    if len(chk_map.vcod) != 1040:
        errors.append(f"VCOD section must be 1040 bytes, got {len(chk_map.vcod)}.")
    elif chk_map.vcod != DEFAULT_VCOD_BYTES:
        warnings.append("VCOD differs from standard StarCraft 1.16.1 default verification table.")

    if chk_map.width not in VALID_DIMENSIONS or chk_map.height not in VALID_DIMENSIONS:
        warnings.append(
            f"Non-standard map dimensions {chk_map.width}x{chk_map.height} "
            f"(standard 1.16.1 dimensions: {sorted(VALID_DIMENSIONS)})."
        )
    if chk_map.width <= 0 or chk_map.height <= 0 or chk_map.width > 256 or chk_map.height > 256:
        errors.append(f"Invalid map dimensions {chk_map.width}x{chk_map.height} (must be 1..256).")
    if len(chk_map.mtxm) != chk_map.width * chk_map.height:
        errors.append(f"MTXM tile count {len(chk_map.mtxm)} does not match {chk_map.width}x{chk_map.height}.")

    active_players = [p for p in range(8) if chk_map.ownr[p] in (SLOT_HUMAN, SLOT_COMPUTER)]
    if not active_players:
        errors.append("No active Human or Computer player slots configured in OWNR.")
    start_loc_owners = {u.owner for u in chk_map.units if u.unit_type == START_LOCATION_UNIT_ID}
    for p in active_players:
        if p not in start_loc_owners:
            errors.append(f"Active player {p} is missing a Start Location (unit ID 214).")

    inactive_owners = sorted({u.owner for u in chk_map.units} - set(active_players) - {NEUTRAL_OWNER})
    if inactive_owners:
        warnings.append(f"Units belong to inactive player slots {inactive_owners}, so the game may not create them.")

    if len(chk_map.units) > MAX_UNITS_1161:
        errors.append(f"Unit count {len(chk_map.units)} exceeds StarCraft 1.16.1 engine limit ({MAX_UNITS_1161}).")
    max_x, max_y = chk_map.width * 32, chk_map.height * 32
    oob_units = [u for u in chk_map.units if not (0 <= u.x < max_x and 0 <= u.y < max_y)]
    if oob_units:
        sample = ", ".join(f"{unit_name(u.unit_type)}@({u.x},{u.y})" for u in oob_units[:3])
        errors.append(f"{len(oob_units)} unit(s) out of map bounds ({max_x}x{max_y}): {sample}")

    try:
        str_bytes = chk_map.strings.to_bytes()
        if len(str_bytes) > MAX_STRINGS_BYTES:
            errors.append(f"STR section size {len(str_bytes)} exceeds 65535-byte 1.16.1 limit.")
    except ValueError as exc:
        errors.append(str(exc))

    mpq_info = _validate_mpq_container(scx_path, errors) if scx_path is not None and scx_path.exists() else None

    return {
        "valid": len(errors) == 0,
        "errors": errors,
        "warnings": warnings,
        "summary": {
            "version": chk_map.version,
            "dimensions": f"{chk_map.width}x{chk_map.height}",
            "tileset": chk_map.tileset,
            "active_players": active_players,
            "unit_count": len(chk_map.units),
            "trigger_count": len(chk_map.triggers),
            "location_count": len(chk_map.list_named_locations()),
        },
        "mpq": mpq_info,
        "ecgberht_scenario_detector": predict_ecgberht_scenario_detector(chk_map),
        "openbw_compatibility": assess_openbw_compatibility(chk_map, has_1161_errors=len(errors) > 0),
    }
