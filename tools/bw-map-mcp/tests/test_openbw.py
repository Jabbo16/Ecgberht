from __future__ import annotations

import subprocess
from pathlib import Path
from typing import Any

import pytest

from bw_map_mcp import openbw, server
from bw_map_mcp.config import MapEnvConfig
from bw_map_mcp.presets import build_map_from_spec
from bw_map_mcp.spec_compiler import compile_spec
from bw_map_mcp.validator import assess_openbw_compatibility, validate_chk_map


def _make_fake_openbw_dir(tmp_path: Path, include_mpqs: bool = True) -> tuple[Path, Path, Path, Path]:
    obw_dir = tmp_path / "openbw"
    obw_dir.mkdir(parents=True, exist_ok=True)
    if include_mpqs:
        for mpq in ("StarDat.mpq", "BrooDat.mpq", "Patch_rt.mpq"):
            (obw_dir / mpq).write_bytes(b"MPQ\x1a")
    launcher = obw_dir / "BWAPILauncher"
    launcher.write_text("#!/bin/sh\n", encoding="utf-8")
    bridge = obw_dir / "libBWAPI4JBridge.so"
    bridge.write_bytes(b"\x7fELF")

    jar = tmp_path / "build" / "libs" / "Ecgberht.jar"
    jar.parent.mkdir(parents=True, exist_ok=True)
    jar.write_bytes(b"PK\x03\x04")
    return obw_dir, launcher, bridge, jar


