from __future__ import annotations

import bz2
import contextlib
import struct
import zlib
from dataclasses import dataclass
from pathlib import Path

from .config import atomic_write_bytes

MPQ_MAGIC = b"MPQ\x1a"
MPQ_HEADER_SIZE_V1 = 32
MPQ_FORMAT_V1 = 0
MPQ_SECTOR_SHIFT_DEFAULT = 3  # 512 << 3 = 4096 bytes per sector
MPQ_MAX_SECTOR_SHIFT = 12  # 512 << 12 = 2 MiB max sector
MPQ_MAX_TABLE_ENTRIES = 65536
MAX_MPQ_ARCHIVE_BYTES = 32 * 1024 * 1024  # 32 MiB hard read cap
MAX_MPQ_FILE_BYTES = 16 * 1024 * 1024  # 16 MiB max extracted file

MPQ_HASH_TABLE_OFFSET = 0
MPQ_HASH_NAME_A = 1
MPQ_HASH_NAME_B = 2
MPQ_HASH_FILE_KEY = 3

MPQ_FILE_IMPLODE = 0x00000100
MPQ_FILE_COMPRESS = 0x00000200
MPQ_FILE_ENCRYPTED = 0x00010000
MPQ_FILE_FIX_KEY = 0x00020000
MPQ_FILE_SINGLE_UNIT = 0x01000000
MPQ_FILE_DELETE_MARKER = 0x02000000
MPQ_FILE_SECTOR_CRC = 0x04000000
MPQ_FILE_EXISTS = 0x80000000

MPQ_COMP_HUFFMAN = 0x01
MPQ_COMP_ZLIB = 0x02
MPQ_COMP_PKWARE = 0x08
MPQ_COMP_BZIP2 = 0x10

SCENARIO_CHK_NAME = "staredit\\scenario.chk"
LISTFILE_NAME = "(listfile)"


def _build_crypt_table() -> list[int]:
    table = [0] * 0x500
    seed = 0x00100001
    for index1 in range(0x100):
        index2 = index1
        for _ in range(5):
            seed = (seed * 125 + 3) % 0x2AAAAB
            temp1 = (seed & 0xFFFF) << 16
            seed = (seed * 125 + 3) % 0x2AAAAB
            temp2 = seed & 0xFFFF
            table[index2] = temp1 | temp2
            index2 += 0x100
    return table


_CRYPT_TABLE: list[int] = _build_crypt_table()


def mpq_hash(text: str, hash_type: int) -> int:
    """Compute Blizzard MPQ string hash (case-insensitive ASCII, forward slashes normalized)."""
    seed1 = 0x7FED7FED
    seed2 = 0xEEEEEEEE
    normalized = text.replace("/", "\\").upper().encode("latin-1", errors="replace")
    for ch in normalized:
        seed1 = (_CRYPT_TABLE[(hash_type << 8) + ch] ^ (seed1 + seed2)) & 0xFFFFFFFF
        seed2 = (ch + seed1 + seed2 + (seed2 << 5) + 3) & 0xFFFFFFFF
    return seed1


def mpq_encrypt(data: bytes, key: int) -> bytes:
    """Encrypt 32-bit little-endian blocks with Blizzard MPQ cipher."""
    seed1 = key & 0xFFFFFFFF
    seed2 = 0xEEEEEEEE
    out = bytearray(len(data))
    full_len = len(data) & ~3
    for offset in range(0, full_len, 4):
        seed2 = (seed2 + _CRYPT_TABLE[0x400 + (seed1 & 0xFF)]) & 0xFFFFFFFF
        value = struct.unpack_from("<I", data, offset)[0]
        encrypted = (value ^ (seed1 + seed2)) & 0xFFFFFFFF
        seed1 = (((~seed1 << 0x15) + 0x11111111) | (seed1 >> 0x0B)) & 0xFFFFFFFF
        seed2 = (value + seed2 + (seed2 << 5) + 3) & 0xFFFFFFFF
        struct.pack_into("<I", out, offset, encrypted)
    if full_len < len(data):
        out[full_len:] = data[full_len:]
    return bytes(out)


