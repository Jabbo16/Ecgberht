from __future__ import annotations

import json
import re
from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path
from typing import Any

_SECTION_RE = re.compile(r"^\s*\[([^\]]+)\]\s*$")
_KV_RE = re.compile(r"^(\s*[^;\#=\s][^=]*?)(\s*=\s*)(.*)$")


def patch_ini_text(content: str, updates: dict[str, dict[str, str]]) -> str:
    """
    Patch an INI file while preserving comments, formatting, and ordering.
    `updates` maps lowercase section names -> {lowercase_key: new_value}.
    """
    norm_updates: dict[str, dict[str, str]] = {
        sec.strip().lower(): {k.strip().lower(): str(v) for k, v in kvs.items()} for sec, kvs in updates.items()
    }
    remaining: dict[str, dict[str, str]] = {sec: dict(kvs) for sec, kvs in norm_updates.items()}

    newline = "\r\n" if "\r\n" in content else "\n"
    lines = content.splitlines()
    out: list[str] = []
    current_section: str | None = None

    def flush_missing(section: str | None) -> None:
        if section and section in remaining and remaining[section]:
            for k, v in list(remaining[section].items()):
                out.append(f"{k} = {v}")
            remaining[section].clear()

    for line in lines:
        sec_match = _SECTION_RE.match(line)
        if sec_match:
            flush_missing(current_section)
            current_section = sec_match.group(1).strip().lower()
            out.append(line)
            continue

        if current_section and current_section in norm_updates:
            kv_match = _KV_RE.match(line)
            if kv_match:
                raw_key, sep, _ = kv_match.groups()
                norm_key = raw_key.strip().lower()
                if norm_key in norm_updates[current_section]:
                    val = norm_updates[current_section][norm_key]
                    out.append(f"{raw_key}{sep}{val}")
                    remaining[current_section].pop(norm_key, None)
                    continue

        out.append(line)

    flush_missing(current_section)

    # Append any completely missing sections
    for sec, kvs in remaining.items():
        if not kvs:
            continue
        if out and out[-1].strip() != "":
            out.append("")
        out.append(f"[{sec}]")
        for k, v in kvs.items():
            out.append(f"{k} = {v}")

    return newline.join(out) + (newline if content.endswith(("\n", "\r\n")) or not content else "")


@contextmanager
def temporary_bwapi_ini(ini_path: Path, updates: dict[str, dict[str, str]]) -> Iterator[None]:
    """Backup bwapi.ini, apply updates, and guarantee restoration on exit."""
    # Bytes keep the line endings and the encoding of the user's file
    original = ini_path.read_bytes()
    patched = patch_ini_text(original.decode("utf-8", errors="replace"), updates)
    ini_path.write_bytes(patched.encode("utf-8"))
    try:
        yield
    finally:
        ini_path.write_bytes(original)


@contextmanager
def temporary_bot_config(config_path: Path, overrides: dict[str, Any]) -> Iterator[None]:
    """Backup Ecgberht's config.json, merge nested overrides, and restore on exit."""
    original = config_path.read_bytes()
    data = json.loads(original)
    for section, vals in overrides.items():
        if isinstance(vals, dict) and isinstance(data.get(section), dict):
            data[section].update(vals)
        else:
            data[section] = vals
    config_path.write_text(json.dumps(data, indent=4), encoding="utf-8")
    try:
        yield
    finally:
        config_path.write_bytes(original)