def test_openbw_environment_detection_missing_vs_ready(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(openbw.shutil, "which", lambda name: "/usr/bin/java" if "java" in name else None)

    obw_missing, launcher, bridge, _jar = _make_fake_openbw_dir(tmp_path / "m", include_mpqs=False)
    cfg_missing = MapEnvConfig(
        repo_dir=tmp_path / "m",
        specs_dir=tmp_path / "m" / "specs",
        dist_dir=tmp_path / "m" / "dist",
        previews_dir=tmp_path / "m" / "previews",
        openbw_dir=obw_missing,
        openbw_launcher=launcher,
        openbw_bridge_lib=bridge,
    )
    res_missing = openbw.check_openbw_environment(cfg_missing)
    assert res_missing["ready"] is False
    assert len(res_missing["mpqs_missing"]) == 3

    obw_ok, launcher_ok, bridge_ok, _jar_ok = _make_fake_openbw_dir(tmp_path / "ok", include_mpqs=True)
    cfg_ok = MapEnvConfig(
        repo_dir=tmp_path / "ok",
        specs_dir=tmp_path / "ok" / "specs",
        dist_dir=tmp_path / "ok" / "dist",
        previews_dir=tmp_path / "ok" / "previews",
        openbw_dir=obw_ok,
        openbw_launcher=launcher_ok,
        openbw_bridge_lib=bridge_ok,
    )
    res_ok = openbw.check_openbw_environment(cfg_ok)
    assert res_ok["ready"] is True
    assert res_ok["mpqs_missing"] == []
    assert res_ok["launcher_ok"] is True
    assert res_ok["bridge_lib_exists"] is True


def test_openbw_compatibility_assessment_native_vs_with_caveats() -> None:
    # Economy bench has no UMS Order/Victory/AI triggers -> native OpenBW rating
    eco = build_map_from_spec({"preset": "economy_bench"})
    eco_val = validate_chk_map(eco)
    assert eco_val["openbw_compatibility"]["compatible"] is True
    assert eco_val["openbw_compatibility"]["rating"] == "native"
    assert eco_val["openbw_compatibility"]["caveats"] == []

    # Micro arena uses Order + Victory/Defeat triggers -> with_caveats rating
    arena = build_map_from_spec(
        {"preset": "micro_arena", "units": [{"unit": "marine", "owner": 0, "tile_x": 20, "tile_y": 32}]}
    )
    obw_compat = assess_openbw_compatibility(arena)
    assert obw_compat["compatible"] is True
    assert obw_compat["rating"] == "with_caveats"
    assert any("Victory" in c for c in obw_compat["caveats"])
    assert any("Order" in c for c in obw_compat["caveats"])


def test_openbw_env_builder_sync_and_launcher_allowlist(tmp_path: Path) -> None:
    obw_dir, launcher, bridge, _jar = _make_fake_openbw_dir(tmp_path, include_mpqs=True)
    cfg = MapEnvConfig(
        repo_dir=tmp_path,
        specs_dir=tmp_path / "specs",
        dist_dir=tmp_path / "dist",
        previews_dir=tmp_path / "previews",
        openbw_dir=obw_dir,
        openbw_launcher=launcher,
        openbw_bridge_lib=bridge,
    )

    compiled = compile_spec(
        cfg,
        {"scenario_name": "obw_eco", "map": {"preset": "economy_bench"}},
        sync_to_starcraft=False,
        sync_to_openbw=True,
        sync_scenarios_json=False,
        render_preview=False,
    )
    assert compiled["openbw_scx_path"] is not None
    assert Path(compiled["openbw_scx_path"]).is_file()

    env = openbw.build_openbw_env(
        cfg,
        "maps/BroodWar/test/generated/obw_eco.scx",
        {"game_type": "USE_MAP_SETTINGS", "mode": "SINGLE_PLAYER", "enemy_race": "Protoss", "enemy_count": 1},
        enable_ui=False,
    )
    assert env["OPENBW_ENABLE_UI"] == "0"
    assert env["BWAPI_CONFIG_AUTO_MENU__GAME_TYPE"] == "USE MAP SETTINGS"
    assert env["BWAPI_CONFIG_AUTO_MENU__MAP"] == "maps/BroodWar/test/generated/obw_eco.scx"
    assert env["BWAPI_CONFIG_AI__AI"].endswith("libBWAPI4JBridge.so")

    # Reject non-allowlisted launcher binary
    evil = tmp_path / "sh"
    evil.write_text("", encoding="utf-8")
    with pytest.raises(ValueError, match="Unsupported OpenBW launcher binary"):
        openbw.validate_openbw_launcher(evil)


def test_run_openbw_scenario_and_mcp_tool_mocked(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    obw_dir, launcher, bridge, _jar = _make_fake_openbw_dir(tmp_path, include_mpqs=True)
    specs_dir = tmp_path / "specs"
    specs_dir.mkdir()
    spec_file = specs_dir / "obw_eco_test.json"
    spec_file.write_text(
        '{"scenario_name": "obw_eco_test", "map": {"preset": "economy_bench"}, '
        '"scenario": {"game_type": "MELEE", "mode": "SINGLE_PLAYER"}, "assertions": {"max_exceptions": 0}}',
        encoding="utf-8",
    )

    cfg = MapEnvConfig(
        repo_dir=tmp_path,
        specs_dir=specs_dir,
        dist_dir=tmp_path / "dist",
        previews_dir=tmp_path / "previews",
        openbw_dir=obw_dir,
        openbw_launcher=launcher,
        openbw_bridge_lib=bridge,
    )
    monkeypatch.setattr(openbw.shutil, "which", lambda name: "/usr/bin/java" if "java" in name else None)
    monkeypatch.setattr(server, "resolve_map_config", lambda **_kwargs: cfg)

    calls: list[list[str]] = []

    class _FakeProc:
        def __init__(self, cmd: list[str], **_kwargs: Any) -> None:
            calls.append(cmd)
            self.returncode = 0

        def poll(self) -> int | None:
            return self.returncode

        def communicate(self, timeout: int | None = None) -> tuple[str, str]:
            return ("Ecgberht OpenBW match finished cleanly\n", "")

        def terminate(self) -> None:
            pass

        def kill(self) -> None:
            pass

        def wait(self, timeout: int | None = None) -> int:
            return 0

    monkeypatch.setattr(subprocess, "Popen", _FakeProc)

    res = server.run_openbw_regression(scenario_name="obw_eco_test", timeout_seconds=30)
    assert res["verdict"]["passed"] is True
    assert res["run"]["backend"] == "openbw"
    assert res["run"]["bot_log_errors"]["exception_count"] == 0
    assert res["openbw_compatibility"]["rating"] == "native"
    assert len(calls) == 2
    assert "-Dbwapi4j.bridgeType=OPENBW" in calls[1]
