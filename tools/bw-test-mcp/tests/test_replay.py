import json
import subprocess
from pathlib import Path

from bw_test_mcp import server
from bw_test_mcp.replay import (
    analyze_screp_data,
    classify_protoss_build,
    classify_terran_build,
    classify_tvz_bio_sequence,
    classify_zerg_build,
    merge_replay_facts,
    run_replay_engine,
    run_screp,
    select_opening_events,
)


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


def test_same_order_for_different_units_is_not_spam():
    cmds = []
    for i in range(10):
        base = {"Frame": 1000 + i, "PlayerID": 0}
        cmds.append({**base, "Type": {"Name": "Select"}, "UnitTags": [i]})
        cmds.append({**base, "Type": {"Name": "Right Click"}, "Pos": {"X": 500, "Y": 500}})
    data = {"Header": {"Players": [{"ID": 0, "Name": "Ecgberht"}]}, "Commands": {"Cmds": cmds}}
    assert not any(a["type"] == "duplicate_command_spam" for a in analyze_screp_data(data)["anomalies"])


def test_analyze_screp_accepts_null_commands():
    data = {"Header": {"Players": [{"ID": 0, "Name": "Ecgberht"}]}, "Commands": {"Cmds": None}}
    assert analyze_screp_data(data)["build_order_count"] == 0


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


def _b(unit: str, seconds: int) -> dict:
    return {"kind": "building", "unit": unit, "frame": seconds * 24, "seconds": seconds, "time": f"{seconds // 60:02d}:{seconds % 60:02d}"}


def test_opening_classifiers_terran_protoss_zerg_and_tvz_bio():
    assert classify_terran_build([_b("Supply Depot", 40), _b("Command Center", 95), _b("Barracks", 110)]) == "CC first"
    assert classify_terran_build([_b("Supply Depot", 40), _b("Barracks", 75), _b("Command Center", 140)]) == "Early CC / 1-Rax expand"
    assert classify_terran_build([_b("Barracks", 70), _b("Refinery", 90), _b("Academy", 160), _b("Factory", 260)]) == "Fast Academy / bio"
    assert classify_terran_build([_b("Barracks", 70), _b("Factory", 140), _b("Factory", 180), _b("Command Center", 240)]) == "2-Fac before expand"
    assert classify_terran_build([_b("Barracks", 70), _b("Factory", 140), _b("Starport", 210), _b("Command Center", 280)]) == "1-1-1 / Starport before expand"

    assert classify_protoss_build([_b("Pylon", 35), _b("Forge", 70), _b("Nexus", 110), _b("Gateway", 160)]) == "Forge expand"
    assert classify_protoss_build([_b("Pylon", 35), _b("Gateway", 65), _b("Gateway", 105), _b("Nexus", 200)]) == "2-Gate before expand"
    assert classify_protoss_build([_b("Pylon", 35), _b("Nexus", 90), _b("Gateway", 115)]) == "Nexus first"

    assert classify_zerg_build([_b("Hatchery", 75), _b("Spawning Pool", 95)]) == "Hatch before Pool"
    assert classify_zerg_build([_b("Spawning Pool", 70), _b("Lair", 150), _b("Hatchery", 210)]) == "1-Hatch Lair before expand"
    assert classify_zerg_build([_b("Spawning Pool", 65), _b("Hatchery", 110)]) == "Pool before expand"

    tvz_events = [_b("Barracks", 70), _b("Academy", 180), _b("Engineering Bay", 220)]
    seq = classify_tvz_bio_sequence(tvz_events, "T", "Z", {"Marine": 14, "Medic": 4})
    assert seq is not None
    assert seq["name"] == "Academy -> Engineering Bay"

    tvz_ebay_first = [_b("Barracks", 70), _b("Engineering Bay", 160), _b("Academy", 200)]
    seq2 = classify_tvz_bio_sequence(tvz_ebay_first, "T", "Z", {"Marine": 12})
    assert seq2 is not None
    assert seq2["name"] == "Engineering Bay -> Academy"
    assert classify_tvz_bio_sequence(tvz_events, "T", "P", {"Marine": 20}) is None

    # EVENT_LIMITS caps Supply Depot to 1 and drops post-8min buildings
    many_events = [
        _b("Supply Depot", 40),
        _b("Supply Depot", 110),
        _b("Barracks", 75),
        _b("Barracks", 150),
        _b("Barracks", 210),
        _b("Command Center", 140),
        _b("Factory", 520),  # > 8 min
    ]
    opening = select_opening_events(many_events, "T")
    assert [e["unit"] for e in opening] == ["Supply Depot", "Barracks", "Barracks", "Command Center"]
    assert opening[-1]["label"] == "02:20 Command Center (expansion 1)"