def mpq_decrypt(data: bytes, key: int) -> bytes:
    """Decrypt 32-bit little-endian blocks with Blizzard MPQ cipher."""
    seed1 = key & 0xFFFFFFFF
    seed2 = 0xEEEEEEEE
    out = bytearray(len(data))
    full_len = len(data) & ~3
    for offset in range(0, full_len, 4):
        seed2 = (seed2 + _CRYPT_TABLE[0x400 + (seed1 & 0xFF)]) & 0xFFFFFFFF
        value = struct.unpack_from("<I", data, offset)[0]
        decrypted = (value ^ (seed1 + seed2)) & 0xFFFFFFFF
        seed1 = (((~seed1 << 0x15) + 0x11111111) | (seed1 >> 0x0B)) & 0xFFFFFFFF
        seed2 = (decrypted + seed2 + (seed2 << 5) + 3) & 0xFFFFFFFF
        struct.pack_into("<I", out, offset, decrypted)
    if full_len < len(data):
        out[full_len:] = data[full_len:]
    return bytes(out)


# ---------------------------------------------------------------------------
# Pure-Python PKWARE DCL Implode / Explode (used by classic SC 1.16.1 maps)
# Canonical Huffman tables constructed directly from Mark Adler's blast.c
# ---------------------------------------------------------------------------

_PK_LEN_BASE = (3, 2, 4, 5, 6, 7, 8, 9, 10, 12, 16, 24, 40, 72, 136, 264)
_PK_LEN_EXTRA = (0, 0, 0, 0, 0, 0, 0, 0, 1, 2, 3, 4, 5, 6, 7, 8)
_PK_LEN_RLE = (2, 35, 36, 53, 38, 23)
_PK_DIST_RLE = (2, 20, 53, 230, 247, 151, 248)
_PK_LIT_RLE = (
    11,
    124,
    8,
    7,
    28,
    7,
    188,
    13,
    76,
    4,
    10,
    8,
    12,
    10,
    12,
    10,
    8,
    23,
    8,
    9,
    7,
    6,
    7,
    8,
    7,
    6,
    55,
    8,
    23,
    24,
    12,
    11,
    7,
    9,
    11,
    12,
    6,
    7,
    22,
    5,
    7,
    24,
    6,
    11,
    9,
    6,
    7,
    22,
    7,
    11,
    38,
    7,
    9,
    8,
    25,
    11,
    8,
    11,
    9,
    12,
    8,
    12,
    5,
    38,
    5,
    38,
    5,
    11,
    7,
    5,
    6,
    21,
    6,
    10,
    53,
    8,
    7,
    24,
    10,
    27,
    44,
    253,
    253,
    253,
    252,
    252,
    252,
    13,
    12,
    45,
    12,
    45,
    12,
    61,
    12,
    45,
    44,
    173,
)


def _construct_pk_huffman(rle: tuple[int, ...], expected_symbols: int) -> tuple[dict[tuple[int, int], int], int, int]:
    """Build exact LSB-first inverted canonical Huffman table matching `blast.c`."""
    lengths: list[int] = []
    for packed in rle:
        run_count = (packed >> 4) + 1
        bit_len = packed & 0x0F
        lengths.extend([bit_len] * run_count)
    if len(lengths) != expected_symbols:
        raise RuntimeError(f"Expected {expected_symbols} Huffman symbols, got {len(lengths)}")

    max_bits = max(lengths)
    min_bits = min(lengths)
    counts = [0] * (max_bits + 1)
    for blen in lengths:
        counts[blen] += 1
    offsets = [0] * (max_bits + 1)
    for blen in range(1, max_bits):
        offsets[blen + 1] = offsets[blen] + counts[blen]

    symbols = [0] * expected_symbols
    for sym, blen in enumerate(lengths):
        symbols[offsets[blen]] = sym
        offsets[blen] += 1

    lookup: dict[tuple[int, int], int] = {}
    first = 0
    idx = 0
    for blen in range(1, max_bits + 1):
        cnt = counts[blen]
        for j in range(cnt):
            sym = symbols[idx + j]
            inv_msb = first + j
            raw_lsb = 0
            for k in range(blen):
                msb_bit = (inv_msb >> (blen - 1 - k)) & 1
                raw_lsb |= (msb_bit ^ 1) << k
            lookup[(blen, raw_lsb)] = sym
        idx += cnt
        first = (first + cnt) << 1

    if len(lookup) != expected_symbols:
        raise RuntimeError(f"Duplicate Huffman code detected: {len(lookup)} != {expected_symbols}")
    return lookup, min_bits, max_bits


