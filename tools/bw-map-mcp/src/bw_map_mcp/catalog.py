from __future__ import annotations

import re
from dataclasses import dataclass

from .chk import (
    RACE_INACTIVE,
    RACE_INDEPENDENT,
    RACE_NEUTRAL,
    RACE_PROTOSS,
    RACE_RANDOM,
    RACE_TERRAN,
    RACE_USER_SELECTABLE,
    RACE_ZERG,
    SLOT_COMPUTER,
    SLOT_HUMAN,
    SLOT_INACTIVE,
    SLOT_NEUTRAL,
    SLOT_RESCUE_PASSIVE,
    SLOT_UNUSED,
)


def _norm(name: str) -> str:
    return re.sub(r"[^a-z0-9]+", "_", name.strip().lower()).strip("_")


# ---------------------------------------------------------------------------
# Tilesets and verified 1.16.1 tile palettes
# ---------------------------------------------------------------------------


@dataclass(frozen=True)
class TilesetPalette:
    tileset_id: int
    name: str
    low_ground: int  # Walkable + buildable low terrain
    high_ground: int  # Walkable + buildable elevated terrain
    ramp: int  # Walkable elevation transition tile
    unwalkable: int  # Unwalkable void / deep water (blocks ground, allows air)
    unbuildable: int  # Walkable but unbuildable (e.g. mud / catwalk / rough dirt)


TILESETS: dict[int, TilesetPalette] = {
    0: TilesetPalette(
        tileset_id=0,
        name="Badlands",
        low_ground=0x0020,  # Dirt
        high_ground=0x0040,  # High Dirt
        ramp=0x0020,  # Walkable low/mid connector
        unwalkable=0x0060,  # Water
        unbuildable=0x00C0,
    ),
    1: TilesetPalette(
        tileset_id=1,
        name="Space Platform",
        low_ground=0x00E0,  # Low Platform
        high_ground=0x0080,  # High Platform
        ramp=0x0040,  # Platform
        unwalkable=0x0020,  # Space (void)
        unbuildable=0x0120,
    ),
    2: TilesetPalette(
        tileset_id=2,
        name="Installation",
        low_ground=0x0020,  # The game allows no buildings on this tileset
        high_ground=0x0060,
        ramp=0x0020,
        unwalkable=0x00C0,
        unbuildable=0x0030,
    ),
    3: TilesetPalette(
        tileset_id=3,
        name="Ashworld",
        low_ground=0x0020,
        high_ground=0x0060,
        ramp=0x0020,
        unwalkable=0x00E0,
        unbuildable=0x0040,
    ),
    4: TilesetPalette(
        tileset_id=4,
        name="Jungle",
        low_ground=0x0020,
        high_ground=0x0040,
        ramp=0x0020,
        unwalkable=0x0060,
        unbuildable=0x00A0,
    ),
    5: TilesetPalette(
        tileset_id=5,
        name="Desert",
        low_ground=0x0020,
        high_ground=0x0040,
        ramp=0x0020,
        unwalkable=0x0060,
        unbuildable=0x00A0,
    ),
    6: TilesetPalette(
        tileset_id=6,
        name="Arctic",
        low_ground=0x0020,
        high_ground=0x0040,
        ramp=0x0020,
        unwalkable=0x00C0,
        unbuildable=0x0060,
    ),
    7: TilesetPalette(
        tileset_id=7,
        name="Twilight",
        low_ground=0x0020,
        high_ground=0x0040,
        ramp=0x0020,
        unwalkable=0x0060,
        unbuildable=0x00A0,
    ),
}

_TILESET_BY_NAME: dict[str, int] = {_norm(p.name): p.tileset_id for p in TILESETS.values()}
_TILESET_BY_NAME.update({"platform": 1, "space": 1, "ice": 6, "ash": 3})


def _is_strict_int(value: object) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def resolve_tileset(value: str | int) -> TilesetPalette:
    if _is_strict_int(value):
        assert isinstance(value, int)
        if value in TILESETS:
            return TILESETS[value]
        raise ValueError(f"Unknown tileset ID: {value} (valid 0..7)")
    key = _norm(str(value))
    if key.isdigit() and int(key) in TILESETS:
        return TILESETS[int(key)]
    if key in _TILESET_BY_NAME:
        return TILESETS[_TILESET_BY_NAME[key]]
    raise ValueError(f"Unknown tileset {value!r}. Valid: {[p.name for p in TILESETS.values()]}")


