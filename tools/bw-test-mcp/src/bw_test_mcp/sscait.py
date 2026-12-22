from __future__ import annotations

import io
import json
import os
import re
import shutil
import urllib.request
import zipfile
import zlib
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from .config import MCP_ROOT

DEFAULT_SSCAIT_API_URL = "https://sscaitournament.com/api/bots.php"
BOTS_DIR = MCP_ROOT / "bots"
BOTS_CACHE_PATH = BOTS_DIR / "sscait_cache.json"
_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) bw-test-mcp/0.1"

# Official BWAPI.dll CRC-32 fingerprints (matching ByteKeeper/BWAIShotgun)
BWAPI_DLL_CRC32_VERSIONS: dict[int, str] = {
    0x71CB208B: "4.4.0",
    0xD1E0DDDF: "4.2.0",
    0x0A4F181E: "4.2.0",
    0x267BD0D5: "4.1.2",
    0x4E39C88A: "3.7.5",
    0x41128276: "3.7.5",
}


def detect_bwapi_version(dll_path: Path | None) -> str | None:
    """Identify the BWAPI version of a BWAPI.dll file via its CRC-32 checksum."""
    if not dll_path or not dll_path.exists():
        return None
    crc = zlib.crc32(dll_path.read_bytes()) & 0xFFFFFFFF
    return BWAPI_DLL_CRC32_VERSIONS.get(crc)


def _safe_bot_dirname(name: str) -> str:
    safe = re.sub(r"[^a-zA-Z0-9._-]", "_", name.strip()) or "unknown_bot"
    if safe in (".", ".."):
        raise ValueError(f"Invalid bot name: {name!r}")
    return safe


def _http_get_bytes(url: str, timeout: int = 25) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": _USER_AGENT})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def fetch_sscait_catalog(
    use_cache_fallback: bool = True,
    api_url: str | None = None,
    cache_path: Path = BOTS_CACHE_PATH,
) -> dict[str, Any]:
    """Fetch full bot catalog from SSCAIT API (falling back to local cache if SSCAIT is unreachable)."""
    url = api_url or os.environ.get("SSCAIT_API_URL") or DEFAULT_SSCAIT_API_URL
    try:
        raw = _http_get_bytes(url, timeout=15)
        bots = json.loads(raw.decode("utf-8", errors="replace"))
        if not isinstance(bots, list):
            raise ValueError("Unexpected SSCAIT bots.php JSON structure")
        cache_path.parent.mkdir(parents=True, exist_ok=True)
        cache_path.write_text(json.dumps(bots, indent=2), encoding="utf-8")
        return {"source": url, "from_cache": False, "bots": bots}
    except Exception as exc:
        if use_cache_fallback and cache_path.exists():
            cached = json.loads(cache_path.read_text(encoding="utf-8"))
            return {"source": str(cache_path), "from_cache": True, "warning": str(exc), "bots": cached}
        raise RuntimeError(
            f"Could not reach SSCAIT API ({url}): {exc}. "
            "You can set SSCAIT_API_URL to a mirror or install local bot binaries with install_local_bot."
        ) from exc


def list_sscait_bots(
    race: str | None = None,
    bot_type: str | None = None,
    name_filter: str | None = None,
    enabled_only: bool = False,
    limit: int = 40,
    cache_path: Path = BOTS_CACHE_PATH,
) -> dict[str, Any]:
    """List bots available on SSCAIT filtered by race, botType, or name."""
    catalog = fetch_sscait_catalog(cache_path=cache_path)
    bots = catalog["bots"]

    race_needle = race.strip().lower() if race else None
    type_needle = bot_type.strip().upper() if bot_type else None
    name_needle = name_filter.strip().lower() if name_filter else None

    filtered: list[dict[str, Any]] = []
    for b in bots:
        if not isinstance(b, dict):
            continue
        if enabled_only and str(b.get("status", "")).lower() == "disabled":
            continue
        if race_needle and str(b.get("race", "")).strip().lower() != race_needle:
            continue
        if type_needle and str(b.get("botType", "")).strip().upper() != type_needle:
            continue
        if name_needle and name_needle not in str(b.get("name", "")).lower():
            continue
        filtered.append(
            {
                "name": b.get("name"),
                "race": b.get("race"),
                "bot_type": b.get("botType"),
                "status": b.get("status"),
                "update": b.get("update"),
                "wins": b.get("wins"),
                "losses": b.get("losses"),
                "bot_binary": b.get("botBinary"),
                "bwapi_dll": b.get("bwapiDLL"),
            }
        )

    return {
        "source": catalog["source"],
        "from_cache": catalog["from_cache"],
        "total_catalog": len(bots),
        "matched_count": len(filtered),
        "bots": filtered[: max(1, int(limit))],
    }