def test_analyze_screp_summarizes_both_players_and_deduplicates_build_retries():
    fake_screp = {
        "Header": {
            "Map": "Polypoid",
            "Frames": 9600,
            "Type": {"Name": "Melee"},
            "Players": [
                {"SlotID": 1, "ID": 0, "Name": "Ecgberht", "Race": {"Name": "Terran"}, "Type": {"Name": "Human"}, "Team": 1},
                {"SlotID": 2, "ID": 1, "Name": "MadMixZ", "Race": {"Name": "Zerg"}, "Type": {"Name": "Human"}, "Team": 2},
            ],
        },
        "Computed": {"WinnerTeam": 2, "PlayerDescs": []},
        "Commands": {
            "Cmds": [
                # Ecgberht: Barracks + duplicate Build retry at same tile + Academy + EBay + Stim + Marines
                {"Frame": 1600, "PlayerID": 0, "Type": {"Name": "Build"}, "Unit": {"Name": "Barracks"}, "Pos": {"X": 10, "Y": 10}},
                {"Frame": 1624, "PlayerID": 0, "Type": {"Name": "Build"}, "Unit": {"Name": "Barracks"}, "Pos": {"X": 10, "Y": 10}},
                {"Frame": 1648, "PlayerID": 0, "Type": {"Name": "Build"}, "Unit": {"Name": "Barracks"}, "Pos": {"X": 10, "Y": 10}},
                {"Frame": 3800, "PlayerID": 0, "Type": {"Name": "Build"}, "Unit": {"Name": "Academy"}, "Pos": {"X": 15, "Y": 10}},
                {"Frame": 4400, "PlayerID": 0, "Type": {"Name": "Build"}, "Unit": {"Name": "Engineering Bay"}, "Pos": {"X": 18, "Y": 10}},
                {"Frame": 5000, "PlayerID": 0, "Type": {"Name": "Tech"}, "Tech": {"Name": "Stim Packs"}},
                {"Frame": 5002, "PlayerID": 0, "Type": {"Name": "Tech"}, "Tech": {"Name": "Stim Packs"}},  # deduped
                *[{"Frame": 2000 + i * 100, "PlayerID": 0, "Type": {"Name": "Train"}, "Unit": {"Name": "Marine"}} for i in range(12)],
                # MadMixZ: 12 Hatch before Pool + Lair + Hydras
                {"Frame": 1700, "PlayerID": 1, "Type": {"Name": "Build"}, "Unit": {"Name": "Hatchery"}, "Pos": {"X": 100, "Y": 100}},
                {"Frame": 2200, "PlayerID": 1, "Type": {"Name": "Build"}, "Unit": {"Name": "Spawning Pool"}, "Pos": {"X": 95, "Y": 95}},
                {"Frame": 4200, "PlayerID": 1, "Type": {"Name": "Select"}, "UnitTags": [901]},
                {"Frame": 4201, "PlayerID": 1, "Type": {"Name": "Building Morph"}, "Unit": {"Name": "Lair"}},
                {"Frame": 5200, "PlayerID": 1, "Type": {"Name": "Upgrade"}, "Upgrade": {"Name": "Metabolic Boost"}},
                *[{"Frame": 3000 + i * 50, "PlayerID": 1, "Type": {"Name": "Unit Morph"}, "Unit": {"Name": "Zergling"}} for i in range(8)],
            ]
        },
    }

    res = analyze_screp_data(fake_screp)
    tb = res["target_build"]
    ob = res["opponent_build"]
    assert tb is not None and ob is not None

    assert tb["name"] == "Ecgberht"
    assert tb["opening_classification"] == "Fast Academy / bio"
    assert tb["tvz_bio_sequence"]["name"] == "Academy -> Engineering Bay"
    # Duplicate Barracks retries on (10, 10) collapsed to 1 opening event
    assert sum(1 for e in tb["opening_events"] if e["unit"] == "Barracks") == 1
    assert len(tb["research_timings"]) == 1
    assert tb["research_timings"][0]["item"] == "Stim Packs"
    assert tb["units_produced"]["Marine"] == 12
    assert tb["army_produced"] == ["12 Marines"]

    assert ob["name"] == "MadMixZ"
    assert ob["opening_classification"] == "Hatch before Pool"
    assert [e["unit"] for e in ob["opening_events"]] == ["Hatchery", "Spawning Pool", "Lair"]
    assert ob["research_timings"][0]["item"] == "Metabolic Boost"
    assert ob["units_produced"]["Zergling"] == 8


