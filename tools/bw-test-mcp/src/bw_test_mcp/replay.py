from __future__ import annotations

import json
import re
import subprocess
from collections import Counter, defaultdict
from pathlib import Path
from typing import Any

_CONTROL_CHARS_RE = re.compile(r"[\x00-\x1f]")
_CHOSE_STRAT_RE = re.compile(r"^Chose:\s*(.+)$", re.IGNORECASE)


def run_screp(screp_exe: Path, replay_path: Path, include_cmds: bool = True) -> dict[str, Any]:
    """Execute screp.exe and parse its JSON output (UTF-8 safe for Korean map names)."""
    cmd = [str(screp_exe), "-header", "-computed"]
    if include_cmds:
        cmd.append("-cmds")
    cmd.append(str(replay_path))
    proc = subprocess.run(
        cmd,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=60,
    )
    if proc.returncode != 0:
        msg = (proc.stderr or proc.stdout or "").strip()[:500]
        raise RuntimeError(f"screp failed (exit {proc.returncode}): {msg}")
    if not proc.stdout:
        raise RuntimeError("screp produced empty stdout")
    return json.loads(proc.stdout)


def _clean_map_name(raw_map: Any) -> str | None:
    if raw_map is None:
        return None
    return _CONTROL_CHARS_RE.sub("", str(raw_map)).strip()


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


def _extract_chat_info(
    raw_cmds: list[dict[str, Any]],
    computed: dict[str, Any],
    players_raw: list[dict[str, Any]],
    players: list[dict[str, Any]],
    target_player_id: int | None,
) -> tuple[list[dict[str, Any]], dict[str, Any]]:
    """Extract replay chat messages and Ecgberht/target strategy highlights."""
    id_to_player = {p["id"]: p for p in players}
    slot_to_player: dict[int, dict[str, Any]] = {}
    for raw_p in players_raw:
        if not isinstance(raw_p, dict):
            continue
        pid = int(raw_p.get("ID", -1))
        slot = raw_p.get("SlotID")
        if slot is not None and pid in id_to_player:
            slot_to_player[int(slot)] = id_to_player[pid]

    chat_cmds = [c for c in raw_cmds if isinstance(c, dict) and _cmd_type_name(c) == "Chat"]
    if not chat_cmds:
        computed_chats = computed.get("ChatCmds") or []
        chat_cmds = [c for c in computed_chats if isinstance(c, dict)]

    messages: list[dict[str, Any]] = []
    chosen_strategy: str | None = None
    transitions: list[dict[str, Any]] = []
    enemy_found: dict[str, Any] | None = None

    for cmd in chat_cmds:
        msg = str(cmd.get("Message") or "").strip()
        if not msg:
            continue
        frame = int(cmd.get("Frame", 0))
        sender_slot = cmd.get("SenderSlotID")
        sender = (
            slot_to_player.get(int(sender_slot))
            if sender_slot is not None and int(sender_slot) in slot_to_player
            else id_to_player.get(int(cmd.get("PlayerID", -1)))
        )
        sender_id = sender["id"] if sender else int(cmd.get("PlayerID", -1))
        sender_name = sender["name"] if sender else f"Player {sender_id}"

        if "tournament mode engaged" not in msg.lower() and len(messages) < 50:
            messages.append(
                {
                    "frame": frame,
                    "time": _format_frames(frame),
                    "player_id": sender_id,
                    "player": sender_name,
                    "message": msg,
                }
            )

        if target_player_id is not None and sender_id == target_player_id:
            m_chose = _CHOSE_STRAT_RE.match(msg)
            if m_chose and chosen_strategy is None:
                chosen_strategy = m_chose.group(1).strip()
            if "transitioning" in msg.lower():
                transitions.append({"frame": frame, "time": _format_frames(frame), "message": msg})
            if msg == "!" and enemy_found is None:
                enemy_found = {"frame": frame, "time": _format_frames(frame)}

    highlights: dict[str, Any] = {
        "chosen_strategy": chosen_strategy,
        "transitions": transitions,
        "enemy_found": enemy_found,
    }
    return messages, highlights


