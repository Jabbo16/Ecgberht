from __future__ import annotations

import struct
import zlib
from pathlib import Path

import pytest

from bw_map_mcp.mpq import (
    _PK_DIST_TREE,
    _PK_LEN_TREE,
    _PK_LIT_TREE,
    MPQ_COMP_ZLIB,
    MPQ_FILE_COMPRESS,
    MPQ_FILE_ENCRYPTED,
    MPQ_FILE_EXISTS,
    MPQ_FILE_FIX_KEY,
    MPQ_FILE_SINGLE_UNIT,
    MPQ_HASH_FILE_KEY,
    MPQ_HASH_NAME_A,
    MPQ_HASH_NAME_B,
    MPQ_HASH_TABLE_OFFSET,
    SCENARIO_CHK_NAME,
    MpqReader,
    mpq_decrypt,
    mpq_encrypt,
    mpq_hash,
    pkware_explode,
    read_extra_files,
    read_scx_chk,
    write_mpq_v1,
    write_scx,
)


def test_read_extra_files_returns_sounds_and_counts_unnamed_files(tmp_path: Path) -> None:
    sounds = {"staredit\\wav\\a.wav": b"RIFF"}
    named = write_scx(tmp_path / "named.scx", b"chk", sounds)
    assert read_extra_files(named) == (sounds, 0)

    unnamed = tmp_path / "unnamed.scx"
    unnamed.write_bytes(write_mpq_v1({SCENARIO_CHK_NAME: b"chk", "secret.wav": b"RIFF", "(listfile)": b""}))
    assert read_extra_files(unnamed) == ({}, 1)