_PK_LEN_TREE, _PK_LEN_MIN, _PK_LEN_MAX = _construct_pk_huffman(_PK_LEN_RLE, 16)
_PK_DIST_TREE, _PK_DIST_MIN, _PK_DIST_MAX = _construct_pk_huffman(_PK_DIST_RLE, 64)
_PK_LIT_TREE, _PK_LIT_MIN, _PK_LIT_MAX = _construct_pk_huffman(_PK_LIT_RLE, 256)


def pkware_explode(data: bytes, max_output_size: int = MAX_MPQ_FILE_BYTES) -> bytes:
    """Decompress a PKWARE DCL Implode stream with strict output size cap."""
    if len(data) < 2:
        raise ValueError("Truncated PKWARE DCL stream")
    lit_mode = data[0]
    dict_bits = data[1]
    if lit_mode not in (0, 1):
        raise ValueError(f"Invalid PKWARE literal mode: {lit_mode}")
    if dict_bits not in (4, 5, 6):
        raise ValueError(f"Invalid PKWARE dictionary bits: {dict_bits}")

    pos = 2
    bit_buf = 0
    bit_cnt = 0

    def read_bits(n: int) -> int:
        nonlocal pos, bit_buf, bit_cnt
        while bit_cnt < n:
            if pos >= len(data):
                raise ValueError("Unexpected EOF in PKWARE DCL stream")
            bit_buf |= data[pos] << bit_cnt
            pos += 1
            bit_cnt += 8
        val = bit_buf & ((1 << n) - 1)
        bit_buf >>= n
        bit_cnt -= n
        return val

    def decode_sym(tree: dict[tuple[int, int], int], min_b: int, max_b: int) -> int:
        code = 0
        for blen in range(1, max_b + 1):
            code |= read_bits(1) << (blen - 1)
            if blen >= min_b:
                sym = tree.get((blen, code))
                if sym is not None:
                    return sym
        raise ValueError("Invalid Huffman code in PKWARE DCL stream")

    out = bytearray()
    while True:
        is_match = read_bits(1)
        if not is_match:
            if len(out) >= max_output_size:
                raise ValueError(f"PKWARE stream exceeds max_output_size ({max_output_size} bytes)")
            out.append(read_bits(8) if lit_mode == 0 else decode_sym(_PK_LIT_TREE, _PK_LIT_MIN, _PK_LIT_MAX))
            continue

        len_idx = decode_sym(_PK_LEN_TREE, _PK_LEN_MIN, _PK_LEN_MAX)
        length = _PK_LEN_BASE[len_idx]
        extra = _PK_LEN_EXTRA[len_idx]
        if extra:
            length += read_bits(extra)
        if length == 519:
            break

        if len(out) + length > max_output_size:
            raise ValueError(f"PKWARE stream exceeds max_output_size ({max_output_size} bytes)")

        dist_high = decode_sym(_PK_DIST_TREE, _PK_DIST_MIN, _PK_DIST_MAX)
        dist = ((dist_high << 2) | read_bits(2)) if length == 2 else ((dist_high << dict_bits) | read_bits(dict_bits))
        dist += 1
        if dist > len(out):
            raise ValueError(f"Invalid PKWARE back-reference distance {dist} > {len(out)}")
        for _ in range(length):
            out.append(out[-dist])

    return bytes(out)


@dataclass(frozen=True)
class MpqArchiveInfo:
    """Header metadata extracted from an MPQ v1 archive."""

    header_offset: int
    header_size: int
    archive_size: int
    format_version: int
    sector_size: int
    hash_table_entries: int
    block_table_entries: int


def _next_power_of_two(value: int, minimum: int = 16) -> int:
    size = minimum
    while size < value:
        size <<= 1
    return size


