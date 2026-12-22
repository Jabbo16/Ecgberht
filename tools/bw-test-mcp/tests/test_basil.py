from pathlib import Path

from bw_test_mcp import basil as basil_mod
from bw_test_mcp.basil import (
    _extract_log_errors,
    _load_cached_replay_diag,
    _normalize_race_code,
    _save_cached_replay_diag,
    aggregate_basil_matches,
    analyze_basil_games,
    parse_basil_games_block,
)


def _sample_block():
    return {
        "bots": [
            {"name": "Ecgberht", "race": "T", "rank": 25, "rating": 2150},
            {"name": "Stardust", "race": "P", "rank": 1, "rating": 2650},
            {"name": "Dragon", "race": "T", "rank": 12, "rating": 2300},
            {"name": "ZZZKBot", "race": "Z", "rank": 40, "rating": 1950},
        ],
        "maps": ["(4)FightingSpirit.scx", "(4)CircuitBreaker.scx"],
        "results": [
            {
                "botA": {"botIndex": 0, "race": "T", "winner": False, "loser": True, "crashed": False},
                "botB": {"botIndex": 1, "race": "P", "winner": True, "loser": False, "crashed": False},
                "invalidGame": False,
                "realTimeout": False,
                "frameTimeout": False,
                "endedAt": 1700000100,
                "mapIndex": 1,
                "gameHash": "CTR_AAA111",
                "frameCount": 14400,
            },
            {
                "botA": {"botIndex": 3, "race": "Z", "winner": False, "loser": True, "crashed": False},
                "botB": {"botIndex": 0, "race": "T", "winner": True, "loser": False, "crashed": False},
                "invalidGame": False,
                "realTimeout": False,
                "frameTimeout": False,
                "endedAt": 1700000200,
                "mapIndex": 0,
                "gameHash": "CTR_BBB222",
                "frameCount": 9600,
            },
            {
                "botA": {"botIndex": 1, "race": "P", "winner": True, "loser": False, "crashed": False},
                "botB": {"botIndex": 2, "race": "T", "winner": False, "loser": True, "crashed": True},
                "invalidGame": False,
                "realTimeout": False,
                "frameTimeout": False,
                "endedAt": 1700000300,
                "mapIndex": 0,
                "gameHash": "CTR_CCC333",
                "frameCount": 5000,
            },
        ],
    }


def test_parse_basil_games_block_filters_and_normalizes():
    records = parse_basil_games_block(_sample_block(), bot_name="Ecgberht")
    assert len(records) == 2

    loss = next(r for r in records if r["game_hash"] == "CTR_AAA111")
    assert loss["opponent"] == "Stardust"
    assert loss["opponent_race"] == "Protoss"
    assert loss["opponent_race_code"] == "P"
    assert loss["lost"] is True
    assert loss["won"] is False
    assert loss["map"] == "(4)CircuitBreaker.scx"
    assert loss["duration_time"] == "10:00"

    win = next(r for r in records if r["game_hash"] == "CTR_BBB222")
    assert win["opponent"] == "ZZZKBot"
    assert win["opponent_race"] == "Zerg"
    assert win["won"] is True
    assert win["lost"] is False


def test_parse_basil_games_block_keeps_other_games_when_fields_are_null():
    block = _sample_block()
    block["results"][0].update(endedAt=None, frameCount=None)

    records = parse_basil_games_block(block, bot_name="Ecgberht")

    assert [r["game_hash"] for r in records] == ["CTR_AAA111", "CTR_BBB222"]
    assert records[0]["ended_at_iso"] is None