# ---------------------------------------------------------------------------
# Units & Buildings (Brood War 1.16.1 IDs, verified against Chkdraft sc.h)
# ---------------------------------------------------------------------------

UNIT_NAMES: dict[int, str] = {
    0: "Terran Marine",
    1: "Terran Ghost",
    2: "Terran Vulture",
    3: "Terran Goliath",
    5: "Terran Siege Tank (Tank Mode)",
    7: "Terran SCV",
    8: "Terran Wraith",
    9: "Terran Science Vessel",
    11: "Terran Dropship",
    12: "Terran Battlecruiser",
    13: "Spider Mine",
    14: "Nuclear Missile",
    15: "Terran Civilian",
    30: "Terran Siege Tank (Siege Mode)",
    32: "Terran Firebat",
    34: "Terran Medic",
    35: "Zerg Larva",
    36: "Zerg Egg",
    37: "Zerg Zergling",
    38: "Zerg Hydralisk",
    39: "Zerg Ultralisk",
    40: "Zerg Broodling",
    41: "Zerg Drone",
    42: "Zerg Overlord",
    43: "Zerg Mutalisk",
    44: "Zerg Guardian",
    45: "Zerg Queen",
    46: "Zerg Defiler",
    47: "Zerg Scourge",
    50: "Infested Terran",
    58: "Terran Valkyrie",
    60: "Protoss Corsair",
    61: "Protoss Dark Templar",
    62: "Zerg Devourer",
    63: "Protoss Dark Archon",
    64: "Protoss Probe",
    65: "Protoss Zealot",
    66: "Protoss Dragoon",
    67: "Protoss High Templar",
    68: "Protoss Archon",
    69: "Protoss Shuttle",
    70: "Protoss Scout",
    71: "Protoss Arbiter",
    72: "Protoss Carrier",
    73: "Protoss Interceptor",
    83: "Protoss Reaver",
    84: "Protoss Observer",
    85: "Protoss Scarab",
    101: "Map Revealer",
    103: "Zerg Lurker",
    # Terran Buildings
    106: "Terran Command Center",
    107: "Terran Comsat Station",
    108: "Terran Nuclear Silo",
    109: "Terran Supply Depot",
    110: "Terran Refinery",
    111: "Terran Barracks",
    112: "Terran Academy",
    113: "Terran Factory",
    114: "Terran Starport",
    115: "Terran Control Tower",
    116: "Terran Science Facility",
    117: "Terran Covert Ops",
    118: "Terran Physics Lab",
    120: "Terran Machine Shop",
    122: "Terran Engineering Bay",
    123: "Terran Armory",
    124: "Terran Missile Turret",
    125: "Terran Bunker",
    # Zerg Buildings
    131: "Zerg Hatchery",
    132: "Zerg Lair",
    133: "Zerg Hive",
    134: "Zerg Nydus Canal",
    135: "Zerg Hydralisk Den",
    136: "Zerg Defiler Mound",
    137: "Zerg Greater Spire",
    138: "Zerg Queen's Nest",
    139: "Zerg Evolution Chamber",
    140: "Zerg Ultralisk Cavern",
    141: "Zerg Spire",
    142: "Zerg Spawning Pool",
    143: "Zerg Creep Colony",
    144: "Zerg Spore Colony",
    146: "Zerg Sunken Colony",
    149: "Zerg Extractor",
    # Protoss Buildings
    154: "Protoss Nexus",
    155: "Protoss Robotics Facility",
    156: "Protoss Pylon",
    157: "Protoss Assimilator",
    159: "Protoss Observatory",
    160: "Protoss Gateway",
    162: "Protoss Photon Cannon",
    163: "Protoss Citadel of Adun",
    164: "Protoss Cybernetics Core",
    165: "Protoss Templar Archives",
    166: "Protoss Forge",
    167: "Protoss Stargate",
    169: "Protoss Fleet Beacon",
    170: "Protoss Arbiter Tribunal",
    171: "Protoss Robotics Support Bay",
    172: "Protoss Shield Battery",
    # Resources & Special
    176: "Mineral Field (Type 1)",
    177: "Mineral Field (Type 2)",
    178: "Mineral Field (Type 3)",
    188: "Vespene Geyser",
    214: "Start Location",
    # Trigger pseudo-units
    229: "Any Unit",
    230: "Men",
    231: "Buildings",
    232: "Factories",
}

