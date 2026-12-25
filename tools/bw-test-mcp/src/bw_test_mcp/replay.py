from __future__ import annotations

import json
import re
import shutil
import subprocess
from collections import Counter, defaultdict
from pathlib import Path
from typing import Any

from .config import MCP_ROOT

_CONTROL_CHARS_RE = re.compile(r"[\x00-\x1f]")
_CHOSE_STRAT_RES = (
    re.compile(r"^Chose:\s*(.+)$", re.IGNORECASE),
    re.compile(r"lets pick\s+(\S+)", re.IGNORECASE),
    re.compile(r"^Using best Strategy:\s*(.+)$", re.IGNORECASE),
    re.compile(r"search\s+(\S+)\s+build order", re.IGNORECASE),
    re.compile(r"^Picked (?:random|forced) strategy\s+(.+)$", re.IGNORECASE),
    re.compile(r"^(?:Forcing|picking)\s+(\S+)", re.IGNORECASE),
)
_TACTICAL_ALERT_KEYWORDS = (
    "nice gates",
    "bad zerg",
    "spire detected",
    "lurker tech detected",
)

CORE_BUILDINGS: dict[str, set[str]] = {
    "T": {
        "Supply Depot",
        "Barracks",
        "Refinery",
        "Command Center",
        "Factory",
        "Machine Shop",
        "Starport",
        "Control Tower",
        "Academy",
        "Engineering Bay",
        "Armory",
        "Science Facility",
        "Covert Ops",
        "Physics Lab",
        "Bunker",
    },
    "P": {
        "Pylon",
        "Gateway",
        "Assimilator",
        "Nexus",
        "Cybernetics Core",
        "Forge",
        "Citadel of Adun",
        "Templar Archives",
        "Robotics Facility",
        "Observatory",
        "Robotics Support Bay",
        "Stargate",
        "Fleet Beacon",
        "Arbiter Tribunal",
        "Shield Battery",
        "Photon Cannon",
    },
    "Z": {
        "Hatchery",
        "Extractor",
        "Spawning Pool",
        "Lair",
        "Hive",
        "Hydralisk Den",
        "Evolution Chamber",
        "Spire",
        "Greater Spire",
        "Queen's Nest",
        "Ultralisk Cavern",
        "Defiler Mound",
        "Nydus Canal",
        "Creep Colony",
        "Sunken Colony",
        "Spore Colony",
    },
}

EVENT_LIMITS: dict[str, int] = {
    "Supply Depot": 1,
    "Pylon": 1,
    "Barracks": 2,
    "Gateway": 4,
    "Refinery": 2,
    "Assimilator": 2,
    "Extractor": 2,
    "Command Center": 3,
    "Nexus": 3,
    "Hatchery": 3,
    "Factory": 4,
    "Machine Shop": 4,
    "Starport": 2,
    "Stargate": 2,
    "Robotics Facility": 2,
    "Control Tower": 2,
    "Bunker": 2,
    "Photon Cannon": 2,
    "Creep Colony": 2,
    "Sunken Colony": 2,
    "Spore Colony": 2,
}

EXPANSION_BUILDINGS: set[str] = {"Command Center", "Nexus", "Hatchery"}
WORKER_UNITS: set[str] = {"SCV", "Probe", "Drone", "Overlord"}
TERRAN_BIO_UNITS: set[str] = {"Marine", "Firebat", "Medic"}
TERRAN_BIO_RESEARCH: set[str] = {
    "Stim Packs",
    "U-238 Shells",
    "U-238 Shells (Marine Range)",
    "Terran Infantry Weapons",
    "Terran Infantry Armor",
}


def _race_code(race_name: str | None) -> str:
    if not race_name:
        return ""
    r = race_name.strip().lower()
    if r in ("t", "terran"):
        return "T"
    if r in ("p", "protoss"):
        return "P"
    if r in ("z", "zerg"):
        return "Z"
    return ""


def _first_building_event(events: list[dict[str, Any]], unit: str) -> dict[str, Any] | None:
    for ev in events:
        if ev.get("kind") == "building" and ev.get("unit") == unit:
            return ev
    return None


def _building_events_for(events: list[dict[str, Any]], unit: str) -> list[dict[str, Any]]:
    return [ev for ev in events if ev.get("kind") == "building" and ev.get("unit") == unit]