def _detect_entry_binary(ai_dir: Path, bot_type: str) -> Path | None:
    bt = bot_type.upper()
    if bt == "AI_MODULE":
        dlls = [p for p in ai_dir.rglob("*.dll") if p.name.lower() != "bwapi.dll"]
        return dlls[0] if dlls else None
    if "JAVA" in bt:
        jars = list(ai_dir.rglob("*.jar"))
        return jars[0] if jars else None
    if bt == "EXE":
        exes = list(ai_dir.rglob("*.exe"))
        return exes[0] if exes else None
    # Generic fallback: prefer dll > jar > exe
    for pattern in ("*.dll", "*.jar", "*.exe"):
        found = [p for p in ai_dir.rglob(pattern) if p.name.lower() != "bwapi.dll"]
        if found:
            return found[0]
    return None


def download_sscait_bot(
    bot_name: str,
    force: bool = False,
    bots_dir: Path = BOTS_DIR,
    cache_path: Path = BOTS_CACHE_PATH,
) -> dict[str, Any]:
    """Download a bot (binary + BWAPI.dll) from SSCAIT into tools/bw-test-mcp/bots/<bot_name>/."""
    catalog = fetch_sscait_catalog(cache_path=cache_path)
    needle = bot_name.strip().lower()
    entry = next(
        (b for b in catalog["bots"] if isinstance(b, dict) and str(b.get("name", "")).strip().lower() == needle),
        None,
    )
    if entry is None:
        entry = next(
            (b for b in catalog["bots"] if isinstance(b, dict) and needle in str(b.get("name", "")).lower()),
            None,
        )
    if entry is None:
        raise ValueError(f"Bot '{bot_name}' not found in SSCAIT catalog.")

    real_name = str(entry["name"])
    race = str(entry.get("race", "Random"))
    bot_type = str(entry.get("botType", "AI_MODULE"))
    binary_url = str(entry.get("botBinary", ""))
    bwapi_url = str(entry.get("bwapiDLL", ""))

    dest_dir = bots_dir / _safe_bot_dirname(real_name)
    meta_file = dest_dir / "bot.json"
    if meta_file.exists() and not force:
        return {"already_installed": True, "bot": json.loads(meta_file.read_text(encoding="utf-8"))}

    # Build the bot in a new folder, so a failed download keeps the installed one
    new_dir = bots_dir / f"{dest_dir.name}.new"
    shutil.rmtree(new_dir, ignore_errors=True)
    ai_dir = new_dir / "AI"
    ai_dir.mkdir(parents=True, exist_ok=True)
    (new_dir / "read").mkdir(exist_ok=True)
    (new_dir / "write").mkdir(exist_ok=True)

    # Download bot binary (ZIP or direct DLL/JAR/EXE)
    if not binary_url:
        raise RuntimeError(f"SSCAIT entry for '{real_name}' has no botBinary URL.")
    bin_bytes = _http_get_bytes(binary_url, timeout=60)
    if not bin_bytes:
        shutil.rmtree(new_dir, ignore_errors=True)
        raise RuntimeError(
            f"SSCAIT returned an empty binary (0 bytes) for '{real_name}' — "
            "this bot's binary is private/closed-source on SSCAIT. Use install_local_bot if you have it locally."
        )
    if zipfile.is_zipfile(io.BytesIO(bin_bytes)):
        with zipfile.ZipFile(io.BytesIO(bin_bytes)) as zf:
            zf.extractall(ai_dir)
    else:
        ext = ".dll" if bot_type.upper() == "AI_MODULE" else (".jar" if "JAVA" in bot_type.upper() else ".exe")
        (ai_dir / f"{_safe_bot_dirname(real_name)}{ext}").write_bytes(bin_bytes)

    # Download bot's required BWAPI.dll
    bwapi_dll_path: Path | None = None
    if bwapi_url:
        dll_bytes = _http_get_bytes(bwapi_url, timeout=30)
        if dll_bytes:
            (new_dir / "BWAPI.dll").write_bytes(dll_bytes)
            bwapi_dll_path = dest_dir / "BWAPI.dll"

    entry_binary = _detect_entry_binary(ai_dir, bot_type)
    if entry_binary is None:
        raise RuntimeError(f"Downloaded '{real_name}' but could not locate DLL/JAR/EXE inside {ai_dir}")

    if dest_dir.exists():
        shutil.rmtree(dest_dir)
    new_dir.rename(dest_dir)
    entry_binary = dest_dir / entry_binary.relative_to(new_dir)
    ai_dir = dest_dir / "AI"

    meta = {
        "name": real_name,
        "race": race,
        "bot_type": bot_type,
        "entry_file": str(entry_binary),
        "ai_dir": str(ai_dir),
        "bwapi_dll": str(bwapi_dll_path) if bwapi_dll_path else None,
        "bwapi_version": detect_bwapi_version(bwapi_dll_path),
        "source": "sscait",
        "source_update": entry.get("update"),
        "downloaded_at": datetime.now(tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    }
    meta_file.write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    return {"already_installed": False, "bot": meta}


def install_local_bot(
    name: str,
    race: str,
    binary_path: str,
    bwapi_dll_path: str | None = None,
    bot_type: str | None = None,
    bots_dir: Path = BOTS_DIR,
) -> dict[str, Any]:
    """Register a local bot binary (.dll, .jar, or .exe) into tools/bw-test-mcp/bots/<name>/."""
    src = Path(binary_path)
    if not src.exists():
        raise FileNotFoundError(f"Bot binary not found: {src}")

    inferred_type = bot_type
    if not inferred_type:
        ext = src.suffix.lower()
        inferred_type = "AI_MODULE" if ext == ".dll" else ("JAVA_JNI" if ext == ".jar" else "EXE")

    dest_dir = bots_dir / _safe_bot_dirname(name)
    ai_dir = dest_dir / "AI"
    ai_dir.mkdir(parents=True, exist_ok=True)
    (dest_dir / "read").mkdir(exist_ok=True)
    (dest_dir / "write").mkdir(exist_ok=True)

    dst_bin = ai_dir / src.name
    shutil.copy2(src, dst_bin)

    dst_dll: Path | None = None
    if bwapi_dll_path:
        src_dll = Path(bwapi_dll_path)
        if not src_dll.exists():
            raise FileNotFoundError(f"BWAPI DLL not found: {src_dll}")
        dst_dll = dest_dir / "BWAPI.dll"
        shutil.copy2(src_dll, dst_dll)

    meta = {
        "name": name,
        "race": race,
        "bot_type": inferred_type,
        "entry_file": str(dst_bin),
        "ai_dir": str(ai_dir),
        "bwapi_dll": str(dst_dll) if dst_dll else None,
        "bwapi_version": detect_bwapi_version(dst_dll),
        "source": "local",
        "downloaded_at": datetime.now(tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    }
    (dest_dir / "bot.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    return {"bot": meta}


def list_installed_bots(bots_dir: Path = BOTS_DIR) -> list[dict[str, Any]]:
    if not bots_dir.exists():
        return []
    out: list[dict[str, Any]] = []
    for sub in sorted(bots_dir.iterdir()):
        meta_file = sub / "bot.json"
        if sub.is_dir() and meta_file.exists():
            try:
                out.append(json.loads(meta_file.read_text(encoding="utf-8")))
            except Exception:
                continue
    return out


def get_installed_bot(bot_name: str, bots_dir: Path = BOTS_DIR) -> dict[str, Any] | None:
    needle = bot_name.strip().lower()
    for b in list_installed_bots(bots_dir=bots_dir):
        if str(b.get("name", "")).strip().lower() == needle:
            return b
    for b in list_installed_bots(bots_dir=bots_dir):
        if needle in str(b.get("name", "")).lower():
            return b
    return None
