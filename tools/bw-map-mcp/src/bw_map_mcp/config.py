from __future__ import annotations

import json
import os
import re
import shutil
import tempfile
from dataclasses import dataclass
from pathlib import Path
from typing import Any

MCP_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_REPO_ROOT = MCP_ROOT.parents[1]
LOCAL_CONFIG_PATH = MCP_ROOT / "local_config.json"
SPECS_DIR = MCP_ROOT / "specs"
DIST_DIR = MCP_ROOT / "dist"
PREVIEWS_DIR = MCP_ROOT / "previews"
DEFAULT_GENERATED_SUBDIR = "maps/BroodWar/test/generated"
BW_TEST_MCP_ROOT = DEFAULT_REPO_ROOT / "tools" / "bw-test-mcp"
BW_TEST_MCP_LOCAL_CONFIG = BW_TEST_MCP_ROOT / "local_config.json"
BW_TEST_MCP_SCENARIOS = BW_TEST_MCP_ROOT / "scenarios.json"

_SCENARIO_NAME_RE = re.compile(r"^[A-Za-z0-9_-]{1,80}$")
_CONTROL_CHARS_RE = re.compile(r"[\x00-\x1f\x7f]")
_WINDOWS_DRIVE_RE = re.compile(r"^[A-Za-z]:")


def validate_scenario_name(name: str) -> str:
    """Enforce a safe slug for scenario/map names (prevents path traversal and INI injection)."""
    cleaned = str(name).strip()
    if not _SCENARIO_NAME_RE.match(cleaned):
        raise ValueError(
            f"Invalid scenario_name {name!r}. Must match ^[A-Za-z0-9_-]{{1,80}}$ (no slashes, dots, or spaces)."
        )
    return cleaned


def validate_relative_subdir(subdir: str) -> str:
    """Validate that `generated_maps_subdir` is a safe relative path with no traversal or control chars."""
    if _CONTROL_CHARS_RE.search(subdir):
        raise ValueError(f"generated_maps_subdir contains illegal control characters: {subdir!r}")
    norm = subdir.replace("\\", "/").strip("/")
    if not norm or _WINDOWS_DRIVE_RE.match(norm):
        raise ValueError(f"generated_maps_subdir must be a relative path without drive letters: {subdir!r}")
    parts = norm.split("/")
    if any(part in ("", ".", "..") for part in parts):
        raise ValueError(f"generated_maps_subdir must not contain '..' or empty segments: {subdir!r}")
    return "/".join(parts)


def atomic_write_text(path: Path, text: str) -> None:
    """Atomically write UTF-8 text via temporary sibling file + `os.replace`."""
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(dir=str(path.parent), prefix=f".{path.name}.", suffix=".tmp")
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            fh.write(text)
        os.replace(tmp_path, path)
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise


def atomic_write_bytes(path: Path, data: bytes) -> None:
    """Atomically write binary content via temporary sibling file + `os.replace`."""
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(dir=str(path.parent), prefix=f".{path.name}.", suffix=".tmp")
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "wb") as fh:
            fh.write(data)
        os.replace(tmp_path, path)
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise


@dataclass(frozen=True)
class MapEnvConfig:
    """Resolved environment configuration for bw-map-mcp (supports StarCraft 1.16.1 and OpenBW)."""

    repo_dir: Path
    specs_dir: Path
    dist_dir: Path
    previews_dir: Path
    starcraft_dir: Path | None = None
    generated_maps_subdir: str = DEFAULT_GENERATED_SUBDIR
    bw_test_mcp_scenarios: Path = BW_TEST_MCP_SCENARIOS
    map_editor_exe: Path | None = None
    openbw_dir: Path | None = None
    openbw_launcher: Path | None = None
    openbw_bridge_lib: Path | None = None

    @property
    def starcraft_generated_maps_dir(self) -> Path | None:
        if not self.starcraft_dir:
            return None
        safe_subdir = validate_relative_subdir(self.generated_maps_subdir)
        candidate = (self.starcraft_dir / safe_subdir).resolve()
        if not candidate.is_relative_to(self.starcraft_dir.resolve()):
            raise ValueError(f"generated_maps_subdir escapes starcraft_dir: {self.generated_maps_subdir!r}")
        return candidate

    @property
    def openbw_generated_maps_dir(self) -> Path | None:
        if not self.openbw_dir:
            return None
        safe_subdir = validate_relative_subdir(self.generated_maps_subdir)
        candidate = (self.openbw_dir / safe_subdir).resolve()
        if not candidate.is_relative_to(self.openbw_dir.resolve()):
            raise ValueError(f"generated_maps_subdir escapes openbw_dir: {self.generated_maps_subdir!r}")
        return candidate

    @property
    def resolved_openbw_launcher(self) -> Path | None:
        if self.openbw_launcher:
            return self.openbw_launcher
        if self.openbw_dir:
            for name in ("BWAPILauncher", "BWAPILauncher.exe"):
                cand = self.openbw_dir / name
                if cand.is_file():
                    return cand
        found = shutil.which("BWAPILauncher") or shutil.which("BWAPILauncher.exe")
        return Path(found) if found else None

    @property
    def resolved_openbw_bridge_lib(self) -> Path | None:
        if self.openbw_bridge_lib:
            return self.openbw_bridge_lib
        if self.openbw_dir:
            for rel in (
                "libBWAPI4JBridge.so",
                "bwapi-data/libBWAPI4JBridge.so",
                "BWAPI4JBridge.dll",
                "bwapi-data/BWAPI4JBridge.dll",
            ):
                cand = self.openbw_dir / rel
                if cand.is_file():
                    return cand
        return None

    @property
    def bot_jar(self) -> Path:
        return self.repo_dir / "build" / "libs" / "Ecgberht.jar"