def test_read_extra_files_skips_files_it_cannot_unpack(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    scx = write_scx(tmp_path / "map.scx", b"chk", {"staredit\\wav\\a.wav": b"RIFF", "b.txt": b"text"})
    original = MpqReader.read_file

    def read_file(self: MpqReader, filename: str) -> bytes:
        if filename.endswith(".wav"):
            raise ValueError("Unsupported MPQ sector compression mask: 0x41")
        return original(self, filename)

    monkeypatch.setattr(MpqReader, "read_file", read_file)
    assert read_extra_files(scx) == ({"b.txt": b"text"}, 1)


def test_pkware_huffman_tables_have_exact_unique_symbol_counts() -> None:
    assert len(_PK_LIT_TREE) == 256
    assert len(_PK_LEN_TREE) == 16
    assert len(_PK_DIST_TREE) == 64
    assert len(set(_PK_LIT_TREE.values())) == 256


def test_mpq_encrypt_decrypt_roundtrip() -> None:
    payload = b"StarCraft Brood War 1.16.1 Scenario CHK!!"
    key = mpq_hash("(hash table)", MPQ_HASH_FILE_KEY)
    enc = mpq_encrypt(payload, key)
    assert enc != payload
    assert mpq_decrypt(enc, key) == payload


@pytest.mark.parametrize(("size", "sector_size"), [(0, 4096), (5000, 4096), (4096, 8192), (8192, 16384)])
def test_writer_never_leaves_a_full_last_sector(size: int, sector_size: int) -> None:
    reader = MpqReader(write_mpq_v1({SCENARIO_CHK_NAME: b"x" * size}))
    assert reader.info.sector_size == sector_size
    assert reader.read_file(SCENARIO_CHK_NAME) == b"x" * size


def test_mpq_v1_writer_and_reader_roundtrip_legacy_flags(tmp_path: Path) -> None:
    chk_data = b"TYPE\x04\x00\x00\x00RAWB" + bytes(range(256)) * 40
    scx_path = tmp_path / "test_map.scx"
    write_scx(scx_path, chk_data, extra_files={"staredit\\wav\\ping.wav": b"RIFF1234"})

    reader = MpqReader(scx_path.read_bytes())
    assert reader.info.format_version == 0
    assert reader.info.sector_size == 4096
    assert reader.has_file(SCENARIO_CHK_NAME)
    assert reader.has_file("staredit/scenario.chk")

    flags = reader.get_file_flags(SCENARIO_CHK_NAME)
    assert flags == MPQ_FILE_EXISTS | MPQ_FILE_COMPRESS

    assert read_scx_chk(scx_path) == chk_data
    assert reader.read_file("staredit\\wav\\ping.wav") == b"RIFF1234"
    assert SCENARIO_CHK_NAME in reader.list_files()


def _build_custom_mpq(
    filename: str,
    file_blob: bytes,
    file_size: int,
    flags: int,
    leading_padding: int = 0,
    sector_shift: int = 3,
    hash_count: int = 16,
) -> bytes:
    slots = [(0xFFFFFFFF, 0xFFFFFFFF, 0xFFFF, 0xFFFF, 0xFFFFFFFF)] * hash_count
    slot = mpq_hash(filename, MPQ_HASH_TABLE_OFFSET) & (hash_count - 1)
    slots[slot] = (
        mpq_hash(filename, MPQ_HASH_NAME_A),
        mpq_hash(filename, MPQ_HASH_NAME_B),
        0,
        0,
        0,
    )
    ht_enc = mpq_encrypt(
        b"".join(struct.pack("<IIHHI", *e) for e in slots),
        mpq_hash("(hash table)", MPQ_HASH_FILE_KEY),
    )
    bt_enc = mpq_encrypt(
        struct.pack("<IIII", 32, len(file_blob), file_size, flags),
        mpq_hash("(block table)", MPQ_HASH_FILE_KEY),
    )
    ht_off = 32 + len(file_blob)
    bt_off = ht_off + len(ht_enc)
    arch_size = bt_off + len(bt_enc)
    header = struct.pack("<4sIIHHIIII", b"MPQ\x1a", 32, arch_size, 0, sector_shift, ht_off, bt_off, hash_count, 1)
    return (b"\x00" * leading_padding) + header + file_blob + ht_enc + bt_enc


def test_mpq_reader_handles_offset_header_zlib_and_encrypted_fix_key() -> None:
    plain = b"ABCD1234" * 800
    sec0 = bytes([MPQ_COMP_ZLIB]) + zlib.compress(plain[:4096])
    sec1 = bytes([MPQ_COMP_ZLIB]) + zlib.compress(plain[4096:])
    off_len = 12
    offsets = struct.pack("<3I", off_len, off_len + len(sec0), off_len + len(sec0) + len(sec1))
    archive = _build_custom_mpq(
        SCENARIO_CHK_NAME,
        offsets + sec0 + sec1,
        len(plain),
        MPQ_FILE_EXISTS | MPQ_FILE_COMPRESS,
        leading_padding=512,
    )
    reader = MpqReader(archive)
    assert reader.info.header_offset == 512
    assert reader.read_file(SCENARIO_CHK_NAME) == plain

    # Encrypted single-unit with FIX_KEY
    small = b"EncryptedChkPayload!"
    base_key = mpq_hash("scenario.chk", MPQ_HASH_FILE_KEY)
    fixed_key = ((base_key + 32) ^ len(small)) & 0xFFFFFFFF
    enc_blob = mpq_encrypt(small, fixed_key)
    enc_arch = _build_custom_mpq(
        SCENARIO_CHK_NAME,
        enc_blob,
        len(small),
        MPQ_FILE_EXISTS | MPQ_FILE_SINGLE_UNIT | MPQ_FILE_ENCRYPTED | MPQ_FILE_FIX_KEY,
    )
    assert MpqReader(enc_arch).read_file(SCENARIO_CHK_NAME) == small


def test_mpq_writer_is_deterministic() -> None:
    assert write_mpq_v1({SCENARIO_CHK_NAME: b"hello" * 100}) == write_mpq_v1({SCENARIO_CHK_NAME: b"hello" * 100})


def test_pkware_explode_coded_literals_lz77_and_bomb_cap() -> None:
    rev_lit = {sym: (blen, code) for (blen, code), sym in _PK_LIT_TREE.items()}
    rev_len = {sym: (blen, code) for (blen, code), sym in _PK_LEN_TREE.items()}
    rev_dist = {sym: (blen, code) for (blen, code), sym in _PK_DIST_TREE.items()}

    def pack_bits(bit_ops: list[tuple[int, int]], lit_mode: int, dict_bits: int) -> bytes:
        bits: list[int] = []
        for val, width in bit_ops:
            for i in range(width):
                bits.append((val >> i) & 1)
        out = bytearray([lit_mode, dict_bits])
        for i in range(0, len(bits), 8):
            byte = 0
            for j, bit in enumerate(bits[i : i + 8]):
                byte |= bit << j
            out.append(byte)
        return bytes(out)

    # lit_mode=1: emit 0x1A, 0xFF, 'A', then LZ77 back-reference repeating last byte (dist=1) length=4 -> 0x1A 0xFF AAAAA
    ops: list[tuple[int, int]] = []
    for sym in (0x1A, 0xFF, ord("A")):
        ops.append((0, 1))
        blen, code = rev_lit[sym]
        ops.append((code, blen))
    # Match length=4 -> len_idx=2 (base 4, extra 0), dist=1 -> dist-1=0 (high=0, low=0 in 4 bits)
    ops.append((1, 1))
    l_blen, l_code = rev_len[2]
    ops.append((l_code, l_blen))
    d_blen, d_code = rev_dist[0]
    ops.append((d_code, d_blen))
    ops.append((0, 4))
    # EOF length=519 -> len_idx=15 (base 264, extra 8 = 0xFF)
    ops.append((1, 1))
    eof_blen, eof_code = rev_len[15]
    ops.append((eof_code, eof_blen))
    ops.append((0xFF, 8))

    stream = pack_bits(ops, lit_mode=1, dict_bits=4)
    assert pkware_explode(stream) == bytes([0x1A, 0xFF]) + b"AAAAA"

    # Bomb cap enforcement
    with pytest.raises(ValueError, match="max_output_size"):
        pkware_explode(stream, max_output_size=4)


def test_mpq_security_rejects_bombs_and_corrupt_headers() -> None:
    with pytest.raises(ValueError, match="Not a valid MPQ"):
        MpqReader(b"not an mpq file at all")

    # Zlib decompression bomb (declares 16 bytes, decompresses to 5000 bytes)
    bomb_sec = bytes([MPQ_COMP_ZLIB]) + zlib.compress(b"A" * 5000)
    bomb_blob = struct.pack("<2I", 8, 8 + len(bomb_sec)) + bomb_sec
    bomb_arch = _build_custom_mpq(SCENARIO_CHK_NAME, bomb_blob, 16, MPQ_FILE_EXISTS | MPQ_FILE_COMPRESS)
    with pytest.raises(ValueError, match="exceeds expected size"):
        MpqReader(bomb_arch).read_file(SCENARIO_CHK_NAME)

    # Non-monotonic sector offsets
    bad_off_blob = struct.pack("<3I", 12, 20, 14) + b"\x00" * 16
    bad_off_arch = _build_custom_mpq(SCENARIO_CHK_NAME, bad_off_blob, 5000, MPQ_FILE_EXISTS | MPQ_FILE_COMPRESS)
    with pytest.raises(ValueError, match="non-monotonic"):
        MpqReader(bad_off_arch).read_file(SCENARIO_CHK_NAME)

    # Invalid sector_shift (> 12)
    bad_shift = struct.pack("<4sIIHHIIII", b"MPQ\x1a", 32, 64, 0, 20, 32, 32, 16, 0) + b"\x00" * 300
    with pytest.raises(ValueError, match="sector_shift"):
        MpqReader(bad_shift)

    # Non-power-of-two hash_count
    bad_ht = struct.pack("<4sIIHHIIII", b"MPQ\x1a", 32, 64, 0, 3, 32, 32, 12, 0) + b"\x00" * 300
    with pytest.raises(ValueError, match="power of two"):
        MpqReader(bad_ht)