def test_analyze_screp_detects_screp_attackmove_pingpong_moveunload_and_all_chat_formats():
    fake_screp = {
        "Header": {
            "Map": "Heartbreak Ridge",
            "Frames": 4800,
            "Type": {"Name": "Melee"},
            "Players": [
                {"SlotID": 1, "ID": 0, "Name": "Ecgberht", "Race": {"Name": "Terran"}, "Type": {"Name": "Human"}, "Team": 1},
                {"SlotID": 2, "ID": 1, "Name": "OpponentProtoss", "Race": {"Name": "Protoss"}, "Type": {"Name": "Human"}, "Team": 2},
            ],
        },
        "Computed": {"WinnerTeam": 2, "PlayerDescs": []},
        "Commands": {
            "Cmds": [
                {
                    "Frame": 1,
                    "PlayerID": 0,
                    "SenderSlotID": 1,
                    "Type": {"Name": "Chat"},
                    "Message": "I dont know you that well yet, lets pick FullMech",
                },
                # Actual screp order names: AttackMove & Attack1 alternating with Move
                {"Frame": 3000, "PlayerID": 0, "Type": {"Name": "Select"}, "UnitTags": [5567]},
                {"Frame": 3001, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "AttackMove"}},
                {"Frame": 3002, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Move"}},
                {"Frame": 3003, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Attack1"}},
                {"Frame": 3004, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "Move"}},
                {"Frame": 3005, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "AttackMove"}},
                # Dropship MoveUnload count
                {"Frame": 3500, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "MoveUnload"}},
                {"Frame": 3508, "PlayerID": 0, "Type": {"Name": "Targeted Order"}, "Order": {"Name": "MoveUnload"}},
            ]
        },
    }

    res = analyze_screp_data(fake_screp)
    assert res["chat_highlights"]["chosen_strategy"] == "FullMech"
    assert res["bot_micro_stats"]["move_attack_pingpong_count"] == 4
    assert res["bot_micro_stats"]["move_unload_commands"] == 2
    assert any(a["type"] == "move_attack_pingpong" for a in res["anomalies"])