UNIT_ALIASES: dict[str, int] = {
    "marine": 0,
    "marines": 0,
    "ghost": 1,
    "vulture": 2,
    "vultures": 2,
    "goliath": 3,
    "goliaths": 3,
    "tank": 5,
    "siege_tank": 5,
    "siege_tank_tank_mode": 5,
    "terran_siege_tank": 5,
    "scv": 7,
    "scvs": 7,
    "wraith": 8,
    "wraiths": 8,
    "vessel": 9,
    "science_vessel": 9,
    "dropship": 11,
    "dropships": 11,
    "bc": 12,
    "battlecruiser": 12,
    "mine": 13,
    "spider_mine": 13,
    "siege_tank_siege_mode": 30,
    "sieged_tank": 30,
    "siegemode_tank": 30,
    "firebat": 32,
    "firebats": 32,
    "medic": 34,
    "medics": 34,
    "larva": 35,
    "egg": 36,
    "ling": 37,
    "lings": 37,
    "zergling": 37,
    "zerglings": 37,
    "hydra": 38,
    "hydras": 38,
    "hydralisk": 38,
    "hydralisks": 38,
    "ultra": 39,
    "ultralisk": 39,
    "drone": 41,
    "drones": 41,
    "overlord": 42,
    "ov": 42,
    "muta": 43,
    "mutas": 43,
    "mutalisk": 43,
    "mutalisks": 43,
    "guardian": 44,
    "queen": 45,
    "defiler": 46,
    "scourge": 47,
    "valkyrie": 58,
    "corsair": 60,
    "dt": 61,
    "dts": 61,
    "dark_templar": 61,
    "devourer": 62,
    "dark_archon": 63,
    "probe": 64,
    "probes": 64,
    "zealot": 65,
    "zealots": 65,
    "lot": 65,
    "dragoon": 66,
    "dragoons": 66,
    "goon": 66,
    "ht": 67,
    "high_templar": 67,
    "archon": 68,
    "shuttle": 69,
    "scout": 70,
    "arbiter": 71,
    "carrier": 72,
    "interceptor": 73,
    "reaver": 83,
    "obs": 84,
    "observer": 84,
    "map_revealer": 101,
    "revealer": 101,
    "lurker": 103,
    "lurkers": 103,
    # Buildings
    "cc": 106,
    "command_center": 106,
    "comsat": 107,
    "comsat_station": 107,
    "depot": 109,
    "supply_depot": 109,
    "refinery": 110,
    "rax": 111,
    "barracks": 111,
    "academy": 112,
    "fac": 113,
    "factory": 113,
    "starport": 114,
    "control_tower": 115,
    "science_facility": 116,
    "machine_shop": 120,
    "ebay": 122,
    "engineering_bay": 122,
    "armory": 123,
    "turret": 124,
    "missile_turret": 124,
    "bunker": 125,
    "hatch": 131,
    "hatchery": 131,
    "lair": 132,
    "hive": 133,
    "hydralisk_den": 135,
    "spire": 141,
    "pool": 142,
    "spawning_pool": 142,
    "creep_colony": 143,
    "spore": 144,
    "spore_colony": 144,
    "sunken": 146,
    "sunken_colony": 146,
    "extractor": 149,
    "nexus": 154,
    "robo": 155,
    "robotics_facility": 155,
    "pylon": 156,
    "assimilator": 157,
    "observatory": 159,
    "gate": 160,
    "gateway": 160,
    "cannon": 162,
    "photon_cannon": 162,
    "citadel": 163,
    "cyber_core": 164,
    "cybernetics_core": 164,
    "templar_archives": 165,
    "forge": 166,
    "stargate": 167,
    "shield_battery": 172,
    # Resources & special
    "mineral": 176,
    "minerals": 176,
    "mineral_field": 176,
    "mineral_field_1": 176,
    "mineral_field_2": 177,
    "mineral_field_3": 178,
    "geyser": 188,
    "vespene_geyser": 188,
    "start_location": 214,
    "start": 214,
    "any_unit": 229,
    "any": 229,
    "men": 230,
    "buildings": 231,
    "factories": 232,
}

