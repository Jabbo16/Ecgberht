from __future__ import annotations

import json
import subprocess
from collections import Counter, defaultdict
from pathlib import Path
from typing import Any


def run_screp(screp_exe: Path, replay_path: Path, include_cmds: bool = True) -> dict[str, Any]:
    """Execute screp.exe and parse its JSON output."""
    cmd = [str(screp_exe), "-header", "-computed"]
    if include_cmds:
        cmd.append("-cmds")
    cmd.append(str(replay_path))
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=60)
    if proc.returncode != 0:
        msg = (proc.stderr or proc.stdout).strip()[:500]
        raise RuntimeError(f"screp failed (exit {proc.returncode}): {msg}")
    return json.loads(proc.stdout)


def _format_frames(frames: int) -> str:
    secs = max(0, int(frames // 24))
    return f"{secs // 60:02d}:{secs % 60:02d}"


def _cmd_type_name(cmd: dict[str, Any]) -> str:
    t = cmd.get("Type")
    if isinstance(t, dict):
        return str(t.get("Name", "Unknown"))
    return str(t or "Unknown")


def _nested_name(obj: Any) -> str | None:
    if isinstance(obj, dict):
        name = obj.get("Name")
        return str(name) if name is not None else None
    return str(obj) if obj is not None else None


def analyze_screp_data(
    data: dict[str, Any],
    player_name: str | None = None,
    commands_window: tuple[int, int] | None = None,
    max_window_commands: int = 120,
) -> dict[str, Any]:
    """Analyze parsed screp JSON into match summary, build order, APM/EAPM, and command-spam metrics."""
    header = data.get("Header", {}) or {}
    computed = data.get("Computed", {}) or {}
    commands_section = data.get("Commands", {}) or {}
    raw_cmds = commands_section.get("Cmds", []) if isinstance(commands_section, dict) else []

    frames = int(header.get("Frames", 0))
    players_raw = header.get("Players", []) or []
    descs_raw = computed.get("PlayerDescs", []) or []
    desc_by_id = {int(d.get("PlayerID", -1)): d for d in descs_raw if isinstance(d, dict)}

    players: list[dict[str, Any]] = []
    target_player_id: int | None = None
    for p in players_raw:
        if not isinstance(p, dict):
            continue
        pid = int(p.get("ID", -1))
        name = str(p.get("Name", ""))
        race = _nested_name(p.get("Race")) or "Unknown"
        ptype = _nested_name(p.get("Type")) or "Unknown"
        desc = desc_by_id.get(pid, {})
        info = {
            "id": pid,
            "name": name,
            "race": race,
            "type": ptype,
            "team": p.get("Team"),
            "apm": desc.get("APM"),
            "eapm": desc.get("EAPM"),
            "cmd_count": desc.get("CmdCount"),
            "effective_cmd_count": desc.get("EffectiveCmdCount"),
        }
        players.append(info)
        if player_name and player_name.lower() == name.lower():
            target_player_id = pid
        elif player_name and target_player_id is None and player_name.lower() in name.lower():
            target_player_id = pid
        elif not player_name and name.lower() == "ecgberht":
            target_player_id = pid
        elif not player_name and target_player_id is None and "ecgberht" in name.lower():
            target_player_id = pid

    if target_player_id is None and players:
        target_player_id = players[0]["id"]

    # Analyze target player's commands
    cmd_type_counts: Counter[str] = Counter()
    cmds_per_second: dict[int, int] = defaultdict(int)
    build_order: list[dict[str, Any]] = []
    spam_bursts: list[dict[str, Any]] = []
    window_cmds: list[dict[str, Any]] = []

    last_sig: tuple[str, Any] | None = None
    last_frame: int = -999
    repeat_streak = 0
    repeat_start_frame = 0

    for cmd in raw_cmds:
        if not isinstance(cmd, dict):
            continue
        if int(cmd.get("PlayerID", -1)) != target_player_id:
            continue
        frame = int(cmd.get("Frame", 0))
        ctype = _cmd_type_name(cmd)
        cmd_type_counts[ctype] += 1
        cmds_per_second[frame // 24] += 1

        # Build order extraction
        if ctype in ("Build", "Train", "Building Morph", "Unit Morph", "Tech", "Upgrade"):
            unit_or_tech = (
                _nested_name(cmd.get("Unit"))
                or _nested_name(cmd.get("Tech"))
                or _nested_name(cmd.get("Upgrade"))
                or _nested_name(cmd.get("Order"))
            )
            entry: dict[str, Any] = {
                "frame": frame,
                "time": _format_frames(frame),
                "action": ctype,
                "item": unit_or_tech,
            }
            if cmd.get("Pos"):
                entry["pos"] = cmd.get("Pos")
            build_order.append(entry)

        # Consecutive duplicate micro command detector (e.g. Right Click / Targeted Order spam)
        if ctype in ("Right Click", "Targeted Order", "Stop", "Hold Position", "Siege", "Unsiege"):
            sig = (ctype, json.dumps(cmd.get("Pos") or cmd.get("UnitTag") or cmd.get("Order"), sort_keys=True))
            if sig == last_sig and (frame - last_frame) <= 4:
                repeat_streak += 1
            else:
                if repeat_streak >= 6:
                    spam_bursts.append(
                        {
                            "start_frame": repeat_start_frame,
                            "end_frame": last_frame,
                            "time": _format_frames(repeat_start_frame),
                            "command": last_sig[0] if last_sig else "Unknown",
                            "repeats": repeat_streak + 1,
                        }
                    )
                last_sig = sig
                repeat_start_frame = frame
                repeat_streak = 0
            last_frame = frame

        if commands_window is not None:
            ws, we = commands_window
            if ws <= frame <= we and len(window_cmds) < max_window_commands:
                compact = {
                    "frame": frame,
                    "time": _format_frames(frame),
                    "type": ctype,
                }
                for field in ("Order", "Unit", "Tech", "Upgrade", "Pos", "UnitTag", "UnitTags"):
                    if field in cmd and cmd[field] is not None:
                        compact[field.lower()] = (
                            _nested_name(cmd[field])
                            if isinstance(cmd[field], dict) and "Name" in cmd[field]
                            else cmd[field]
                        )
                window_cmds.append(compact)

    if repeat_streak >= 6 and last_sig:
        spam_bursts.append(
            {
                "start_frame": repeat_start_frame,
                "end_frame": last_frame,
                "time": _format_frames(repeat_start_frame),
                "command": last_sig[0],
                "repeats": repeat_streak + 1,
            }
        )

    # Top peak APM seconds (commands issued in a single 24-frame second)
    peak_seconds = sorted(
        [
            {"second": sec, "time": _format_frames(sec * 24), "commands_in_sec": cnt}
            for sec, cnt in cmds_per_second.items()
            if cnt >= 25
        ],
        key=lambda x: -x["commands_in_sec"],
    )[:10]

    anomalies: list[dict[str, Any]] = []
    if spam_bursts:
        anomalies.append(
            {
                "type": "duplicate_command_spam",
                "severity": "high",
                "burst_count": len(spam_bursts),
                "sample": spam_bursts[:10],
            }
        )
    if peak_seconds and peak_seconds[0]["commands_in_sec"] >= 60:
        anomalies.append(
            {
                "type": "extreme_apm_spike",
                "severity": "high",
                "peaks": peak_seconds[:5],
            }
        )

    result: dict[str, Any] = {
        "map": header.get("Map"),
        "game_type": _nested_name(header.get("Type")),
        "duration_frames": frames,
        "duration_time": _format_frames(frames),
        "winner_team": computed.get("WinnerTeam"),
        "players": players,
        "analyzed_player_id": target_player_id,
        "command_type_counts": dict(cmd_type_counts.most_common(20)),
        "build_order_count": len(build_order),
        "build_order": build_order[:80],
        "peak_command_seconds": peak_seconds,
        "anomalies": anomalies,
    }
    if commands_window is not None:
        result["commands_window"] = window_cmds
    return result


def analyze_replay_file(
    screp_exe: Path,
    replay_path: Path,
    player_name: str | None = None,
    commands_window: tuple[int, int] | None = None,
) -> dict[str, Any]:
    data = run_screp(screp_exe, replay_path, include_cmds=True)
    summary = analyze_screp_data(data, player_name=player_name, commands_window=commands_window)
    summary["replay_path"] = str(replay_path)
    return summary
