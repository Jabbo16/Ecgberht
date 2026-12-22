import json
from pathlib import Path

import pytest

from bw_test_mcp.bwapi_ini import patch_ini_text, temporary_bot_config, temporary_bwapi_ini


def test_patch_ini_preserves_comments_and_updates_keys():
    original = (
        "; BWAPI config\r\n"
        "[ai]\r\n"
        "ai = bwapi-data/AI/SomeBot.dll\r\n"
        "\r\n"
        "[auto_menu]\r\n"
        "; auto menu mode\r\n"
        "auto_menu = OFF\r\n"
        "map = maps/old.scx\r\n"
    )
    patched = patch_ini_text(
        original,
        {
            "ai": {"ai": "NULL"},
            "auto_menu": {
                "auto_menu": "SINGLE_PLAYER",
                "map": "maps\\test\\arena.scx",
                "save_replay": "maps\\replays\\r.rep",
            },
            "config": {"shared_memory": "ON"},
        },
    )
    assert "; BWAPI config" in patched
    assert "; auto menu mode" in patched
    assert "ai = NULL" in patched
    assert "auto_menu = SINGLE_PLAYER" in patched
    assert "map = maps\\test\\arena.scx" in patched
    assert "save_replay = maps\\replays\\r.rep" in patched
    assert "[config]\r\nshared_memory = ON" in patched


def test_temporary_bwapi_ini_restores_on_exception(tmp_path: Path):
    ini = tmp_path / "bwapi.ini"
    ini.write_text("[auto_menu]\nauto_menu = OFF\n", encoding="utf-8")

    with pytest.raises(RuntimeError):
        with temporary_bwapi_ini(ini, {"auto_menu": {"auto_menu": "SINGLE_PLAYER"}}):
            assert "SINGLE_PLAYER" in ini.read_text(encoding="utf-8")
            raise RuntimeError("boom")

    assert ini.read_text(encoding="utf-8") == "[auto_menu]\nauto_menu = OFF\n"


def test_temporary_bot_config_merges_and_restores(tmp_path: Path):
    cfg = tmp_path / "config.json"
    orig = {"bwapiConfig": {"localSpeed": -1, "frameSkip": 0}, "ecgConfig": {"enableCherryVisDump": False}}
    cfg.write_text(json.dumps(orig), encoding="utf-8")

    with temporary_bot_config(
        cfg, {"bwapiConfig": {"localSpeed": 0}, "ecgConfig": {"enableCherryVisDump": True, "testScenarioMode": True}}
    ):
        patched = json.loads(cfg.read_text(encoding="utf-8"))
        assert patched["bwapiConfig"]["localSpeed"] == 0
        assert patched["bwapiConfig"]["frameSkip"] == 0
        assert patched["ecgConfig"]["enableCherryVisDump"] is True
        assert patched["ecgConfig"]["testScenarioMode"] is True

    assert json.loads(cfg.read_text(encoding="utf-8")) == orig


def test_temporary_files_keep_windows_line_endings(tmp_path: Path):
    ini, cfg = tmp_path / "bwapi.ini", tmp_path / "config.json"
    ini.write_bytes(b"; caf\xe9\r\n[ai]\r\nai = NULL\r\n")
    cfg.write_bytes(b'{\r\n  "a": {"b": 1}\r\n}\r\n')
    before = ini.read_bytes(), cfg.read_bytes()

    with temporary_bwapi_ini(ini, {"ai": {"ai": "x.dll"}}), temporary_bot_config(cfg, {"a": {"b": 2}}):
        assert b"ai = x.dll\r\n" in ini.read_bytes()
    assert (ini.read_bytes(), cfg.read_bytes()) == before