_UNIT_LOOKUP: dict[str, int] = {_norm(name): uid for uid, name in UNIT_NAMES.items()}
_UNIT_LOOKUP.update(UNIT_ALIASES)

RESOURCE_UNIT_IDS: frozenset[int] = frozenset({176, 177, 178, 188})
START_LOCATION_UNIT_ID = 214
MAP_REVEALER_UNIT_ID = 101

BUILDING_UNIT_IDS: frozenset[int] = frozenset(range(106, 176))

# Width and height in build tiles of units that sit on the build grid
TILE_SIZES: dict[int, tuple[int, int]] = {
    **dict.fromkeys((107, 108, 115, 117, 118, 120, 124, 134, 137, 141, 143, 144, 146, 156, 162), (2, 2)),
    **dict.fromkeys((109, 112, 123, 125, 135, 138, 139, 140, 142), (3, 2)),
    **dict.fromkeys((155, 159, 163, 164, 165, 166, 169, 170, 171, 172), (3, 2)),
    **dict.fromkeys((106, 111, 113, 114, 116, 122, 130, 131, 132, 133, 154, 160, 167, 214), (4, 3)),
    **dict.fromkeys((110, 136, 149, 157, 188), (4, 2)),
    **dict.fromkeys((176, 177, 178), (2, 1)),
}


def resolve_unit_id(value: str | int) -> int:
    if _is_strict_int(value):
        assert isinstance(value, int)
        if 0 <= value <= 232:
            return value
        raise ValueError(f"Unit ID out of range (0..232): {value}")
    key = _norm(str(value))
    if key.isdigit():
        return resolve_unit_id(int(key))
    if key in _UNIT_LOOKUP:
        return _UNIT_LOOKUP[key]
    raise ValueError(f"Unknown unit name {value!r}")


def unit_name(unit_id: int) -> str:
    return UNIT_NAMES.get(unit_id, f"Unit#{unit_id}")


# ---------------------------------------------------------------------------
# Upgrades (`PUPx`, 0..60) & Techs (`PTEx`, 0..43)
# ---------------------------------------------------------------------------

UPGRADE_NAMES: dict[int, str] = {
    0: "Terran Infantry Armor",
    1: "Terran Vehicle Plating",
    2: "Terran Ship Plating",
    3: "Zerg Carapace",
    4: "Zerg Flyer Carapace",
    5: "Protoss Armor",
    6: "Protoss Plating",
    7: "Terran Infantry Weapons",
    8: "Terran Vehicle Weapons",
    9: "Terran Ship Weapons",
    10: "Zerg Melee Attacks",
    11: "Zerg Missile Attacks",
    12: "Zerg Flyer Attacks",
    13: "Protoss Ground Weapons",
    14: "Protoss Air Weapons",
    15: "Protoss Plasma Shields",
    16: "U-238 Shells",
    17: "Ion Thrusters",
    19: "Titan Reactor",
    20: "Ocular Implants",
    21: "Moebius Reactor",
    22: "Apollo Reactor",
    23: "Colossus Reactor",
    24: "Ventral Sacs",
    25: "Antennae",
    26: "Pneumatized Carapace",
    27: "Metabolic Boost",
    28: "Adrenal Glands",
    29: "Muscular Augments",
    30: "Grooved Spines",
    31: "Gamete Meiosis",
    32: "Metasynaptic Node",
    33: "Singularity Charge",
    34: "Leg Enhancements",
    35: "Scarab Damage",
    36: "Reaver Capacity",
    37: "Gravitic Drive",
    38: "Sensor Array",
    39: "Gravitic Boosters",
    40: "Khaydarin Amulet",
    41: "Apial Sensors",
    42: "Gravitic Thrusters",
    43: "Carrier Capacity",
    44: "Khaydarin Core",
    47: "Argus Jewel",
    49: "Argus Talisman",
    51: "Caduceus Reactor",
    52: "Chitinous Plating",
    53: "Anabolic Synthesis",
    54: "Charon Boosters",
}

