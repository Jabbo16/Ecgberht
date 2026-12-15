from __future__ import annotations

import shutil
import subprocess
from pathlib import Path
from typing import Any

from .config import MapEnvConfig

ALLOWED_EDITOR_BINARIES: frozenset[str] = frozenset(
    {
        "scmdraft 2.exe",
        "scmdraft2.exe",
        "chkdraft.exe",
        "chkdraft",
        "scmjs",
        "scmjs.exe",
        "staredit.exe",
    }
)
ALLOWED_MAP_EXTENSIONS: frozenset[str] = frozenset({".scx", ".scm"})


def validate_editor_executable(editor_path: Path) -> Path:
    """Ensure `editor_path` resolves to an allowlisted StarCraft map editor file (no shells/interpreters)."""
    resolved = editor_path.resolve()
    if not resolved.is_file():
        raise FileNotFoundError(f"Map editor executable not found or not a file: {editor_path}")
    if resolved.name.lower() not in ALLOWED_EDITOR_BINARIES:
        raise ValueError(
            f"Unsupported map editor binary '{resolved.name}'. Allowed editors: {sorted(ALLOWED_EDITOR_BINARIES)}"
        )
    return resolved


def detect_visual_editor(cfg: MapEnvConfig) -> dict[str, Any]:
    """Detect configured or installed external StarCraft map editor (SCMDraft 2, Chkdraft, scmJS)."""
    if cfg.map_editor_exe:
        exists = cfg.map_editor_exe.is_file()
        allowed = cfg.map_editor_exe.name.lower() in ALLOWED_EDITOR_BINARIES
        return {
            "configured": True,
            "path": str(cfg.map_editor_exe),
            "exists": exists,
            "allowed": allowed,
        }
    for binary in ("scmjs", "Chkdraft.exe", "Scmdraft 2.exe", "scmdraft2.exe"):
        found = shutil.which(binary)
        if found:
            cand = Path(found).resolve()
            if cand.is_file() and cand.name.lower() in ALLOWED_EDITOR_BINARIES:
                return {"configured": False, "path": str(cand), "exists": True, "auto_detected": binary}
    return {"configured": False, "path": None, "exists": False}


def open_map_in_visual_editor(
    cfg: MapEnvConfig,
    map_path: Path,
    editor_exe: str | None = None,
    dry_run: bool = False,
) -> dict[str, Any]:
    """Launch an allowlisted external visual map editor on `map_path` (or return the command when `dry_run=True`)."""
    resolved_map = map_path.resolve()
    if not resolved_map.is_file():
        raise FileNotFoundError(f"Map file not found: {map_path}")
    if resolved_map.suffix.lower() not in ALLOWED_MAP_EXTENSIONS:
        raise ValueError(f"Only .scx/.scm files can be opened in map editor, got: {resolved_map.name}")

    candidate: Path | None = None
    if editor_exe:
        raw = Path(editor_exe)
        if raw.exists():
            candidate = raw
        else:
            found = shutil.which(editor_exe)
            candidate = Path(found) if found else raw
    elif cfg.map_editor_exe:
        candidate = cfg.map_editor_exe
    else:
        detected = detect_visual_editor(cfg)
        if detected.get("path"):
            candidate = Path(str(detected["path"]))

    if candidate is None:
        raise FileNotFoundError(
            "No external visual map editor found. Set `map_editor_exe` via configure_map_environment "
            "(e.g. Scmdraft 2.exe, Chkdraft.exe, or scmjs)."
        )

    validated_editor = validate_editor_executable(candidate)
    cmd = [str(validated_editor), str(resolved_map)]
    if dry_run:
        return {"launched": False, "dry_run": True, "command": cmd}

    try:
        proc = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
    except OSError as exc:
        raise RuntimeError(f"Failed to launch visual map editor '{validated_editor.name}': {exc}") from exc
    return {"launched": True, "pid": proc.pid, "command": cmd}