def _is_power_of_two(value: int) -> bool:
    return value > 0 and (value & (value - 1)) == 0


def write_mpq_v1(files: dict[str, bytes]) -> bytes:
    """
    Build a StarCraft 1.16.1-compatible MPQ v1 archive containing `files`.

    Files use the usual sector table (`MPQ_FILE_COMPRESS`), with each sector stored
    as is, because OpenBW rejects files without that table.
    """
    ordered_items: list[tuple[str, bytes]] = list(files.items())
    if LISTFILE_NAME not in files:
        listfile_text = "\r\n".join(name.replace("/", "\\") for name in files) + "\r\n"
        ordered_items.append((LISTFILE_NAME, listfile_text.encode("latin-1", errors="replace")))

    # OpenBW cannot read a file whose last sector is full, so use bigger sectors in that case
    sector_shift = next(
        shift
        for shift in range(MPQ_SECTOR_SHIFT_DEFAULT, 32)
        if all(not content or len(content) % (512 << shift) for _, content in ordered_items)
    )
    sector_size = 512 << sector_shift
    hash_count = _next_power_of_two(len(ordered_items) * 2, minimum=16)
    block_count = len(ordered_items)

    payloads = bytearray()
    block_entries: list[tuple[int, int, int, int]] = []
    hash_slots: list[tuple[int, int, int, int, int]] = [
        (0xFFFFFFFF, 0xFFFFFFFF, 0xFFFF, 0xFFFF, 0xFFFFFFFF) for _ in range(hash_count)
    ]

    current_offset = MPQ_HEADER_SIZE_V1
    for block_idx, (raw_name, content) in enumerate(ordered_items):
        norm_name = raw_name.replace("/", "\\")
        file_size = len(content)
        sector_starts = [*range(0, file_size, sector_size), file_size]
        table_size = 4 * len(sector_starts)
        blob = struct.pack(f"<{len(sector_starts)}I", *(table_size + s for s in sector_starts)) + content
        block_entries.append((current_offset, len(blob), file_size, MPQ_FILE_EXISTS | MPQ_FILE_COMPRESS))
        payloads.extend(blob)
        current_offset += len(blob)

        start_slot = mpq_hash(norm_name, MPQ_HASH_TABLE_OFFSET) & (hash_count - 1)
        name_a = mpq_hash(norm_name, MPQ_HASH_NAME_A)
        name_b = mpq_hash(norm_name, MPQ_HASH_NAME_B)
        slot = start_slot
        while hash_slots[slot][4] != 0xFFFFFFFF:
            slot = (slot + 1) & (hash_count - 1)
        hash_slots[slot] = (name_a, name_b, 0, 0, block_idx)

    hash_table_raw = b"".join(struct.pack("<IIHHI", *entry) for entry in hash_slots)
    hash_table_enc = mpq_encrypt(hash_table_raw, mpq_hash("(hash table)", MPQ_HASH_FILE_KEY))

    block_table_raw = b"".join(struct.pack("<IIII", *entry) for entry in block_entries)
    block_table_enc = mpq_encrypt(block_table_raw, mpq_hash("(block table)", MPQ_HASH_FILE_KEY))

    hash_table_offset = MPQ_HEADER_SIZE_V1 + len(payloads)
    block_table_offset = hash_table_offset + len(hash_table_enc)
    archive_size = block_table_offset + len(block_table_enc)

    header = struct.pack(
        "<4sIIHHIIII",
        MPQ_MAGIC,
        MPQ_HEADER_SIZE_V1,
        archive_size,
        MPQ_FORMAT_V1,
        sector_shift,
        hash_table_offset,
        block_table_offset,
        hash_count,
        block_count,
    )
    return header + bytes(payloads) + hash_table_enc + block_table_enc


def _find_mpq_header_offset(raw: bytes) -> int:
    limit = len(raw) - MPQ_HEADER_SIZE_V1 + 1
    for offset in range(0, max(0, limit), 512):
        if raw[offset : offset + 4] == MPQ_MAGIC:
            return offset
    raise ValueError("Not a valid MPQ archive (512-byte aligned MPQ\\x1a header not found)")