UPGRADE_ALIASES: dict[str, int] = {
    "u238": 16,
    "u_238": 16,
    "marine_range": 16,
    "vulture_speed": 17,
    "speed_vultures": 17,
    "zergling_speed": 27,
    "ling_speed": 27,
    "cracklings": 28,
    "hydra_speed": 29,
    "hydra_range": 30,
    "dragoon_range": 33,
    "goon_range": 33,
    "zealot_speed": 34,
    "zealot_legs": 34,
    "shuttle_speed": 37,
    "obs_speed": 39,
    "goliath_range": 54,
    "charon": 54,
    "infantry_weapons": 7,
    "infantry_armor": 0,
    "vehicle_weapons": 8,
    "vehicle_plating": 1,
    "ship_weapons": 9,
    "ship_plating": 2,
    "zerg_melee": 10,
    "zerg_missile": 11,
    "zerg_carapace": 3,
    "protoss_ground_weapons": 13,
    "protoss_armor": 5,
    "protoss_shields": 15,
}

_UPGRADE_LOOKUP: dict[str, int] = {_norm(n): i for i, n in UPGRADE_NAMES.items()}
_UPGRADE_LOOKUP.update(UPGRADE_ALIASES)

TECH_NAMES: dict[int, str] = {
    0: "Stim Packs",
    1: "Lockdown",
    2: "EMP Shockwave",
    3: "Spider Mines",
    4: "Scanner Sweep",
    5: "Tank Siege Mode",
    6: "Defensive Matrix",
    7: "Irradiate",
    8: "Yamato Gun",
    9: "Cloaking Field",
    10: "Personnel Cloaking",
    11: "Burrowing",
    12: "Infestation",
    13: "Spawn Broodlings",
    14: "Dark Swarm",
    15: "Plague",
    16: "Consume",
    17: "Ensnare",
    18: "Parasite",
    19: "Psionic Storm",
    20: "Hallucination",
    21: "Recall",
    22: "Stasis Field",
    23: "Archon Warp",
    24: "Restoration",
    25: "Disruption Web",
    27: "Mind Control",
    28: "Dark Archon Meld",
    29: "Feedback",
    30: "Optical Flare",
    31: "Maelstrom",
    32: "Lurker Aspect",
    34: "Healing",
}

TECH_ALIASES: dict[str, int] = {
    "stim": 0,
    "stimpack": 0,
    "stim_pack": 0,
    "emp": 2,
    "mines": 3,
    "siege": 5,
    "siege_mode": 5,
    "yamato": 8,
    "wraith_cloak": 9,
    "cloak": 9,
    "ghost_cloak": 10,
    "burrow": 11,
    "storm": 19,
    "psi_storm": 19,
    "stasis": 22,
    "lurker": 32,
    "lurker_tech": 32,
}

_TECH_LOOKUP: dict[str, int] = {_norm(n): i for i, n in TECH_NAMES.items()}
_TECH_LOOKUP.update(TECH_ALIASES)


def resolve_upgrade_id(value: str | int) -> int:
    if _is_strict_int(value):
        assert isinstance(value, int)
        if 0 <= value < 61:
            return value
        raise ValueError(f"Upgrade ID out of range (0..60): {value}")
    key = _norm(str(value))
    if key.isdigit():
        return resolve_upgrade_id(int(key))
    if key in _UPGRADE_LOOKUP:
        return _UPGRADE_LOOKUP[key]
    raise ValueError(f"Unknown upgrade name {value!r}")


def resolve_tech_id(value: str | int) -> int:
    if _is_strict_int(value):
        assert isinstance(value, int)
        if 0 <= value < 44:
            return value
        raise ValueError(f"Tech ID out of range (0..43): {value}")
    key = _norm(str(value))
    if key.isdigit():
        return resolve_tech_id(int(key))
    if key in _TECH_LOOKUP:
        return _TECH_LOOKUP[key]
    raise ValueError(f"Unknown tech name {value!r}")