def classify_terran_build(events: list[dict[str, Any]]) -> str:
    barracks = _first_building_event(events, "Barracks")
    refinery = _first_building_event(events, "Refinery")
    command_center = _first_building_event(events, "Command Center")
    factory = _first_building_event(events, "Factory")
    factories = _building_events_for(events, "Factory")
    second_factory = factories[1] if len(factories) > 1 else None
    starport = _first_building_event(events, "Starport")
    academy = _first_building_event(events, "Academy")

    if academy and (not factory or academy["frame"] < factory["frame"]):
        return "Fast Academy / bio"

    if command_center and (not factory or command_center["frame"] < factory["frame"]):
        if not barracks or command_center["frame"] < barracks["frame"]:
            return "CC first"
        if not refinery or command_center["seconds"] <= 150:
            return "Early CC / 1-Rax expand"
        return "1-Rax expand"

    if factory:
        starport_before_expand = bool(
            starport and (not command_center or starport["frame"] < command_center["frame"])
        )
        second_fac_before_expand = bool(
            second_factory and (not command_center or second_factory["frame"] < command_center["frame"])
        )
        if starport_before_expand and (
            not second_fac_before_expand or (starport and second_factory and starport["frame"] <= second_factory["frame"])
        ):
            return "1-1-1 / Starport before expand" if command_center else "1-1-1 / no expand observed"
        if second_fac_before_expand:
            return "2-Fac before expand" if command_center else "2-Fac / no expand observed"
        return "1-Fac expand" if command_center else "1-Fac / no expand observed"

    if command_center:
        return "Barracks expand / no Factory observed"
    if barracks:
        return "Barracks opening / short game"
    return "No Terran opening detected"


def classify_protoss_build(events: list[dict[str, Any]]) -> str:
    nexus = _first_building_event(events, "Nexus")
    gateway = _first_building_event(events, "Gateway")
    gateways = _building_events_for(events, "Gateway")
    second_gateway = gateways[1] if len(gateways) > 1 else None
    forge = _first_building_event(events, "Forge")
    robotics = _first_building_event(events, "Robotics Facility")
    stargate = _first_building_event(events, "Stargate")
    citadel = _first_building_event(events, "Citadel of Adun")

    if forge and (not gateway or forge["frame"] < gateway["frame"]) and (not nexus or forge["frame"] < nexus["frame"]):
        return "Forge expand" if nexus else "Forge opening / no expand observed"
    if nexus and (not gateway or nexus["frame"] < gateway["frame"]):
        return "Nexus first"
    if nexus:
        if second_gateway and second_gateway["frame"] < nexus["frame"]:
            return "2-Gate before expand"
        if robotics and robotics["frame"] < nexus["frame"]:
            return "Robo before expand"
        if stargate and stargate["frame"] < nexus["frame"]:
            return "Stargate before expand"
        if citadel and citadel["frame"] < nexus["frame"]:
            return "Citadel before expand"
        return "1-Gate expand"
    if robotics:
        return "Robo / no expand observed"
    if stargate:
        return "Stargate / no expand observed"
    if citadel:
        return "Citadel / no expand observed"
    if second_gateway:
        return "2-Gate / no expand observed"
    if gateway:
        return "1-Gate / no expand observed"
    return "No Protoss opening detected"


def classify_zerg_build(events: list[dict[str, Any]]) -> str:
    hatchery = _first_building_event(events, "Hatchery")
    pool = _first_building_event(events, "Spawning Pool")
    lair = _first_building_event(events, "Lair")
    hydra_den = _first_building_event(events, "Hydralisk Den")
    spire = _first_building_event(events, "Spire")

    if hatchery:
        if not pool or hatchery["frame"] < pool["frame"]:
            return "Hatch before Pool"
        if lair and lair["frame"] < hatchery["frame"]:
            return "1-Hatch Lair before expand"
        if hydra_den and hydra_den["frame"] < hatchery["frame"]:
            return "Hydra before expand"
        return "Pool before expand"
    if lair:
        return "1-Hatch Lair / no expand observed"
    if hydra_den:
        return "Hydra / no expand observed"
    if spire:
        return "Spire / no expand observed"
    if pool:
        return "Pool / no expand observed"
    return "No Zerg opening detected"


def classify_build(events: list[dict[str, Any]], race_code: str) -> str:
    if race_code == "T":
        return classify_terran_build(events)
    if race_code == "P":
        return classify_protoss_build(events)
    if race_code == "Z":
        return classify_zerg_build(events)
    return "Unknown race opening"


