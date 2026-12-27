from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import pytest

from bw_test_mcp import compare
from bw_test_mcp.compare import compare_scdocker_panel, compare_scdocker_versions, economy
from bw_test_mcp.config import EnvConfig

EVENTS_HEADER = "frame_number,event_type,player_owned,unit_id,unit_type,unit_position\n"
FRAMES_HEADER = "frame_count,supply_used\n"


def test_economy_follows_morphs_and_losses(tmp_path: Path) -> None:
    events = tmp_path / "events.csv"
    events.write_text(
        EVENTS_HEADER + '1,unitComplete,true,4,Zerg_Hatchery,"(1,1)"\n'
        '1,unitComplete,true,9,Zerg_Drone,"(1,1)"\n'
        '1,unitComplete,true,10,Zerg_Drone,"(1,1)"\n'
        '1,unitComplete,true,11,Zerg_Drone,"(1,1)"\n'
        '5,unitShow,false,50,Terran_SCV,"(1,1)"\n'
        '3435,unitMorph,true,9,Zerg_Hatchery,"(1,1)"\n'
        '5243,unitComplete,true,9,Zerg_Hatchery,"(1,1)"\n'
        '6000,unitDestroy,true,10,Zerg_Drone,"(1,1)"\n'
        '12332,unitComplete,true,4,Zerg_Lair,"(1,1)"\n'
        '12400,unitDestroy,true,11,Zerg_Drone,"(1,1)"\n'
    )
    assert economy(events, final_frame=12400) == {
        "base_frames": [1, 5243],
        "workers_at_12000": 1,
        "workers_lost": 2,
        "first_tank": None,
    }


def test_economy_finds_the_first_tank(tmp_path: Path) -> None:
    events = tmp_path / "events.csv"
    events.write_text(
        EVENTS_HEADER
        + '9000,unitCreate,true,7,Terran_Siege_Tank_Tank_Mode,"(1,1)"\n'
        + '9800,unitComplete,true,7,Terran_Siege_Tank_Tank_Mode,"(1,1)"\n'
        + '9900,unitComplete,true,8,Terran_Siege_Tank_Tank_Mode,"(1,1)"\n'
    )
    assert economy(events, final_frame=9900)["first_tank"] == 9800


def test_economy_counts_the_workers_of_games_without_later_events(tmp_path: Path) -> None:
    events = tmp_path / "events.csv"
    events.write_text(EVENTS_HEADER + '1,unitComplete,true,9,Terran_SCV,"(1,1)"\n')
    assert economy(events, final_frame=12000)["workers_at_12000"] == 1
    assert economy(events, final_frame=11999)["workers_at_12000"] is None