# ---------------------------------------------------------------------------
# Races, Slot Types, Trigger Player Groups, and AI Scripts
# ---------------------------------------------------------------------------

RACE_MAP: dict[str, int] = {
    "zerg": RACE_ZERG,
    "z": RACE_ZERG,
    "terran": RACE_TERRAN,
    "t": RACE_TERRAN,
    "protoss": RACE_PROTOSS,
    "p": RACE_PROTOSS,
    "independent": RACE_INDEPENDENT,
    "neutral": RACE_NEUTRAL,
    "user_selectable": RACE_USER_SELECTABLE,
    "selectable": RACE_USER_SELECTABLE,
    "random": RACE_RANDOM,
    "r": RACE_RANDOM,
    "inactive": RACE_INACTIVE,
}
RACE_ID_TO_NAME: dict[int, str] = {
    RACE_ZERG: "Zerg",
    RACE_TERRAN: "Terran",
    RACE_PROTOSS: "Protoss",
    RACE_INDEPENDENT: "Independent",
    RACE_NEUTRAL: "Neutral",
    RACE_USER_SELECTABLE: "User Selectable",
    RACE_RANDOM: "Random",
    RACE_INACTIVE: "Inactive",
}

SLOT_MAP: dict[str, int] = {
    "inactive": SLOT_INACTIVE,
    "rescue_passive": SLOT_RESCUE_PASSIVE,
    "rescuable": SLOT_RESCUE_PASSIVE,
    "unused": SLOT_UNUSED,
    "computer": SLOT_COMPUTER,
    "ai": SLOT_COMPUTER,
    "human": SLOT_HUMAN,
    "player": SLOT_HUMAN,
    "neutral": SLOT_NEUTRAL,
}
SLOT_ID_TO_NAME: dict[int, str] = {
    SLOT_INACTIVE: "Inactive",
    SLOT_RESCUE_PASSIVE: "Rescue Passive",
    SLOT_UNUSED: "Unused",
    SLOT_COMPUTER: "Computer",
    SLOT_HUMAN: "Human",
    SLOT_NEUTRAL: "Neutral",
}


def resolve_race(value: str | int) -> int:
    if _is_strict_int(value):
        assert isinstance(value, int)
        if 0 <= value <= 7:
            return value
        raise ValueError(f"Invalid race ID: {value}")
    key = _norm(str(value))
    if key in RACE_MAP:
        return RACE_MAP[key]
    raise ValueError(f"Unknown race {value!r}")


def resolve_slot_type(value: str | int) -> int:
    if _is_strict_int(value):
        assert isinstance(value, int)
        if 0 <= value <= 7:
            return value
        raise ValueError(f"Invalid slot type ID: {value} (valid 0..7)")
    key = _norm(str(value))
    if key in SLOT_MAP:
        return SLOT_MAP[key]
    raise ValueError(f"Unknown slot type {value!r}")


TRIGGER_GROUP_MAP: dict[str, int] = {
    "player_1": 0,
    "p1": 0,
    "player_2": 1,
    "p2": 1,
    "player_3": 2,
    "p3": 2,
    "player_4": 3,
    "p4": 3,
    "player_5": 4,
    "p5": 4,
    "player_6": 5,
    "p6": 5,
    "player_7": 6,
    "p7": 6,
    "player_8": 7,
    "p8": 7,
    "neutral": 11,
    "player_12": 11,
    "current_player": 13,
    "current": 13,
    "foes": 14,
    "allies": 15,
    "neutral_players": 16,
    "all_players": 17,
    "all": 17,
    "force_1": 18,
    "force_2": 19,
    "force_3": 20,
    "force_4": 21,
}


def resolve_trigger_player(value: str | int) -> int:
    if _is_strict_int(value):
        assert isinstance(value, int)
        if 0 <= value <= 26:
            return value
        raise ValueError(f"Trigger player/group ID out of range (0..26): {value}")
    key = _norm(str(value))
    if key.isdigit():
        return resolve_trigger_player(int(key))
    if key in TRIGGER_GROUP_MAP:
        return TRIGGER_GROUP_MAP[key]
    raise ValueError(f"Unknown trigger player/group {value!r}")


