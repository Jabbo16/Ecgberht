from __future__ import annotations

import json
import subprocess
from pathlib import Path
from typing import Any

import pytest

from bw_map_mcp import openbw, server
from bw_map_mcp.chk import parse_chk
from bw_map_mcp.config import MapEnvConfig, save_local_config
from bw_map_mcp.mpq import read_scx_chk
from bw_map_mcp.presets import build_map_from_spec
from bw_map_mcp.regression import evaluate_regression_assertions
from bw_map_mcp.spec_compiler import compile_spec
from bw_map_mcp.validator import assess_openbw_compatibility, validate_chk_map


def _make_fake_openbw_dir(
    tmp_path: Path,
    include_mpqs: bool = True,
    include_launcher: bool = True,
) -> tuple[Path, Path | None]:
    obw_dir = tmp_path / "openbw"
    obw_dir.mkdir(parents=True, exist_ok=True)
    if include_mpqs:
        for mpq in ("StarDat.mpq", "BrooDat.mpq", "Patch_rt.mpq"):
            (obw_dir / mpq).write_bytes(b"MPQ\x1a")
    launcher: Path | None = None
    if include_launcher:
        launcher = obw_dir / "BWAPILauncher"
        launcher.write_bytes(b"\x7fELF")

    jar = tmp_path / "build" / "libs" / "Ecgberht.jar"
    jar.parent.mkdir(parents=True, exist_ok=True)
    jar.write_bytes(b"PK\x03\x04")
    return obw_dir, launcher