def test_analyze_screp_captures_aborts_completions_alerts_and_forcing_strategy():
    cmds = [
        {"Frame": 1, "PlayerID": 0, "SenderSlotID": 1, "Type": {"Name": "Chat"}, "Message": "Forcing BioMech"},
        {"Frame": 1200, "PlayerID": 0, "SenderSlotID": 1, "Type": {"Name": "Chat"}, "Message": "Nice gates you got there"},
        {"Frame": 1500, "PlayerID": 0, "SenderSlotID": 1, "Type": {"Name": "Chat"}, "Message": "Bad zerg!, bad!"},
        {
            "Frame": 2400,
            "PlayerID": 0,
            "SenderSlotID": 1,
            "Type": {"Name": "Chat"},
            "Message": "Aborting opening SiegeExpand to BioMech due to pressure",
        },
        {
            "Frame": 4800,
            "PlayerID": 0,
            "SenderSlotID": 1,
            "Type": {"Name": "Chat"},
            "Message": "Spire detected, adapting",
        },
        {
            "Frame": 5200,
            "PlayerID": 0,
            "SenderSlotID": 1,
            "Type": {"Name": "Chat"},
            "Message": "Lurker tech detected, preparing detection",
        },
        {
            "Frame": 6000,
            "PlayerID": 0,
            "SenderSlotID": 1,
            "Type": {"Name": "Chat"},
            "Message": "Opening TwoRaxAcademy complete, NextPhase",
        },
    ]
    fake_screp = {
        "Header": {
            "Map": "Tau Cross",
            "Frames": 7200,
            "Type": {"Name": "Melee"},
            "Players": [
                {"SlotID": 1, "ID": 0, "Name": "Ecgberht", "Race": {"Name": "Terran"}, "Type": {"Name": "Human"}, "Team": 1},
                {"SlotID": 2, "ID": 1, "Name": "Opponent", "Race": {"Name": "Zerg"}, "Type": {"Name": "Human"}, "Team": 2},
            ],
        },
        "Computed": {"WinnerTeam": 1, "PlayerDescs": []},
        "Commands": {"Cmds": cmds},
    }

    res = analyze_screp_data(fake_screp)
    hl = res["chat_highlights"]
    assert hl["chosen_strategy"] == "BioMech"
    assert [(t["kind"], t["message"]) for t in hl["transitions"]] == [
        ("alert", "Nice gates you got there"),
        ("alert", "Bad zerg!, bad!"),
        ("abort", "Aborting opening SiegeExpand to BioMech due to pressure"),
        ("alert", "Spire detected, adapting"),
        ("alert", "Lurker tech detected, preparing detection"),
        ("transition", "Opening TwoRaxAcademy complete, NextPhase"),
    ]
    assert all({"frame", "time", "message", "kind"}.issubset(t.keys()) for t in hl["transitions"])


def test_replay_engine_is_optional_and_gets_the_window(monkeypatch, tmp_path: Path):
    monkeypatch.setattr("bw_test_mcp.replay.MCP_ROOT", tmp_path)
    assert run_replay_engine(tmp_path / "game.rep") is None

    (tmp_path / "bin" / "bwdata").mkdir(parents=True)
    monkeypatch.setattr("bw_test_mcp.replay.shutil.which", lambda name, path=None: f"{path}/{name}")
    calls = []

    def fake_run(cmd, **kwargs):
        calls.append(cmd)
        return subprocess.CompletedProcess(cmd, 1, '{"frames": 900, "players": []}', "engine stopped")

    monkeypatch.setattr("bw_test_mcp.replay.subprocess.run", fake_run)
    facts = run_replay_engine(tmp_path / "game.rep", (0, 500))
    assert calls[0][-5:] == ["-from", "1", "-to", "500", str(tmp_path / "game.rep")]
    assert facts == {"frames": 900, "events": [], "error": "stopped at frame 900: engine stopped"}
    assert run_replay_engine(tmp_path / "game.rep")["players"] == []


def test_merge_replay_facts_adds_openings_and_drops_the_order_lists():
    facts = {"map": "m", "players": [{"name": "A", "race": "Terran", "build": ["1200 Supply Depot"]}]}
    orders = {
        "player_builds": [{"name": "A", "opening_classification": "1-Fac expand"}],
        "anomalies": [{"type": "extreme_apm_spike", "peaks": [1, 2, 3]}],
        "build_order": [{"frame": 3, "item": "SCV"}],
        "replay_path": "game.rep",
    }
    merged = merge_replay_facts(facts, orders)
    assert merged["players"][0]["opening"] == "1-Fac expand"
    assert merged["players"][0]["build"] == ["1200 Supply Depot"]
    assert merged["anomalies"] == ["extreme_apm_spike"]
    assert "build_order" not in merged


def test_analyze_replay_gives_the_orders_when_the_engine_fails(monkeypatch, tmp_path: Path):
    def broken_engine(replay_path, window):
        raise RuntimeError("no map")

    screp = tmp_path / "screp"
    screp.write_text("", encoding="utf-8")
    monkeypatch.setattr(server, "run_replay_engine", broken_engine)
    monkeypatch.setattr(server, "analyze_replay_file", lambda **kwargs: {"map": "m"})
    assert server.analyze_replay("game.rep", screp_exe=str(screp)) == {"map": "m", "engine_error": "no map"}
