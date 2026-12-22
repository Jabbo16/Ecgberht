from __future__ import annotations

import json
import re
from collections import defaultdict
from pathlib import Path
from typing import Any

import zstandard as zstd

_SQUAD_TRANSITION_RE = re.compile(r"^SQUAD #(\d+)\s+(\w+)\s*->\s*(\w+)\s+size=(\d+)")


def load_trace_json(trace_path: Path) -> dict[str, Any]:
    """Load a CherryVis trace.json file (supports both Zstd-compressed and plain JSON)."""
    raw = trace_path.read_bytes()
    if not raw:
        raise ValueError(f"Empty trace file: {trace_path}")
    # Zstd magic bytes: 0x28 0xB5 0x2F 0xFD
    if raw[:4] == b"\x28\xb5\x2f\xfd":
        dctx = zstd.ZstdDecompressor()
        try:
            text = dctx.decompress(raw).decode("utf-8", errors="replace")
        except zstd.ZstdError:
            # Handle streamed frames without content size in header
            with dctx.stream_reader(raw) as reader:
                text = reader.read().decode("utf-8", errors="replace")
    else:
        text = raw.decode("utf-8", errors="replace")
    data = json.loads(text)
    if not isinstance(data, dict):
        raise ValueError(f"Unexpected JSON root in {trace_path}")
    return data


def _sorted_board_frames(board_updates: dict[str, Any]) -> list[tuple[int, dict[str, str]]]:
    items: list[tuple[int, dict[str, str]]] = []
    for k, v in board_updates.items():
        if isinstance(v, dict):
            try:
                items.append((int(k), {str(bk): str(bv) for bk, bv in v.items()}))
            except ValueError:
                continue
    items.sort(key=lambda x: x[0])
    return items


def _normalize_logs(raw_logs: Any) -> list[dict[str, Any]]:
    out: list[dict[str, Any]] = []
    if not isinstance(raw_logs, list):
        return out
    for entry in raw_logs:
        if isinstance(entry, dict):
            out.append(
                {
                    "frame": int(entry.get("frame", 0)),
                    "message": str(entry.get("message", "")),
                }
            )
        else:
            out.append({"frame": 0, "message": str(entry)})
    out.sort(key=lambda x: x["frame"])
    return out