def classify_tvz_bio_sequence(
    events: list[dict[str, Any]],
    race_code: str,
    opponent_race_code: str,
    units_produced: dict[str, int],
) -> dict[str, Any] | None:
    if race_code != "T" or opponent_race_code != "Z":
        return None
    bio_units = sum(units_produced.get(u, 0) for u in TERRAN_BIO_UNITS)
    bio_research = any(
        ev.get("kind") in ("tech", "upgrade") and ev.get("unit") in TERRAN_BIO_RESEARCH for ev in events
    )
    if bio_units < 10 and not bio_research:
        return None
    academy = _first_building_event(events, "Academy")
    if not academy:
        return None
    ebay = _first_building_event(events, "Engineering Bay")
    if not ebay:
        return {
            "name": "Academy only",
            "label": f"Academy {_format_frames(academy['frame'])}; Engineering Bay not observed",
            "academy_seconds": academy["seconds"],
            "engineering_bay_seconds": None,
        }
    academy_first = academy["frame"] <= ebay["frame"]
    return {
        "name": "Academy -> Engineering Bay" if academy_first else "Engineering Bay -> Academy",
        "label": (
            f"Academy {_format_frames(academy['frame'])} -> Engineering Bay {_format_frames(ebay['frame'])}"
            if academy_first
            else f"Engineering Bay {_format_frames(ebay['frame'])} -> Academy {_format_frames(academy['frame'])}"
        ),
        "academy_seconds": academy["seconds"],
        "engineering_bay_seconds": ebay["seconds"],
    }


def select_opening_events(events: list[dict[str, Any]], race_code: str, max_seconds: int = 8 * 60) -> list[dict[str, Any]]:
    """Select up to 16 core opening building milestones within the first `max_seconds`."""
    core = CORE_BUILDINGS.get(race_code, set())
    selected: list[dict[str, Any]] = []
    counts: Counter[str] = Counter()

    for ev in events:
        if ev.get("kind") != "building":
            continue
        unit = str(ev.get("unit") or "")
        if unit not in core:
            continue
        if int(ev.get("seconds", 0)) > max_seconds:
            continue
        counts[unit] += 1
        occ = counts[unit]
        limit = EVENT_LIMITS.get(unit, 1)
        if occ > limit:
            continue
        if unit in EXPANSION_BUILDINGS:
            name_label = f"{unit} (expansion {occ})"
        elif occ > 1:
            name_label = f"{unit} #{occ}"
        else:
            name_label = unit
        selected.append(
            {
                "frame": ev["frame"],
                "time": ev["time"],
                "seconds": ev["seconds"],
                "unit": unit,
                "occurrence": occ,
                "label": f"{ev['time']} {name_label}",
            }
        )
        if len(selected) >= 16:
            break
    return selected