def load_json_dict(path: Path, strict: bool = False) -> dict[str, Any]:
    if not path.exists():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(data, dict):
            if strict:
                raise ValueError(f"Expected JSON object in {path}")
            return {}
        return data
    except Exception as exc:
        if strict:
            raise ValueError(f"Malformed JSON in {path}: {exc}") from exc
        return {}


def save_local_config(updates: dict[str, Any], config_path: Path = LOCAL_CONFIG_PATH) -> dict[str, Any]:
    current = load_json_dict(config_path, strict=True)
    merged = dict(current)
    for key, value in updates.items():
        if value is None:
            continue
        if isinstance(value, str) and _CONTROL_CHARS_RE.search(value):
            raise ValueError(f"Config value for '{key}' contains illegal control characters")
        if key == "generated_maps_subdir":
            value = validate_relative_subdir(str(value))
        elif key == "bw_test_mcp_scenarios":
            p = Path(str(value))
            resolved = p.resolve() if p.is_absolute() else (MCP_ROOT / p).resolve()
            if resolved.suffix.lower() != ".json" or not resolved.is_relative_to(DEFAULT_REPO_ROOT.resolve()):
                raise ValueError(f"bw_test_mcp_scenarios must be a .json file inside the repository root: {value!r}")
        merged[key] = value
    atomic_write_text(config_path, json.dumps(merged, indent=2) + "\n")
    return merged


def _pick_path(*values: str | Path | None) -> Path | None:
    for val in values:
        if val is None:
            continue
        text = str(val).strip()
        if text:
            if _CONTROL_CHARS_RE.search(text):
                raise ValueError(f"Path contains illegal control characters: {text!r}")
            return Path(text)
    return None


def resolve_map_config(
    starcraft_dir: str | None = None,
    generated_maps_subdir: str | None = None,
    bw_test_mcp_scenarios: str | None = None,
    map_editor_exe: str | None = None,
    openbw_dir: str | None = None,
    openbw_launcher: str | None = None,
    openbw_bridge_lib: str | None = None,
    specs_dir: str | None = None,
    dist_dir: str | None = None,
    previews_dir: str | None = None,
    config_path: Path = LOCAL_CONFIG_PATH,
    bw_test_local_config: Path = BW_TEST_MCP_LOCAL_CONFIG,
) -> MapEnvConfig:
    """Resolve configuration with fallback to bw-test-mcp's local_config.json for STARCRAFT_DIR."""
    local = load_json_dict(config_path)
    test_mcp_local = load_json_dict(bw_test_local_config)

    resolved_sc = _pick_path(
        starcraft_dir,
        os.environ.get("STARCRAFT_DIR"),
        os.environ.get("BW_STARCRAFT_DIR"),
        local.get("starcraft_dir"),
        test_mcp_local.get("starcraft_dir"),
    )

    raw_subdir = str(
        generated_maps_subdir
        or os.environ.get("BW_MAP_GENERATED_SUBDIR")
        or local.get("generated_maps_subdir")
        or DEFAULT_GENERATED_SUBDIR
    )
    resolved_subdir = validate_relative_subdir(raw_subdir)

    raw_scenarios = (
        bw_test_mcp_scenarios or os.environ.get("BW_TEST_MCP_SCENARIOS") or local.get("bw_test_mcp_scenarios")
    )
    if raw_scenarios:
        p = Path(str(raw_scenarios))
        resolved_scenarios = p.resolve() if p.is_absolute() else (MCP_ROOT / p).resolve()
        if resolved_scenarios.suffix.lower() != ".json" or not resolved_scenarios.is_relative_to(
            DEFAULT_REPO_ROOT.resolve()
        ):
            raise ValueError(f"bw_test_mcp_scenarios must resolve to a .json file inside repo: {raw_scenarios!r}")
    else:
        resolved_scenarios = BW_TEST_MCP_SCENARIOS

    resolved_editor = _pick_path(
        map_editor_exe,
        os.environ.get("BW_MAP_EDITOR_EXE"),
        local.get("map_editor_exe"),
    )

    resolved_openbw_dir = _pick_path(
        openbw_dir,
        os.environ.get("OPENBW_DIR"),
        local.get("openbw_dir"),
    )
    resolved_openbw_launcher = _pick_path(
        openbw_launcher,
        os.environ.get("OPENBW_LAUNCHER"),
        local.get("openbw_launcher"),
    )
    resolved_openbw_bridge = _pick_path(
        openbw_bridge_lib,
        os.environ.get("OPENBW_BRIDGE_LIB"),
        local.get("openbw_bridge_lib"),
    )

    return MapEnvConfig(
        repo_dir=DEFAULT_REPO_ROOT,
        specs_dir=_pick_path(specs_dir, SPECS_DIR) or SPECS_DIR,
        dist_dir=_pick_path(dist_dir, DIST_DIR) or DIST_DIR,
        previews_dir=_pick_path(previews_dir, PREVIEWS_DIR) or PREVIEWS_DIR,
        starcraft_dir=resolved_sc,
        generated_maps_subdir=resolved_subdir,
        bw_test_mcp_scenarios=resolved_scenarios,
        map_editor_exe=resolved_editor,
        openbw_dir=resolved_openbw_dir,
        openbw_launcher=resolved_openbw_launcher,
        openbw_bridge_lib=resolved_openbw_bridge,
    )