def summarize_trace(trace_path: Path) -> dict[str, Any]:
    """Produce a compact diagnostic summary + automatic anomaly list from a CherryVis trace.json."""
    data = load_trace_json(trace_path)
    game_values = data.get("game_values", {}) if isinstance(data.get("game_values"), dict) else {}
    board_frames = _sorted_board_frames(data.get("board_updates", {}) or {})
    logs = _normalize_logs(data.get("logs", []))
    units_first_seen = data.get("units_first_seen", {}) or {}

    max_frame = int(game_values.get("durationFrames") or 0)
    if board_frames:
        max_frame = max(max_frame, board_frames[-1][0])

    # Replay delta-encoded board updates to compute milestones & anomalies
    state: dict[str, str] = {}
    cmd_peaks: list[dict[str, Any]] = []
    idle_prod_windows: list[dict[str, Any]] = []
    milestones: list[dict[str, Any]] = []

    if max_frame > 0:
        if max_frame <= 24 * 120:
            target_frames = [0, max_frame // 4, max_frame // 2, (3 * max_frame) // 4, max_frame]
        else:
            target_frames = [0, 24 * 60, 24 * 180, 24 * 300, 24 * 480, 24 * 600, max_frame]
    else:
        target_frames = [0]
    milestone_idx = 0

    for frame, delta in board_frames:
        state.update(delta)
        # Command burst check (> 60 micro commands in 12 frames = > 120 cmds/sec)
        cmds_win = (
            int(delta.get("cmdsInWindow", "0")) if "cmdsInWindow" in delta and delta["cmdsInWindow"].isdigit() else 0
        )
        if cmds_win >= 60:
            cmd_peaks.append(
                {
                    "frame": frame,
                    "time": _format_frames(frame),
                    "cmds_in_12f": cmds_win,
                    "armySize": state.get("armySize"),
                    "squadStates": state.get("squadStates"),
                }
            )

        idle_prod = int(state.get("idleProdBuildings", "0")) if state.get("idleProdBuildings", "0").isdigit() else 0
        minerals = int(state.get("minerals", "0")) if state.get("minerals", "0").isdigit() else 0
        if idle_prod > 0 and minerals >= 250 and state.get("supplyBlocked") != "true":
            idle_prod_windows.append(
                {
                    "frame": frame,
                    "idleProdBuildings": idle_prod,
                    "minerals": minerals,
                    "gas": state.get("gas"),
                    "supply": state.get("supply"),
                }
            )

        while milestone_idx < len(target_frames) and frame >= target_frames[milestone_idx]:
            milestones.append(
                {
                    "frame": frame,
                    "time": _format_frames(frame),
                    "minerals": state.get("minerals"),
                    "gas": state.get("gas"),
                    "supply": state.get("supply"),
                    "scvCount": state.get("scvCount"),
                    "armySize": state.get("armySize"),
                    "squadStates": state.get("squadStates"),
                    "agentStates": state.get("agentStates"),
                    "defense": state.get("defense"),
                }
            )
            milestone_idx += 1

    # Detect squad state oscillation (e.g., ATTACK <-> REGROUP yo-yo)
    squad_transitions: dict[str, list[tuple[int, str, str]]] = defaultdict(list)
    warnings: list[dict[str, Any]] = []
    notable_losses: list[dict[str, Any]] = []
    for entry in logs:
        msg = entry["message"]
        frame = entry["frame"]
        if msg.startswith("WARN "):
            warnings.append(entry)
        elif msg.startswith("LOSS "):
            notable_losses.append(entry)
        else:
            m = _SQUAD_TRANSITION_RE.match(msg)
            if m:
                squad_transitions[m.group(1)].append((frame, m.group(2), m.group(3)))

    oscillations: list[dict[str, Any]] = []
    for sq_id, events in squad_transitions.items():
        # Sliding window of 240 frames (10s): >= 4 transitions signals yo-yo instability
        for i in range(len(events)):
            window = [e for e in events[i:] if e[0] - events[i][0] <= 240]
            if len(window) >= 4:
                oscillations.append(
                    {
                        "squad_id": int(sq_id),
                        "start_frame": window[0][0],
                        "end_frame": window[-1][0],
                        "transitions_in_10s": len(window),
                        "sequence": [f"{e[1]}->{e[2]}@{e[0]}" for e in window[:8]],
                    }
                )
                break

    anomalies: list[dict[str, Any]] = []
    if cmd_peaks:
        anomalies.append(
            {
                "type": "command_spam_spike",
                "severity": "high",
                "count": len(cmd_peaks),
                "sample": cmd_peaks[:5],
            }
        )
    if oscillations:
        anomalies.append(
            {
                "type": "squad_state_oscillation",
                "severity": "medium",
                "count": len(oscillations),
                "sample": oscillations[:5],
            }
        )
    prod_idle_frames = int(game_values.get("productionIdleFrames") or 0)
    if prod_idle_frames >= 24 * 10:
        anomalies.append(
            {
                "type": "production_stall",
                "severity": "high",
                "production_idle_frames": prod_idle_frames,
                "production_idle_seconds": round(prod_idle_frames / 24.0, 1),
                "sample_windows": idle_prod_windows[:5],
            }
        )
    supply_blocked_frames = int(game_values.get("supplyBlockedFrames") or 0)
    if supply_blocked_frames >= 24 * 12:
        anomalies.append(
            {
                "type": "supply_block",
                "severity": "medium",
                "supply_blocked_frames": supply_blocked_frames,
                "supply_blocked_seconds": round(supply_blocked_frames / 24.0, 1),
            }
        )

    return {
        "trace_path": str(trace_path),
        "duration_frames": max_frame,
        "duration_time": _format_frames(max_frame),
        "game_values": game_values,
        "board_snapshots_recorded": len(board_frames),
        "units_first_seen_events": sum(len(v) for v in units_first_seen.values() if isinstance(v, list)),
        "milestones": milestones,
        "warnings": warnings[:25],
        "notable_losses": notable_losses[:25],
        "anomalies": anomalies,
    }


def query_trace(
    trace_path: Path,
    start_frame: int = 0,
    end_frame: int | None = None,
    keys: list[str] | None = None,
    log_filter: str | None = None,
    max_entries: int = 80,
) -> dict[str, Any]:
    """Query CherryVis board state and logs over a specific frame range."""
    data = load_trace_json(trace_path)
    board_frames = _sorted_board_frames(data.get("board_updates", {}) or {})
    logs = _normalize_logs(data.get("logs", []))

    key_set = set(keys) if keys else None
    state: dict[str, str] = {}
    snapshots: list[dict[str, Any]] = []

    for frame, delta in board_frames:
        state.update(delta)
        if frame < start_frame:
            continue
        if end_frame is not None and frame > end_frame:
            break
        if key_set is not None:
            if not any(k in delta for k in key_set) and snapshots:
                continue
            filtered = {k: state.get(k) for k in keys if k in state}
        else:
            # Full state, because sampling below would lose the changes of the skipped frames
            filtered = dict(state)
        snapshots.append({"frame": frame, "time": _format_frames(frame), "values": filtered})

    snapshots_total = len(snapshots)
    if snapshots_total > max_entries:
        # Spread the samples over the whole range, with the first and the last frame included
        gaps = max(1, max_entries - 1)
        snapshots = [snapshots[i * (snapshots_total - 1) // gaps] for i in range(max(1, max_entries))]

    filtered_logs: list[dict[str, Any]] = []
    needle = log_filter.lower() if log_filter else None
    for entry in logs:
        if entry["frame"] < start_frame:
            continue
        if end_frame is not None and entry["frame"] > end_frame:
            break
        if needle and needle not in entry["message"].lower():
            continue
        filtered_logs.append(entry)

    return {
        "trace_path": str(trace_path),
        "range": {"start_frame": start_frame, "end_frame": end_frame},
        "game_values": data.get("game_values", {}),
        "snapshots_count": len(snapshots),
        "snapshots_total": snapshots_total,
        "snapshots": snapshots,
        "logs_count": len(filtered_logs),
        "logs": filtered_logs[:max_entries],
    }


def _format_frames(frames: int) -> str:
    secs = max(0, int(frames // 24))
    return f"{secs // 60:02d}:{secs % 60:02d}"
