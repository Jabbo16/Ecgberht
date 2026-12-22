from __future__ import annotations

import json
import os
import subprocess
import time
from pathlib import Path
from typing import Any

import pytest

from bw_test_mcp import scdocker
from bw_test_mcp.config import EnvConfig
from bw_test_mcp.scdocker import (
    _analyze_local_scdocker_dir,
    _is_nostart_result,
    _LaunchStagger,
    _parse_frames_csv,
    _parse_unit_events_csv,
    _to_wsl_path,
    run_scdocker_batch,
    run_scdocker_match,
)


def test_parse_frames_csv(tmp_path: Path) -> None:
    p = tmp_path / "frames_0.csv"
    p.write_text(
        "frame_count,frame_time_max,frame_time_avg,num_actions,minerals_gathered,minerals_spent,gas_gathered,gas_spent,supply_used,supply_total\n"
        "24,5,1.2,3,50,50,0,0,10,20\n"
        "48,62,4.5,5,60,0,8,0,12,20\n",
        encoding="utf-8",
    )
    out = _parse_frames_csv(p)
    assert out["final_frame"] == 48
    assert out["max_frame_time_ms"] == 62.0
    assert out["seconds_over_55ms"] == 1
    assert out["peak_supply_used"] == 6
    assert out["minerals_gathered"] == 110


def test_parse_unit_events_csv(tmp_path: Path) -> None:
    p = tmp_path / "unit_events_0.csv"
    p.write_text(
        'frame_number,event_type,player_owned,unit_id,unit_type,unit_position\n'
        '100,unitComplete,true,1,Terran_Marine,"(10,10)"\n'
        '200,unitDestroy,true,1,Terran_Marine,"(20,20)"\n'
        '250,unitShow,false,99,Zerg_Lurker,"(30,30)"\n'
        '260,unitShow,false,99,Zerg_Lurker,"(30,30)"\n'
        '300,unitDestroy,false,99,Zerg_Lurker,"(30,30)"\n',
        encoding="utf-8",
    )
    out = _parse_unit_events_csv(p)
    assert out["own_completed"]["Terran_Marine"] == 1
    assert out["own_lost"]["Terran_Marine"] == 1
    assert out["enemy_seen"]["Zerg_Lurker"] == 1
    assert out["enemy_destroyed"]["Zerg_Lurker"] == 1


def test_analyze_local_scdocker_dir_with_trace(tmp_path: Path) -> None:
    (tmp_path / "scores_0.json").write_text(
        json.dumps({"is_winner": True, "is_crashed": False, "timed_out": False, "kill_score": 5000}),
        encoding="utf-8",
    )
    (tmp_path / "scores_1.json").write_text(
        json.dumps({"is_winner": False, "is_crashed": False, "timed_out": False, "kill_score": 1200}),
        encoding="utf-8",
    )
    (tmp_path / "trace.json").write_text(
        json.dumps(
            {
                "board_updates": {"0": {"minerals": "50", "supply": "4/10"}},
                "game_values": {
                    "win": True,
                    "startStrat": "ProxyEightRax",
                    "endStrat": "FullBio",
                    "durationFrames": 7200,
                    "supplyBlockedFrames": 48,
                    "productionIdleFrames": 12,
                },
                "logs": [],
            }
        ),
        encoding="utf-8",
    )
    out = _analyze_local_scdocker_dir(tmp_path, screp_exe=None, meta={"run_id": "test_run"})
    assert out["ok"] is True
    assert out["win"] is True
    assert out["start_strat"] == "ProxyEightRax"
    assert out["end_strat"] == "FullBio"
    assert out["cherryvis_summary"]["game_values"]["supplyBlockedFrames"] == 48


@pytest.mark.parametrize("game_id", ['x"; touch pwned; "', "$(id)", "../runs", "a/b", ""])
def test_analyze_rejects_game_ids_with_shell_or_path_characters(tmp_path: Path, game_id: str) -> None:
    with pytest.raises(ValueError, match="Invalid game id"):
        scdocker.analyze_scdocker_game(EnvConfig(repo_dir=tmp_path), game_id)


