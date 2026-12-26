from __future__ import annotations

import struct
from typing import Any

from .catalog import (
    MAP_REVEALER_UNIT_ID,
    resolve_ai_script_code,
    resolve_trigger_player,
    resolve_unit_id,
    unit_name,
)
from .chk import (
    ANYWHERE_LOCATION_ID,
    ChkMap,
    PlacedUnit,
    Trigger,
    TriggerAction,
    TriggerCondition,
)

# Trigger Condition Type IDs (verified against Chkdraft chk.h)
COND_NONE = 0
COND_COUNTDOWN_TIMER = 1
COND_COMMAND = 2
COND_BRING = 3
COND_ACCUMULATE = 4
COND_KILL = 5
COND_ELAPSED_TIME = 12
COND_OPPONENTS = 14
COND_DEATHS = 15
COND_ALWAYS = 22
COND_NEVER = 23

# Comparison modes
CMP_AT_LEAST = 0
CMP_AT_MOST = 1
CMP_EXACTLY = 10

# Trigger Action Type IDs (verified against Chkdraft chk.h)
ACT_NONE = 0
ACT_VICTORY = 1
ACT_DEFEAT = 2
ACT_PRESERVE_TRIGGER = 3
ACT_WAIT = 4
ACT_DISPLAY_TEXT = 9
ACT_CENTER_VIEW = 10
ACT_RUN_AI_SCRIPT = 15
ACT_RUN_AI_SCRIPT_AT = 16
ACT_REMOVE_UNIT = 24
ACT_SET_RESOURCES = 26
ACT_CREATE_UNIT = 44
ACT_ORDER = 46
ACT_COMMENT = 47
ACT_SET_ALLIANCE = 57

# Modifiers & Subtypes
MOD_SET_TO = 7
MOD_ADD = 8
MOD_SUBTRACT = 9

RES_ORE = 0
RES_GAS = 1
RES_ORE_AND_GAS = 2

ORDER_MOVE = 0
ORDER_PATROL = 1
ORDER_ATTACK = 2

ALLIANCE_ENEMY = 0
ALLIANCE_ALLY = 1
ALLIANCE_ALLIED_VICTORY = 2

COND_FLAG_UNIT_TYPE_USED = 0x10


def _owners_array(players: list[int | str]) -> list[int]:
    arr = [0] * 27
    for p in players:
        pid = resolve_trigger_player(p)
        arr[pid] = 1
    return arr


def make_set_resources_trigger(
    player: int | str,
    minerals: int | None = None,
    gas: int | None = None,
    modifier: str = "set",
) -> Trigger:
    """Create a trigger setting starting minerals and/or vespene gas for `player`."""
    pid = resolve_trigger_player(player)
    mod_map = {"set": MOD_SET_TO, "add": MOD_ADD, "subtract": MOD_SUBTRACT}
    mod_key = modifier.strip().lower()
    if mod_key not in mod_map:
        raise ValueError(f"Invalid resource modifier {modifier!r}; expected set|add|subtract")
    mod_code = mod_map[mod_key]
    actions: list[TriggerAction] = []
    if minerals is not None:
        actions.append(
            TriggerAction(
                group=pid,
                number=max(0, int(minerals)),
                unit_or_type=RES_ORE,
                action_type=ACT_SET_RESOURCES,
                type2=mod_code,
            )
        )
    if gas is not None:
        actions.append(
            TriggerAction(
                group=pid,
                number=max(0, int(gas)),
                unit_or_type=RES_GAS,
                action_type=ACT_SET_RESOURCES,
                type2=mod_code,
            )
        )
    return Trigger(
        conditions=[TriggerCondition(condition_type=COND_ALWAYS)],
        actions=actions,
        owners=_owners_array([0]),  # OpenBW skips the triggers of computer players
    )


def make_ai_script_trigger(
    player: int | str,
    script: str,
    location_id: int | None = None,
    elapsed_seconds: int = 0,
) -> Trigger:
    """Execute a StarCraft AI script (e.g. `suicide_random`, `zerg_custom`) for `player`."""
    pid = resolve_trigger_player(player)
    code_bytes = resolve_ai_script_code(script)
    script_u32 = struct.unpack("<I", code_bytes)[0]
    conds = (
        [TriggerCondition(amount=elapsed_seconds, comparison=CMP_AT_LEAST, condition_type=COND_ELAPSED_TIME)]
        if elapsed_seconds > 0
        else [TriggerCondition(condition_type=COND_ALWAYS)]
    )
    if location_id is not None:
        act = TriggerAction(
            location_id=location_id,
            number=script_u32,
            action_type=ACT_RUN_AI_SCRIPT_AT,
        )
    else:
        act = TriggerAction(
            number=script_u32,
            action_type=ACT_RUN_AI_SCRIPT,
        )
    return Trigger(conditions=conds, actions=[act], owners=_owners_array([pid]))