def _bounded_zlib_decompress(body: bytes, max_size: int) -> bytes:
    decomp = zlib.decompressobj()
    out = decomp.decompress(body, max_length=max_size + 1)
    if len(out) > max_size or decomp.unconsumed_tail:
        raise ValueError(f"Zlib sector exceeds expected size ({max_size} bytes)")
    out += decomp.flush()
    if len(out) > max_size:
        raise ValueError(f"Zlib sector exceeds expected size ({max_size} bytes)")
    return out


def _bounded_bz2_decompress(body: bytes, max_size: int) -> bytes:
    decomp = bz2.BZ2Decompressor()
    out = decomp.decompress(body, max_length=max_size + 1)
    if len(out) > max_size or not decomp.eof:
        raise ValueError(f"BZip2 sector exceeds expected size ({max_size} bytes)")
    return out


def _decompress_sector(sector: bytes, expected_size: int, flags: int) -> bytes:
    if expected_size < 0 or expected_size > MAX_MPQ_FILE_BYTES:
        raise ValueError(f"Invalid expected sector size: {expected_size}")
    if len(sector) == expected_size:
        return sector
    if flags & MPQ_FILE_IMPLODE:
        return pkware_explode(sector, max_output_size=expected_size)
    if flags & MPQ_FILE_COMPRESS:
        if not sector:
            return b""
        comp_mask = sector[0]
        body = sector[1:]
        if comp_mask == MPQ_COMP_ZLIB:
            return _bounded_zlib_decompress(body, expected_size)
        if comp_mask == MPQ_COMP_PKWARE:
            return pkware_explode(body, max_output_size=expected_size)
        if comp_mask == MPQ_COMP_BZIP2:
            return _bounded_bz2_decompress(body, expected_size)
        raise ValueError(f"Unsupported MPQ sector compression mask: 0x{comp_mask:02X}")
    return sector[:expected_size]


