from __future__ import annotations

import struct
from dataclasses import dataclass, field

# Canonical StarCraft: Brood War 1.16.1 Verification Code (VCOD)
# 256 u32 seedValues (1024 bytes) + 16 u8 opCodes (16 bytes) = 1040 bytes
# Verified against Chkdraft (MappingCoreLib/chk.h)
DEFAULT_VCOD_SEEDS: tuple[int, ...] = (
    0x77CA1934,
    0x7168DC99,
    0xC3BF600A,
    0xA775E7A7,
    0xA67D291F,
    0xBB3AB0D7,
    0xED2431CC,
    0x0B134C17,
    0xB7A22065,
    0x6B18BD91,
    0xDD5DC38D,
    0x37D57AE2,
    0xD46459F6,
    0x0F129A63,
    0x462E5C43,
    0x2AF874E3,
    0x06376A08,
    0x3BD6F637,
    0x1663940E,
    0xEC5C6745,
    0xB7F77BD7,
    0x9ED4FC1A,
    0x8C3FFA73,
    0x0FE1C02E,
    0x070974D1,
    0xD764E395,
    0x74681675,
    0xDA4FA799,
    0x1F1820D5,
    0xBEA0E6E7,
    0x1FE3B6A6,
    0x70EF0CCA,
    0x311AD531,
    0x3524B84D,
    0x7DC7F8E3,
    0xDE581AE1,
    0x432705F4,
    0x07DBACBA,
    0x0ABE69DC,
    0x49EC8FA8,
    0x3F1658D7,
    0x8AC1DBE5,
    0x05C0CF41,
    0x721CCA9D,
    0xA55FB1A2,
    0x9B7023C4,
    0x14E10484,
    0xDA907B80,
    0x0669DBFA,
    0x400FF3A3,
    0xD4CEF3BE,
    0xD7CBC9E3,
    0x3401405A,
    0xF81468F2,
    0x1AC58E38,
    0x4B3DD6FE,
    0xFA050553,
    0x8E451034,
    0xFE6991DD,
    0xF0EEE0AF,
    0xDD7E48F3,
    0x75DCAD9F,
    0xE5AC7A62,
    0x67621B31,
    0x4D36CD20,
    0x742198E0,
    0x717909FB,
    0x7FCD6736,
    0x3CD65F77,
    0xC6A6A2A2,
    0x6ACEE31A,
    0x6CA9CD4E,
    0x3B9DBA86,
    0xFD76F4B5,
    0xBCF044F8,
    0x296EE92E,
    0x6B2F2523,
    0x4427AB08,
    0x99CC127A,
    0x75F2DCED,
    0x7E383CC5,
    0xC51B1CF7,
    0x65942DD1,
    0xDD48C906,
    0xAC2D32BE,
    0x8132C9B5,
    0x34D84A66,
    0xDF153F35,
    0xB6EBEEB2,
    0x964DF604,
    0x9C944235,
    0x61D38A62,
    0x6F7BA852,
    0xF4FC61DC,
    0xFE2D146C,
    0x0AA4EA99,
    0x13FED9E8,
    0x594448D0,
    0xE3F36680,
    0x198DD934,
    0xFE63D716,
    0x3A7E1830,
    0xB10F8D9B,
    0x8CF5F012,
    0xDB58780A,
    0x8CB8633E,
    0x8EF3AA3A,
    0x2E1A8A37,
    0xEFF9315C,
    0x7EE36DE3,
    0x133EBD9B,
    0xB9C044C6,
    0x90DA3ABC,
    0x74B0ADA4,
    0x892757F8,
    0x373FE647,
    0x5A7942E4,
    0xEE8D43DF,
    0xE8490AB4,
    0x1A88C33C,
    0x766B0188,
    0xA3FDC38A,
    0x564E7A16,
    0xBACB7FA7,
    0xEC1C5E02,
    0x76C9B9B0,
    0x39B1821E,
    0xC557C93E,
    0x4C382419,
    0xB8542F5D,
    0x8E575D6F,
    0x520AA130,
    0x5E71186D,
    0x59C30613,
    0x623EDC1F,
    0xEBB5DADC,
    0xF995911B,
    0xDAD591A7,
    0x6BCE5333,
    0x017000F5,
    0xE8EED87F,
    0xCEF10AC0,
    0xD3B6EB63,
    0xA5CCEF78,
    0xA4BC5DAA,
    0xD2F2AB96,
    0x9AEAFF61,
    0xA2ED6AA8,
    0x61ED3EBD,
    0x9282C139,
    0xB1233616,
    0xE524A0B0,
    0xAAA79B05,
    0x339B120D,
    0xDA209283,
    0xFCECB025,
    0x2338D024,
    0x74F295FC,
    0x19E57380,
    0x447D5097,
    0xDB449345,
    0x691DADA2,
    0xE7EE1444,
    0xFF877F2C,
    0xF1329E38,
    0xDA29BC4D,
    0xFE262742,
    0xA92BD2C1,
    0x0E7A42F6,
    0xD17CE8CB,
    0x56EC5B0F,
    0x3161B769,
    0x25F96DB4,
    0x6D793440,
    0x0BA753FA,
    0xCE82A4FA,
    0x614945C3,
    0x8F2C450D,
    0xF7604928,
    0x1EC97DF3,
    0xC189D00F,
    0xD3F85226,
    0x14358F4D,
    0x0B5F9DBA,
    0x004AA907,
    0x2F2622F7,
    0x1FFB673E,
    0xC6119CA1,
    0x665D4F69,
    0x90153458,
    0x4654E56C,
    0xD6635FAF,
    0xDF950C8A,
    0xAFE40DBD,
    0x4C4040BF,
    0x7151F6A3,
    0xF826ED29,
    0xD5222885,
    0xFACFBEBF,
    0x517FC528,
    0x076306B8,
    0x298FBDEC,
    0x717E55FA,
    0x6632401A,
    0x9DDED4E8,
    0x93FC5ED4,
    0x3BD53D7A,
    0x802E75CD,
    0x87744F0A,
    0xEA8FCC1B,
    0x7CDBA99A,
    0xEFE55316,
    0x6EC178AB,
    0x5A8972A4,
    0x50702C98,
    0x1FDFA1FB,
    0x44D9B76B,
    0x56828007,
    0x83C0BFFD,
    0x5BD0490E,
    0x0E6A681E,
    0x2F0BC29A,
    0xE1A0438E,
    0xB2F60C99,
    0x5E1C7AE0,
    0x45A0C82C,
    0x88E90B3C,
    0xC696B9AC,
    0x2A83AE74,
    0x65FA13BB,
    0xA61F4FEB,
    0xE18A8AB0,
    0xB9B8E981,
    0x4E1555D5,
    0x9BADF245,
    0x7E35C23E,
    0x722E925F,
    0x23685BB6,
    0x0E45C66E,
    0xD4873BE9,
    0xE3C041F4,
    0xBE4405A8,
    0x138A0FE4,
    0xF437C41A,
    0xEF55405A,
    0x4B1D799D,
    0x9C3A794A,
    0xCC378576,
    0xB60F3D82,
    0x7E93A660,
    0xC4C25CBD,
    0x907FC772,
    0x10961B4D,
    0x68680513,
    0xFF7BC035,
    0x2A438546,
)
DEFAULT_VCOD_OPCODES: tuple[int, ...] = (1, 4, 5, 6, 2, 1, 5, 2, 0, 3, 7, 7, 5, 4, 6, 3)
DEFAULT_VCOD_BYTES: bytes = struct.pack("<256I16B", *DEFAULT_VCOD_SEEDS, *DEFAULT_VCOD_OPCODES)

