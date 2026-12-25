"""Fills release/walls: short games of Ecgberht against itself, until each start of a map has its walls."""

from __future__ import annotations

import json
import re
import sys
from concurrent.futures import ThreadPoolExecutor
from functools import partial
from pathlib import Path
from typing import Any

from .compare import PROFILES
from .config import EnvConfig, resolve_config
from .scdocker import run_scdocker_match, sync_ecgberht_to_scdocker, sync_opponent_and_map_to_scdocker

MAX_GAMES = 16  # each game shows 2 random starts of up to 4


def merge_walls(written: list[Path], out_dir: Path) -> dict[str, Any]:
    """Add the walls of one map to its file in `out_dir`. Files of an older search version are replaced."""
    walls: dict[str, Any] = {}
    for path in written:
        new = json.loads(path.read_text(encoding="utf-8"))
        out = out_dir / path.name
        old = json.loads(out.read_text(encoding="utf-8")) if out.exists() else {}
        known = old["walls"] if old.get("version") == new["version"] else {}
        walls = {"version": new["version"], "walls": dict(sorted({**known, **new["walls"]}.items()))}
        out.write_text(json.dumps(walls, separators=(",", ":")) + "\n", encoding="utf-8")
    return walls


def precompute_walls(cfg: EnvConfig, map_path: str) -> str:
    """Play until the walls of all starts are known. The number of starts comes from the map name, as in `(4)`."""
    out_dir = cfg.repo_dir / "release" / "walls"
    starts = int(re.search(r"\((\d)\)", map_path)[1])  # type: ignore[index]
    foe = sync_opponent_and_map_to_scdocker(cfg=cfg, opponent_bot=PROFILES["baseline"], map_path=map_path)
    found = 0
    for seed in range(1, MAX_GAMES + 1):
        result = run_scdocker_match(
            cfg=cfg,
            opponent_bot=foe["opponent_bot"],
            bot_profile_name=PROFILES["candidate"],
            skip_sync=True,
            scbw_map_rel_override=foe["scbw_map_rel"],
            seed_override=seed,
            max_frames=100,
        )
        game = Path(cfg.scbw_dir).expanduser() / "games" / result["meta"]["scdocker_game_name"]
        walls = merge_walls(sorted(game.glob("write_*/walls_*.json")), out_dir)
        found = sum(key.startswith("main ") for key in walls.get("walls", {}))
        if found >= starts:
            break
    return f"{map_path}: {found} of {starts} starts"


def main() -> None:
    cfg = resolve_config()
    for profile in PROFILES.values():
        sync_ecgberht_to_scdocker(cfg=cfg, bot_name=profile, clean_learning=True, enable_cherryvis=False)
    with ThreadPoolExecutor(max_workers=3) as pool:
        for line in pool.map(partial(precompute_walls, cfg), sys.argv[1:]):
            print(line, flush=True)


if __name__ == "__main__":
    main()
