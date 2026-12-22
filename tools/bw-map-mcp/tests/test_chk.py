from __future__ import annotations

import struct

import pytest

from bw_map_mcp.chk import (
    ANYWHERE_LOCATION_ID,
    CHK_VER_BROODWAR,
    DEFAULT_VCOD_BYTES,
    LOCATION_STRUCT,
    UNIT_STRUCT,
    ChkMap,
    PlacedUnit,
    StringTable,
    TechRestrictions,
    Trigger,
    TriggerAction,
    TriggerCondition,
    UpgradeRestrictions,
    _read_chk_sections,
    parse_chk,
    serialize_chk,
)


def test_chk_binary_struct_sizes_match_broodwar_1161_spec() -> None:
    assert len(DEFAULT_VCOD_BYTES) == 1040
    assert UNIT_STRUCT.size == 36
    assert LOCATION_STRUCT.size == 20
    assert len(Trigger().to_bytes()) == 2400
    assert len(UpgradeRestrictions().to_bytes()) == 2318
    assert len(TechRestrictions().to_bytes()) == 1672


def test_string_table_roundtrip_offset_zero_legacy_encoding_and_overflow() -> None:
    st = StringTable()
    s1 = st.add("Ecgberht Test")
    s2 = st.add("Anywhere")
    s3 = st.add("Ecgberht Test")
    assert s1 == 1
    assert s2 == 2
    assert s3 == 1

    # Raw legacy STR with offset 0 slot (must decode to "", NOT header bytes) and latin-1 byte 0xE9
    raw_custom = struct.pack("<H2H", 2, 0, 6) + b"Caf\xe9\x00"
    parsed = StringTable.from_bytes(raw_custom)
    assert parsed.get(1) == ""
    assert parsed.get(2) == "Café"
    # Round-trip preserves single-byte latin-1
    reparsed = StringTable.from_bytes(parsed.to_bytes())
    assert reparsed.get(2) == "Café"

    # Overflow past 65535 bytes raises ValueError
    big = StringTable()
    for i in range(80):
        big.add(f"S{i}_" + "X" * 900)
    with pytest.raises(ValueError, match="65535"):
        big.to_bytes()


def test_chk_lossless_roundtrip_non_mutating_and_strips_strx() -> None:
    chk = ChkMap(width=64, height=64, tileset=1, version=CHK_VER_BROODWAR)
    chk.set_name_and_description("Unit Test Map", "Roundtrip check")
    chk.units.append(PlacedUnit(class_id=1, x=320, y=480, unit_type=0, owner=0, hp_percent=85))
    chk.units.append(PlacedUnit(class_id=2, x=320, y=480, unit_type=214, owner=0))
    loc_id = chk.add_location("SpawnA", 64, 64, 256, 256)
    chk.pupx.set_player_upgrade(player=0, upgrade_id=16, start_level=1)
    chk.ptex.set_player_tech(player=0, tech_id=0, researched=True)
    chk.triggers.append(
        Trigger(
            conditions=[TriggerCondition(condition_type=22)],
            actions=[TriggerAction(action_type=1)],
            owners=[1] + [0] * 26,
        )
    )
    chk.extra_sections.append((b"THG2", b"\x01\x02\x03\x04"))
    chk.extra_sections.append((b"STRx", b"\x99\x99"))

    strings_before = chk.strings.strings
    forces_before = list(chk.forces.force_string_ids)

    blob = serialize_chk(chk)

    # Serialization must NOT mutate caller's ChkMap
    assert chk.strings.strings == strings_before
    assert chk.forces.force_string_ids == forces_before

    parsed = parse_chk(blob)
    assert parsed.width == 64
    assert parsed.height == 64
    assert parsed.tileset == 1
    assert parsed.version == CHK_VER_BROODWAR
    assert parsed.vcod == DEFAULT_VCOD_BYTES
    assert parsed.strings.get(parsed.name_string_id) == "Unit Test Map"
    assert parsed.strings.get(parsed.description_string_id) == "Roundtrip check"
    assert len(parsed.units) == 2
    assert parsed.units[0].hp_percent == 85
    assert parsed.find_location_id("SpawnA") == loc_id
    assert parsed.find_location_id("Anywhere") == ANYWHERE_LOCATION_ID
    assert parsed.pupx.player_start[0][16] == 1
    assert parsed.ptex.player_researched[0][0] == 1
    assert len(parsed.triggers) == 1
    assert b"THG2" in [tag for tag, _ in parsed.extra_sections]
    assert b"STRx" not in [tag for tag, _ in parsed.extra_sections]
    assert b"STR " in blob and b"STRx" not in blob


def test_serialize_chk_adds_sections_required_by_openbw() -> None:
    sections = _read_chk_sections(serialize_chk(ChkMap(width=64, height=64)))
    sizes = {tag: len(payload) for tag, payload in sections}
    expected = {b"THG2": 0, b"MASK": 64 * 64, b"UNIx": 4168, b"UPGx": 794, b"TECx": 396, b"PUNI": 5700, b"UPRP": 1280}
    assert expected.items() <= sizes.items()
    assert b"TRIG" in sizes


def test_string_table_keeps_bytes_that_look_like_utf8() -> None:
    raw = struct.pack("<HH", 1, 4) + b"\xc3\xa9\x00"
    assert StringTable.from_bytes(raw).to_bytes() == raw


def test_parse_chk_rejects_truncated_and_oversized_dim_bombs() -> None:
    # Truncated section payload
    with pytest.raises(ValueError, match="Truncated CHK section"):
        parse_chk(b"UNIT" + struct.pack("<I", 500) + b"\x00" * 10)

    # Oversized DIM (65535 x 65535 OOM bomb)
    bomb = b"DIM " + struct.pack("<IHH", 4, 65535, 65535)
    with pytest.raises(ValueError, match="Invalid CHK DIM"):
        parse_chk(bomb)

    # Zero DIM
    zero_dim = b"DIM " + struct.pack("<IHH", 4, 0, 64)
    with pytest.raises(ValueError, match="Invalid CHK DIM"):
        parse_chk(zero_dim)
