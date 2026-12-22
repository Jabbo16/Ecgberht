from __future__ import annotations

import gzip
import json
import re
import shutil
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from .cherryvis import summarize_trace
from .config import MCP_ROOT
from .replay import analyze_replay_file
from .sscait import _safe_bot_dirname

BASIL_DATA_BASE = "https://data.basil-ladder.net"
BASIL_REPLAYS_DIR = MCP_ROOT / "basil_replays"
# Raise this when the replay analysis changes, or old results are returned
CACHE_SCHEMA = 2
_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) bw-test-mcp/0.1"
_GAME_HASH_RE = re.compile(r"(CTR_[0-9A-Fa-f]+)")
_EXCEPTION_RE = re.compile(r"(Exception|Error)(:|\s|$)")
_UCB_SUFFIX_RE = re.compile(r"\s+with\s+UCB:.*$", re.IGNORECASE)


def _http_get_bytes(url: str, accept: str = "*/*", timeout: int = 20) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": _USER_AGENT, "Accept": accept})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def _write_whole(path: Path, data: bytes) -> None:
    """Write through a temporary file, so an interrupted download is not reused later."""
    part = path.with_name(path.name + ".part")
    part.write_bytes(data)
    part.replace(path)


def _normalize_race_code(race: str | None) -> str | None:
    if not race:
        return None
    r = race.strip().lower()
    if r in ("t", "terran"):
        return "T"
    if r in ("p", "protoss"):
        return "P"
    if r in ("z", "zerg"):
        return "Z"
    if r in ("r", "random"):
        return "R"
    return race.strip().upper()


def _race_full_name(code: str) -> str:
    return {"T": "Terran", "P": "Protoss", "Z": "Zerg", "R": "Random"}.get(code.upper(), code)