def test_download_returns_every_requested_hash_and_reports_failures(tmp_path: Path, monkeypatch):
    names = ["CTR_A1", "CTR_B2", "CTR_C3"]
    index = {n: {"filename": f"{n}.rep", "url": f"https://example.invalid/{n}.rep"} for n in names}
    monkeypatch.setattr(basil_mod, "list_basil_bot_replays", lambda **_k: index)
    monkeypatch.setattr(basil_mod, "fetch_basil_games", lambda **_k: {"games": [], "fetch_errors": ["block 3: down"]})

    def fake_get(url: str, accept: str = "*/*", timeout: int = 20) -> bytes:
        if "CTR_B2" in url:
            raise OSError("reset")
        return b"rep"

    monkeypatch.setattr(basil_mod, "_http_get_bytes", fake_get)
    out = basil_mod.download_basil_replays(
        game_hashes=[*names, "CTR_D4"], limit=1, include_logs=False, output_dir=tmp_path
    )
    assert [d["game_hash"] for d in out["downloaded"]] == ["CTR_A1", "CTR_C3"]
    assert out["missing_hashes"] == ["CTR_D4"]
    assert out["warnings"] == ["block 3: down", "CTR_B2: replay not downloaded: reset"]


def test_normalize_race_code():
    assert _normalize_race_code("Zerg") == "Z"
    assert _normalize_race_code("p") == "P"
    assert _normalize_race_code("terran") == "T"
    assert _normalize_race_code("Random") == "R"
    assert _normalize_race_code(None) is None


def test_extract_log_errors(tmp_path: Path):
    log_file = tmp_path / "CTR_123_bot.log"
    log_file.write_text(
        "INFO Starting Ecgberht\n"
        "java.lang.NullPointerException: missing unit\n"
        "    at ecgberht.GameState.onFrame(GameState.java:100)\n"
        "    at ecgberht.Ecgberht.onFrame(Ecgberht.java:50)\n"
        "INFO Continuing\n",
        encoding="utf-8",
    )
    res = _extract_log_errors(log_file)
    assert res["exists"] is True
    assert res["exception_count"] == 1
    assert "NullPointerException" in res["samples"][0]


def test_aggregate_basil_matches_by_opening_strategy_research_and_anomalies():
    matches = [
        {
            "game_hash": "CTR_1",
            "meta": {"won": True, "lost": False},
            "bot_log_errors": {"exception_count": 0},
            "replay_analysis": {
                "apm": 200,
                "winner_team": 1,
                "target_team": 1,
                "chat_highlights": {"chosen_strategy": "14CC with UCB: 0.95"},
                "target_build": {
                    "opening_classification": "CC first",
                    "tvz_bio_sequence": None,
                    "research_timings": ["05:00 Tank Siege Mode"],
                },
                "opponent_build": {
                    "opening_classification": "Forge expand",
                    "research_timings": ["06:00 Singularity Charge"],
                },
                "anomalies": [{"type": "repeated_build_same_tile", "burst_count": 2}],
            },
        },
        {
            "game_hash": "CTR_2",
            "meta": {"won": False, "lost": True},
            "bot_log_errors": {"exception_count": 2},
            "replay_analysis": {
                "apm": 300,
                "winner_team": 2,
                "target_team": 1,
                "chat_highlights": {"chosen_strategy": "BioMech with UCB: 0.80"},
                "target_build": {
                    "opening_classification": "Fast Academy / bio",
                    "tvz_bio_sequence": {"name": "Academy -> Engineering Bay"},
                    "research_timings": ["04:30 Stim Packs", "05:10 Tank Siege Mode"],
                },
                "opponent_build": {
                    "opening_classification": "Hatch before Pool",
                    "research_timings": ["04:00 Metabolic Boost", "06:30 Lurker Aspect"],
                },
                "anomalies": [
                    {"type": "duplicate_command_spam", "burst_count": 4},
                    {"type": "repeated_build_same_tile", "burst_count": 1},
                ],
            },
        },
    ]

    agg = aggregate_basil_matches(matches)
    assert agg["wins"] == 1
    assert agg["losses"] == 1
    assert agg["avg_apm"] == 250.0
    assert agg["total_java_exceptions"] == 2
    assert agg["total_command_spam_bursts"] == 4
    assert {"opening": "Forge expand", "games": 1, "wins": 1, "losses": 0} in agg["by_opponent_opening"]
    assert {"opening": "Hatch before Pool", "games": 1, "wins": 0, "losses": 1} in agg["by_opponent_opening"]
    assert {"strategy": "14CC", "games": 1, "wins": 1, "losses": 0} in agg["by_chosen_strategy"]
    assert agg["tvz_bio_sequences"] == [{"name": "Academy -> Engineering Bay", "games": 1, "wins": 0, "losses": 1}]
    assert agg["common_target_research"][0] == {"item": "Tank Siege Mode", "games": 2}
    assert agg["anomaly_counts"]["repeated_build_same_tile"] == 2


