import io
import json
import zipfile
from pathlib import Path

import pytest

from bw_test_mcp import sscait


def test_list_sscait_bots_from_cache(tmp_path: Path, monkeypatch):
    cache_file = tmp_path / "sscait_cache.json"
    cache_file.write_text(
        json.dumps(
            [
                {
                    "name": "Stardust",
                    "race": "Protoss",
                    "botType": "AI_MODULE",
                    "status": "Enabled",
                    "wins": 100,
                    "losses": 5,
                },
                {
                    "name": "PurpleWave",
                    "race": "Protoss",
                    "botType": "JAVA_JNI",
                    "status": "Enabled",
                    "wins": 90,
                    "losses": 10,
                },
                {
                    "name": "ZZZKBot",
                    "race": "Zerg",
                    "botType": "AI_MODULE",
                    "status": "Disabled",
                    "wins": 50,
                    "losses": 50,
                },
            ]
        ),
        encoding="utf-8",
    )
    # Force network call to fail so cache fallback is exercised
    monkeypatch.setattr(sscait, "_http_get_bytes", lambda url, timeout=15: (_ for _ in ()).throw(OSError("offline")))

    res = sscait.list_sscait_bots(race="Protoss", enabled_only=True, cache_path=cache_file)
    assert res["from_cache"] is True
    assert res["matched_count"] == 2
    assert {b["name"] for b in res["bots"]} == {"Stardust", "PurpleWave"}

    dll_only = sscait.list_sscait_bots(bot_type="AI_MODULE", enabled_only=True, cache_path=cache_file)
    assert dll_only["matched_count"] == 1
    assert dll_only["bots"][0]["name"] == "Stardust"


def test_download_sscait_bot_extracts_zip_and_bwapi_dll(tmp_path: Path, monkeypatch):
    cache_file = tmp_path / "sscait_cache.json"
    cache_file.write_text(
        json.dumps(
            [
                {
                    "name": "TestZerg",
                    "race": "Zerg",
                    "botType": "AI_MODULE",
                    "botBinary": "https://example.invalid/TestZerg.zip",
                    "bwapiDLL": "https://example.invalid/BWAPI_440.dll",
                    "update": "2026-01-01",
                }
            ]
        ),
        encoding="utf-8",
    )

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("TestZerg.dll", b"FAKE_DLL_BYTES")
        zf.writestr("config.txt", b"hello")
    zip_bytes = buf.getvalue()

    def fake_get(url: str, timeout: int = 25) -> bytes:
        if url.endswith(".zip"):
            return zip_bytes
        if url.endswith(".dll"):
            return b"FAKE_BWAPI_440"
        raise OSError("offline catalog")

    monkeypatch.setattr(sscait, "_http_get_bytes", fake_get)

    bots_dir = tmp_path / "bots"
    out = sscait.download_sscait_bot("TestZerg", bots_dir=bots_dir, cache_path=cache_file)
    assert out["already_installed"] is False
    bot = out["bot"]
    assert bot["name"] == "TestZerg"
    assert bot["race"] == "Zerg"
    assert bot["bot_type"] == "AI_MODULE"
    assert Path(bot["entry_file"]).name == "TestZerg.dll"
    assert Path(bot["bwapi_dll"]).read_bytes() == b"FAKE_BWAPI_440"

    # Second lookup via list_installed_bots / get_installed_bot
    assert len(sscait.list_installed_bots(bots_dir=bots_dir)) == 1
    assert sscait.get_installed_bot("testzerg", bots_dir=bots_dir)["name"] == "TestZerg"

    # A failed forced download keeps the installed bot
    def offline(url: str, timeout: int = 25) -> bytes:
        raise OSError("offline")

    monkeypatch.setattr(sscait, "_http_get_bytes", offline)
    with pytest.raises(OSError, match="offline"):
        sscait.download_sscait_bot("TestZerg", force=True, bots_dir=bots_dir, cache_path=cache_file)
    assert Path(bot["entry_file"]).read_bytes() == b"FAKE_DLL_BYTES"


def test_safe_bot_dirname_rejects_parent_folder():
    with pytest.raises(ValueError, match="Invalid bot name"):
        sscait._safe_bot_dirname("..")


def test_install_local_bot_infers_types(tmp_path: Path):
    bots_dir = tmp_path / "bots"
    jar_file = tmp_path / "MyJavaBot.jar"
    jar_file.write_bytes(b"PK_FAKE_JAR")
    dll_file = tmp_path / "BWAPI.dll"
    dll_file.write_bytes(b"BWAPI_DLL")

    res = sscait.install_local_bot(
        name="MyJavaBot",
        race="Protoss",
        binary_path=str(jar_file),
        bwapi_dll_path=str(dll_file),
        bots_dir=bots_dir,
    )
    bot = res["bot"]
    assert bot["bot_type"] == "JAVA_JNI"
    assert Path(bot["entry_file"]).exists()
    assert Path(bot["bwapi_dll"]).exists()