def _summarize_all_player_builds(
    raw_cmds: list[dict[str, Any]],
    players: list[dict[str, Any]],
    target_player_id: int | None,
) -> tuple[list[dict[str, Any]], dict[str, Any] | None, dict[str, Any] | None]:
    """Build compact opening, tech/upgrade, and production summaries for every player."""
    by_pid: dict[int, dict[str, Any]] = {p["id"]: p for p in players}
    events_by_pid: dict[int, list[dict[str, Any]]] = defaultdict(list)
    units_by_pid: dict[int, Counter[str]] = defaultdict(Counter)
    selection_by_pid: dict[int, tuple[int, ...]] = defaultdict(tuple)

    # Deduplication trackers per player
    last_build_tile: dict[tuple[int, str, int, int], int] = {}
    last_morph_sel: dict[tuple[int, str, tuple[int, ...]], int] = {}
    last_research_frame: dict[tuple[int, str], int] = {}

    for cmd in raw_cmds:
        if not isinstance(cmd, dict):
            continue
        pid = int(cmd.get("PlayerID", -1))
        if pid not in by_pid:
            continue
        frame = int(cmd.get("Frame", 0))
        ctype = _cmd_type_name(cmd)

        if ctype in ("Select", "Select Delta"):
            tags = cmd.get("UnitTags")
            selection_by_pid[pid] = tuple(int(t) for t in tags) if isinstance(tags, list) else ()
            continue

        if ctype == "Build":
            unit = _nested_name(cmd.get("Unit"))
            if not unit or unit == "None":
                continue
            pos = cmd.get("Pos")
            if isinstance(pos, dict) and "X" in pos and "Y" in pos:
                tkey = (pid, unit, int(pos["X"]), int(pos["Y"]))
                prev_f = last_build_tile.get(tkey)
                if prev_f is not None and 0 <= frame - prev_f <= 720:
                    continue
                last_build_tile[tkey] = frame
            events_by_pid[pid].append(
                {
                    "frame": frame,
                    "seconds": frame // 24,
                    "time": _format_frames(frame),
                    "kind": "building",
                    "unit": unit,
                }
            )
        elif ctype == "Building Morph":
            unit = _nested_name(cmd.get("Unit"))
            if not unit or unit == "None":
                continue
            mkey = (pid, unit, selection_by_pid[pid])
            prev_f = last_morph_sel.get(mkey)
            if prev_f is not None and 0 <= frame - prev_f <= 120:
                continue
            last_morph_sel[mkey] = frame
            events_by_pid[pid].append(
                {
                    "frame": frame,
                    "seconds": frame // 24,
                    "time": _format_frames(frame),
                    "kind": "building",
                    "unit": unit,
                }
            )
        elif ctype in ("Tech", "Upgrade"):
            item = _nested_name(cmd.get("Tech")) or _nested_name(cmd.get("Upgrade"))
            if not item or item == "None":
                continue
            rkey = (pid, item)
            prev_f = last_research_frame.get(rkey)
            if prev_f is not None and 0 <= frame - prev_f <= 120:
                continue
            last_research_frame[rkey] = frame
            events_by_pid[pid].append(
                {
                    "frame": frame,
                    "seconds": frame // 24,
                    "time": _format_frames(frame),
                    "kind": ctype.lower(),
                    "unit": item,
                }
            )
        elif ctype in ("Train", "Unit Morph"):
            unit = _nested_name(cmd.get("Unit"))
            if unit and unit != "None":
                units_by_pid[pid][unit] += 1

    player_builds: list[dict[str, Any]] = []
    for p in players:
        pid = p["id"]
        rc = _race_code(p.get("race"))
        opp_rc = ""
        for other in players:
            if other["id"] != pid and other.get("team") != p.get("team"):
                opp_rc = _race_code(other.get("race"))
                break
        if not opp_rc:
            for other in players:
                if other["id"] != pid:
                    opp_rc = _race_code(other.get("race"))
                    break

        evs = events_by_pid.get(pid, [])
        u_counts = dict(units_by_pid.get(pid, Counter()).most_common(15))
        opening_events = select_opening_events(evs, rc)
        research_timings = [
            {
                "frame": ev["frame"],
                "time": ev["time"],
                "kind": ev["kind"],
                "item": ev["unit"],
            }
            for ev in evs
            if ev["kind"] in ("tech", "upgrade")
        ][:16]
        army_produced = [
            f"{cnt} {unit}" if cnt == 1 else f"{cnt} {unit}s"
            for unit, cnt in units_by_pid.get(pid, Counter()).most_common(10)
            if unit not in WORKER_UNITS
        ][:6]

        player_builds.append(
            {
                "player_id": pid,
                "name": p["name"],
                "race": p["race"],
                "race_code": rc,
                "team": p.get("team"),
                "apm": p.get("apm"),
                "eapm": p.get("eapm"),
                "opening_classification": classify_build(evs, rc),
                "tvz_bio_sequence": classify_tvz_bio_sequence(evs, rc, opp_rc, u_counts),
                "opening_events": opening_events,
                "research_timings": research_timings,
                "units_produced": u_counts,
                "army_produced": army_produced,
            }
        )

    target_build = next((b for b in player_builds if b["player_id"] == target_player_id), None)
    opponent_build = next(
        (
            b
            for b in player_builds
            if b["player_id"] != target_player_id and (target_build is None or b.get("team") != target_build.get("team"))
        ),
        next((b for b in player_builds if b["player_id"] != target_player_id), None),
    )
    return player_builds, target_build, opponent_build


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


def _classify_chat_transition_kind(msg: str) -> str | None:
    """Classify a target-player chat message as 'abort', 'transition', or 'alert'."""
    low = msg.lower()
    if "aborting opening" in low:
        return "abort"
    if "transitioning" in low or ("opening " in low and " complete" in low):
        return "transition"
    if any(kw in low for kw in _TACTICAL_ALERT_KEYWORDS):
        return "alert"
    return None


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
            if chosen_strategy is None:
                for strat_re in _CHOSE_STRAT_RES:
                    m_chose = strat_re.search(msg)
                    if m_chose:
                        chosen_strategy = m_chose.group(1).strip()
                        break
            kind = _classify_chat_transition_kind(msg)
            if kind is not None:
                transitions.append(
                    {
                        "frame": frame,
                        "time": _format_frames(frame),
                        "message": msg,
                        "kind": kind,
                    }
                )
            if msg == "!" and enemy_found is None:
                enemy_found = {"frame": frame, "time": _format_frames(frame)}

    highlights: dict[str, Any] = {
        "chosen_strategy": chosen_strategy,
        "transitions": transitions,
        "enemy_found": enemy_found,
    }
    return messages, highlights