CHK_TYPE_RAWB = b"RAWB"
CHK_VER_BROODWAR = 205
CHK_IVER_CURRENT = 10
CHK_IVE2_CURRENT = 11

MAX_MAP_DIM_TILES = 256
MAX_DECODED_STRINGS_BYTES = 1024 * 1024  # 1 MiB DoS cap when parsing untrusted STR sections

NUM_PLAYERS = 12
NUM_ACTIVE_PLAYERS = 8
NUM_BW_UPGRADES = 61
NUM_BW_TECHS = 44
NUM_BW_LOCATIONS = 255
ANYWHERE_LOCATION_ID = 64  # 1-based location ID (index 63)

DEFAULT_PUPX_MAX_LEVELS: tuple[int, ...] = (
    3,
    3,
    3,
    3,
    3,
    3,
    3,
    3,
    3,
    3,
    3,
    3,
    3,
    3,
    3,
    3,
    1,
    1,
    0,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    1,
    0,
    0,
    1,
    0,
    1,
    0,
    1,
    1,
    1,
    1,
    0,
    0,
    0,
    0,
    0,
    0,
)

DEFAULT_PTEX_RESEARCHED: tuple[int, ...] = (
    0,
    0,
    0,
    0,
    1,
    0,
    1,
    0,
    0,
    0,
    0,
    0,
    1,
    0,
    1,
    0,
    0,
    0,
    1,
    0,
    0,
    0,
    0,
    1,
    0,
    0,
    0,
    0,
    1,
    1,
    0,
    0,
    0,
    1,
    1,
    0,
    0,
    0,
    0,
    0,
    0,
    0,
    0,
    0,
)

UNIT_STRUCT = struct.Struct("<IHHHHHHBBBBIHHII")
LOCATION_STRUCT = struct.Struct("<IIIIHH")
CONDITION_STRUCT = struct.Struct("<IIIHBBBBH")
ACTION_STRUCT = struct.Struct("<IIIIIIHBBBBH")
FORCE_STRUCT = struct.Struct("<8B4H4B")

UNIT_STATE_CLOAK = 0x0001
UNIT_STATE_BURROW = 0x0002
UNIT_STATE_IN_TRANSIT = 0x0004
UNIT_STATE_HALLUCINATED = 0x0008
UNIT_STATE_INVINCIBLE = 0x0010

UNIT_VALID_OWNER = 0x0001
UNIT_VALID_HP = 0x0002
UNIT_VALID_SHIELDS = 0x0004
UNIT_VALID_ENERGY = 0x0008
UNIT_VALID_RESOURCES = 0x0010
UNIT_VALID_HANGAR = 0x0020

SLOT_INACTIVE = 0
SLOT_RESCUE_PASSIVE = 3
SLOT_UNUSED = 4
SLOT_COMPUTER = 5
SLOT_HUMAN = 6
SLOT_NEUTRAL = 7

RACE_ZERG = 0
RACE_TERRAN = 1
RACE_PROTOSS = 2
RACE_INDEPENDENT = 3
RACE_NEUTRAL = 4
RACE_USER_SELECTABLE = 5
RACE_RANDOM = 6
RACE_INACTIVE = 7

FORCE_FLAG_RANDOM_START = 0x01
FORCE_FLAG_ALLIES = 0x02
FORCE_FLAG_ALLIED_VICTORY = 0x04
FORCE_FLAG_SHARED_VISION = 0x08

KNOWN_SECTION_TAGS: frozenset[bytes] = frozenset(
    {
        b"TYPE",
        b"VER ",
        b"IVER",
        b"IVE2",
        b"VCOD",
        b"IOWN",
        b"OWNR",
        b"ERA ",
        b"DIM ",
        b"SIDE",
        b"MTXM",
        b"TILE",
        b"UNIT",
        b"MRGN",
        b"STR ",
        b"FORC",
        b"SPRP",
        b"COLR",
        b"PUPx",
        b"PTEx",
        b"TRIG",
    }
)