class MpqReader:
    """Read-only pure-Python MPQ v1 archive reader with strict bounds validation."""

    def __init__(self, raw: bytes) -> None:
        if len(raw) > MAX_MPQ_ARCHIVE_BYTES:
            raise ValueError(f"MPQ archive exceeds {MAX_MPQ_ARCHIVE_BYTES}-byte safety limit")
        self._raw = raw
        header_offset = _find_mpq_header_offset(raw)
        (
            magic,
            header_size,
            archive_size,
            format_version,
            sector_shift,
            hash_offset,
            block_offset,
            hash_count,
            block_count,
        ) = struct.unpack_from("<4sIIHHIIII", raw, header_offset)
        if magic != MPQ_MAGIC:
            raise ValueError("Invalid MPQ header magic")
        if sector_shift > MPQ_MAX_SECTOR_SHIFT:
            raise ValueError(f"Invalid MPQ sector_shift: {sector_shift}")
        if not _is_power_of_two(hash_count) or hash_count > MPQ_MAX_TABLE_ENTRIES:
            raise ValueError(
                f"Invalid MPQ hash_table_entries (must be power of two <= {MPQ_MAX_TABLE_ENTRIES}): {hash_count}"
            )
        if block_count > MPQ_MAX_TABLE_ENTRIES:
            raise ValueError(f"Invalid MPQ block_table_entries (> {MPQ_MAX_TABLE_ENTRIES}): {block_count}")

        ht_start = header_offset + hash_offset
        ht_end = ht_start + hash_count * 16
        bt_start = header_offset + block_offset
        bt_end = bt_start + block_count * 16
        if ht_end > len(raw) or bt_end > len(raw):
            raise ValueError("Truncated MPQ hash table or block table")

        self.info = MpqArchiveInfo(
            header_offset=header_offset,
            header_size=header_size,
            archive_size=archive_size,
            format_version=format_version,
            sector_size=512 << sector_shift,
            hash_table_entries=hash_count,
            block_table_entries=block_count,
        )

        ht_dec = mpq_decrypt(raw[ht_start:ht_end], mpq_hash("(hash table)", MPQ_HASH_FILE_KEY))
        self._hash_table: list[tuple[int, int, int, int, int]] = [
            struct.unpack_from("<IIHHI", ht_dec, i * 16) for i in range(hash_count)
        ]

        bt_dec = mpq_decrypt(raw[bt_start:bt_end], mpq_hash("(block table)", MPQ_HASH_FILE_KEY))
        self._block_table: list[tuple[int, int, int, int]] = [
            struct.unpack_from("<IIII", bt_dec, i * 16) for i in range(block_count)
        ]

    def _find_block_index(self, filename: str) -> int | None:
        norm = filename.replace("/", "\\")
        count = len(self._hash_table)
        start = mpq_hash(norm, MPQ_HASH_TABLE_OFFSET) & (count - 1)
        name_a = mpq_hash(norm, MPQ_HASH_NAME_A)
        name_b = mpq_hash(norm, MPQ_HASH_NAME_B)
        slot = start
        while True:
            entry_a, entry_b, _locale, _platform, block_idx = self._hash_table[slot]
            if block_idx == 0xFFFFFFFF:
                return None
            if entry_a == name_a and entry_b == name_b and block_idx < len(self._block_table):
                return block_idx
            slot = (slot + 1) & (count - 1)
            if slot == start:
                return None

    def has_file(self, filename: str) -> bool:
        return self._find_block_index(filename) is not None

    def get_file_flags(self, filename: str) -> int:
        idx = self._find_block_index(filename)
        if idx is None:
            raise FileNotFoundError(f"File not found in MPQ archive: {filename}")
        return self._block_table[idx][3]

    def _read_multi_sector_compressed(
        self, blob: bytes, file_size: int, flags: int, file_key: int, is_encrypted: bool
    ) -> bytes:
        sector_size = self.info.sector_size
        sector_count = (file_size + sector_size - 1) // sector_size
        has_crc = bool(flags & MPQ_FILE_SECTOR_CRC)
        table_entries = sector_count + 1 + (1 if has_crc else 0)
        table_bytes_len = table_entries * 4
        if len(blob) < table_bytes_len:
            raise ValueError("Truncated MPQ sector offset table")

        table_bytes = blob[:table_bytes_len]
        if is_encrypted:
            table_bytes = mpq_decrypt(table_bytes, (file_key - 1) & 0xFFFFFFFF)
        offsets = struct.unpack(f"<{table_entries}I", table_bytes)

        for i in range(sector_count):
            if offsets[i] < table_bytes_len or offsets[i] > offsets[i + 1] or offsets[i + 1] > len(blob):
                raise ValueError("Invalid or non-monotonic MPQ sector offsets")

        out = bytearray()
        for sec_idx in range(sector_count):
            sec_raw = blob[offsets[sec_idx] : offsets[sec_idx + 1]]
            if is_encrypted:
                sec_raw = mpq_decrypt(sec_raw, (file_key + sec_idx) & 0xFFFFFFFF)
            expected = min(sector_size, file_size - len(out))
            out.extend(_decompress_sector(sec_raw, expected, flags))
            if len(out) > file_size:
                raise ValueError("Decompressed MPQ file exceeds declared file_size")
        return bytes(out[:file_size])

    def read_file(self, filename: str) -> bytes:
        idx = self._find_block_index(filename)
        if idx is None:
            raise FileNotFoundError(f"File not found in MPQ archive: {filename}")
        file_pos, comp_size, file_size, flags = self._block_table[idx]
        if flags & MPQ_FILE_DELETE_MARKER or not (flags & MPQ_FILE_EXISTS):
            raise FileNotFoundError(f"File deleted or missing in MPQ archive: {filename}")
        if file_size > MAX_MPQ_FILE_BYTES:
            raise ValueError(f"MPQ file exceeds {MAX_MPQ_FILE_BYTES}-byte safety limit: {file_size}")

        data_start = self.info.header_offset + file_pos
        if data_start + comp_size > len(self._raw):
            raise ValueError("Truncated MPQ file payload")
        blob = self._raw[data_start : data_start + comp_size]
        if file_size == 0:
            return b""

        base_name = filename.replace("/", "\\").rsplit("\\", 1)[-1]
        file_key = mpq_hash(base_name, MPQ_HASH_FILE_KEY)
        if flags & MPQ_FILE_FIX_KEY:
            file_key = ((file_key + file_pos) ^ file_size) & 0xFFFFFFFF

        is_compressed = bool(flags & (MPQ_FILE_COMPRESS | MPQ_FILE_IMPLODE))
        is_single_unit = bool(flags & MPQ_FILE_SINGLE_UNIT)
        is_encrypted = bool(flags & MPQ_FILE_ENCRYPTED)

        if is_single_unit:
            chunk = mpq_decrypt(blob, file_key) if is_encrypted else blob
            return _decompress_sector(chunk, file_size, flags)[:file_size]

        if not is_compressed:
            if comp_size < file_size:
                raise ValueError("Truncated uncompressed MPQ file payload")
            if not is_encrypted:
                return blob[:file_size]
            sector_size = self.info.sector_size
            sector_count = (file_size + sector_size - 1) // sector_size
            out = bytearray()
            for sec_idx in range(sector_count):
                sec_start = sec_idx * sector_size
                sec_end = min(sec_start + sector_size, file_size)
                out.extend(mpq_decrypt(blob[sec_start:sec_end], (file_key + sec_idx) & 0xFFFFFFFF))
            return bytes(out[:file_size])

        return self._read_multi_sector_compressed(blob, file_size, flags, file_key, is_encrypted)

    def count_files(self) -> int:
        return sum(
            1 for _, _, _, flags in self._block_table if flags & MPQ_FILE_EXISTS and not flags & MPQ_FILE_DELETE_MARKER
        )

    def list_files(self) -> list[str]:
        if not self.has_file(LISTFILE_NAME):
            return []
        raw_list = self.read_file(LISTFILE_NAME).decode("latin-1", errors="replace")
        return [line.strip() for line in raw_list.splitlines() if line.strip()]