def _analyze_unit_and_build_forensics(
    raw_cmds: list[dict[str, Any]],
    target_player_id: int | None,
) -> tuple[dict[str, Any], list[dict[str, Any]]]:
    """Track per-UnitTag selection -> order patterns and build/cancel spam for target player."""
    current_selection: list[int] = []

    # Move <-> AttackMove ping-pong (1-3 frames)
    last_combat_order: dict[int, tuple[int, str]] = {}
    pingpong_by_unit: Counter[int] = Counter()
    pingpong_window: dict[int, list[int]] = {}

    # Early SCV scout Harvest <-> Move oscillation (first 5 min)
    last_scout_order: dict[int, tuple[int, str]] = {}
    scout_osc_by_unit: Counter[int] = Counter()
    scout_osc_window: dict[int, list[int]] = {}

    # Per-unit Stop spam
    last_stop_frame: dict[int, int] = {}
    stop_by_unit: Counter[int] = Counter()
    rapid_stop_by_unit: Counter[int] = Counter()

    # Repeated Build on same (unit, x, y)
    active_build_clusters: dict[tuple[str, int, int], dict[str, Any]] = {}
    repeated_build_bursts: list[dict[str, Any]] = []

    # Consecutive Cancel Build bursts
    cancel_bursts: list[dict[str, Any]] = []
    cancel_streak_start: int | None = None
    cancel_streak_last: int = -999
    cancel_streak_count: int = 0

    stop_commands = 0
    cancel_build_commands = 0
    return_cargo_commands = 0
    unload_all_commands = 0
    siege_commands = 0
    unsiege_commands = 0

    harvest_orders = {"Harvest1", "Harvest2", "Harvest3", "Harvest4", "MoveToMinerals"}
    attack_orders = {"Attack Move", "Attack Unit"}

    for cmd in raw_cmds:
        if not isinstance(cmd, dict):
            continue
        if int(cmd.get("PlayerID", -1)) != target_player_id:
            continue

        frame = int(cmd.get("Frame", 0))
        ctype = _cmd_type_name(cmd)

        if ctype in ("Select", "Select Delta"):
            tags = cmd.get("UnitTags")
            current_selection = [int(t) for t in tags] if isinstance(tags, list) else []
            continue
        if ctype == "Select Add":
            tags = cmd.get("UnitTags")
            if isinstance(tags, list):
                existing = set(current_selection)
                for t in tags:
                    ti = int(t)
                    if ti not in existing:
                        current_selection.append(ti)
                        existing.add(ti)
            continue
        if ctype == "Select Remove":
            tags = cmd.get("UnitTags")
            if isinstance(tags, list):
                remove_set = {int(t) for t in tags}
                current_selection = [t for t in current_selection if t not in remove_set]
            continue

        if ctype == "Stop":
            stop_commands += 1
            for tag in current_selection:
                stop_by_unit[tag] += 1
                prev = last_stop_frame.get(tag)
                if prev is not None and 0 <= frame - prev <= 8:
                    rapid_stop_by_unit[tag] += 1
                last_stop_frame[tag] = frame
        elif ctype == "Return Cargo":
            return_cargo_commands += 1
        elif ctype in ("Unload All", "Unload"):
            unload_all_commands += 1
        elif ctype == "Siege":
            siege_commands += 1
        elif ctype == "Unsiege":
            unsiege_commands += 1
        elif ctype == "Cancel Build":
            cancel_build_commands += 1
            if cancel_streak_start is not None and 0 <= frame - cancel_streak_last <= 4:
                cancel_streak_count += 1
                cancel_streak_last = frame
            else:
                if cancel_streak_count >= 2 and cancel_streak_start is not None:
                    cancel_bursts.append(
                        {
                            "start_frame": cancel_streak_start,
                            "end_frame": cancel_streak_last,
                            "time": _format_frames(cancel_streak_start),
                            "count": cancel_streak_count,
                        }
                    )
                cancel_streak_start = frame
                cancel_streak_last = frame
                cancel_streak_count = 1
        elif ctype == "Build":
            unit_name = _nested_name(cmd.get("Unit")) or "Unknown"
            pos = cmd.get("Pos")
            if isinstance(pos, dict) and "X" in pos and "Y" in pos:
                key = (unit_name, int(pos["X"]), int(pos["Y"]))
                cluster = active_build_clusters.get(key)
                if cluster is not None and 0 <= frame - cluster["end_frame"] <= 480:
                    cluster["end_frame"] = frame
                    cluster["count"] += 1
                else:
                    if cluster is not None and cluster["count"] >= 3:
                        repeated_build_bursts.append(cluster)
                    active_build_clusters[key] = {
                        "unit": unit_name,
                        "pos": {"X": key[1], "Y": key[2]},
                        "start_frame": frame,
                        "end_frame": frame,
                        "time": _format_frames(frame),
                        "count": 1,
                    }
        elif ctype == "Targeted Order":
            order_name = _nested_name(cmd.get("Order")) or ""
            if order_name == "Return Cargo":
                return_cargo_commands += 1

            combat_kind = "move" if order_name == "Move" else ("attack" if order_name in attack_orders else None)
            if combat_kind and current_selection:
                for tag in current_selection:
                    prev_c = last_combat_order.get(tag)
                    if prev_c is not None and prev_c[1] != combat_kind and 0 <= frame - prev_c[0] <= 3:
                        pingpong_by_unit[tag] += 1
                        w = pingpong_window.get(tag)
                        if w is None:
                            pingpong_window[tag] = [prev_c[0], frame]
                        else:
                            w[1] = frame
                    last_combat_order[tag] = (frame, combat_kind)

            if frame <= 7200 and len(current_selection) == 1:
                scout_kind = "harvest" if order_name in harvest_orders else ("move" if order_name == "Move" else None)
                if scout_kind:
                    tag = current_selection[0]
                    prev_s = last_scout_order.get(tag)
                    if prev_s is not None and prev_s[1] != scout_kind and 0 < frame - prev_s[0] <= 24:
                        scout_osc_by_unit[tag] += 1
                        w = scout_osc_window.get(tag)
                        if w is None:
                            scout_osc_window[tag] = [prev_s[0], frame]
                        else:
                            w[1] = frame
                    last_scout_order[tag] = (frame, scout_kind)
        elif ctype == "Right Click" and frame <= 7200 and len(current_selection) == 1:
            tag = current_selection[0]
            target_tag = cmd.get("UnitTag")
            scout_kind = "harvest" if target_tag else "move"
            prev_s = last_scout_order.get(tag)
            if prev_s is not None and prev_s[1] != scout_kind and 0 < frame - prev_s[0] <= 24:
                scout_osc_by_unit[tag] += 1
                w = scout_osc_window.get(tag)
                if w is None:
                    scout_osc_window[tag] = [prev_s[0], frame]
                else:
                    w[1] = frame
            last_scout_order[tag] = (frame, scout_kind)

    # Flush trailing bursts
    if cancel_streak_count >= 2 and cancel_streak_start is not None:
        cancel_bursts.append(
            {
                "start_frame": cancel_streak_start,
                "end_frame": cancel_streak_last,
                "time": _format_frames(cancel_streak_start),
                "count": cancel_streak_count,
            }
        )
    for cluster in active_build_clusters.values():
        if cluster["count"] >= 3:
            repeated_build_bursts.append(cluster)
    repeated_build_bursts.sort(key=lambda c: (-c["count"], c["start_frame"]))

    forensic_anomalies: list[dict[str, Any]] = []

    total_pingpong = sum(pingpong_by_unit.values())
    if total_pingpong >= 10 or (pingpong_by_unit and pingpong_by_unit.most_common(1)[0][1] >= 4):
        top_pp = [
            {
                "unit_tag": tag,
                "alternations": cnt,
                "start_frame": pingpong_window[tag][0],
                "end_frame": pingpong_window[tag][1],
                "time": _format_frames(pingpong_window[tag][0]),
            }
            for tag, cnt in pingpong_by_unit.most_common(8)
        ]
        forensic_anomalies.append(
            {
                "type": "move_attack_pingpong",
                "severity": "high" if total_pingpong >= 40 else "medium",
                "total_alternations": total_pingpong,
                "affected_units": len(pingpong_by_unit),
                "top_units": top_pp,
            }
        )

    scout_offenders = [(tag, cnt) for tag, cnt in scout_osc_by_unit.most_common(8) if cnt >= 4]
    if scout_offenders:
        forensic_anomalies.append(
            {
                "type": "scout_harvest_move_oscillation",
                "severity": "high",
                "affected_units": len(scout_offenders),
                "sample": [
                    {
                        "unit_tag": tag,
                        "alternations": cnt,
                        "start_frame": scout_osc_window[tag][0],
                        "end_frame": scout_osc_window[tag][1],
                        "time": _format_frames(scout_osc_window[tag][0]),
                    }
                    for tag, cnt in scout_offenders
                ],
            }
        )

    total_rapid_stops = sum(rapid_stop_by_unit.values())
    top_stop_units = [
        {
            "unit_tag": tag,
            "total_stops": stop_by_unit[tag],
            "rapid_stops": rapid_stop_by_unit[tag],
        }
        for tag, _ in rapid_stop_by_unit.most_common(8)
        if rapid_stop_by_unit[tag] >= 3
    ]
    if total_rapid_stops >= 15 or (rapid_stop_by_unit and rapid_stop_by_unit.most_common(1)[0][1] >= 5):
        forensic_anomalies.append(
            {
                "type": "unit_stop_spam",
                "severity": "high" if total_rapid_stops >= 50 else "medium",
                "total_stops": stop_commands,
                "total_rapid_stops": total_rapid_stops,
                "top_units": top_stop_units,
            }
        )

    if repeated_build_bursts:
        total_extra = sum(c["count"] - 1 for c in repeated_build_bursts)
        forensic_anomalies.append(
            {
                "type": "repeated_build_same_tile",
                "severity": "high" if total_extra >= 15 else "medium",
                "burst_count": len(repeated_build_bursts),
                "total_extra_commands": total_extra,
                "sample": repeated_build_bursts[:10],
            }
        )

    if cancel_bursts:
        forensic_anomalies.append(
            {
                "type": "cancel_build_spam",
                "severity": "high" if len(cancel_bursts) >= 4 else "medium",
                "burst_count": len(cancel_bursts),
                "total_cancels": cancel_build_commands,
                "sample": cancel_bursts[:10],
            }
        )

    micro_stats = {
        "stop_commands": stop_commands,
        "cancel_build_commands": cancel_build_commands,
        "return_cargo_commands": return_cargo_commands,
        "unload_all_commands": unload_all_commands,
        "siege_commands": siege_commands,
        "unsiege_commands": unsiege_commands,
        "move_attack_pingpong_count": total_pingpong,
        "scout_oscillation_units": len(scout_offenders),
        "repeated_build_bursts": len(repeated_build_bursts),
        "cancel_build_bursts": len(cancel_bursts),
    }
    return micro_stats, forensic_anomalies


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

    chat_messages, chat_highlights = _extract_chat_info(
        raw_cmds=raw_cmds,
        computed=computed,
        players_raw=players_raw,
        players=players,
        target_player_id=target_player_id,
    )
    bot_micro_stats, forensic_anomalies = _analyze_unit_and_build_forensics(
        raw_cmds=raw_cmds,
        target_player_id=target_player_id,
    )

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
    anomalies.extend(forensic_anomalies)

    result: dict[str, Any] = {
        "map": _clean_map_name(header.get("Map")),
        "game_type": _nested_name(header.get("Type")),
        "duration_frames": frames,
        "duration_time": _format_frames(frames),
        "winner_team": computed.get("WinnerTeam"),
        "players": players,
        "analyzed_player_id": target_player_id,
        "command_type_counts": dict(cmd_type_counts.most_common(20)),
        "bot_micro_stats": bot_micro_stats,
        "chat_highlights": chat_highlights,
        "chat_messages": chat_messages,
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
