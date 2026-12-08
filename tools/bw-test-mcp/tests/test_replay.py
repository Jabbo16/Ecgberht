import json
import subprocess
from pathlib import Path

from bw_test_mcp.replay import analyze_screp_data, run_screp


def test_analyze_screp_extracts_build_order_and_spam_bursts():
    fake_screp = {
        "Header": {
            "Map": "Fighting Spirit",
            "Frames": 2400,
            "Type": {"Name": "Melee"},
            "Players": [
                {"ID": 0, "Name": "Ecgberht", "Race": {"Name": "Terran"}, "Type": {"Name": "Human"}, "Team": 1},
                {"ID": 1, "Name": "Blizzard AI", "Race": {"Name": "Protoss"}, "Type": {"Name": "Computer"}, "Team": 2},
            ],
        },
        "Computed": {
            "WinnerTeam": 1,
            "PlayerDescs": [
                {"PlayerID": 0, "APM": 180, "EAPM": 140, "CmdCount": 300, "EffectiveCmdCount": 240},
                {"PlayerID": 1, "APM": 40, "EAPM": 35, "CmdCount": 60, "EffectiveCmdCount": 55},
            ],
        },
        "Commands": {
            "Cmds": [
                {"Frame": 120, "PlayerID": 0, "Type": {"Name": "Train"}, "Unit": {"Name": "SCV"}},
                {
                    "Frame": 480,
                    "PlayerID": 0,
                    "Type": {"Name": "Build"},
                    "Unit": {"Name": "Supply Depot"},
                    "Pos": {"X": 10, "Y": 12},
                },
                {
                    "Frame": 900,
                    "PlayerID": 0,
                    "Type": {"Name": "Build"},
                    "Unit": {"Name": "Barracks"},
                    "Pos": {"X": 14, "Y": 12},
                },
                # 8 consecutive identical Right Clicks within 2 frames each -> duplicate_command_spam
                *[
                    {"Frame": 1000 + i * 2, "PlayerID": 0, "Type": {"Name": "Right Click"}, "Pos": {"X": 500, "Y": 500}}
                    for i in range(8)
                ],
            ]
        },
    }

    res = analyze_screp_data(fake_screp, commands_window=(990, 1030))
    assert res["map"] == "Fighting Spirit"
    assert res["analyzed_player_id"] == 0
    assert res["build_order_count"] == 3
    assert [b["item"] for b in res["build_order"]] == ["SCV", "Supply Depot", "Barracks"]
    assert any(a["type"] == "duplicate_command_spam" for a in res["anomalies"])
    assert len(res["commands_window"]) == 8


def test_run_screp_uses_utf8_for_korean_map_names(monkeypatch, tmp_path: Path):
    captured_kwargs = {}

    def fake_run(cmd, **kwargs):
        captured_kwargs.update(kwargs)
        payload = json.dumps({"Header": {"Map": "\x07단장의 \x06능선 1.1", "Frames": 100, "Players": []}})
        return subprocess.CompletedProcess(cmd, 0, stdout=payload, stderr="")

    monkeypatch.setattr(subprocess, "run", fake_run)
    data = run_screp(tmp_path / "screp.exe", tmp_path / "game.rep")
    assert captured_kwargs["encoding"] == "utf-8"
    assert captured_kwargs["errors"] == "replace"
    assert "단장의" in data["Header"]["Map"]

    res = analyze_screp_data(data)
    assert res["map"] == "단장의 능선 1.1"