def make_order_units_trigger(
    player: int | str,
    unit: str | int = "Any Unit",
    source_location_id: int = ANYWHERE_LOCATION_ID,
    target_location_id: int = ANYWHERE_LOCATION_ID,
    order: str = "attack",
    elapsed_seconds: int = 0,
    preserve: bool = False,
    when: TriggerCondition | None = None,
) -> Trigger:
    """Issue a StarCraft `Order` trigger (attack/move/patrol) from `source` to `target` location."""
    pid = resolve_trigger_player(player)
    uid = resolve_unit_id(unit)
    order_map = {"move": ORDER_MOVE, "patrol": ORDER_PATROL, "attack": ORDER_ATTACK}
    order_key = order.strip().lower()
    if order_key not in order_map:
        raise ValueError(f"Invalid order {order!r}; expected move|patrol|attack")
    order_code = order_map[order_key]
    conds = (
        [TriggerCondition(amount=elapsed_seconds, comparison=CMP_AT_LEAST, condition_type=COND_ELAPSED_TIME)]
        if elapsed_seconds > 0
        else [TriggerCondition(condition_type=COND_ALWAYS)]
    )
    if when:
        conds.append(when)
    actions = [
        TriggerAction(
            location_id=source_location_id,
            group=pid,
            number=target_location_id,
            unit_or_type=uid,
            action_type=ACT_ORDER,
            type2=order_code,
        )
    ]
    if preserve:
        actions.append(TriggerAction(action_type=ACT_PRESERVE_TRIGGER))
    # OpenBW skips the triggers of computer players, so P1 runs the order too. Repeating it changes nothing.
    return Trigger(conditions=conds, actions=actions, owners=_owners_array([0, pid]))


def make_end_on_elimination_triggers(
    player: int | str = 0,
    enemy_player: int | str = 1,
    grace_seconds: int = 2,
    check_unit: str | int = "Any Unit",
) -> list[Trigger]:
    """
    Emit fast-termination triggers for E2E regression tests:
    - Player wins immediately once `enemy_player` commands 0 units (after `grace_seconds`).
    - Player loses immediately once `player` commands 0 units (after `grace_seconds`).
    """
    p_id = resolve_trigger_player(player)
    e_id = resolve_trigger_player(enemy_player)
    uid = resolve_unit_id(check_unit)

    win_conds = [
        TriggerCondition(
            player=e_id,
            amount=0,
            unit_type=uid,
            comparison=CMP_AT_MOST,  # OpenBW does not know CMP_EXACTLY
            condition_type=COND_COMMAND,
            flags=COND_FLAG_UNIT_TYPE_USED,
        )
    ]
    lose_conds = [
        TriggerCondition(
            player=p_id,
            amount=0,
            unit_type=uid,
            comparison=CMP_AT_MOST,
            condition_type=COND_COMMAND,
            flags=COND_FLAG_UNIT_TYPE_USED,
        )
    ]
    if grace_seconds > 0:
        time_cond = TriggerCondition(amount=grace_seconds, comparison=CMP_AT_LEAST, condition_type=COND_ELAPSED_TIME)
        win_conds.insert(0, time_cond)
        lose_conds.insert(0, time_cond)

    win_trig = Trigger(
        conditions=win_conds,
        actions=[TriggerAction(action_type=ACT_VICTORY)],
        owners=_owners_array([p_id]),
    )
    lose_trig = Trigger(
        conditions=lose_conds,
        actions=[TriggerAction(action_type=ACT_DEFEAT)],
        owners=_owners_array([p_id]),
    )
    return [win_trig, lose_trig]