def test_analyze_keeps_the_meta_of_a_failed_run(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(scdocker, "RUNS_DIR", tmp_path)
    run_dir = tmp_path / "run_1"
    run_dir.mkdir()
    (run_dir / "bot.log").write_text("started", encoding="utf-8")
    meta = '{"run_id": "run_1", "scenario": "x"}'
    (run_dir / "meta.json").write_text(meta, encoding="utf-8")

    scdocker.analyze_scdocker_game(EnvConfig(repo_dir=tmp_path), "run_1")
    assert (run_dir / "meta.json").read_text(encoding="utf-8") == meta


def test_sync_quotes_bot_names_and_returns_the_full_name(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    ai_dir = tmp_path / "bot" / "AI"
    ai_dir.mkdir(parents=True)
    entry = ai_dir / "$(id).dll"
    entry.write_bytes(b"x")
    bot = {"name": "Test $(id) Bot", "race": "Zerg", "ai_dir": str(ai_dir), "entry_file": str(entry)}
    scripts: list[str] = []

    def fake_run(script: str, **_kwargs: Any) -> subprocess.CompletedProcess[str]:
        scripts.append(script)
        return subprocess.CompletedProcess([], 0, "", "")

    monkeypatch.setattr(scdocker, "_run_linux", fake_run)
    monkeypatch.setattr(scdocker, "get_installed_bot", lambda _name: bot)
    monkeypatch.setattr(scdocker, "resolve_map_for_scdocker", lambda *_a, **_k: (None, "sscait/(2)Benzene.scx"))

    out = scdocker.sync_opponent_and_map_to_scdocker(
        cfg=EnvConfig(repo_dir=tmp_path), opponent_bot="test", map_path="sscait/(2)Benzene.scx"
    )
    assert out["opponent_bot"] == "Test $(id) Bot"
    assert "\"$SCBW_DIR\"/bots/'Test $(id) Bot'/AI/'$(id).dll'" in scripts[-1]


@pytest.mark.skipif(os.name == "nt", reason="Process groups are POSIX only")
def test_run_linux_timeout_kills_child_processes(tmp_path: Path) -> None:
    marker = tmp_path / "marker"
    with pytest.raises(subprocess.TimeoutExpired):
        scdocker._run_linux(f"(sleep 1; touch '{marker}') & wait", timeout=0.2)
    time.sleep(1.2)
    assert not marker.exists()


def test_batch_keeps_other_results_when_one_game_fails(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(scdocker, "sync_ecgberht_to_scdocker", lambda **_k: {})
    monkeypatch.setattr(scdocker, "sync_opponent_and_map_to_scdocker", lambda **_k: {"scbw_map_rel": "a.scx"})
    outcomes = iter([RuntimeError("no docker"), {"ok": True, "win": True, "meta": {}}])

    def fake_match(**_kwargs: Any) -> dict[str, Any]:
        outcome = next(outcomes)
        if isinstance(outcome, Exception):
            raise outcome
        return outcome

    monkeypatch.setattr(scdocker, "run_scdocker_match", fake_match)
    out = run_scdocker_batch(cfg=EnvConfig(repo_dir=tmp_path), opponent_bot="test", games=2, parallel=1)
    assert out["ok"] is False
    assert out["failed_games"] == 1
    assert out["wins"] == 1
    assert "no docker" in out["games"][0]["error"]


def test_to_wsl_path() -> None:
    p = _to_wsl_path(Path("D:/Users/jabbo/test.jar"))
    assert p.endswith("/test.jar")


def test_is_nostart_result_detection() -> None:
    assert _is_nostart_result({"nostart": True}) is True
    assert _is_nostart_result({"opponent_nostart": True}) is True
    assert _is_nostart_result({"scores": {"ecgberht": {"is_nostart": True}}}) is True
    assert _is_nostart_result({"scores": {"opponent": {"is_nostart": True}}}) is True
    assert _is_nostart_result({"nostart": False, "scores": {"ecgberht": {"is_nostart": False}}}) is False


def test_launch_stagger_paces_consecutive_slots(monkeypatch: pytest.MonkeyPatch) -> None:
    now = [100.0]
    sleeps: list[float] = []

    monkeypatch.setattr(scdocker.time, "monotonic", lambda: now[0])
    monkeypatch.setattr(scdocker.time, "sleep", lambda s: sleeps.append(s))

    stagger = _LaunchStagger(3.0)
    d0 = stagger.wait_for_slot()
    d1 = stagger.wait_for_slot()
    d2 = stagger.wait_for_slot()
    assert [d0, d1, d2] == [0.0, 3.0, 6.0]
    assert sleeps == [3.0, 6.0]

    # Once wall clock advances past the reserved slots, next launch is immediate
    now[0] = 120.0
    assert stagger.wait_for_slot() == 0.0


def test_run_scdocker_match_retries_once_on_nostart(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setattr(scdocker, "RUNS_DIR", tmp_path)
    monkeypatch.setattr(scdocker.time, "sleep", lambda _s: None)

    attempts: list[dict[str, Any]] = [
        {
            "ok": True,
            "win": False,
            "crashed": True,
            "nostart": True,
            "opponent_nostart": False,
            "meta": {"run_id": "run_nostart_1"},
            "scores": {"ecgberht": {"is_nostart": True}, "opponent": {"is_nostart": False}},
        },
        {
            "ok": True,
            "win": True,
            "crashed": False,
            "nostart": False,
            "opponent_nostart": False,
            "meta": {"run_id": "run_ok_2"},
            "scores": {"ecgberht": {"is_nostart": False}, "opponent": {"is_nostart": False}},
        },
    ]
    (tmp_path / "run_ok_2").mkdir()

    calls = 0

    def fake_attempt(**_kwargs: Any) -> dict[str, Any]:
        nonlocal calls
        res = attempts[calls]
        calls += 1
        return res

    monkeypatch.setattr(scdocker, "_run_scdocker_attempt", fake_attempt)
    cfg = EnvConfig(repo_dir=tmp_path)

    out = run_scdocker_match(
        cfg=cfg,
        opponent_bot="NLPRbot",
        skip_sync=True,
        nostart_retries=1,
        retry_backoff_seconds=0.1,
    )
    assert calls == 2
    assert out["win"] is True
    assert out["nostart_retries_used"] == 1
    assert out["meta"]["previous_nostart_run_ids"] == ["run_nostart_1"]
    saved_meta = json.loads((tmp_path / "run_ok_2" / "meta.json").read_text(encoding="utf-8"))
    assert saved_meta["nostart_retries_used"] == 1
    assert saved_meta["previous_nostart_run_ids"] == ["run_nostart_1"]


def test_run_scdocker_match_does_not_retry_normal_loss(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setattr(scdocker, "RUNS_DIR", tmp_path)
    calls = 0

    def fake_attempt(**_kwargs: Any) -> dict[str, Any]:
        nonlocal calls
        calls += 1
        return {
            "ok": True,
            "win": False,
            "crashed": False,
            "nostart": False,
            "opponent_nostart": False,
            "meta": {"run_id": "run_loss_1"},
            "scores": {"ecgberht": {"is_nostart": False}, "opponent": {"is_nostart": False}},
        }

    monkeypatch.setattr(scdocker, "_run_scdocker_attempt", fake_attempt)
    cfg = EnvConfig(repo_dir=tmp_path)

    out = run_scdocker_match(cfg=cfg, opponent_bot="NLPRbot", skip_sync=True, nostart_retries=2)
    assert calls == 1
    assert out["win"] is False
    assert out["nostart_retries_used"] == 0


def test_run_scdocker_batch_staggers_and_reports_nostart_retries(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setattr(scdocker, "RUNS_DIR", tmp_path)
    monkeypatch.setattr(scdocker, "sync_ecgberht_to_scdocker", lambda **_k: {"bot_name": "Ecgberht"})
    monkeypatch.setattr(
        scdocker,
        "sync_opponent_and_map_to_scdocker",
        lambda **_k: {"opponent_bot": "NLPRbot", "scbw_map_rel": "sscait/(2)Benzene.scx", "synced_from_local": True},
    )

    stagger_slots = 0
    orig_wait = _LaunchStagger.wait_for_slot

    def counting_wait(self: _LaunchStagger) -> float:
        nonlocal stagger_slots
        stagger_slots += 1
        return orig_wait(self)

    monkeypatch.setattr(_LaunchStagger, "wait_for_slot", counting_wait)
    monkeypatch.setattr(scdocker.time, "sleep", lambda _s: None)

    attempt_num = 0

    def fake_attempt(**_kwargs: Any) -> dict[str, Any]:
        nonlocal attempt_num
        attempt_num += 1
        is_ns = attempt_num == 1
        return {
            "ok": True,
            "win": not is_ns,
            "crashed": is_ns,
            "opponent_crashed": False,
            "nostart": is_ns,
            "opponent_nostart": False,
            "timed_out": False,
            "meta": {"run_id": f"r{attempt_num}", "has_trace": False},
            "scores": {"ecgberht": {"is_nostart": is_ns}, "opponent": {"is_nostart": False}},
        }

    monkeypatch.setattr(scdocker, "_run_scdocker_attempt", fake_attempt)
    cfg = EnvConfig(repo_dir=tmp_path)

    summary = run_scdocker_batch(
        cfg=cfg,
        opponent_bot="NLPRbot",
        games=2,
        parallel=2,
        persist_learning=False,
        stagger_seconds=3.0,
        nostart_retries=1,
    )
    assert summary["wins"] == 2
    assert summary["nostarts"] == 0
    assert summary["nostart_retries_total"] == 1
    assert stagger_slots == 3  # 2 initial launches + 1 retry slot


def test_run_scdocker_match_forwards_scenario_game_type_and_test_mode(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    repo = tmp_path / "repo"
    specs_dir = repo / "tools" / "bw-map-mcp" / "specs"
    specs_dir.mkdir(parents=True)
    (specs_dir / "reg_test_ums.json").write_text(
        json.dumps(
            {
                "scenario_name": "reg_test_ums",
                "scenario": {
                    "game_type": "USE_MAP_SETTINGS",
                    "max_frames": 2400,
                    "timeout_seconds": 95,
                    "bot_config_overrides": {"ecgConfig": {"testScenarioMode": True}},
                },
            }
        ),
        encoding="utf-8",
    )

    monkeypatch.setattr(scdocker, "RUNS_DIR", tmp_path)
    synced: dict[str, Any] = {}
    captured_attempt: dict[str, Any] = {}

    def fake_sync_ecg(**kwargs: Any) -> dict[str, Any]:
        synced["ecg"] = kwargs
        return {"bot_name": kwargs["bot_name"]}

    def fake_sync_opp(**kwargs: Any) -> dict[str, Any]:
        synced["opp"] = kwargs
        return {"opponent_bot": kwargs["opponent_bot"], "scbw_map_rel": "test/generated/reg_test_ums.scx"}

    def fake_attempt(**kwargs: Any) -> dict[str, Any]:
        captured_attempt.update(kwargs)
        return {
            "ok": True,
            "win": True,
            "crashed": False,
            "nostart": False,
            "opponent_nostart": False,
            "meta": {"run_id": "run_ums_1"},
            "scores": {"ecgberht": {"is_nostart": False}, "opponent": {"is_nostart": False}},
        }

    (tmp_path / "run_ums_1").mkdir()
    monkeypatch.setattr(scdocker, "sync_ecgberht_to_scdocker", fake_sync_ecg)
    monkeypatch.setattr(scdocker, "sync_opponent_and_map_to_scdocker", fake_sync_opp)
    monkeypatch.setattr(scdocker, "_run_scdocker_attempt", fake_attempt)

    cfg = EnvConfig(repo_dir=repo)
    out = run_scdocker_match(cfg=cfg, opponent_bot="NLPRbot", scenario="reg_test_ums")
    assert out["win"] is True
    assert synced["ecg"]["test_scenario_mode"] is True
    assert synced["ecg"]["bot_name"] == "Ecgberht_scenario"
    assert synced["opp"]["map_path"] == "maps/BroodWar/test/generated/reg_test_ums.scx"
    assert captured_attempt["game_type"] == "USE_MAP_SETTINGS"
    assert captured_attempt["max_frames"] == 2400
    assert captured_attempt["timeout_seconds"] == 95

    with pytest.raises(ValueError, match="Unsupported sc-docker game_type"):
        run_scdocker_match(cfg=cfg, opponent_bot="NLPRbot", game_type="INVALID_MODE", skip_sync=True)


def test_extract_chats_and_alerts_captures_opening_abort(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    screp_exe = tmp_path / "screp.exe"
    screp_exe.write_text("", encoding="utf-8")
    replay_path = tmp_path / "match.rep"
    replay_path.write_text("", encoding="utf-8")

    fake_screp = {
        "Header": {
            "Players": [
                {"ID": 0, "Name": "Ecgberht"},
                {"ID": 1, "Name": "Opponent"},
            ]
        },
        "Commands": {
            "Cmds": [
                {"Frame": 24, "PlayerID": 0, "Type": {"Name": "Chat"}, "Message": "lets pick SiegeExpand"},
                {
                    "Frame": 2400,
                    "PlayerID": 0,
                    "Type": {"Name": "Chat"},
                    "Message": "Aborting opening SiegeExpand to BioMech due to pressure",
                },
            ]
        },
    }

    class FakeProc:
        returncode = 0
        stdout = json.dumps(fake_screp)

    monkeypatch.setattr(scdocker.subprocess, "run", lambda *_a, **_k: FakeProc())

    out = scdocker._extract_chats_and_alerts(None, screp_exe, replay_path)
    assert out["start_strat"] == "SiegeExpand"
    assert out["end_strat"] == "BioMech"
    assert out["alerts"] == ["01:40 Aborting opening SiegeExpand to BioMech due to pressure"]