def _format_frames(frames: int) -> str:
    secs = max(0, int(frames // 24))
    return f"{secs // 60:02d}:{secs % 60:02d}"


def parse_basil_games_block(
    block: dict[str, Any],
    bot_name: str = "Ecgberht",
) -> list[dict[str, Any]]:
    """Extract normalized game records involving `bot_name` from a BASIL games JSON block."""
    # games_block_0..13.json.gz nest {"bots", "maps", "results"} inside block["games"]
    payload = block.get("games") if isinstance(block.get("games"), dict) else block
    bots = payload.get("bots", []) or []
    maps = payload.get("maps", []) or []
    results = payload.get("results", []) or []
    needle = bot_name.strip().lower()

    matching_indices = {
        idx for idx, b in enumerate(bots) if isinstance(b, dict) and str(b.get("name", "")).strip().lower() == needle
    }
    if not matching_indices:
        return []

    records: list[dict[str, Any]] = []
    for res in results:
        if not isinstance(res, dict):
            continue
        ba = res.get("botA") or {}
        bb = res.get("botB") or {}
        idx_a = ba.get("botIndex")
        idx_b = bb.get("botIndex")
        if idx_a in matching_indices:
            me, opp = ba, bb
            opp_idx = idx_b
        elif idx_b in matching_indices:
            me, opp = bb, ba
            opp_idx = idx_a
        else:
            continue

        opp_info = (bots[opp_idx] or {}) if isinstance(opp_idx, int) and 0 <= opp_idx < len(bots) else {}
        map_idx = res.get("mapIndex")
        map_name = maps[map_idx] if isinstance(map_idx, int) and 0 <= map_idx < len(maps) else "Unknown"
        ended_at = int(res.get("endedAt") or 0)
        frames = int(res.get("frameCount") or 0)
        opp_race_code = str(opp.get("race") or opp_info.get("race") or "?")

        records.append(
            {
                "game_hash": str(res.get("gameHash") or ""),
                "ended_at": ended_at,
                "ended_at_iso": datetime.fromtimestamp(ended_at, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
                if ended_at > 0
                else None,
                "map": str(map_name),
                "bot": bot_name,
                "bot_race": _race_full_name(str(me.get("race") or "T")),
                "opponent": str(opp_info.get("name") or "Unknown"),
                "opponent_race": _race_full_name(opp_race_code),
                "opponent_race_code": opp_race_code.upper(),
                "opponent_rank": opp_info.get("rank"),
                "opponent_rating": opp_info.get("rating"),
                "won": bool(me.get("winner", False)),
                "lost": bool(me.get("loser", False)),
                "crashed": bool(me.get("crashed", False)),
                "opponent_crashed": bool(opp.get("crashed", False)),
                "invalid_game": bool(res.get("invalidGame", False)),
                "real_timeout": bool(res.get("realTimeout", False)),
                "frame_timeout": bool(res.get("frameTimeout", False)),
                "duration_frames": frames,
                "duration_time": _format_frames(frames),
            }
        )
    return records


def fetch_basil_games(
    bot_name: str = "Ecgberht",
    opponent: str | None = None,
    race: str | None = None,
    days: int = 7,
    only_losses: bool = False,
    only_crashes: bool = False,
    limit: int = 30,
) -> dict[str, Any]:
    """Fetch recent BASIL ladder games for `bot_name` from data.basil-ladder.net."""
    days = max(1, min(14, int(days)))
    block_files: list[str] = ["games_24h.json.gz"]
    if days > 1:
        # BASIL publishes a 14-slot ring buffer (games_block_0..13, not newest-first);
        # read all 14 blocks and filter by cutoff_ts afterward.
        for i in range(14):
            block_files.append(f"games_block_{i}.json.gz")

    seen_hashes: set[str] = set()
    all_records: list[dict[str, Any]] = []
    errors: list[str] = []

    for fname in block_files:
        url = f"{BASIL_DATA_BASE}/stats/{fname}"
        try:
            raw = _http_get_bytes(url, timeout=15)
            block = json.loads(gzip.decompress(raw).decode("utf-8", errors="replace"))
            for rec in parse_basil_games_block(block, bot_name=bot_name):
                gh = rec["game_hash"]
                if gh and gh not in seen_hashes:
                    seen_hashes.add(gh)
                    all_records.append(rec)
        except Exception as exc:
            errors.append(f"{fname}: {exc}")

    # Filter by time window relative to the latest game timestamp in the feed (robust to clock skew)
    latest_ts = max((r["ended_at"] for r in all_records), default=int(time.time()))
    cutoff_ts = latest_ts - days * 86400
    window_records = [r for r in all_records if r["ended_at"] >= cutoff_ts]
    window_records.sort(key=lambda r: r["ended_at"], reverse=True)

    # Aggregate winrate before narrow filters
    race_stats: dict[str, dict[str, int]] = {}
    for r in window_records:
        rc = r["opponent_race"]
        st = race_stats.setdefault(rc, {"wins": 0, "losses": 0, "crashes": 0})
        if r["won"]:
            st["wins"] += 1
        elif r["lost"]:
            st["losses"] += 1
        if r["crashed"]:
            st["crashes"] += 1

    # Apply requested filters
    race_code = _normalize_race_code(race)
    opp_needle = opponent.strip().lower() if opponent else None
    filtered: list[dict[str, Any]] = []
    for r in window_records:
        if opp_needle and opp_needle not in r["opponent"].lower():
            continue
        if race_code and r["opponent_race_code"] != race_code:
            continue
        if only_losses and not r["lost"]:
            continue
        if only_crashes and not r["crashed"]:
            continue
        filtered.append(r)

    total_wins = sum(1 for r in window_records if r["won"])
    total_losses = sum(1 for r in window_records if r["lost"])
    total_crashes = sum(1 for r in window_records if r["crashed"])

    return {
        "bot_name": bot_name,
        "days": days,
        # The window ends at the last game of the bot, which can be some time ago
        "window_start": datetime.fromtimestamp(cutoff_ts, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "window_end": datetime.fromtimestamp(latest_ts, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "total_games_in_window": len(window_records),
        "summary": {
            "wins": total_wins,
            "losses": total_losses,
            "crashes": total_crashes,
            "winrate_pct": round(100.0 * total_wins / max(1, total_wins + total_losses), 1),
            "by_opponent_race": race_stats,
        },
        "matched_count": len(filtered),
        "games": filtered[: max(1, int(limit))],
        "fetch_errors": errors[:5],
    }


def list_basil_bot_replays(bot_name: str = "Ecgberht") -> dict[str, dict[str, Any]]:
    """Index available .rep files on data.basil-ladder.net/bots/<bot_name>/ by gameHash."""
    encoded = urllib.parse.quote(bot_name)
    url = f"{BASIL_DATA_BASE}/bots/{encoded}/"
    raw = _http_get_bytes(url, accept="application/json", timeout=15)
    entries = json.loads(raw.decode("utf-8", errors="replace"))
    index: dict[str, dict[str, Any]] = {}
    for item in entries:
        if not isinstance(item, dict) or item.get("is_dir"):
            continue
        name = str(item.get("name", ""))
        if not name.lower().endswith(".rep"):
            continue
        m = _GAME_HASH_RE.search(name)
        if m:
            index[m.group(1)] = {
                "filename": name,
                "url": f"{BASIL_DATA_BASE}/bots/{encoded}/{urllib.parse.quote(name)}",
                "size": item.get("size"),
                "mod_time": item.get("mod_time"),
            }
    return index


def _extract_log_errors(log_path: Path) -> dict[str, Any]:
    if not log_path.exists():
        return {"exists": False, "exception_count": 0, "samples": []}
    lines = log_path.read_text(encoding="utf-8", errors="replace").splitlines()
    samples: list[str] = []
    for idx, line in enumerate(lines):
        if _EXCEPTION_RE.search(line) and "at " not in line[:6]:
            samples.append("\n".join(lines[idx : idx + 4]))
    return {
        "exists": True,
        "total_lines": len(lines),
        "exception_count": len(samples),
        "samples": samples[:6],
    }


def download_basil_replays(
    bot_name: str = "Ecgberht",
    game_hashes: list[str] | None = None,
    opponent: str | None = None,
    race: str | None = None,
    days: int = 3,
    only_losses: bool = False,
    only_crashes: bool = False,
    limit: int = 5,
    include_logs: bool = True,
    output_dir: Path = BASIL_REPLAYS_DIR,
) -> dict[str, Any]:
    """Download BASIL replays (and optionally bot logs) for `bot_name` into local cache."""
    dest_dir = output_dir / _safe_bot_dirname(bot_name)
    dest_dir.mkdir(parents=True, exist_ok=True)
    warnings: list[str] = []
    missing: list[str] = []

    replay_index = list_basil_bot_replays(bot_name=bot_name)
    games_meta: dict[str, dict[str, Any]] = {}

    target_hashes: list[str] = []
    if game_hashes:
        target_hashes = [h.strip() for h in game_hashes if h and h.strip()]
        try:
            listing = fetch_basil_games(bot_name=bot_name, days=max(days, 7), limit=200)
            for g in listing["games"]:
                if g["game_hash"] in target_hashes:
                    games_meta[g["game_hash"]] = g
            warnings.extend(listing["fetch_errors"])
        except Exception as exc:
            warnings.append(f"Game list not available: {exc}")
    else:
        listing = fetch_basil_games(
            bot_name=bot_name,
            opponent=opponent,
            race=race,
            days=days,
            only_losses=only_losses,
            only_crashes=only_crashes,
            limit=max(limit * 3, 20),
        )
        warnings.extend(listing["fetch_errors"])
        for g in listing["games"]:
            gh = g["game_hash"]
            games_meta[gh] = g
            if gh in replay_index:
                target_hashes.append(gh)
            else:
                missing.append(gh)
            if len(target_hashes) >= limit:
                break

    encoded_bot = urllib.parse.quote(bot_name)
    downloaded: list[dict[str, Any]] = []

    for gh in target_hashes:
        rep_info = replay_index.get(gh)
        if not rep_info:
            missing.append(gh)
            continue
        safe_fname = re.sub(r"[^a-zA-Z0-9._ -]", "_", rep_info["filename"])
        local_rep = dest_dir / safe_fname
        if not local_rep.exists() or local_rep.stat().st_size == 0:
            try:
                _write_whole(local_rep, _http_get_bytes(rep_info["url"], timeout=30))
            except Exception as exc:
                warnings.append(f"{gh}: replay not downloaded: {exc}")
                continue

        local_log: Path | None = None
        if include_logs:
            log_path = dest_dir / f"{gh}_bot.log"
            if not log_path.exists():
                log_url = f"{BASIL_DATA_BASE}/bots/{encoded_bot}/logs/{gh}_bot.log"
                try:
                    _write_whole(log_path, _http_get_bytes(log_url, timeout=15))
                    local_log = log_path
                except Exception as exc:
                    # Status 404 is normal, because games without output have no log
                    if getattr(exc, "code", None) != 404:
                        warnings.append(f"{gh}: bot log not downloaded: {exc}")
            else:
                local_log = log_path

        downloaded.append(
            {
                "game_hash": gh,
                "replay_path": str(local_rep),
                "bot_log_path": str(local_log) if local_log else None,
                "meta": games_meta.get(gh),
            }
        )

    return {
        "bot_name": bot_name,
        "output_dir": str(dest_dir),
        "downloaded_count": len(downloaded),
        "downloaded": downloaded,
        "missing_hashes": missing,
        "warnings": warnings,
    }


def _compact_player_build(build: dict[str, Any] | None) -> dict[str, Any] | None:
    if not isinstance(build, dict):
        return None
    return {
        "name": build.get("name"),
        "race": build.get("race"),
        "team": build.get("team"),
        "opening_classification": build.get("opening_classification"),
        "tvz_bio_sequence": build.get("tvz_bio_sequence"),
        "opening_events": [ev.get("label") for ev in (build.get("opening_events") or []) if isinstance(ev, dict)],
        "research_timings": [
            f"{ev.get('time')} {ev.get('item')}" for ev in (build.get("research_timings") or []) if isinstance(ev, dict)
        ],
        "army_produced": build.get("army_produced") or [],
        "units_produced": build.get("units_produced") or {},
    }


def _compact_replay_diag(full: dict[str, Any]) -> dict[str, Any]:
    my_player = next(
        (p for p in full.get("players", []) if p.get("id") == full.get("analyzed_player_id")),
        None,
    )
    return {
        "map": full.get("map"),
        "duration_time": full.get("duration_time"),
        "winner_team": full.get("winner_team"),
        "target_team": my_player.get("team") if my_player else None,
        "apm": my_player.get("apm") if my_player else None,
        "eapm": my_player.get("eapm") if my_player else None,
        "chat_highlights": full.get("chat_highlights"),
        "target_build": _compact_player_build(full.get("target_build")),
        "opponent_build": _compact_player_build(full.get("opponent_build")),
        "bot_micro_stats": full.get("bot_micro_stats"),
        "command_type_counts": full.get("command_type_counts"),
        "anomalies": full.get("anomalies"),
    }


def _cache_file_path(cache_dir: Path, game_hash: str, bot_name: str) -> Path:
    safe_hash = re.sub(r"[^a-zA-Z0-9._-]", "_", game_hash)
    safe_bot = re.sub(r"[^a-zA-Z0-9._-]", "_", bot_name.strip().lower())
    return cache_dir / f"{safe_hash}_{safe_bot}.json"


def _load_cached_replay_diag(
    cache_dir: Path,
    game_hash: str,
    bot_name: str,
    rep_path: Path,
) -> dict[str, Any] | None:
    cpath = _cache_file_path(cache_dir, game_hash, bot_name)
    if not cpath.exists():
        return None
    try:
        st = rep_path.stat()
        payload = json.loads(cpath.read_text(encoding="utf-8"))
        if (
            isinstance(payload, dict)
            and payload.get("schema") == CACHE_SCHEMA
            and payload.get("bot_name") == bot_name.strip().lower()
            and payload.get("replay_size") == st.st_size
            and payload.get("replay_mtime_ns") == st.st_mtime_ns
            and isinstance(payload.get("replay_analysis"), dict)
        ):
            return payload["replay_analysis"]
    except Exception:
        return None
    return None


def _save_cached_replay_diag(
    cache_dir: Path,
    game_hash: str,
    bot_name: str,
    rep_path: Path,
    replay_diag: dict[str, Any],
) -> None:
    try:
        cache_dir.mkdir(parents=True, exist_ok=True)
        st = rep_path.stat()
        cpath = _cache_file_path(cache_dir, game_hash, bot_name)
        payload = {
            "schema": CACHE_SCHEMA,
            "game_hash": game_hash,
            "bot_name": bot_name.strip().lower(),
            "replay_size": st.st_size,
            "replay_mtime_ns": st.st_mtime_ns,
            "replay_analysis": replay_diag,
        }
        cpath.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    except Exception:
        pass


def _match_outcome(match: dict[str, Any]) -> str | None:
    meta = match.get("meta")
    if isinstance(meta, dict):
        if meta.get("won"):
            return "win"
        if meta.get("lost"):
            return "loss"
    return None


def _extract_research_item(label: str) -> str:
    parts = str(label).strip().split(" ", 1)
    if len(parts) == 2 and ":" in parts[0]:
        return parts[1].strip()
    return str(label).strip()


def aggregate_basil_matches(matches: list[dict[str, Any]]) -> dict[str, Any]:
    """Aggregate APM, exceptions, anomalies, openings, TvZ bio sequence, and common research across matches."""
    apms: list[int] = []
    total_exceptions = 0
    total_spam_bursts = 0
    wins = 0
    losses = 0

    opp_openings: dict[str, dict[str, int]] = {}
    my_openings: dict[str, dict[str, int]] = {}
    strategies: dict[str, dict[str, int]] = {}
    bio_seqs: dict[str, dict[str, int]] = {}
    my_research: Counter[str] = Counter()
    opp_research: Counter[str] = Counter()
    anomaly_counts: Counter[str] = Counter()

    def _bump(bucket: dict[str, dict[str, int]], key: str, outcome: str | None) -> None:
        rec = bucket.setdefault(key, {"games": 0, "wins": 0, "losses": 0})
        rec["games"] += 1
        if outcome == "win":
            rec["wins"] += 1
        elif outcome == "loss":
            rec["losses"] += 1

    for m in matches:
        log_err = m.get("bot_log_errors") or {}
        total_exceptions += int(log_err.get("exception_count", 0))

        outcome = _match_outcome(m)
        if outcome == "win":
            wins += 1
        elif outcome == "loss":
            losses += 1

        ra = m.get("replay_analysis")
        if not isinstance(ra, dict) or "error" in ra:
            continue

        if isinstance(ra.get("apm"), int):
            apms.append(ra["apm"])

        seen_anom_types: set[str] = set()
        for a in ra.get("anomalies") or []:
            if not isinstance(a, dict):
                continue
            atype = str(a.get("type") or "unknown")
            seen_anom_types.add(atype)
            if atype == "duplicate_command_spam":
                total_spam_bursts += int(a.get("burst_count", 0))
        for atype in seen_anom_types:
            anomaly_counts[atype] += 1

        hl = ra.get("chat_highlights") or {}
        chosen = hl.get("chosen_strategy") if isinstance(hl, dict) else None
        if isinstance(chosen, str) and chosen.strip():
            strat_name = _UCB_SUFFIX_RE.sub("", chosen).strip()
            _bump(strategies, strat_name, outcome)

        tb = ra.get("target_build")
        if isinstance(tb, dict):
            tc = tb.get("opening_classification")
            if isinstance(tc, str) and tc:
                _bump(my_openings, tc, outcome)
            bseq = tb.get("tvz_bio_sequence")
            if isinstance(bseq, dict) and bseq.get("name"):
                _bump(bio_seqs, str(bseq["name"]), outcome)
            seen_my_res = {_extract_research_item(r) for r in (tb.get("research_timings") or []) if r}
            for item in seen_my_res:
                my_research[item] += 1

        ob = ra.get("opponent_build")
        if isinstance(ob, dict):
            oc = ob.get("opening_classification")
            if isinstance(oc, str) and oc:
                _bump(opp_openings, oc, outcome)
            seen_opp_res = {_extract_research_item(r) for r in (ob.get("research_timings") or []) if r}
            for item in seen_opp_res:
                opp_research[item] += 1

    def _sorted_bucket(bucket: dict[str, dict[str, int]], key_name: str) -> list[dict[str, Any]]:
        return [
            {key_name: k, **v}
            for k, v in sorted(bucket.items(), key=lambda kv: (-kv[1]["games"], kv[0]))
        ]

    return {
        "wins": wins,
        "losses": losses,
        "avg_apm": round(sum(apms) / len(apms), 1) if apms else None,
        "total_java_exceptions": total_exceptions,
        "total_command_spam_bursts": total_spam_bursts,
        "by_opponent_opening": _sorted_bucket(opp_openings, "opening"),
        "by_target_opening": _sorted_bucket(my_openings, "opening"),
        "by_chosen_strategy": _sorted_bucket(strategies, "strategy"),
        "tvz_bio_sequences": _sorted_bucket(bio_seqs, "name"),
        "common_target_research": [{"item": k, "games": v} for k, v in my_research.most_common(10)],
        "common_opponent_research": [{"item": k, "games": v} for k, v in opp_research.most_common(10)],
        "anomaly_counts": dict(anomaly_counts.most_common()),
    }


def analyze_basil_games(
    screp_exe: Path | None,
    bot_name: str = "Ecgberht",
    game_hashes: list[str] | None = None,
    opponent: str | None = None,
    race: str | None = None,
    days: int = 3,
    only_losses: bool = True,
    only_crashes: bool = False,
    limit: int = 5,
    include_logs: bool = True,
    use_cache: bool = True,
    output_dir: Path = BASIL_REPLAYS_DIR,
) -> dict[str, Any]:
    """Download recent BASIL replays + logs for `bot_name` and run cached screp + opening/anomaly analysis."""
    dl = download_basil_replays(
        bot_name=bot_name,
        game_hashes=game_hashes,
        opponent=opponent,
        race=race,
        days=days,
        only_losses=only_losses,
        only_crashes=only_crashes,
        limit=limit,
        include_logs=include_logs,
        output_dir=output_dir,
    )

    warnings = list(dl.get("warnings", []))
    if not (screp_exe and screp_exe.exists()):
        warnings.append("screp not found, so the replays were not analyzed. Set it with configure_environment.")
    cache_dir = Path(dl["output_dir"]) / ".analysis_cache"
    analyzed: list[dict[str, Any]] = []
    cache_hits = 0
    cache_misses = 0

    for item in dl["downloaded"]:
        rep_path = Path(item["replay_path"])
        log_path = Path(item["bot_log_path"]) if item.get("bot_log_path") else None
        log_errors = (
            _extract_log_errors(log_path) if log_path else {"exists": False, "exception_count": 0, "samples": []}
        )

        replay_diag: dict[str, Any] | None = None
        if screp_exe and screp_exe.exists():
            cached = (
                _load_cached_replay_diag(cache_dir, item["game_hash"], bot_name, rep_path)
                if use_cache
                else None
            )
            if cached is not None:
                replay_diag = cached
                cache_hits += 1
            else:
                cache_misses += 1
                try:
                    full = analyze_replay_file(screp_exe, rep_path, player_name=bot_name)
                    replay_diag = _compact_replay_diag(full)
                    if use_cache:
                        _save_cached_replay_diag(cache_dir, item["game_hash"], bot_name, rep_path, replay_diag)
                except Exception as exc:
                    replay_diag = {"error": str(exc)}

        analyzed.append(
            {
                "game_hash": item["game_hash"],
                "meta": item.get("meta"),
                "replay_path": item["replay_path"],
                "bot_log_errors": log_errors,
                "replay_analysis": replay_diag,
            }
        )

    aggregate = aggregate_basil_matches(analyzed)
    aggregate["cache_hits"] = cache_hits
    aggregate["cache_misses"] = cache_misses

    return {
        "bot_name": bot_name,
        "analyzed_count": len(analyzed),
        "aggregate": aggregate,
        "matches": analyzed,
        "missing_hashes": dl["missing_hashes"],
        "warnings": warnings,
    }


def _extract_7z_archive(archive_path: Path, dest_dir: Path) -> str:
    """Extract a .7z archive using built-in `tar` (Windows/libarchive) or `7z`."""
    dest_dir.mkdir(parents=True, exist_ok=True)
    tar_exe = shutil.which("tar")
    if tar_exe:
        proc = subprocess.run(
            [tar_exe, "-xf", str(archive_path), "-C", str(dest_dir)],
            capture_output=True,
            text=True,
            timeout=120,
        )
        if proc.returncode == 0:
            return "tar"
    seven_zip = shutil.which("7z") or shutil.which("7zz")
    if seven_zip:
        proc = subprocess.run(
            [seven_zip, "x", "-y", f"-o{dest_dir}", str(archive_path)],
            capture_output=True,
            text=True,
            timeout=120,
        )
        if proc.returncode == 0:
            return "7z"
        raise RuntimeError(f"7z extraction failed: {proc.stderr.strip() or proc.stdout.strip()}")
    raise RuntimeError("Could not extract .7z archive (neither `tar` with 7z support nor `7z` succeeded).")


def _norm_map_name(name: str | None) -> str:
    if not name:
        return ""
    s = re.sub(r"^\(\d+\)", "", str(name).strip())
    s = re.sub(r"\.(scx|scm)$", "", s, flags=re.IGNORECASE)
    return re.sub(r"[^a-z0-9]+", "", s.lower())


def match_cherryvis_slot_to_game(
    slot_summary: dict[str, Any],
    games: list[dict[str, Any]],
) -> str | None:
    """Best-effort match from a CherryVis game_summary.json to a BASIL game_hash."""
    opp = str(slot_summary.get("p1_name") or "").strip().lower()
    if not opp:
        return None
    slot_map = _norm_map_name(slot_summary.get("map"))
    slot_win = slot_summary.get("p0_win")
    slot_dur = int(slot_summary.get("game_duration_frames") or 0)

    best_hash: str | None = None
    best_diff = 10**9
    for g in games:
        if str(g.get("opponent") or "").strip().lower() != opp:
            continue
        if slot_win is not None and bool(g.get("won")) != bool(slot_win):
            continue
        g_map = _norm_map_name(g.get("map"))
        if slot_map and g_map and slot_map not in g_map and g_map not in slot_map:
            continue
        g_dur = int(g.get("duration_frames") or 0)
        diff = abs(g_dur - slot_dur)
        if diff <= 240 and diff < best_diff:
            best_diff = diff
            best_hash = str(g.get("game_hash") or "")
    return best_hash or None


def inspect_basil_read_dir(
    extracted_dir: Path,
    include_trace_summaries: bool = True,
    recent_games: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    """Summarize extracted BASIL bwapi-data/read contents (CherryVis slots + learning files)."""
    total_bytes = 0
    learning_files = 0
    cherryvis_bytes = 0
    cvis_dir = extracted_dir / "cherryvis"

    if extracted_dir.exists():
        for p in extracted_dir.rglob("*"):
            if not p.is_file():
                continue
            sz = p.stat().st_size
            total_bytes += sz
            try:
                p.relative_to(cvis_dir)
                cherryvis_bytes += sz
            except ValueError:
                if p.suffix.lower() == ".json":
                    learning_files += 1

    next_slot: int | None = None
    next_slot_file = cvis_dir / "next_slot.txt"
    if next_slot_file.exists():
        try:
            next_slot = int(next_slot_file.read_text(encoding="utf-8", errors="replace").strip())
        except ValueError:
            next_slot = None

    slots: list[dict[str, Any]] = []
    if cvis_dir.exists():
        slot_dirs = sorted(
            [d for d in cvis_dir.iterdir() if d.is_dir() and d.name.endswith(".rep.cvis")],
            key=lambda d: d.name,
        )
        for sdir in slot_dirs:
            summary_path = sdir / "game_summary.json"
            trace_path = sdir / "trace.json"
            summary: dict[str, Any] = {}
            if summary_path.exists():
                try:
                    loaded = json.loads(summary_path.read_text(encoding="utf-8", errors="replace"))
                    if isinstance(loaded, dict):
                        summary = loaded
                except Exception:
                    summary = {}

            entry: dict[str, Any] = {
                "slot": sdir.name,
                "opponent": summary.get("p1_name"),
                "opponent_race": summary.get("p1_race"),
                "map": summary.get("map"),
                "win": summary.get("p0_win"),
                "duration_frames": summary.get("game_duration_frames"),
                "duration_time": _format_frames(int(summary.get("game_duration_frames") or 0)),
                "opening_strategy": summary.get("opening_strategy"),
                "final_strategy": summary.get("final_strategy"),
                "ended_at_utc": summary.get("ended_at_utc"),
                "trace_path": str(trace_path) if trace_path.exists() else None,
                "trace_bytes": trace_path.stat().st_size if trace_path.exists() else 0,
                "matched_game_hash": match_cherryvis_slot_to_game(summary, recent_games or []),
            }

            if include_trace_summaries and trace_path.exists():
                try:
                    tsum = summarize_trace(trace_path)
                    gv = tsum.get("game_values", {}) or {}
                    entry["telemetry"] = {
                        "supply_blocked_frames": gv.get("supplyBlockedFrames"),
                        "production_idle_frames": gv.get("productionIdleFrames"),
                        "total_commands": gv.get("totalCommandsIssued"),
                        "own_units_lost": gv.get("ownUnitsLost"),
                        "enemy_units_destroyed": gv.get("enemyUnitsDestroyed"),
                        "anomalies": tsum.get("anomalies", []),
                    }
                except Exception as exc:
                    entry["telemetry_error"] = str(exc)

            slots.append(entry)

    return {
        "extracted_dir": str(extracted_dir),
        "total_uncompressed_bytes": total_bytes,
        "total_uncompressed_mb": round(total_bytes / 1_000_000, 2),
        "cherryvis_bytes": cherryvis_bytes,
        "cherryvis_mb": round(cherryvis_bytes / 1_000_000, 2),
        "basil_limit_mb": 100.0,
        "learning_json_count": learning_files,
        "next_slot": next_slot,
        "cherryvis_slot_count": len(slots),
        "cherryvis_slots": slots,
    }


def fetch_basil_read_archive(
    bot_name: str = "Ecgberht",
    force_refresh: bool = False,
    include_trace_summaries: bool = True,
    match_recent_days: int = 7,
    output_dir: Path = BASIL_REPLAYS_DIR,
) -> dict[str, Any]:
    """
    Download and extract BASIL's published bwapi-data/read archive
    (`https://data.basil-ladder.net/bots/<bot_name>/read.7z`) with ETag caching,
    returning CherryVis slot summaries, trace paths (queryable via `query_cherryvis`),
    disk-budget usage, and best-effort matching to recent BASIL game hashes.
    """
    bot_dir = output_dir / _safe_bot_dirname(bot_name) / "read_archive"
    bot_dir.mkdir(parents=True, exist_ok=True)
    archive_path = bot_dir / "read.7z"
    extracted_dir = bot_dir / "extracted"
    meta_path = bot_dir / "read_meta.json"

    prev_meta: dict[str, Any] = {}
    if meta_path.exists():
        try:
            loaded = json.loads(meta_path.read_text(encoding="utf-8", errors="replace"))
            if isinstance(loaded, dict):
                prev_meta = loaded
        except Exception:
            prev_meta = {}

    url = f"{BASIL_DATA_BASE}/bots/{urllib.parse.quote(bot_name)}/read.7z"
    headers = {"User-Agent": _USER_AGENT, "Accept": "*/*"}
    if not force_refresh and prev_meta.get("etag") and archive_path.exists() and extracted_dir.exists():
        headers["If-None-Match"] = str(prev_meta["etag"])

    downloaded = False
    extractor_used: str | None = prev_meta.get("extractor")
    etag = prev_meta.get("etag")
    last_modified = prev_meta.get("last_modified")

    req = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=45) as resp:
            raw = resp.read()
            etag = resp.headers.get("ETag") or etag
            last_modified = resp.headers.get("Last-Modified") or last_modified
            _write_whole(archive_path, raw)
            downloaded = True
    except urllib.error.HTTPError as exc:
        if exc.code == 304 and extracted_dir.exists():
            downloaded = False
        else:
            raise

    if downloaded or not extracted_dir.exists():
        # Extract to a new folder first, so a failed extraction does not replace the last good one
        new_dir = bot_dir / "extracted.new"
        shutil.rmtree(new_dir, ignore_errors=True)
        extractor_used = _extract_7z_archive(archive_path, new_dir)
        if extracted_dir.exists():
            shutil.rmtree(extracted_dir)
        new_dir.rename(extracted_dir)
        meta_path.write_text(
            json.dumps(
                {
                    "url": url,
                    "etag": etag,
                    "last_modified": last_modified,
                    "archive_bytes": archive_path.stat().st_size,
                    "extractor": extractor_used,
                    "fetched_at_utc": datetime.now(tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                },
                indent=2,
            ),
            encoding="utf-8",
        )

    recent_games: list[dict[str, Any]] = []
    warnings: list[str] = []
    if match_recent_days > 0:
        try:
            recent = fetch_basil_games(bot_name=bot_name, days=match_recent_days, limit=100)
            recent_games = recent.get("games", []) or []
            warnings.extend(recent.get("fetch_errors", []))
        except Exception as exc:
            warnings.append(f"Games not matched, because the game list is not available: {exc}")

    inspection = inspect_basil_read_dir(
        extracted_dir=extracted_dir,
        include_trace_summaries=include_trace_summaries,
        recent_games=recent_games,
    )
    return {
        "bot_name": bot_name,
        "url": url,
        "cache_hit": not downloaded,
        "etag": etag,
        "last_modified": last_modified,
        "archive_path": str(archive_path),
        "archive_bytes": archive_path.stat().st_size if archive_path.exists() else 0,
        "extractor": extractor_used,
        "warnings": warnings,
        **inspection,
    }