def make_spawn_wave_trigger(
    player: int | str,
    unit: str | int,
    count: int,
    spawn_location_id: int,
    elapsed_seconds: int = 0,
    attack_location_id: int | None = None,
) -> Trigger:
    """Spawn `count` units for `player` at `spawn_location_id` at `elapsed_seconds` and optionally attack-move."""
    pid = resolve_trigger_player(player)
    uid = resolve_unit_id(unit)
    conds = (
        [TriggerCondition(amount=elapsed_seconds, comparison=CMP_AT_LEAST, condition_type=COND_ELAPSED_TIME)]
        if elapsed_seconds > 0
        else [TriggerCondition(condition_type=COND_ALWAYS)]
    )
    actions = [
        TriggerAction(
            location_id=spawn_location_id,
            group=pid,
            unit_or_type=uid,
            action_type=ACT_CREATE_UNIT,
            type2=max(1, min(255, int(count))),
        )
    ]
    if attack_location_id is not None:
        actions.append(
            TriggerAction(
                location_id=spawn_location_id,
                group=pid,
                number=attack_location_id,
                unit_or_type=uid,
                action_type=ACT_ORDER,
                type2=ORDER_ATTACK,
            )
        )
    # OpenBW skips the triggers of computer players, so P1 owns this one. With 2 owners it would spawn twice.
    return Trigger(conditions=conds, actions=actions, owners=_owners_array([0]))


def make_set_alliance_trigger(
    player: int | str,
    target_player: int | str,
    status: str = "enemy",
) -> Trigger:
    pid = resolve_trigger_player(player)
    tid = resolve_trigger_player(target_player)
    status_map = {"enemy": ALLIANCE_ENEMY, "ally": ALLIANCE_ALLY, "allied_victory": ALLIANCE_ALLIED_VICTORY}
    status_key = status.strip().lower()
    if status_key not in status_map:
        raise ValueError(f"Invalid alliance status {status!r}; expected enemy|ally|allied_victory")
    code = status_map[status_key]
    return Trigger(
        conditions=[TriggerCondition(condition_type=COND_ALWAYS)],
        actions=[
            TriggerAction(
                group=tid,
                unit_or_type=code,
                action_type=ACT_SET_ALLIANCE,
            )
        ],
        owners=_owners_array([pid]),
    )


