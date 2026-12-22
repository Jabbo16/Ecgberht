import json
from pathlib import Path

import zstandard as zstd

from bw_test_mcp.cherryvis import query_trace, summarize_trace


def _write_zstd_trace(path: Path, payload: dict) -> None:
    raw = json.dumps(payload).encode("utf-8")
    cctx = zstd.ZstdCompressor()
    path.write_bytes(cctx.compress(raw))


def test_cherryvis_zstd_summary_detects_anomalies_and_queries_delta_frames(tmp_path: Path):
    trace_file = tmp_path / "trace.json"
    payload = {
        "_version": 0,
        "game_values": {
            "win": True,
            "durationFrames": 1200,
            "mapName": "arena.scx",
            "strategy": "FullMech",
            "totalCommandsIssued": 950,
            "supplyBlockedFrames": 360,
            "productionIdleFrames": 300,
            "ownUnitsLost": 3,
            "enemyUnitsDestroyed": 14,
        },
        "board_updates": {
            "0": {
                "minerals": "50",
                "gas": "0",
                "supply": "4/10",
                "armySize": "0",
                "cmdsInWindow": "2",
                "idleProdBuildings": "0",
                "supplyBlocked": "false",
            },
            "240": {"minerals": "420", "idleProdBuildings": "2", "cmdsInWindow": "75", "squadStates": "{ATTACK=1}"},
            "600": {"minerals": "180", "armySize": "12", "cmdsInWindow": "14"},
            "1200": {"minerals": "90", "armySize": "20", "cmdsInWindow": "8"},
        },
        "logs": [
            {"frame": 0, "message": "START map=arena.scx strat=FullMech enemyRace=Protoss testScenarioMode=true"},
            {"frame": 200, "message": "SQUAD #1 IDLE -> ATTACK size=6"},
            {"frame": 230, "message": "SQUAD #1 ATTACK -> REGROUP size=6"},
            {"frame": 270, "message": "SQUAD #1 REGROUP -> ATTACK size=6"},
            {"frame": 310, "message": "SQUAD #1 ATTACK -> REGROUP size=6"},
            {"frame": 320, "message": "WARN production_stall idleBuildings=2 minerals=420 gas=100"},
            {"frame": 500, "message": "LOSS Terran_Siege_Tank_Tank_Mode id=42"},
            {"frame": 1200, "message": "END win=true durationFrames=1200"},
        ],
        "units_first_seen": {"100": [{"id": 99, "type": 65, "x": 100, "y": 100}]},
    }
    _write_zstd_trace(trace_file, payload)

    summary = summarize_trace(trace_file)
    assert summary["duration_frames"] == 1200
    assert summary["game_values"]["win"] is True
    assert summary["units_first_seen_events"] == 1

    anomaly_types = {a["type"] for a in summary["anomalies"]}
    assert "command_spam_spike" in anomaly_types
    assert "squad_state_oscillation" in anomaly_types
    assert "production_stall" in anomaly_types
    assert "supply_block" in anomaly_types

    # Query delta-reconstructed state over [200, 700]
    q = query_trace(trace_file, start_frame=200, end_frame=700, keys=["minerals", "supply"], log_filter="SQUAD")
    assert q["logs_count"] == 4
    assert len(q["snapshots"]) >= 1
    assert q["snapshots"][0]["values"]["supply"] == "4/10"
    assert q["snapshots"][0]["values"]["minerals"] == "420"

    # Sampling keeps both ends of the range and the full state
    sampled = query_trace(trace_file, max_entries=2)
    assert [s["frame"] for s in sampled["snapshots"]] == [0, 1200]
    assert sampled["snapshots"][-1]["values"]["supply"] == "4/10"
    assert sampled["snapshots_total"] == 4
