from pathlib import Path

from bw_test_mcp.config import MCP_ROOT
from bw_test_mcp.runner import _detect_bwheadless_capabilities, _prepare_opponent_installpath, build_bot_overrides

BASE_INI = """\
[ai]
ai     = NULL
ai_dbg = NULL

[auto_menu]
auto_menu = SINGLE_PLAYER
save_replay = maps\\replays\\old.rep

[config]
holiday = ON
shared_memory = ON
"""


def test_prepare_opponent_installpath_isolates_dll_bot(tmp_path: Path):
    base_ini = tmp_path / "base_bwapi.ini"
    base_ini.write_text(BASE_INI, encoding="utf-8")

    opp_root = tmp_path / "bots" / "Stardust"
    (opp_root / "AI").mkdir(parents=True)
    (opp_root / "read").mkdir(parents=True)
    (opp_root / "read" / "learning.json").write_text('{"ok": true}', encoding="utf-8")
    dll_path = opp_root / "AI" / "Stardust.dll"
    dll_path.write_bytes(b"DLL")

    installed_opp = {
        "name": "Stardust",
        "race": "Protoss",
        "bot_type": "AI_MODULE",
        "entry_file": str(dll_path),
        "ai_dir": str(opp_root / "AI"),
    }

    run_dir = tmp_path / "run_1"
    run_dir.mkdir()
    opp_install = _prepare_opponent_installpath(
        run_dir, base_ini, installed_opp, str(dll_path), "maps/replays/test.rep"
    )

    opp_ini = (opp_install / "bwapi-data" / "bwapi.ini").read_text(encoding="utf-8")
    assert str(dll_path) in opp_ini
    assert "auto_menu = OFF" in opp_ini
    assert (opp_install / "bwapi-data" / "read" / "learning.json").exists()
    # Original base_ini must remain untouched
    assert base_ini.read_text(encoding="utf-8") == BASE_INI


def test_prepare_opponent_installpath_uses_null_for_client_bots(tmp_path: Path):
    base_ini = tmp_path / "base_bwapi.ini"
    base_ini.write_text(BASE_INI, encoding="utf-8")

    opp_root = tmp_path / "bots" / "JavaBot"
    (opp_root / "AI").mkdir(parents=True)
    jar_path = opp_root / "AI" / "JavaBot.jar"
    jar_path.write_bytes(b"JAR")

    installed_opp = {
        "name": "JavaBot",
        "race": "Zerg",
        "bot_type": "JAVA_JNI",
        "entry_file": str(jar_path),
        "ai_dir": str(opp_root / "AI"),
    }

    run_dir = tmp_path / "run_2"
    run_dir.mkdir()
    opp_install = _prepare_opponent_installpath(run_dir, base_ini, installed_opp, None, "maps/replays/test.rep")

    opp_ini = (opp_install / "bwapi-data" / "bwapi.ini").read_text(encoding="utf-8")
    assert "ai     = NULL" in opp_ini
    assert "ai_dbg = NULL" in opp_ini
    assert "shared_memory = ON" in opp_ini
    assert "speed_override = 0" in opp_ini


def test_build_bot_overrides_precedence():
    scenario = {"bot_config_overrides": {"ecgConfig": {"forceStrat": "FullBio", "testScenarioMode": False}}}
    ecg = build_bot_overrides(scenario, "USE_MAP_SETTINGS")["ecgConfig"]
    assert (ecg["forceStrat"], ecg["testScenarioMode"], ecg["enableCherryVisDump"]) == ("FullBio", False, True)
    assert ecg["debugConsole"] is True  # Exceptions must reach the log
    ecg = build_bot_overrides(scenario, "MELEE", force_strat="BioMech", test_scenario_mode=True)["ecgConfig"]
    assert (ecg["forceStrat"], ecg["testScenarioMode"]) == ("BioMech", True)
    assert build_bot_overrides({}, "USE_MAP_SETTINGS")["ecgConfig"]["testScenarioMode"] is True
    assert "testScenarioMode" not in build_bot_overrides({}, "MELEE")["ecgConfig"]


def test_detect_bwheadless_capabilities_distinguishes_bytekeeper_and_tscmoo():
    bytekeeper_bin = MCP_ROOT / "bin" / "bwheadless_lf3.exe"
    if bytekeeper_bin.exists():
        caps = _detect_bwheadless_capabilities(bytekeeper_bin)
        assert caps["host_takes_count"] is True
        assert caps["supports_gamespeed"] is True

    tscmoo_bin = MCP_ROOT / "bin" / "bwheadless.exe"
    if tscmoo_bin.exists():
        caps = _detect_bwheadless_capabilities(tscmoo_bin)
        assert caps["host_takes_count"] is False
        assert caps["supports_gamespeed"] is False