@dataclass
class PlacedUnit:
    """Single 36-byte CHK `UNIT` record."""

    class_id: int
    x: int
    y: int
    unit_type: int
    owner: int
    hp_percent: int = 100
    shield_percent: int = 100
    energy_percent: int = 100
    resource_amount: int = 0
    hangar_amount: int = 0
    state_flags: int = 0
    valid_state_flags: int = 0x001F
    valid_field_flags: int = 0x003F
    relation_flags: int = 0
    unused: int = 0
    relation_class_id: int = 0

    def to_bytes(self) -> bytes:
        return UNIT_STRUCT.pack(
            self.class_id & 0xFFFFFFFF,
            self.x & 0xFFFF,
            self.y & 0xFFFF,
            self.unit_type & 0xFFFF,
            self.relation_flags & 0xFFFF,
            self.valid_state_flags & 0xFFFF,
            self.valid_field_flags & 0xFFFF,
            self.owner & 0xFF,
            max(0, min(100, self.hp_percent)),
            max(0, min(100, self.shield_percent)),
            max(0, min(100, self.energy_percent)),
            self.resource_amount & 0xFFFFFFFF,
            self.hangar_amount & 0xFFFF,
            self.state_flags & 0xFFFF,
            self.unused & 0xFFFFFFFF,
            self.relation_class_id & 0xFFFFFFFF,
        )

    @classmethod
    def from_bytes(cls, data: bytes, offset: int = 0) -> PlacedUnit:
        (
            class_id,
            x,
            y,
            unit_type,
            relation_flags,
            valid_state_flags,
            valid_field_flags,
            owner,
            hp_pct,
            sh_pct,
            en_pct,
            res_amt,
            hangar_amt,
            state_flags,
            unused,
            rel_id,
        ) = UNIT_STRUCT.unpack_from(data, offset)
        return cls(
            class_id=class_id,
            x=x,
            y=y,
            unit_type=unit_type,
            owner=owner,
            hp_percent=hp_pct,
            shield_percent=sh_pct,
            energy_percent=en_pct,
            resource_amount=res_amt,
            hangar_amount=hangar_amt,
            state_flags=state_flags,
            valid_state_flags=valid_state_flags,
            valid_field_flags=valid_field_flags,
            relation_flags=relation_flags,
            unused=unused,
            relation_class_id=rel_id,
        )


@dataclass
class Location:
    """Single 20-byte CHK `MRGN` record (coordinates in pixels)."""

    left: int = 0
    top: int = 0
    right: int = 0
    bottom: int = 0
    string_id: int = 0
    elevation_flags: int = 0

    @property
    def is_blank(self) -> bool:
        return self.left == 0 and self.top == 0 and self.right == 0 and self.bottom == 0 and self.string_id == 0

    def to_bytes(self) -> bytes:
        return LOCATION_STRUCT.pack(
            self.left & 0xFFFFFFFF,
            self.top & 0xFFFFFFFF,
            self.right & 0xFFFFFFFF,
            self.bottom & 0xFFFFFFFF,
            self.string_id & 0xFFFF,
            self.elevation_flags & 0xFFFF,
        )

    @classmethod
    def from_bytes(cls, data: bytes, offset: int = 0) -> Location:
        left, top, right, bottom, string_id, elev = LOCATION_STRUCT.unpack_from(data, offset)
        return cls(left=left, top=top, right=right, bottom=bottom, string_id=string_id, elevation_flags=elev)


@dataclass
class ForceConfig:
    """20-byte CHK `FORC` section."""

    player_forces: list[int] = field(default_factory=lambda: [0, 1, 0, 1, 0, 1, 0, 1])
    force_string_ids: list[int] = field(default_factory=lambda: [0, 0, 0, 0])
    force_flags: list[int] = field(default_factory=lambda: [0, 0, 0, 0])

    def copy(self) -> ForceConfig:
        return ForceConfig(
            player_forces=list(self.player_forces),
            force_string_ids=list(self.force_string_ids),
            force_flags=list(self.force_flags),
        )

    def to_bytes(self) -> bytes:
        pf = (self.player_forces + [0] * 8)[:8]
        fs = (self.force_string_ids + [0] * 4)[:4]
        ff = (self.force_flags + [0] * 4)[:4]
        return FORCE_STRUCT.pack(*pf, *fs, *ff)

    @classmethod
    def from_bytes(cls, data: bytes) -> ForceConfig:
        padded = data.ljust(20, b"\x00")[:20]
        vals = FORCE_STRUCT.unpack(padded)
        return cls(
            player_forces=list(vals[:8]),
            force_string_ids=list(vals[8:12]),
            force_flags=list(vals[12:16]),
        )


@dataclass
class TriggerCondition:
    """20-byte CHK `TRIG` condition record."""

    location_id: int = 0
    player: int = 0
    amount: int = 0
    unit_type: int = 0
    comparison: int = 0
    condition_type: int = 0
    type_index: int = 0
    flags: int = 0
    mask_flag: int = 0

    def to_bytes(self) -> bytes:
        return CONDITION_STRUCT.pack(
            self.location_id & 0xFFFFFFFF,
            self.player & 0xFFFFFFFF,
            self.amount & 0xFFFFFFFF,
            self.unit_type & 0xFFFF,
            self.comparison & 0xFF,
            self.condition_type & 0xFF,
            self.type_index & 0xFF,
            self.flags & 0xFF,
            self.mask_flag & 0xFFFF,
        )

    @classmethod
    def from_bytes(cls, data: bytes, offset: int = 0) -> TriggerCondition:
        loc, player, amt, utype, cmp_, ctype, tidx, flags, mask = CONDITION_STRUCT.unpack_from(data, offset)
        return cls(
            location_id=loc,
            player=player,
            amount=amt,
            unit_type=utype,
            comparison=cmp_,
            condition_type=ctype,
            type_index=tidx,
            flags=flags,
            mask_flag=mask,
        )