def place_map_revealers(chk_map: ChkMap, players: list[int], spacing_tiles: int = 16) -> int:
    """Place `Map Revealer` units on a grid so specified players have full vision without fog of war."""
    step = max(8, int(spacing_tiles))
    next_id = chk_map.next_unit_class_id()
    added = 0
    for p in players:
        for ty in range(step // 2, chk_map.height, step):
            for tx in range(step // 2, chk_map.width, step):
                chk_map.units.append(
                    PlacedUnit(
                        class_id=next_id,
                        x=tx * 32 + 16,
                        y=ty * 32 + 16,
                        unit_type=MAP_REVEALER_UNIT_ID,
                        owner=int(p),
                    )
                )
                next_id += 1
                added += 1
    return added


def apply_trigger_specs(chk_map: ChkMap, trigger_specs: list[dict[str, Any]]) -> int:
    """Compile and append a list of declarative trigger specs onto `chk_map`."""
    added = 0
    for spec in trigger_specs:
        kind = str(spec.get("type", "")).strip().lower()
        if kind == "set_resources":
            chk_map.triggers.append(
                make_set_resources_trigger(
                    player=spec.get("player", 0),
                    minerals=spec.get("minerals"),
                    gas=spec.get("gas"),
                    modifier=str(spec.get("modifier", "set")),
                )
            )
            added += 1
        elif kind == "ai_script":
            loc_id = chk_map.find_location_id(spec["location"]) if spec.get("location") is not None else None
            chk_map.triggers.append(
                make_ai_script_trigger(
                    player=spec.get("player", 1),
                    script=str(spec["script"]),
                    location_id=loc_id,
                    elapsed_seconds=int(spec.get("elapsed_seconds", 0)),
                )
            )
            added += 1
        elif kind == "order_units":
            src = chk_map.find_location_id(spec.get("source_location", "Anywhere"))
            dst = chk_map.find_location_id(spec.get("target_location", "Anywhere"))
            when = spec.get("when")
            chk_map.triggers.append(
                make_order_units_trigger(
                    when=when and TriggerCondition(
                        location_id=chk_map.find_location_id(when["location"]),
                        player=resolve_trigger_player(when.get("player", 0)),
                        amount=int(when.get("at_least", when.get("at_most", 1))),
                        unit_type=resolve_unit_id(when.get("unit", "Any Unit")),
                        comparison=CMP_AT_LEAST if "at_most" not in when else CMP_AT_MOST,
                        condition_type=COND_BRING,
                        flags=COND_FLAG_UNIT_TYPE_USED,
                    ),
                    player=spec.get("player", 1),
                    unit=spec.get("unit", "Any Unit"),
                    source_location_id=src,
                    target_location_id=dst,
                    order=str(spec.get("order", "attack")),
                    elapsed_seconds=int(spec.get("elapsed_seconds", 0)),
                    preserve=bool(spec.get("preserve", False)),
                )
            )
            added += 1
        elif kind == "end_on_elimination":
            trigs = make_end_on_elimination_triggers(
                player=spec.get("player", 0),
                enemy_player=spec.get("enemy_player", 1),
                grace_seconds=int(spec.get("grace_seconds", 2)),
                check_unit=spec.get("check_unit", "Any Unit"),
            )
            chk_map.triggers.extend(trigs)
            added += len(trigs)
        elif kind == "spawn_wave":
            spawn_loc = chk_map.find_location_id(spec["spawn_location"])
            atk_loc = (
                chk_map.find_location_id(spec["attack_location"]) if spec.get("attack_location") is not None else None
            )
            chk_map.triggers.append(
                make_spawn_wave_trigger(
                    player=spec.get("player", 1),
                    unit=spec["unit"],
                    count=int(spec.get("count", 1)),
                    spawn_location_id=spawn_loc,
                    elapsed_seconds=int(spec.get("elapsed_seconds", 0)),
                    attack_location_id=atk_loc,
                )
            )
            added += 1
        elif kind == "set_alliance":
            chk_map.triggers.append(
                make_set_alliance_trigger(
                    player=spec.get("player", 0),
                    target_player=spec.get("target_player", 1),
                    status=str(spec.get("status", "enemy")),
                )
            )
            added += 1
        elif kind == "reveal_map":
            players = [resolve_trigger_player(p) for p in spec.get("players", [0, 1])]
            if any(p > 11 for p in players):
                raise ValueError(f"reveal_map players must be concrete player indices 0..11, got {players}")
            place_map_revealers(chk_map, players=players, spacing_tiles=int(spec.get("spacing_tiles", 16)))
        else:
            raise ValueError(
                f"Unknown trigger type {kind!r}. Valid: set_resources, ai_script, order_units, "
                "end_on_elimination, spawn_wave, set_alliance, reveal_map"
            )
    return added


_COND_LABELS: dict[int, str] = {
    COND_COUNTDOWN_TIMER: "CountdownTimer",
    COND_COMMAND: "Command",
    COND_BRING: "Bring",
    COND_ACCUMULATE: "Accumulate",
    COND_KILL: "Kill",
    COND_ELAPSED_TIME: "ElapsedTime",
    COND_OPPONENTS: "Opponents",
    COND_DEATHS: "Deaths",
    COND_ALWAYS: "Always",
    COND_NEVER: "Never",
}

_ACT_LABELS: dict[int, str] = {
    ACT_VICTORY: "Victory",
    ACT_DEFEAT: "Defeat",
    ACT_PRESERVE_TRIGGER: "PreserveTrigger",
    ACT_WAIT: "Wait",
    ACT_DISPLAY_TEXT: "DisplayText",
    ACT_CENTER_VIEW: "CenterView",
    ACT_RUN_AI_SCRIPT: "RunAiScript",
    ACT_RUN_AI_SCRIPT_AT: "RunAiScriptAt",
    ACT_REMOVE_UNIT: "RemoveUnit",
    ACT_SET_RESOURCES: "SetResources",
    ACT_CREATE_UNIT: "CreateUnit",
    ACT_ORDER: "Order",
    ACT_COMMENT: "Comment",
    ACT_SET_ALLIANCE: "SetAlliance",
}


def summarize_triggers(chk_map: ChkMap) -> list[dict[str, Any]]:
    """Return human-readable summary of all triggers in `chk_map`."""
    summaries: list[dict[str, Any]] = []
    for idx, trig in enumerate(chk_map.triggers):
        owners = [p for p, active in enumerate(trig.owners) if active]
        conds = [
            {
                "type": _COND_LABELS.get(c.condition_type, f"Cond#{c.condition_type}"),
                "player": c.player,
                "amount": c.amount,
                "unit": unit_name(c.unit_type) if c.flags & COND_FLAG_UNIT_TYPE_USED else None,
            }
            for c in trig.conditions
        ]
        acts = [
            {
                "type": _ACT_LABELS.get(a.action_type, f"Act#{a.action_type}"),
                "group": a.group,
                "number": a.number,
                "location_id": a.location_id,
            }
            for a in trig.actions
        ]
        summaries.append({"index": idx, "owners": owners, "conditions": conds, "actions": acts})
    return summaries