def test_analyze_screp_extracts_chat_and_bot_forensics():
    cmds = [
        {"Frame": 1, "PlayerID": 0, "SenderSlotID": 1, "Type": {"Name": "Chat"}, "Message": "Chose: 14CC with UCB: 0.95"},
        {"Frame": 10, "PlayerID": 0, "SenderSlotID": 1, "Type": {"Name": "Chat"}, "Message": "BWAPI 4.2 Tournament Mode Engaged!"},
        {"Frame": 1034, "PlayerID": 0, "SenderSlotID": 1, "Type": {"Name": "Chat"}, "Message": "!"},
        {
            "Frame": 5327,
            "PlayerID": 0,
            "SenderSlotID": 1,
            "Type": {"Name": "Chat"},
            "Message": "Transitioning from 14CC to BioMech with UCB: 0.99",
        },
        # Early SCV scout oscillation (tag 77): Harvest1 <-> Move 5 times
        {"Frame": 800, "PlayerID": 0, "Type": {"Name": "Select"}, "UnitTags": [77]},
        {"Frame": 801, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Move"}, "Pos": {"X": 100, "Y": 100}},
        {"Frame": 810, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Harvest1"}, "Pos": {"X": 50, "Y": 50}},
        {"Frame": 818, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Move"}, "Pos": {"X": 100, "Y": 100}},
        {"Frame": 826, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Harvest1"}, "Pos": {"X": 50, "Y": 50}},
        {"Frame": 834, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Move"}, "Pos": {"X": 100, "Y": 100}},
        # Move <-> Attack Move 1-frame ping-pong on unit 200
        {"Frame": 4000, "PlayerID": 0, "Type": {"Name": "Select"}, "UnitTags": [200]},
        {"Frame": 4001, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Move"}},
        {"Frame": 4002, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Attack Move"}},
        {"Frame": 4003, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Move"}},
        {"Frame": 4004, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Attack Move"}},
        {"Frame": 4005, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Move"}},
        # Rapid Stop spam on unit 300
        {"Frame": 4500, "PlayerID": 0, "Type": {"Name": "Select"}, "UnitTags": [300]},
        *[{"Frame": 4501 + i * 2, "PlayerID": 0, "Type": {"Name": "Stop"}} for i in range(7)],
        # Repeated Build at same tile (Missile Turret @ 20, 30)
        *[
            {
                "Frame": 5000 + i * 24,
                "PlayerID": 0,
                "Type": {"Name": "Build"},
                "Unit": {"Name": "Missile Turret"},
                "Pos": {"X": 20, "Y": 30},
            }
            for i in range(4)
        ],
        # Consecutive Cancel Build latency spam
        {"Frame": 5200, "PlayerID": 0, "Type": {"Name": "Cancel Build"}},
        {"Frame": 5201, "PlayerID": 0, "Type": {"Name": "Cancel Build"}},
        {"Frame": 5202, "PlayerID": 0, "Type": {"Name": "Cancel Build"}},
    ]
    fake_screp = {
        "Header": {
            "Map": "Circuit Breaker",
            "Frames": 6000,
            "Type": {"Name": "Melee"},
            "Players": [
                {"SlotID": 1, "ID": 0, "Name": "Ecgberht", "Race": {"Name": "Terran"}, "Type": {"Name": "Human"}, "Team": 1},
                {"SlotID": 2, "ID": 1, "Name": "Venator", "Race": {"Name": "Protoss"}, "Type": {"Name": "Human"}, "Team": 2},
            ],
        },
        "Computed": {"WinnerTeam": 1, "PlayerDescs": []},
        "Commands": {"Cmds": cmds},
    }

    res = analyze_screp_data(fake_screp)
    hl = res["chat_highlights"]
    assert hl["chosen_strategy"] == "14CC with UCB: 0.95"
    assert hl["enemy_found"] == {"frame": 1034, "time": "00:43"}
    assert len(hl["transitions"]) == 1
    assert all("Tournament Mode" not in m["message"] for m in res["chat_messages"])

    anomaly_types = {a["type"] for a in res["anomalies"]}
    assert "scout_harvest_move_oscillation" in anomaly_types
    assert "move_attack_pingpong" in anomaly_types
    assert "unit_stop_spam" in anomaly_types
    assert "repeated_build_same_tile" in anomaly_types
    assert "cancel_build_spam" in anomaly_types

    stats = res["bot_micro_stats"]
    assert stats["scout_oscillation_units"] == 1
    assert stats["move_attack_pingpong_count"] == 4
    assert stats["stop_commands"] == 7
    assert stats["repeated_build_bursts"] == 1
    assert stats["cancel_build_bursts"] == 1