@dataclass
class TriggerAction:
    """32-byte CHK `TRIG` action record."""

    location_id: int = 0
    string_id: int = 0
    sound_string_id: int = 0
    time: int = 0
    group: int = 0
    number: int = 0
    unit_or_type: int = 0
    action_type: int = 0
    type2: int = 0
    flags: int = 0
    padding: int = 0
    mask_flag: int = 0

    def to_bytes(self) -> bytes:
        return ACTION_STRUCT.pack(
            self.location_id & 0xFFFFFFFF,
            self.string_id & 0xFFFFFFFF,
            self.sound_string_id & 0xFFFFFFFF,
            self.time & 0xFFFFFFFF,
            self.group & 0xFFFFFFFF,
            self.number & 0xFFFFFFFF,
            self.unit_or_type & 0xFFFF,
            self.action_type & 0xFF,
            self.type2 & 0xFF,
            self.flags & 0xFF,
            self.padding & 0xFF,
            self.mask_flag & 0xFFFF,
        )

    @classmethod
    def from_bytes(cls, data: bytes, offset: int = 0) -> TriggerAction:
        loc, sid, snd, tm, grp, num, ut, atype, t2, flg, pad, mask = ACTION_STRUCT.unpack_from(data, offset)
        return cls(
            location_id=loc,
            string_id=sid,
            sound_string_id=snd,
            time=tm,
            group=grp,
            number=num,
            unit_or_type=ut,
            action_type=atype,
            type2=t2,
            flags=flg,
            padding=pad,
            mask_flag=mask,
        )


@dataclass
class Trigger:
    """2400-byte CHK `TRIG` entry."""

    conditions: list[TriggerCondition] = field(default_factory=list)
    actions: list[TriggerAction] = field(default_factory=list)
    flags: int = 0
    owners: list[int] = field(default_factory=lambda: [0] * 27)

    def to_bytes(self) -> bytes:
        buf = bytearray()
        conds = self.conditions[:16]
        for cond in conds:
            buf.extend(cond.to_bytes())
        for _ in range(16 - len(conds)):
            buf.extend(b"\x00" * 20)

        acts = self.actions[:64]
        for act in acts:
            buf.extend(act.to_bytes())
        for _ in range(64 - len(acts)):
            buf.extend(b"\x00" * 32)

        buf.extend(struct.pack("<I", self.flags & 0xFFFFFFFF))
        own = (self.owners + [0] * 27)[:27]
        buf.extend(bytes(1 if o else 0 for o in own))
        buf.append(0)
        return bytes(buf)

    @classmethod
    def from_bytes(cls, data: bytes, offset: int = 0) -> Trigger:
        conds: list[TriggerCondition] = []
        for i in range(16):
            c = TriggerCondition.from_bytes(data, offset + i * 20)
            if c.condition_type != 0:
                conds.append(c)
        acts_base = offset + 320
        acts: list[TriggerAction] = []
        for i in range(64):
            a = TriggerAction.from_bytes(data, acts_base + i * 32)
            if a.action_type != 0:
                acts.append(a)
        flags = struct.unpack_from("<I", data, offset + 2368)[0]
        owners = list(data[offset + 2372 : offset + 2399])
        return cls(conditions=conds, actions=acts, flags=flags, owners=owners)


def _decode_map_string(raw: bytes) -> str:
    """Reverse the encoding of `StringTable.to_bytes`, so cloned maps keep the same bytes."""
    try:
        text = raw.decode("utf-8")
        text.encode("latin-1")
    except UnicodeDecodeError:
        return raw.decode("latin-1")
    except UnicodeEncodeError:
        return text
    return raw.decode("latin-1")