def test_basil_analysis_cache_hit_and_invalidation(monkeypatch, tmp_path: Path):
    rep = tmp_path / "Ecgberht_CTR_CACHE1.rep"
    rep.write_bytes(b"fake-replay-v1")
    fake_screp = tmp_path / "screp.exe"
    fake_screp.write_bytes(b"")
    cache_dir = tmp_path / ".analysis_cache"

    diag = {"map": "Fighting Spirit", "apm": 150, "anomalies": []}
    _save_cached_replay_diag(cache_dir, "CTR_CACHE1", "Ecgberht", rep, diag)
    assert _load_cached_replay_diag(cache_dir, "CTR_CACHE1", "Ecgberht", rep) == diag

    # Mutating replay size invalidates cache
    rep.write_bytes(b"fake-replay-v2-longer")
    assert _load_cached_replay_diag(cache_dir, "CTR_CACHE1", "Ecgberht", rep) is None

    # End-to-end cache hit test via analyze_basil_games
    calls = {"count": 0}

    def fake_download(**kwargs):
        return {
            "bot_name": "Ecgberht",
            "output_dir": str(tmp_path),
            "downloaded_count": 1,
            "downloaded": [
                {
                    "game_hash": "CTR_CACHE1",
                    "replay_path": str(rep),
                    "bot_log_path": None,
                    "meta": {"won": True, "lost": False},
                }
            ],
            "missing_hashes": [],
        }

    def fake_analyze_replay_file(screp_exe, replay_path, player_name=None):
        calls["count"] += 1
        return {
            "map": "Fighting Spirit",
            "duration_time": "10:00",
            "winner_team": 1,
            "players": [{"id": 0, "name": "Ecgberht", "team": 1, "apm": 210, "eapm": 170}],
            "analyzed_player_id": 0,
            "chat_highlights": {"chosen_strategy": "14CC with UCB: 0.9", "transitions": [], "enemy_found": None},
            "target_build": {"name": "Ecgberht", "race": "Terran", "opening_classification": "CC first", "opening_events": [], "research_timings": [], "army_produced": [], "units_produced": {}},
            "opponent_build": {"name": "Venator", "race": "Protoss", "opening_classification": "Forge expand", "opening_events": [], "research_timings": [], "army_produced": [], "units_produced": {}},
            "bot_micro_stats": {},
            "command_type_counts": {},
            "anomalies": [],
        }

    monkeypatch.setattr(basil_mod, "download_basil_replays", fake_download)
    monkeypatch.setattr(basil_mod, "analyze_replay_file", fake_analyze_replay_file)

    first = analyze_basil_games(fake_screp, bot_name="Ecgberht", output_dir=tmp_path)
    second = analyze_basil_games(fake_screp, bot_name="Ecgberht", output_dir=tmp_path)
    assert calls["count"] == 1
    assert first["aggregate"]["cache_misses"] == 1
    assert first["aggregate"]["cache_hits"] == 0
    assert second["aggregate"]["cache_hits"] == 1
    assert second["aggregate"]["cache_misses"] == 0
    assert second["aggregate"]["by_opponent_opening"] == [{"opening": "Forge expand", "games": 1, "wins": 1, "losses": 0}]


