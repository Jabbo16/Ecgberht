from pathlib import Path

from bw_test_mcp.basil import (
    _extract_log_errors,
    _normalize_race_code,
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