def test_openbw_environment_detection_requires_mpqs_and_launcher(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setattr(openbw, "_resolve_java_executable", lambda: "/usr/bin/java")

    # Missing MPQs -> not ready
    obw_m, b_m = _make_fake_openbw_dir(tmp_path / "m", include_mpqs=False, include_launcher=True)
    cfg_m = MapEnvConfig(
        repo_dir=tmp_path / "m",
        specs_dir=tmp_path / "m" / "specs",
        dist_dir=tmp_path / "m" / "dist",
        previews_dir=tmp_path / "m" / "previews",
        openbw_dir=obw_m,
        openbw_launcher=b_m,
    )
    res_m = openbw.check_openbw_environment(cfg_m)
    assert res_m["ready"] is False
    assert len(res_m["mpqs_missing"]) == 3

    # Missing launcher -> NOT ready (fail closed)
    obw_nb, _ = _make_fake_openbw_dir(tmp_path / "nb", include_mpqs=True, include_launcher=False)
    cfg_nb = MapEnvConfig(
        repo_dir=tmp_path / "nb",
        specs_dir=tmp_path / "nb" / "specs",
        dist_dir=tmp_path / "nb" / "dist",
        previews_dir=tmp_path / "nb" / "previews",
        openbw_dir=obw_nb,
        openbw_launcher=None,
    )
    res_nb = openbw.check_openbw_environment(cfg_nb)
    assert res_nb["ready"] is False
    assert res_nb["launcher_exists"] is False

    # Complete setup -> ready
    obw_ok, b_ok = _make_fake_openbw_dir(tmp_path / "ok", include_mpqs=True, include_launcher=True)
    cfg_ok = MapEnvConfig(
        repo_dir=tmp_path / "ok",
        specs_dir=tmp_path / "ok" / "specs",
        dist_dir=tmp_path / "ok" / "dist",
        previews_dir=tmp_path / "ok" / "previews",
        openbw_dir=obw_ok,
        openbw_launcher=b_ok,
    )
    res_ok = openbw.check_openbw_environment(cfg_ok)
    assert res_ok["ready"] is True
    assert res_ok["mpqs_missing"] == []
    assert res_ok["launcher_exists"] is True


def test_openbw_compatibility_assessment_native_vs_with_caveats() -> None:
    eco = build_map_from_spec({"preset": "economy_bench"})
    eco_val = validate_chk_map(eco)
    assert eco_val["openbw_compatibility"]["compatible"] is True
    assert eco_val["openbw_compatibility"]["rating"] == "native"
    assert eco_val["openbw_compatibility"]["caveats"] == []

    arena = build_map_from_spec(
        {
            "preset": "micro_arena",
            "triggers": [
                {"type": "ai_script", "player": 1, "script": "suicide_random"},
                {"type": "set_alliance", "player": 0, "target_player": 1, "status": "enemy"},
            ],
        }
    )
    obw_compat = assess_openbw_compatibility(arena)
    assert obw_compat["compatible"] is True
    assert obw_compat["rating"] == "with_caveats"
    assert [c.split()[0] for c in obw_compat["caveats"]] == ["RunAiScript", "SetAlliance"]


def test_openbw_env_isolation_confinement_and_security_guards(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    # Poison host env with secrets, linker injection, and ambient BWAPI_CONFIG_*
    monkeypatch.setenv("LD_PRELOAD", "/tmp/evil.so")
    monkeypatch.setenv("JAVA_TOOL_OPTIONS", "-agentlib:evil")
    monkeypatch.setenv("BWAPI_CONFIG_AI__AI", "/tmp/evil_ai.so")
    monkeypatch.setenv("SECRET_API_TOKEN", "super-secret")

    obw_dir, launcher = _make_fake_openbw_dir(tmp_path, include_mpqs=True)
    cfg = MapEnvConfig(
        repo_dir=tmp_path,
        specs_dir=tmp_path / "specs",
        dist_dir=tmp_path / "dist",
        previews_dir=tmp_path / "previews",
        openbw_dir=obw_dir,
        openbw_launcher=launcher,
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
        {
            "game_type": "USE_MAP_SETTINGS",
            "mode": "SINGLE_PLAYER",
            "enemy_race": "Protoss",
            "enemy_count": 0,
            "max_frames": 4800,
        },
        enable_ui=False,
    )
    assert env["OPENBW_ENABLE_UI"] == "0"
    assert env["BWAPI_CONFIG_AUTO_MENU__GAME_TYPE"] == "USE MAP SETTINGS"
    assert env["BWAPI_CONFIG_AUTO_MENU__ENEMY_COUNT"] == "0"
    assert "BWAPI_CONFIG_AI__AI" not in env
    assert env["OPENBW_MPQ_PATH"] == str(obw_dir.resolve())
    assert env["ECGBERHT_MAX_FRAMES"] == "4800"
    assert env["LD_LIBRARY_PATH"] == str(obw_dir.resolve())
    # Must NOT leak host secrets, LD_PRELOAD, or JAVA_TOOL_OPTIONS
    assert "LD_PRELOAD" not in env
    assert "JAVA_TOOL_OPTIONS" not in env
    assert "SECRET_API_TOKEN" not in env

    # Reject MULTIPLAYER, invalid game_type, control chars, and OOB enemy_count
    with pytest.raises(ValueError, match="SINGLE_PLAYER"):
        openbw.build_openbw_env(cfg, "maps/a.scx", {"mode": "MULTIPLAYER"})
    with pytest.raises(ValueError, match="Unsupported OpenBW game_type"):
        openbw.build_openbw_env(cfg, "maps/a.scx", {"game_type": "HACKED"})
    with pytest.raises(ValueError, match="control characters"):
        openbw.build_openbw_env(cfg, "maps/a.scx\n[ai]\nai=evil.so", {})
    with pytest.raises(ValueError, match="between 0 and 7"):
        openbw.build_openbw_env(cfg, "maps/a.scx", {"enemy_count": 9})

    # Reject arbitrary launcher name, launcher outside openbw_dir and symlink escaping openbw_dir
    evil_so = obw_dir / "evil.so"
    evil_so.write_bytes(b"\x7fELF")
    with pytest.raises(ValueError, match="Unsupported OpenBW launcher"):
        openbw.validate_openbw_launcher(evil_so, openbw_dir=obw_dir)

    outside_launcher = tmp_path / "BWAPILauncher"
    outside_launcher.write_bytes(b"\x7fELF")
    with pytest.raises(ValueError, match="must reside inside openbw_dir"):
        openbw.validate_openbw_launcher(outside_launcher, openbw_dir=obw_dir)
    symlink_launcher = obw_dir / "BWAPILauncher.exe"
    symlink_launcher.symlink_to(outside_launcher)
    with pytest.raises(ValueError, match="must reside inside openbw_dir"):
        openbw.validate_openbw_launcher(symlink_launcher, openbw_dir=obw_dir)

    # save_local_config rejects empty strings and repo-root JSON overwrite outside bw-test-mcp
    cfg_file = tmp_path / "local_config.json"
    with pytest.raises(ValueError, match="cannot be empty"):
        save_local_config({"openbw_dir": ""}, config_path=cfg_file)
    with pytest.raises(ValueError, match="inside"):
        save_local_config({"bw_test_mcp_scenarios": str(tmp_path / "local_config.json")}, config_path=cfg_file)


def test_sync_map_to_openbw_converts_elapsed_time_to_frames(tmp_path: Path) -> None:
    obw_dir, launcher = _make_fake_openbw_dir(tmp_path)
    cfg = MapEnvConfig(
        repo_dir=tmp_path,
        specs_dir=tmp_path / "specs",
        dist_dir=tmp_path / "dist",
        previews_dir=tmp_path / "previews",
        openbw_dir=obw_dir,
        openbw_launcher=launcher,
    )
    order = {"type": "order_units", "player": 1, "elapsed_seconds": 100}
    spec = {"scenario_name": "obw_time", "map": {"preset": "economy_bench", "triggers": [order]}}
    compiled = compile_spec(cfg, spec, sync_to_starcraft=False, sync_scenarios_json=False, render_preview=False)
    source = Path(compiled["dist_scx_path"])

    dest, _ = openbw.sync_map_to_openbw(cfg, source, "obw_time")

    assert parse_chk(read_scx_chk(source)).triggers[-1].conditions[0].amount == 100
    assert parse_chk(read_scx_chk(dest)).triggers[-1].conditions[0].amount == 1500


def test_check_openbw_environment_rejects_32bit_linux_java(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    java = tmp_path / "java"
    monkeypatch.setattr(openbw, "_resolve_java_executable", lambda: str(java))
    cfg = MapEnvConfig(repo_dir=tmp_path, specs_dir=tmp_path, dist_dir=tmp_path, previews_dir=tmp_path)

    java.write_bytes(b"\x7fELF\x01")
    assert openbw.check_openbw_environment(cfg)["java_32bit_not_supported"] is True
    java.write_bytes(b"\x7fELF\x02")
    assert openbw.check_openbw_environment(cfg)["java_32bit_not_supported"] is False


def test_run_openbw_scenario_lifecycle_exceptions_and_telemetry_strictness(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    obw_dir, launcher = _make_fake_openbw_dir(tmp_path, include_mpqs=True)
    (tmp_path / "build" / "libs" / "config.json").write_text(
        '{"ecgConfig": {"forceStrat": "", "sscait": true}}', encoding="utf-8"
    )
    specs_dir = tmp_path / "specs"
    specs_dir.mkdir()
    spec_file = specs_dir / "obw_eco_test.json"
    spec_file.write_text(
        '{"scenario_name": "obw_eco_test", "map": {"preset": "economy_bench"}, '
        '"scenario": {"game_type": "MELEE", "mode": "SINGLE_PLAYER", "max_frames": 3600, '
        '"bot_config_overrides": {"ecgConfig": {"forceStrat": "BioMechFE"}}}, '
        '"assertions": {"max_exceptions": 0}}',
        encoding="utf-8",
    )

    cfg = MapEnvConfig(
        repo_dir=tmp_path,
        specs_dir=specs_dir,
        dist_dir=tmp_path / "dist",
        previews_dir=tmp_path / "previews",
        openbw_dir=obw_dir,
        openbw_launcher=launcher,
    )
    monkeypatch.setattr(openbw, "RUNS_DIR", tmp_path / "runs")
    shared_memory = tmp_path / "shm"
    shared_memory.mkdir()
    (shared_memory / "bwapi_shared_memory_99999").touch()
    (shared_memory / "bwapi_shared_memory_game_list").touch()
    monkeypatch.setattr(openbw, "SHARED_MEMORY_DIR", shared_memory)
    monkeypatch.setattr(openbw, "_resolve_java_executable", lambda: "/usr/bin/java")
    monkeypatch.setattr(server, "resolve_map_config", lambda **_kwargs: cfg)

    calls: list[list[str]] = []

    class _FakeProc:
        def __init__(self, cmd: list[str], cwd: str, stdout: Any, **_kwargs: Any) -> None:
            calls.append(cmd)
            self.is_game = cmd == [str(launcher.resolve())]
            self.pid = 99999
            self.returncode = 0
            stdout.write(b"Ecgberht OpenBW match finished cleanly\n")
            (Path(cwd) / "trace.json").write_text("{}", encoding="utf-8")

        def poll(self) -> int | None:
            return self.returncode

        def wait(self, timeout: int | None = None) -> int:
            return self.returncode

        def terminate(self) -> None:
            pass

        def kill(self) -> None:
            pass

    monkeypatch.setattr(subprocess, "Popen", _FakeProc)

    res = server.run_openbw_regression(scenario_name="obw_eco_test", timeout_seconds=30)
    assert res["verdict"]["passed"] is True
    assert res["run"]["ok"] is True
    assert res["run"]["backend"] == "openbw"
    assert res["openbw_compatibility"]["rating"] == "native"
    assert calls[0] == [str(launcher.resolve())]
    assert f"-Djava.library.path={obw_dir.resolve()}" in calls[1]
    assert not list(shared_memory.iterdir())
    bot_config = json.loads((tmp_path / "runs" / res["run"]["meta"]["run_id"] / "config.json").read_text())
    assert bot_config["ecgConfig"]["forceStrat"] == "BioMechFE"
    assert bot_config["ecgConfig"]["enableCherryVisDump"] is True
    assert bot_config["ecgConfig"]["sscait"] is True

    class _LoopingProc(_FakeProc):
        def poll(self) -> int | None:
            return None

    with monkeypatch.context() as patch:
        patch.setattr(subprocess, "Popen", _LoopingProc)
        patch.setattr(openbw, "_terminate_proc_group", lambda _proc: None)
        patch.setattr(openbw, "MAX_BOT_LOG_BYTES", -1)
        looping = server.run_openbw_regression(scenario_name="obw_eco_test", timeout_seconds=30)
    assert looping["run"]["ok"] is False
    assert "endless loop" in looping["run"]["error"]

    class _GameClosedProc(_FakeProc):
        def poll(self) -> int | None:
            return 1 if self.is_game else None

    with monkeypatch.context() as patch:
        patch.setattr(subprocess, "Popen", _GameClosedProc)
        patch.setattr(openbw, "_terminate_proc_group", lambda _proc: None)
        patch.setattr(openbw, "BOT_EXIT_SECONDS", 0)
        closed = server.run_openbw_regression(scenario_name="obw_eco_test", timeout_seconds=30)
    assert closed["run"]["ok"] is False
    assert "The game closed" in closed["run"]["error"]

    class _NoJavaProc(_FakeProc):
        def __init__(self, cmd: list[str], cwd: str, stdout: Any, **_kwargs: Any) -> None:
            super().__init__(cmd, cwd, stdout)
            if not self.is_game:
                raise OSError("Java did not start")
            assert not list(shared_memory.iterdir()), "An old game list must not reach the bot"
            (shared_memory / "bwapi_shared_memory_game_list").touch()

    stopped: list[Any] = []
    (shared_memory / "bwapi_shared_memory_game_list").touch()
    with monkeypatch.context() as patch:
        patch.setattr(subprocess, "Popen", _NoJavaProc)
        patch.setattr(openbw, "_terminate_proc_group", stopped.append)
        with pytest.raises(OSError, match="Java did not start"):
            server.run_openbw_regression(scenario_name="obw_eco_test", timeout_seconds=30)
    assert [proc.is_game for proc in stopped] == [True]
    assert not list(shared_memory.iterdir())

    class _HalfTraceProc(_FakeProc):
        def __init__(self, cmd: list[str], cwd: str, stdout: Any, **_kwargs: Any) -> None:
            super().__init__(cmd, cwd, stdout)
            (Path(cwd) / "trace.json").write_text('{"logs": [', encoding="utf-8")

    monkeypatch.setattr(subprocess, "Popen", _HalfTraceProc)
    half = server.run_openbw_regression(scenario_name="obw_eco_test", timeout_seconds=30)
    assert half["run"]["ok"] is False
    assert half["run"]["cherryvis_summary"] is None

    # Non-zero exit must mark ok=False even with a trace
    class _CrashProc(_FakeProc):
        def __init__(self, cmd: list[str], cwd: str, stdout: Any, **_kwargs: Any) -> None:
            super().__init__(cmd, cwd, stdout)
            self.returncode = 139  # SIGSEGV

    monkeypatch.setattr(subprocess, "Popen", _CrashProc)
    crashed = server.run_openbw_regression(scenario_name="obw_eco_test", timeout_seconds=30)
    assert crashed["run"]["ok"] is False
    assert crashed["verdict"]["passed"] is False

    # Regression evaluator must NOT silently pass telemetry assertions when CherryVis/replay is absent
    missing_tel = evaluate_regression_assertions(
        {"max_exceptions": 0, "max_supply_block_frames": 100, "forbidden_anomalies": ["command_spam_spike"]},
        {**res["run"], "cherryvis_summary": None},
    )
    assert missing_tel["passed"] is False
    assert {f["check"]: f["actual"] for f in missing_tel["failures"]} == {
        "max_supply_block_frames": "telemetry_missing",
        "forbidden_anomalies": "telemetry_missing",
    }