def test_first_difference_ignores_unit_ids_and_row_order(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(compare, "RUNS_DIR", tmp_path)
    first = '1,unitCreate,true,4,Terran_SCV,"(1,1)"\n1,unitCreate,true,5,Terran_SCV,"(2,2)"\n'
    same = '1,unitCreate,true,7,Terran_SCV,"(2,2)"\n1,unitCreate,true,8,Terran_SCV,"(1,1)"\n'
    other = same + '306,unitCreate,true,9,Terran_SCV,"(1,1)"\n'
    for run_id, events in {"first": first, "same": same, "other": other}.items():
        (tmp_path / run_id).mkdir()
        for side in (0, 1):
            (tmp_path / run_id / f"unit_events_{side}.csv").write_text(EVENTS_HEADER + events)
    assert compare.first_difference(["first", "same"]) is None
    assert compare.first_difference(["first", "other"]) == 306
    assert compare.first_difference(["first", "without events"]) == 0


@pytest.mark.parametrize("flag",["crashed", "opponent_crashed", "nostart", "opponent_nostart", None])
def test_failed_games_are_errors_and_not_results(tmp_path: Path, monkeypatch: pytest.MonkeyPatch, flag: str) -> None:
    monkeypatch.setattr(compare, "RUNS_DIR", tmp_path)
    (tmp_path / "r").mkdir()
    if flag:
        for side in (0, 1):
            (tmp_path / "r" / f"frames_{side}.csv").write_text(f"{FRAMES_HEADER}900,8\n")
    summary = compare._summary({"ok": True, "meta": {"run_id": "r"}, "scores": {}, str(flag): True})
    assert summary["outcome"] == "error"


@pytest.mark.parametrize(
    ("winners", "supplies", "outcome"),
    [
        ((True, False), (50, 100), "win"),
        ((False, True), (100, 50), "loss"),
        ((False, False), (180, 60), "ahead"),
        ((False, False), (60, 180), "behind"),
        ((False, False), (100, 110), "even"),
    ],
)
def test_compare_plays_both_versions_with_the_same_seed_and_opening(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
    winners: tuple[bool, bool],
    supplies: tuple[int, int],
    outcome: str,
) -> None:
    played: list[tuple[str, str, int]] = []
    scripts: list[str] = []
    jars: dict[str, Any] = {}
    maps: list[str] = []

    def fake_match(**kwargs: Any) -> dict[str, Any]:
        played.append((kwargs["bot_profile_name"], kwargs["opponent_bot"], kwargs["seed_override"]))
        run_id = f"run{len(played)}"
        for side in (0, 1):
            (tmp_path / run_id).mkdir(exist_ok=True)
            extra = 2 if side == 0 and kwargs["bot_profile_name"] == "Ecgberht_cand" else 0
            (tmp_path / run_id / f"frames_{side}.csv").write_text(
                f"{FRAMES_HEADER}24000,{supplies[side] * 2 + extra}\n"
            )
            (tmp_path / run_id / f"unit_events_{side}.csv").write_text(
                f'{EVENTS_HEADER}{900 + extra},unitCreate,true,4,Terran_SCV,"(1,1)"\n'
            )
        scores = {"ecgberht": {"is_winner": winners[0]}, "opponent": {"is_winner": winners[1]}}
        return {"ok": True, "meta": {"run_id": run_id}, "scores": scores, "bot_log_errors": {"exception_count": 0}}

    monkeypatch.setattr(compare, "RUNS_DIR", tmp_path)
    monkeypatch.setattr(compare, "run_scdocker_match", fake_match)
    monkeypatch.setattr(compare, "sync_ecgberht_to_scdocker", lambda **k: jars.update({k["bot_name"]: k.get("jar")}))
    monkeypatch.setattr(
        compare,
        "sync_opponent_and_map_to_scdocker",
        lambda **k: maps.append(k["map_path"]) or {"opponent_bot": "Foe", "scbw_map_rel": "a.scx"},
    )
    monkeypatch.setattr(compare, "run_linux_script", lambda script, _cfg: scripts.append(script))
    baseline = tmp_path / "old.jar"
    baseline.touch()

    out = compare_scdocker_versions(
        cfg=EnvConfig(repo_dir=tmp_path),
        opponent_bot="foe",
        baseline_jar=baseline,
        opponent_settings=["opening=rush", "opening=eco"],
        games=2,
        parallel=1,
    )

    assert sorted(set(played)) == sorted(played), "no game is played twice"
    assert {p[1:] for p in played if p[0] == "Ecgberht_base"} == {p[1:] for p in played if p[0] == "Ecgberht_cand"}
    assert len(played) == 8
    assert jars == {"Ecgberht_base": baseline, "Ecgberht_cand": None}
    assert len({len(name) for name in jars}) == 1, "names of another length change the game"
    assert out["pairs"][0]["first_difference"] == 900
    assert "opening=rush" in scripts[0] and "Foe_v2" in scripts[1]
    assert out["totals"] == {"baseline": {outcome: 4}, "candidate": {outcome: 4}}
    assert out["pairs"][0]["baseline"]["supply"] == list(supplies)
    assert out["pairs"][0]["candidate"]["supply"] == [supplies[0] + 1, supplies[1]]
    assert maps == ["sscait/(2)Benzene.scx"]
    json.dumps(out)


def test_totals_leave_out_the_pairs_with_a_failed_game(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    def fake_match(**kwargs: Any) -> dict[str, Any]:
        with pytest.raises(RuntimeError, match="Another comparison"):
            compare_scdocker_versions(cfg=EnvConfig(repo_dir=tmp_path), opponent_bot="foe", baseline_jar=baseline)
        if kwargs["bot_profile_name"] == "Ecgberht_cand" and kwargs["seed_override"] == 2:
            raise RuntimeError("no container")
        for side in (0, 1):
            (tmp_path / "r").mkdir(exist_ok=True)
            (tmp_path / "r" / f"frames_{side}.csv").write_text(f"{FRAMES_HEADER}900,8\n")
        return {"ok": True, "meta": {"run_id": "r"}, "scores": {"opponent": {"is_winner": True}}}

    monkeypatch.setattr(compare, "RUNS_DIR", tmp_path)
    monkeypatch.setattr(compare, "run_scdocker_match", fake_match)
    monkeypatch.setattr(compare, "sync_ecgberht_to_scdocker", lambda **k: None)
    monkeypatch.setattr(
        compare, "sync_opponent_and_map_to_scdocker", lambda **k: {"opponent_bot": "Foe", "scbw_map_rel": "a.scx"}
    )
    baseline = tmp_path / "old.jar"
    baseline.touch()

    out = compare_scdocker_versions(
        cfg=EnvConfig(repo_dir=tmp_path), opponent_bot="foe", baseline_jar=baseline, games=2, parallel=1
    )

    assert out["totals"] == {"baseline": {"loss": 1}, "candidate": {"loss": 1}}
    assert out["failed_pairs"] == 1


def test_compare_rejects_a_missing_jar_and_a_settings_path(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(compare, "RUNS_DIR", tmp_path / "runs")  # a real comparison may be running
    cfg = EnvConfig(repo_dir=tmp_path)
    with pytest.raises(FileNotFoundError):
        compare_scdocker_versions(cfg=cfg, opponent_bot="foe", baseline_jar=tmp_path / "no.jar")
    (tmp_path / "old.jar").touch()
    with pytest.raises(ValueError, match="settings_file"):
        compare_scdocker_versions(
            cfg=cfg, opponent_bot="foe", baseline_jar=tmp_path / "old.jar", settings_file="../x.txt"
        )


def _game(outcome: str, supply: list[int], tank: int | None = None) -> dict[str, Any]:
    ours = {"base_frames": [0, 8000], "workers_lost": 3, "first_tank": tank}
    return {"outcome": outcome, "supply": supply, "unspent_minerals": 100, "slowest_frame_ms": 20, "ours": ours}


def test_panel_warns_when_a_change_only_helps_against_some_rivals(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    games = {
        "good": (_game("loss", [0, 50]), _game("win", [90, 0], 9000)),
        "bad": (_game("ahead", [75, 25]), _game("even", [50, 50])),
        "same": (_game("even", [50, 50]), _game("even", [51, 50])),
    }
    asked: list[tuple[str, str | None, int]] = []

    def fake_compare(**kwargs: Any) -> dict[str, Any]:
        bot = kwargs["opponent_bot"]
        asked.append((bot, kwargs["map_path"], kwargs["games"]))
        if bot == "missing":
            raise RuntimeError("not installed")
        old, new = games[bot]
        failed = {"seed": 2, "baseline": {"outcome": "error"}, "candidate": new}
        return {"map": "a.scx", "failed_pairs": 1, "pairs": [{"seed": 1, "baseline": old, "candidate": new}, failed]}

    monkeypatch.setattr(compare, "compare_scdocker_versions", fake_compare)
    out = compare_scdocker_panel(
        cfg=EnvConfig(repo_dir=tmp_path),
        baseline_jar=tmp_path / "old.jar",
        rivals=[{"bot": "good", "map": "a.scx"}, {"bot": "bad"}, {"bot": "same"}, {"bot": "missing"}],
        games=2,
    )

    assert asked[0] == ("good", "a.scx", 2) and asked[1][1] is None
    assert out["better_against"] == ["good"] and out["worse_against"] == ["bad"]
    assert out["warning"]
    good, _, _, missing = out["rivals"]
    assert good["baseline"] == {
        "score": 0.0,
        "first_tank": None,
        "second_base": 8000,
        "workers_lost": 3,
        "unspent_minerals": 100,
        "slowest_frame_ms": 20,
    }
    assert good["candidate"]["score"] == 1.0 and good["candidate"]["first_tank"] == 9000
    assert "not installed" in missing["error"]
    json.dumps(out)
