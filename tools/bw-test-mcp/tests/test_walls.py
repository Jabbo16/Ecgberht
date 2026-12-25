from __future__ import annotations

import json
from pathlib import Path

from bw_test_mcp.walls import merge_walls


def _write(path: Path, version: int, walls: dict[str, object]) -> Path:
    path.parent.mkdir(exist_ok=True)
    path.write_text(json.dumps({"version": version, "walls": walls}))
    return path


def test_starts_join_one_file_and_old_versions_are_replaced(tmp_path: Path) -> None:
    out = tmp_path / "walls"
    _write(out / "walls_a.json", 1, {"main 7,7": {"door": [1, 1]}})
    both = [
        _write(tmp_path / "write_0" / "walls_a.json", 2, {"main 7,7": {"door": [2, 2]}}),
        _write(tmp_path / "write_1" / "walls_a.json", 2, {"main 117,7": {}}),
    ]

    assert merge_walls(both, out) == {"version": 2, "walls": {"main 117,7": {}, "main 7,7": {"door": [2, 2]}}}
    assert json.loads((out / "walls_a.json").read_text())["version"] == 2
    assert merge_walls([], out) == {}
