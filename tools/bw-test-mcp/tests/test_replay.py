from bw_test_mcp.replay import analyze_screp_data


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