def read_bounded_bytes(path: Path, max_bytes: int = MAX_MPQ_ARCHIVE_BYTES) -> bytes:
    """Read a file safely after checking its stat size against `max_bytes`."""
    stat = path.stat()
    if stat.st_size > max_bytes:
        raise ValueError(f"File '{path.name}' ({stat.st_size} bytes) exceeds {max_bytes}-byte limit")
    return path.read_bytes()


def read_scx_chk(map_path: Path) -> bytes:
    """Extract `staredit\\scenario.chk` bytes from an `.scx` or `.scm` map file."""
    reader = MpqReader(read_bounded_bytes(map_path))
    return reader.read_file(SCENARIO_CHK_NAME)


def read_extra_files(map_path: Path) -> tuple[dict[str, bytes], int]:
    """Files besides `scenario.chk`, such as sounds, and how many more could not be read."""
    reader = MpqReader(read_bounded_bytes(map_path))
    files: dict[str, bytes] = {}
    for name in reader.list_files():
        if name.startswith("(") or name.replace("/", "\\").lower() == SCENARIO_CHK_NAME.lower():
            continue
        if reader.has_file(name):
            # shortcut: sounds with ADPCM compression are left out, add a decoder when a map needs them
            with contextlib.suppress(OSError, ValueError, zlib.error):
                files[name] = reader.read_file(name)
    internal = (SCENARIO_CHK_NAME, LISTFILE_NAME, "(attributes)", "(signature)")
    known = len({n.replace("/", "\\").lower() for n in files}) + sum(reader.has_file(n) for n in internal)
    return files, max(0, reader.count_files() - known)


def write_scx(map_path: Path, chk_bytes: bytes, extra_files: dict[str, bytes] | None = None) -> Path:
    """Atomically write a StarCraft 1.16.1-compatible `.scx` MPQ v1 file containing `staredit\\scenario.chk`."""
    files: dict[str, bytes] = {SCENARIO_CHK_NAME: chk_bytes}
    if extra_files:
        for name, data in extra_files.items():
            if name.replace("/", "\\").lower() != SCENARIO_CHK_NAME:
                files[name] = data
    archive_bytes = write_mpq_v1(files)
    atomic_write_bytes(map_path, archive_bytes)
    return map_path