_SELECT_TYPES = ("Select", "Select Delta", "Select Add", "Select Remove")


def _next_selection(ctype: str, cmd: dict[str, Any], selection: list[int]) -> list[int]:
    raw_tags = cmd.get("UnitTags")
    tags = [int(t) for t in raw_tags] if isinstance(raw_tags, list) else []
    if ctype == "Select Add":
        return list(dict.fromkeys([*selection, *tags]))
    if ctype == "Select Remove":
        return [t for t in selection if t not in tags]
    return tags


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
    move_unload_commands = 0
    siege_commands = 0
    unsiege_commands = 0

    harvest_orders = {"Harvest1", "Harvest2", "Harvest3", "Harvest4", "MoveToMinerals"}
    attack_orders = {"AttackMove", "Attack1", "Attack Move", "Attack Unit"}

    for cmd in raw_cmds:
        if not isinstance(cmd, dict):
            continue
        if int(cmd.get("PlayerID", -1)) != target_player_id:
            continue

        frame = int(cmd.get("Frame", 0))
        ctype = _cmd_type_name(cmd)

        if ctype in _SELECT_TYPES:
            current_selection = _next_selection(ctype, cmd, current_selection)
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
            elif order_name == "MoveUnload":
                move_unload_commands += 1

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
        "move_unload_commands": move_unload_commands,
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
    raw_cmds = (commands_section.get("Cmds") or []) if isinstance(commands_section, dict) else []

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

    selection: list[int] = []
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

        if ctype in _SELECT_TYPES:
            selection = _next_selection(ctype, cmd, selection)

        # Consecutive duplicate micro command detector (e.g. Right Click / Targeted Order spam)
        if ctype in ("Right Click", "Targeted Order", "Stop", "Hold Position", "Siege", "Unsiege"):
            # The same order for other units is normal, so the selected units are part of the signature
            details = [cmd.get("Pos"), cmd.get("UnitTag"), cmd.get("Order"), selection]
            sig = (ctype, json.dumps(details, sort_keys=True))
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
            if ws <= frame <= we:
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
    player_builds, target_build, opponent_build = _summarize_all_player_builds(
        raw_cmds=raw_cmds,
        players=players,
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
        "target_build": target_build,
        "opponent_build": opponent_build,
        "player_builds": player_builds,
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
        result["commands_window"] = window_cmds[:max_window_commands]
        result["commands_window_total"] = len(window_cmds)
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


def run_replay_engine(replay_path: Path, window: tuple[int, int] | None = None) -> dict[str, Any] | None:
    """What happened in a replay, or None when replay-engine or its data are not installed."""
    engine = shutil.which("replay-engine", path=str(MCP_ROOT / "bin"))
    data = MCP_ROOT / "bin" / "bwdata"
    if not engine or not data.is_dir():
        return None
    cmd = [engine, "-data", str(data)]
    if window:
        cmd += ["-from", str(max(1, window[0])), "-to", str(min(window[1], 2**31 - 1))]
    proc = subprocess.run([*cmd, str(replay_path)], capture_output=True, encoding="utf-8", timeout=120)
    if not proc.stdout:
        raise RuntimeError(f"replay-engine failed ({proc.returncode}): {proc.stderr.strip()[-500:]}")
    facts = json.loads(proc.stdout)
    if proc.returncode:
        facts["error"] = f"stopped at frame {facts['frames']}: {proc.stderr.strip()[-300:]}"
    if window:
        del facts["players"]
        facts.setdefault("events", [])
    return facts


def merge_replay_facts(facts: dict[str, Any], orders: dict[str, Any]) -> dict[str, Any]:
    """Adds to the facts the few things that only the orders tell."""
    openings = {b["name"]: b["opening_classification"] for b in orders.get("player_builds") or []}
    players = [{"name": p["name"], "opening": openings.get(p["name"]), **p} for p in facts["players"]]
    return {
        **facts,
        "players": players,
        "winner_team": orders.get("winner_team"),
        "chat_highlights": orders.get("chat_highlights"),
        "anomalies": [a["type"] for a in orders.get("anomalies") or []],
        "replay_path": orders["replay_path"],
    }
