from __future__ import annotations

import json
from pathlib import Path

from bw_test_mcp.scdocker import (
    _analyze_local_scdocker_dir,
    _parse_frames_csv,
    _parse_unit_events_csv,
    _to_wsl_path,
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


def test_to_wsl_path() -> None:
    p = _to_wsl_path(Path("D:/Users/jabbo/test.jar"))
    assert p.endswith("/test.jar")