AI_SCRIPTS: dict[str, tuple[str, str]] = {
    "terran_custom": ("TMCu", "Terran Custom Level"),
    "zerg_custom": ("ZMCu", "Zerg Custom Level"),
    "protoss_custom": ("PMCu", "Protoss Custom Level"),
    "terran_expansion_custom": ("TMCx", "Terran Expansion Custom Level"),
    "zerg_expansion_custom": ("ZMCx", "Zerg Expansion Custom Level"),
    "protoss_expansion_custom": ("PMCx", "Protoss Expansion Custom Level"),
    "suicide_random": ("Suic", "Send All Units on Random Suicide Missions"),
    "suicide_strategic": ("SuiR", "Send All Units on Strategic Suicide Missions"),
    "shared_vision_p1": ("Vi0+", "Turn ON Shared Vision for Player 1"),
    "shared_vision_p2": ("Vi1+", "Turn ON Shared Vision for Player 2"),
    "shared_vision_p3": ("Vi2+", "Turn ON Shared Vision for Player 3"),
    "shared_vision_p4": ("Vi3+", "Turn ON Shared Vision for Player 4"),
}


def resolve_ai_script_code(value: str) -> bytes:
    """Resolve friendly AI script alias or raw 4-char script code into 4 ASCII bytes."""
    raw = value.strip()
    if len(raw) == 4 and raw.isascii():
        return raw.encode("ascii")
    key = _norm(raw)
    if key in AI_SCRIPTS:
        return AI_SCRIPTS[key][0].encode("ascii")
    for _alias, (code, label) in AI_SCRIPTS.items():
        if _norm(label) == key:
            return code.encode("ascii")
    raise ValueError(f"Unknown AI script {value!r}. Valid aliases: {sorted(AI_SCRIPTS.keys())} or a 4-char code.")


def query_catalog(category: str = "all", search: str | None = None, limit: int = 80) -> dict[str, object]:
    """Query the StarCraft: Brood War 1.16.1 catalog for MCP discovery."""
    cat = _norm(category) or "all"
    needle = search.strip().lower() if search else ""
    safe_limit = max(0, min(500, int(limit)))

    def _matches(text: str) -> bool:
        return not needle or needle in text.lower()

    out: dict[str, object] = {}
    if cat in ("all", "units"):
        out["units"] = [
            {"id": uid, "name": name} for uid, name in sorted(UNIT_NAMES.items()) if _matches(f"{uid} {name}")
        ][:safe_limit]
    if cat in ("all", "upgrades"):
        out["upgrades"] = [
            {"id": uid, "name": name} for uid, name in sorted(UPGRADE_NAMES.items()) if _matches(f"{uid} {name}")
        ][:safe_limit]
    if cat in ("all", "techs"):
        out["techs"] = [
            {"id": tid, "name": name} for tid, name in sorted(TECH_NAMES.items()) if _matches(f"{tid} {name}")
        ][:safe_limit]
    if cat in ("all", "tilesets"):
        out["tilesets"] = [
            {
                "id": p.tileset_id,
                "name": p.name,
                "low_ground_tile": f"0x{p.low_ground:04X}",
                "high_ground_tile": f"0x{p.high_ground:04X}",
                "unwalkable_tile": f"0x{p.unwalkable:04X}",
            }
            for p in TILESETS.values()
            if _matches(p.name)
        ][:safe_limit]
    if cat in ("all", "ai_scripts"):
        out["ai_scripts"] = [
            {"alias": alias, "code": code, "label": label}
            for alias, (code, label) in sorted(AI_SCRIPTS.items())
            if _matches(f"{alias} {code} {label}")
        ][:safe_limit]
    if cat in ("all", "presets"):
        from .presets import PRESET_DESCRIPTIONS

        out["presets"] = [
            {"name": name, "description": desc}
            for name, desc in sorted(PRESET_DESCRIPTIONS.items())
            if _matches(f"{name} {desc}")
        ][:safe_limit]
    return out