def test_inspect_basil_read_dir_and_match_slot(tmp_path: Path):
    import json
    import zstandard as zstd
    from bw_test_mcp.basil import inspect_basil_read_dir, match_cherryvis_slot_to_game

    extracted = tmp_path / "extracted"
    cvis = extracted / "cherryvis"
    slot0 = cvis / "slot_0.rep.cvis"
    slot0.mkdir(parents=True)
    (extracted / "OpponentP_Protoss.json").write_text("{}", encoding="utf-8")
    (cvis / "next_slot.txt").write_text("1", encoding="utf-8")
    summary = {
        "p0_name": "Ecgberht",
        "p1_name": "OpponentP",
        "p1_race": "Protoss",
        "p0_win": True,
        "game_duration_frames": 26352,
        "map": "(4)Andromeda.scx",
        "opening_strategy": "14CC",
        "final_strategy": "FullMech",
        "ended_at_utc": "2026-12-12T16:00:00Z",
    }
    (slot0 / "game_summary.json").write_text(json.dumps(summary), encoding="utf-8")
    trace_payload = {
        "game_values": {
            "supplyBlockedFrames": 240,
            "productionIdleFrames": 120,
            "totalCommandsIssued": 500,
            "ownUnitsLost": 5,
            "enemyUnitsDestroyed": 20,
            "durationFrames": 26352,
        },
        "board_updates": {"0": {"minerals": "50"}},
        "logs": [],
        "units_first_seen": {},
    }
    (slot0 / "trace.json").write_bytes(zstd.ZstdCompressor().compress(json.dumps(trace_payload).encode("utf-8")))

    recent_games = [
        {
            "game_hash": "CTR_FADD6861",
            "opponent": "OpponentP",
            "map": "Andromeda",
            "won": True,
            "duration_frames": 26310,
        }
    ]
    assert match_cherryvis_slot_to_game(summary, recent_games) == "CTR_FADD6861"

    report = inspect_basil_read_dir(extracted, include_trace_summaries=True, recent_games=recent_games)
    assert report["learning_json_count"] == 1
    assert report["next_slot"] == 1
    assert report["cherryvis_slot_count"] == 1
    slot_info = report["cherryvis_slots"][0]
    assert slot_info["slot"] == "slot_0.rep.cvis"
    assert slot_info["matched_game_hash"] == "CTR_FADD6861"
    assert slot_info["telemetry"]["supply_blocked_frames"] == 240
    assert slot_info["ended_at_utc"] == "2026-12-12T16:00:00Z"


def test_parse_nested_games_block_and_ring_buffer_fetch(monkeypatch):
    import gzip
    import json
    import bw_test_mcp.basil as basil_mod
    from bw_test_mcp.basil import fetch_basil_games, parse_basil_games_block

    nested = {
        "from": 1700000000,
        "to": 1700043200,
        "games": {
            "bots": [
                {"name": "Ecgberht", "race": "T", "rank": "B", "rating": 2600},
                {"name": "OpponentProtoss", "race": "P", "rank": "S", "rating": 2900},
            ],
            "maps": ["(4)Jade.scx"],
            "results": [
                {
                    "gameHash": "CTR_NESTED1",
                    "endedAt": 1700040000,
                    "frameCount": 12000,
                    "mapIndex": 0,
                    "botA": {"botIndex": 0, "race": "T", "winner": True, "loser": False, "crashed": False},
                    "botB": {"botIndex": 1, "race": "P", "winner": False, "loser": True, "crashed": False},
                }
            ],
        },
    }
    parsed = parse_basil_games_block(nested, bot_name="Ecgberht")
    assert len(parsed) == 1
    assert parsed[0]["game_hash"] == "CTR_NESTED1"
    assert parsed[0]["opponent"] == "OpponentProtoss"
    assert parsed[0]["won"] is True

    # Verify days=2 reads all 14 ring-buffer blocks (e.g. finds a recent game in block 7)
    fetched_urls: list[str] = []

    def fake_get(url: str, accept: str = "*/*", timeout: int = 20) -> bytes:
        fetched_urls.append(url)
        if url.endswith("games_block_7.json.gz"):
            return gzip.compress(json.dumps(nested).encode("utf-8"))
        return gzip.compress(json.dumps({"bots": [], "maps": [], "results": []}).encode("utf-8"))

    monkeypatch.setattr(basil_mod, "_http_get_bytes", fake_get)
    res = fetch_basil_games(bot_name="Ecgberht", days=2, limit=50)
    assert len(fetched_urls) == 15  # games_24h + games_block_0..13
    assert res["total_games_in_window"] == 1
    assert res["games"][0]["game_hash"] == "CTR_NESTED1"