class StringTable:
    """Classic StarCraft 1.16.1 `STR ` section (1-based string IDs, 16-bit offsets)."""

    def __init__(self, strings: list[str] | None = None) -> None:
        self._strings: list[str] = list(strings) if strings else []

    def copy(self) -> StringTable:
        return StringTable(self._strings)

    @property
    def strings(self) -> list[str]:
        return list(self._strings)

    def get(self, string_id: int) -> str:
        if string_id <= 0 or string_id > len(self._strings):
            return ""
        return self._strings[string_id - 1]

    def add(self, text: str) -> int:
        if not text:
            return 0
        for idx, existing in enumerate(self._strings, start=1):
            if existing == text:
                return idx
        self._strings.append(text)
        return len(self._strings)

    def set(self, string_id: int, text: str) -> int:
        if string_id <= 0:
            return self.add(text)
        while len(self._strings) < string_id:
            self._strings.append("")
        self._strings[string_id - 1] = text
        return string_id

    def to_bytes(self) -> bytes:
        count = max(len(self._strings), 1)
        padded = self._strings + [""] * (count - len(self._strings))
        header_size = 2 + count * 2
        blob = bytearray()
        offsets: list[int] = []
        for s in padded:
            offset = header_size + len(blob)
            if offset > 0xFFFF:
                raise ValueError("STR section exceeds 65535-byte limit of StarCraft 1.16.1")
            offsets.append(offset)
            # Use latin-1 byte-preserving encode for legacy 1.16.1 maps, falling back to UTF-8 for Unicode text
            try:
                encoded = s.encode("latin-1")
            except UnicodeEncodeError:
                encoded = s.encode("utf-8", errors="replace")
            blob.extend(encoded + b"\x00")
        header = struct.pack(f"<H{count}H", count, *offsets)
        return header + bytes(blob)

    @classmethod
    def from_bytes(cls, data: bytes) -> StringTable:
        if len(data) < 2:
            return cls()
        count = struct.unpack_from("<H", data, 0)[0]
        if len(data) < 2 + count * 2:
            count = max(0, (len(data) - 2) // 2)
        header_end = 2 + count * 2
        offsets = struct.unpack_from(f"<{count}H", data, 2)
        strings: list[str] = []
        total_decoded = 0
        for off in offsets:
            if off < header_end or off >= len(data):
                strings.append("")
                continue
            end = data.find(b"\x00", off)
            if end == -1:
                end = len(data)
            seg_len = end - off
            total_decoded += seg_len
            if total_decoded > MAX_DECODED_STRINGS_BYTES:
                raise ValueError(f"STR section decoded content exceeds {MAX_DECODED_STRINGS_BYTES}-byte safety cap")
            raw_seg = data[off:end]
            strings.append(_decode_map_string(raw_seg))
        return cls(strings)


@dataclass
class UpgradeRestrictions:
    """2318-byte Brood War `PUPx` section (12 players x 61 upgrades)."""

    player_max: list[list[int]] = field(
        default_factory=lambda: [list(DEFAULT_PUPX_MAX_LEVELS) for _ in range(NUM_PLAYERS)]
    )
    player_start: list[list[int]] = field(default_factory=lambda: [[0] * NUM_BW_UPGRADES for _ in range(NUM_PLAYERS)])
    default_max: list[int] = field(default_factory=lambda: list(DEFAULT_PUPX_MAX_LEVELS))
    default_start: list[int] = field(default_factory=lambda: [0] * NUM_BW_UPGRADES)
    uses_default: list[list[int]] = field(default_factory=lambda: [[1] * NUM_BW_UPGRADES for _ in range(NUM_PLAYERS)])

    def set_player_upgrade(self, player: int, upgrade_id: int, start_level: int, max_level: int | None = None) -> None:
        if not (0 <= player < NUM_PLAYERS):
            raise ValueError(f"Invalid player index: {player}")
        if not (0 <= upgrade_id < NUM_BW_UPGRADES):
            raise ValueError(f"Invalid upgrade ID: {upgrade_id}")
        eff_max = max(start_level, self.default_max[upgrade_id]) if max_level is None else max_level
        self.player_start[player][upgrade_id] = max(0, min(255, start_level))
        self.player_max[player][upgrade_id] = max(0, min(255, eff_max))
        self.uses_default[player][upgrade_id] = 0

    def to_bytes(self) -> bytes:
        buf = bytearray()
        for p in range(NUM_PLAYERS):
            buf.extend(bytes(self.player_max[p][:NUM_BW_UPGRADES]))
        for p in range(NUM_PLAYERS):
            buf.extend(bytes(self.player_start[p][:NUM_BW_UPGRADES]))
        buf.extend(bytes(self.default_max[:NUM_BW_UPGRADES]))
        buf.extend(bytes(self.default_start[:NUM_BW_UPGRADES]))
        for p in range(NUM_PLAYERS):
            buf.extend(bytes(self.uses_default[p][:NUM_BW_UPGRADES]))
        return bytes(buf)

    @classmethod
    def from_bytes(cls, data: bytes) -> UpgradeRestrictions:
        padded = data.ljust(2318, b"\x00")[:2318]
        pos = 0
        p_max = []
        for _ in range(NUM_PLAYERS):
            p_max.append(list(padded[pos : pos + NUM_BW_UPGRADES]))
            pos += NUM_BW_UPGRADES
        p_start = []
        for _ in range(NUM_PLAYERS):
            p_start.append(list(padded[pos : pos + NUM_BW_UPGRADES]))
            pos += NUM_BW_UPGRADES
        d_max = list(padded[pos : pos + NUM_BW_UPGRADES])
        pos += NUM_BW_UPGRADES
        d_start = list(padded[pos : pos + NUM_BW_UPGRADES])
        pos += NUM_BW_UPGRADES
        u_def = []
        for _ in range(NUM_PLAYERS):
            u_def.append(list(padded[pos : pos + NUM_BW_UPGRADES]))
            pos += NUM_BW_UPGRADES
        return cls(
            player_max=p_max,
            player_start=p_start,
            default_max=d_max,
            default_start=d_start,
            uses_default=u_def,
        )


@dataclass
class TechRestrictions:
    """1672-byte Brood War `PTEx` section (12 players x 44 techs)."""

    player_available: list[list[int]] = field(default_factory=lambda: [[1] * NUM_BW_TECHS for _ in range(NUM_PLAYERS)])
    player_researched: list[list[int]] = field(
        default_factory=lambda: [list(DEFAULT_PTEX_RESEARCHED) for _ in range(NUM_PLAYERS)]
    )
    default_available: list[int] = field(default_factory=lambda: [1] * NUM_BW_TECHS)
    default_researched: list[int] = field(default_factory=lambda: list(DEFAULT_PTEX_RESEARCHED))
    uses_default: list[list[int]] = field(default_factory=lambda: [[1] * NUM_BW_TECHS for _ in range(NUM_PLAYERS)])

    def set_player_tech(self, player: int, tech_id: int, researched: bool = True, available: bool = True) -> None:
        if not (0 <= player < NUM_PLAYERS):
            raise ValueError(f"Invalid player index: {player}")
        if not (0 <= tech_id < NUM_BW_TECHS):
            raise ValueError(f"Invalid tech ID: {tech_id}")
        self.player_available[player][tech_id] = 1 if available else 0
        self.player_researched[player][tech_id] = 1 if researched else 0
        self.uses_default[player][tech_id] = 0

    def to_bytes(self) -> bytes:
        buf = bytearray()
        for p in range(NUM_PLAYERS):
            buf.extend(bytes(self.player_available[p][:NUM_BW_TECHS]))
        for p in range(NUM_PLAYERS):
            buf.extend(bytes(self.player_researched[p][:NUM_BW_TECHS]))
        buf.extend(bytes(self.default_available[:NUM_BW_TECHS]))
        buf.extend(bytes(self.default_researched[:NUM_BW_TECHS]))
        for p in range(NUM_PLAYERS):
            buf.extend(bytes(self.uses_default[p][:NUM_BW_TECHS]))
        return bytes(buf)

    @classmethod
    def from_bytes(cls, data: bytes) -> TechRestrictions:
        padded = data.ljust(1672, b"\x00")[:1672]
        pos = 0
        p_avail = []
        for _ in range(NUM_PLAYERS):
            p_avail.append(list(padded[pos : pos + NUM_BW_TECHS]))
            pos += NUM_BW_TECHS
        p_res = []
        for _ in range(NUM_PLAYERS):
            p_res.append(list(padded[pos : pos + NUM_BW_TECHS]))
            pos += NUM_BW_TECHS
        d_avail = list(padded[pos : pos + NUM_BW_TECHS])
        pos += NUM_BW_TECHS
        d_res = list(padded[pos : pos + NUM_BW_TECHS])
        pos += NUM_BW_TECHS
        u_def = []
        for _ in range(NUM_PLAYERS):
            u_def.append(list(padded[pos : pos + NUM_BW_TECHS]))
            pos += NUM_BW_TECHS
        return cls(
            player_available=p_avail,
            player_researched=p_res,
            default_available=d_avail,
            default_researched=d_res,
            uses_default=u_def,
        )


@dataclass
class ChkMap:
    """In-memory representation of a StarCraft: Brood War 1.16.1 `scenario.chk`."""

    width: int = 64
    height: int = 64
    tileset: int = 0  # 0 = Badlands
    version: int = CHK_VER_BROODWAR
    map_type: bytes = CHK_TYPE_RAWB
    vcod: bytes = DEFAULT_VCOD_BYTES
    ownr: list[int] = field(default_factory=lambda: [SLOT_HUMAN, SLOT_COMPUTER] + [SLOT_INACTIVE] * 10)
    iown: list[int] = field(default_factory=lambda: [SLOT_HUMAN, SLOT_COMPUTER] + [SLOT_INACTIVE] * 10)
    side: list[int] = field(
        default_factory=lambda: [
            RACE_TERRAN,
            RACE_ZERG,
            RACE_PROTOSS,
            RACE_TERRAN,
            RACE_ZERG,
            RACE_PROTOSS,
            RACE_TERRAN,
            RACE_ZERG,
            RACE_INACTIVE,
            RACE_INACTIVE,
            RACE_INACTIVE,
            RACE_NEUTRAL,
        ]
    )
    colors: list[int] = field(default_factory=lambda: [0, 1, 2, 3, 4, 5, 6, 7])
    forces: ForceConfig = field(default_factory=ForceConfig)
    name_string_id: int = 0
    description_string_id: int = 0
    mtxm: list[int] = field(default_factory=list)
    tile: list[int] = field(default_factory=list)
    units: list[PlacedUnit] = field(default_factory=list)
    locations: list[Location] = field(default_factory=lambda: [Location() for _ in range(NUM_BW_LOCATIONS)])
    strings: StringTable = field(default_factory=StringTable)
    pupx: UpgradeRestrictions = field(default_factory=UpgradeRestrictions)
    ptex: TechRestrictions = field(default_factory=TechRestrictions)
    triggers: list[Trigger] = field(default_factory=list)
    extra_sections: list[tuple[bytes, bytes]] = field(default_factory=list)
    source_section_names: list[str] = field(default_factory=list)

    def __post_init__(self) -> None:
        if not (1 <= self.width <= MAX_MAP_DIM_TILES) or not (1 <= self.height <= MAX_MAP_DIM_TILES):
            raise ValueError(f"Invalid map dimensions {self.width}x{self.height} (must be 1..{MAX_MAP_DIM_TILES})")
        total = self.width * self.height
        if not self.mtxm:
            self.mtxm = [0x0020] * total
        if not self.tile:
            self.tile = list(self.mtxm)
        if len(self.locations) < NUM_BW_LOCATIONS:
            self.locations.extend(Location() for _ in range(NUM_BW_LOCATIONS - len(self.locations)))
        self.ensure_anywhere_location()

    def ensure_anywhere_location(self) -> int:
        """Ensure 1-based location 64 (`Anywhere`) spans the whole map in pixels."""
        anywhere = self.locations[ANYWHERE_LOCATION_ID - 1]
        if anywhere.is_blank:
            sid = self.strings.add("Anywhere")
            self.locations[ANYWHERE_LOCATION_ID - 1] = Location(
                left=0,
                top=0,
                right=self.width * 32,
                bottom=self.height * 32,
                string_id=sid,
                elevation_flags=0,
            )
        return ANYWHERE_LOCATION_ID

    def set_name_and_description(self, name: str, description: str) -> None:
        self.name_string_id = self.strings.add(name)
        self.description_string_id = self.strings.add(description)

    def next_unit_class_id(self) -> int:
        if not self.units:
            return 1
        return max(u.class_id for u in self.units) + 1

    def add_location(self, name: str, left_px: int, top_px: int, right_px: int, bottom_px: int) -> int:
        """Allocate or overwrite a named location (1-based ID, skipping slot 64 Anywhere)."""
        max_x = self.width * 32
        max_y = self.height * 32
        l_px = max(0, min(max_x, int(left_px)))
        t_px = max(0, min(max_y, int(top_px)))
        r_px = max(l_px, min(max_x, int(right_px)))
        b_px = max(t_px, min(max_y, int(bottom_px)))

        for idx, loc in enumerate(self.locations):
            loc_id = idx + 1
            if loc_id == ANYWHERE_LOCATION_ID:
                continue
            if not loc.is_blank and self.strings.get(loc.string_id) == name:
                self.locations[idx] = Location(l_px, t_px, r_px, b_px, loc.string_id, 0)
                return loc_id

        for idx, loc in enumerate(self.locations):
            loc_id = idx + 1
            if loc_id == ANYWHERE_LOCATION_ID:
                continue
            if loc.is_blank:
                sid = self.strings.add(name)
                self.locations[idx] = Location(l_px, t_px, r_px, b_px, sid, 0)
                return loc_id
        raise ValueError("Maximum number of StarCraft Brood War locations (255) exceeded")

    def find_location_id(self, name_or_id: str | int) -> int:
        if isinstance(name_or_id, int) and not isinstance(name_or_id, bool):
            if 1 <= name_or_id <= NUM_BW_LOCATIONS:
                return name_or_id
            raise ValueError(f"Location ID out of range (1..255): {name_or_id}")
        text = str(name_or_id).strip()
        if text.isdigit():
            return self.find_location_id(int(text))
        lowered = text.lower()
        if lowered == "anywhere":
            return self.ensure_anywhere_location()
        for idx, loc in enumerate(self.locations):
            if not loc.is_blank and self.strings.get(loc.string_id).strip().lower() == lowered:
                return idx + 1
        raise ValueError(f"Unknown location: {name_or_id!r}")

    def list_named_locations(self) -> list[dict[str, int | str]]:
        result: list[dict[str, int | str]] = []
        for idx, loc in enumerate(self.locations):
            if not loc.is_blank:
                result.append(
                    {
                        "id": idx + 1,
                        "name": self.strings.get(loc.string_id) or f"Location {idx + 1}",
                        "left": loc.left,
                        "top": loc.top,
                        "right": loc.right,
                        "bottom": loc.bottom,
                    }
                )
        return result


def _pack_section(tag: bytes, payload: bytes) -> bytes:
    if len(tag) != 4:
        raise ValueError(f"CHK section tag must be 4 bytes: {tag!r}")
    return tag + struct.pack("<I", len(payload)) + payload


def _read_chk_sections(raw: bytes) -> list[tuple[bytes, bytes]]:
    sections: list[tuple[bytes, bytes]] = []
    pos = 0
    total_len = len(raw)
    while pos < total_len:
        if pos + 8 > total_len:
            raise ValueError(f"Truncated CHK section header at byte offset {pos}")
        tag = raw[pos : pos + 4]
        size = struct.unpack_from("<I", raw, pos + 4)[0]
        pos += 8
        if pos + size > total_len:
            raise ValueError(f"Truncated CHK section {tag!r}: declared {size} bytes, only {total_len - pos} remaining")
        sections.append((tag, raw[pos : pos + size]))
        pos += size
    return sections


def _parse_tiles_chunks(chunks: list[bytes], total_tiles: int, default_tiles: list[int]) -> list[int]:
    tiles = list(default_tiles)
    for chunk in chunks:
        count = min(total_tiles, len(chunk) // 2)
        if count:
            tiles[:count] = list(struct.unpack_from(f"<{count}H", chunk, 0))
    return tiles


def parse_chk(raw: bytes) -> ChkMap:
    """Parse a raw `scenario.chk` byte stream losslessly into a `ChkMap` with strict bounds checks."""
    sections = _read_chk_sections(raw)

    by_tag_last: dict[bytes, bytes] = {}
    mtxm_chunks: list[bytes] = []
    tile_chunks: list[bytes] = []
    unit_chunks: list[bytes] = []
    trig_chunks: list[bytes] = []
    extra: list[tuple[bytes, bytes]] = []
    names: list[str] = []

    for tag, payload in sections:
        names.append(tag.decode("latin-1", errors="replace"))
        if tag == b"MTXM":
            mtxm_chunks.append(payload)
        elif tag == b"TILE":
            tile_chunks.append(payload)
        elif tag == b"UNIT":
            unit_chunks.append(payload)
        elif tag == b"TRIG":
            trig_chunks.append(payload)
        elif tag in KNOWN_SECTION_TAGS:
            by_tag_last[tag] = payload
        else:
            extra.append((tag, payload))

    width, height = (64, 64)
    if b"DIM " in by_tag_last and len(by_tag_last[b"DIM "]) >= 4:
        width, height = struct.unpack_from("<HH", by_tag_last[b"DIM "], 0)
    if not (1 <= width <= MAX_MAP_DIM_TILES) or not (1 <= height <= MAX_MAP_DIM_TILES):
        raise ValueError(f"Invalid CHK DIM {width}x{height} (must be 1..{MAX_MAP_DIM_TILES})")

    tileset = (
        struct.unpack_from("<H", by_tag_last[b"ERA "], 0)[0] & 0x0007 if len(by_tag_last.get(b"ERA ", b"")) >= 2 else 0
    )
    version = (
        struct.unpack_from("<H", by_tag_last[b"VER "], 0)[0]
        if len(by_tag_last.get(b"VER ", b"")) >= 2
        else CHK_VER_BROODWAR
    )
    map_type = by_tag_last.get(b"TYPE", CHK_TYPE_RAWB)[:4].ljust(4, b"\x00")
    vcod = by_tag_last.get(b"VCOD", DEFAULT_VCOD_BYTES)

    ownr = (
        list(by_tag_last[b"OWNR"][:12].ljust(12, b"\x00"))
        if b"OWNR" in by_tag_last
        else [SLOT_HUMAN, SLOT_COMPUTER] + [SLOT_INACTIVE] * 10
    )
    iown = list(by_tag_last[b"IOWN"][:12].ljust(12, b"\x00")) if b"IOWN" in by_tag_last else list(ownr)
    side = (
        list(by_tag_last[b"SIDE"][:12].ljust(12, b"\x07"))
        if b"SIDE" in by_tag_last
        else [RACE_TERRAN, RACE_ZERG] + [RACE_INACTIVE] * 9 + [RACE_NEUTRAL]
    )
    colors = list(by_tag_last[b"COLR"][:8].ljust(8, b"\x00")) if b"COLR" in by_tag_last else list(range(8))
    forces = ForceConfig.from_bytes(by_tag_last[b"FORC"]) if b"FORC" in by_tag_last else ForceConfig()
    name_sid, desc_sid = (
        struct.unpack_from("<HH", by_tag_last[b"SPRP"], 0) if len(by_tag_last.get(b"SPRP", b"")) >= 4 else (0, 0)
    )

    total_tiles = width * height
    mtxm = _parse_tiles_chunks(mtxm_chunks, total_tiles, [0x0020] * total_tiles)
    tile = _parse_tiles_chunks(tile_chunks, total_tiles, mtxm)

    units = [PlacedUnit.from_bytes(chunk, off) for chunk in unit_chunks for off in range(0, len(chunk) - 35, 36)]
    locations = [Location() for _ in range(NUM_BW_LOCATIONS)]
    if b"MRGN" in by_tag_last:
        mdata = by_tag_last[b"MRGN"]
        for i in range(min(NUM_BW_LOCATIONS, len(mdata) // 20)):
            locations[i] = Location.from_bytes(mdata, i * 20)

    strings = StringTable.from_bytes(by_tag_last[b"STR "]) if b"STR " in by_tag_last else StringTable()
    pupx = UpgradeRestrictions.from_bytes(by_tag_last[b"PUPx"]) if b"PUPx" in by_tag_last else UpgradeRestrictions()
    ptex = TechRestrictions.from_bytes(by_tag_last[b"PTEx"]) if b"PTEx" in by_tag_last else TechRestrictions()
    triggers = [Trigger.from_bytes(chunk, off) for chunk in trig_chunks for off in range(0, len(chunk) - 2399, 2400)]

    return ChkMap(
        width=width,
        height=height,
        tileset=tileset,
        version=version,
        map_type=map_type,
        vcod=vcod,
        ownr=ownr,
        iown=iown,
        side=side,
        colors=colors,
        forces=forces,
        name_string_id=name_sid,
        description_string_id=desc_sid,
        mtxm=mtxm,
        tile=tile,
        units=units,
        locations=locations,
        strings=strings,
        pupx=pupx,
        ptex=ptex,
        triggers=triggers,
        extra_sections=extra,
        source_section_names=names,
    )


def _default_sections(total_tiles: int) -> dict[bytes, bytes]:
    """Sections that OpenBW refuses to load a map without, set to the normal game values."""
    return {
        b"THG2": b"",
        b"MASK": b"\xff" * total_tiles,  # Unexplored for every player
        b"UNIx": b"\x01" * 228 + bytes(228 * 15 + 130 * 4),
        b"UPGx": b"\x01" * 61 + bytes(1 + 61 * 12),
        b"TECx": b"\x01" * 44 + bytes(44 * 8),
        b"PUNI": b"\x01" * (228 * 25),
        b"UPRP": bytes(64 * 20),
    }


def serialize_chk(chk_map: ChkMap) -> bytes:
    """Serialize a `ChkMap` into StarCraft 1.16.1 `scenario.chk` without mutating `chk_map`."""
    strings_copy = chk_map.strings.copy()
    forces_copy = chk_map.forces.copy()
    locations_copy = (list(chk_map.locations) + [Location() for _ in range(NUM_BW_LOCATIONS)])[:NUM_BW_LOCATIONS]

    if locations_copy[ANYWHERE_LOCATION_ID - 1].is_blank:
        sid = strings_copy.add("Anywhere")
        locations_copy[ANYWHERE_LOCATION_ID - 1] = Location(
            left=0,
            top=0,
            right=chk_map.width * 32,
            bottom=chk_map.height * 32,
            string_id=sid,
            elevation_flags=0,
        )

    for idx in range(4):
        if forces_copy.force_string_ids[idx] == 0:
            forces_copy.force_string_ids[idx] = strings_copy.add(f"Force {idx + 1}")

    total_tiles = chk_map.width * chk_map.height
    mtxm_vals = (chk_map.mtxm + [0x0020] * total_tiles)[:total_tiles]
    tile_vals = (chk_map.tile + mtxm_vals)[:total_tiles]

    out = bytearray()
    out.extend(_pack_section(b"TYPE", chk_map.map_type[:4].ljust(4, b"\x00")))
    out.extend(_pack_section(b"VER ", struct.pack("<H", chk_map.version & 0xFFFF)))
    out.extend(_pack_section(b"IVER", struct.pack("<H", CHK_IVER_CURRENT)))
    out.extend(_pack_section(b"IVE2", struct.pack("<H", CHK_IVE2_CURRENT)))
    out.extend(_pack_section(b"VCOD", chk_map.vcod))
    out.extend(_pack_section(b"IOWN", bytes((chk_map.iown + [0] * 12)[:12])))
    out.extend(_pack_section(b"OWNR", bytes((chk_map.ownr + [0] * 12)[:12])))
    out.extend(_pack_section(b"ERA ", struct.pack("<H", chk_map.tileset & 0x0007)))
    out.extend(_pack_section(b"DIM ", struct.pack("<HH", chk_map.width, chk_map.height)))
    out.extend(_pack_section(b"SIDE", bytes((chk_map.side + [RACE_INACTIVE] * 12)[:12])))
    out.extend(_pack_section(b"MTXM", struct.pack(f"<{total_tiles}H", *mtxm_vals)))
    out.extend(_pack_section(b"TILE", struct.pack(f"<{total_tiles}H", *tile_vals)))
    out.extend(_pack_section(b"UNIT", b"".join(u.to_bytes() for u in chk_map.units)))
    out.extend(_pack_section(b"MRGN", b"".join(loc.to_bytes() for loc in locations_copy)))
    out.extend(_pack_section(b"STR ", strings_copy.to_bytes()))
    out.extend(_pack_section(b"FORC", forces_copy.to_bytes()))
    out.extend(_pack_section(b"SPRP", struct.pack("<HH", chk_map.name_string_id, chk_map.description_string_id)))
    out.extend(_pack_section(b"COLR", bytes((chk_map.colors + list(range(8)))[:8])))
    out.extend(_pack_section(b"PUPx", chk_map.pupx.to_bytes()))
    out.extend(_pack_section(b"PTEx", chk_map.ptex.to_bytes()))

    out.extend(_pack_section(b"TRIG", b"".join(t.to_bytes() for t in chk_map.triggers)))

    present = {tag for tag, _ in chk_map.extra_sections}
    for tag, payload in _default_sections(total_tiles).items():
        if tag not in present:
            out.extend(_pack_section(tag, payload))

    for tag, payload in chk_map.extra_sections:
        if tag != b"STRx":  # Never emit Remastered-only STRx in 1.16.1 output
            out.extend(_pack_section(tag, payload))

    return bytes(out)
