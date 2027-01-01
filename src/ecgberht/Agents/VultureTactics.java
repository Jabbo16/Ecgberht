package ecgberht.Agents;

import bwapi.UnitType;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Pure, unit-testable tactical decision engine for Vulture raiding & map-control agents.
 * Prevents suicidal runs into Dragoons/Tanks/Cannons/Bunkers, prioritizes Concussive-favorable
 * targets (workers, small units), supports adaptive group run-bys, and switches to map control
 * and mine laying when enemy bases are walled off.
 */
public class VultureTactics {

    public static final int LOW_HP_RETREAT_THRESHOLD = 30;    // 37.5% of 80 HP
    public static final int REPAIRED_RESUME_THRESHOLD = 55;   // ~69% of 80 HP
    public static final int RANGED_DANGER_BUFFER_PX = 96;     // detect ranged threats BEFORE entering their range
    public static final int PATROL_BURST_FRAMES = 4;          // short glide-shot patrol burst before resuming kite
    public static final double PATROL_ANGLE_RAD = Math.PI / 6.0; // 30-degree patrol micro offset
    public static final double PATROL_DISABLE_NEAR_TANK_PX = 8 * 32; // disable patrol micro within 8 tiles of own Tanks
    public static final double DRAGOON_CLOSE_MINE_RANGE_PX = 224.0;  // 7 tiles: solo Vulture will not close-mine Dragoons
    public static final int MINE_TARGET_RESERVATION_FRAMES = 24 * 4; // 4s shared target/spot mine reservation
    public static final double FRIENDLY_MINE_FLEE_RADIUS_PX = 6 * 32; // 6 tiles: allies flee enemy chased by friendly mine
    public static final double SIEGED_TANK_MIN_RANGE_PX = 64.0;
    public static final int MAX_FRAMES_IN_REACH = 48;
    public static final int LAST_MINE_HP = 40;
    public static final double SPIDER_MINE_SPLASH_PX = 100.0;
    public static final double SPIDER_MINE_TRIGGER_RADIUS_PX = 96.0;  // 3 tiles mine trigger radius
    public static final double SAFE_MINE_CLEAR_MIN_DIST_PX = 104.0;   // safely outside trigger radius when clearing mines

    // enemyUnitId -> {reservingVultureId, expireFrame}
    private static final Map<Integer, int[]> reservedMineTargets = new HashMap<>();
    // reservingVultureId -> {x, y, expireFrame}
    private static final Map<Integer, int[]> reservedMinePositions = new HashMap<>();

    public static void resetStaticState() {
        reservedMineTargets.clear();
        reservedMinePositions.clear();
    }

    public static void reserveMineTarget(int enemyId, int vultureId, int currentFrame) {
        if (enemyId < 0 || vultureId < 0) return;
        reservedMineTargets.put(enemyId, new int[]{vultureId, currentFrame + MINE_TARGET_RESERVATION_FRAMES});
    }

    public static boolean isMineTargetReservedByOther(int enemyId, int vultureId, int currentFrame) {
        int[] rec = reservedMineTargets.get(enemyId);
        if (rec == null) return false;
        if (currentFrame > rec[1]) {
            reservedMineTargets.remove(enemyId);
            return false;
        }
        return rec[0] != vultureId;
    }

    public static void reserveMinePosition(int x, int y, int vultureId, int currentFrame) {
        if (vultureId < 0) return;
        reservedMinePositions.put(vultureId, new int[]{x, y, currentFrame + MINE_TARGET_RESERVATION_FRAMES});
    }

    public static boolean isMinePositionReservedByOther(
            int x, int y, int vultureId, int currentFrame, double minSpacingPx) {
        Iterator<Map.Entry<Integer, int[]>> it = reservedMinePositions.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, int[]> entry = it.next();
            int[] rec = entry.getValue();
            if (currentFrame > rec[2]) {
                it.remove();
                continue;
            }
            if (entry.getKey() != vultureId && Math.hypot(x - rec[0], y - rec[1]) < minSpacingPx) {
                return true;
            }
        }
        return false;
    }

    public static void releaseMineReservationsByVulture(int vultureId) {
        reservedMinePositions.remove(vultureId);
        reservedMineTargets.entrySet().removeIf(e -> e.getValue()[0] == vultureId);
    }

    public enum VultureAction {
        RETREAT_REPAIR,
        EVADE_THREAT,
        ATTACK_TARGET,
        CHASE_TARGET,
        KITE_SAFE,
        PATROL_SHOT,
        RAID_SAFE_PATH,
        RALLY_RAID_PACK,
        SUPPORT_SQUAD,
        LAY_MAP_MINE,
        MAP_CONTROL_SCOUT,
        WATCH_POST
    }

    public static final int SCOUT_REVISIT_UNMINED_FRAMES = 24 * 75; // 75s before re-scouting an unmined expansion
    public static final int SCOUT_REVISIT_MINED_FRAMES = 24 * 120;  // 120s when a friendly Spider Mine already watches it

    public static class VultureDecisionContext {
        public int hp = 80;
        public boolean retreatingForRepair = false;
        public boolean allowRepairRetreat = true;
        public boolean isDesignatedScout = false;
        public boolean isSecondaryScout = false;
        public boolean speedResearched = false;
        public int nearbyAlliedVultures = 1;
        public int totalActiveVultures = 1;
        public boolean waitsForPack = false;
        public boolean inOurBases = false;
        public boolean shouldGroupForRaid = false;
        public boolean hasProactiveMineTarget = false;

        // Threat & combat state
        public boolean hasEnemiesNearby = false;
        public boolean hasActiveThreatNearby = true;
        public boolean onlyKiteableMelees = true;
        public boolean simLose = false;
        public boolean hasStaticDefenseThreat = false;
        public double currentTileGroundThreat = 0.0;
        public double currentTileStaticThreat = 0.0;
        public int weaponCooldown = 0;
        public double closestThreatDist = Double.MAX_VALUE;
        public double myGroundRange = 160.0;

        // Target & raid path
        public boolean hasGoodTarget = false;
        public boolean hasWorkerTarget = false;
        public boolean targetCanAttackMe = true;
        public boolean targetMovingAway = false;
        public boolean targetInRange = false;
        public boolean canPatrolShot = false;
        public boolean nearOwnTank = false;
        public boolean hasViableRaidPath = false;
        public double raidPathTotalThreat = 0.0;
        public double raidPathPeakStaticThreat = 0.0;
        public boolean inDropRaidMode = false;
        public boolean corneredOrStuck = false;
        public boolean anyGroundTargetInRange = false;
        public boolean hasFriendlyArmySupport = false;
        public boolean canOverwhelmStaticDefense = false;
        public boolean hasActiveSquadToSupport = false;
    }

    public static boolean canEngageStaticDefense(
            boolean simLose,
            int nearbyAlliedVultures,
            boolean hasFriendlyArmySupport) {
        return !simLose && (nearbyAlliedVultures >= 5 || (hasFriendlyArmySupport && nearbyAlliedVultures >= 2));
    }

    public static boolean canEngageHeavyOrReaver(
            UnitType type,
            boolean simLose,
            int nearbyAlliedVultures,
            boolean hasFriendlyArmySupport) {
        if (simLose || type == null) return false;
        if (type == UnitType.Protoss_Reaver
                || type == UnitType.Protoss_Dragoon
                || type == UnitType.Terran_Siege_Tank_Tank_Mode
                || type == UnitType.Terran_Siege_Tank_Siege_Mode
                || type == UnitType.Terran_Goliath
                || type == UnitType.Protoss_Archon
                || type == UnitType.Zerg_Ultralisk
                || type == UnitType.Zerg_Lurker) {
            return nearbyAlliedVultures >= 3 || hasFriendlyArmySupport;
        }
        return false;
    }

    /**
     * Adaptive risk threshold: a solo Vulture avoids all ranged/static threats,
     * while a speed-upgraded pack of 3+ Vultures can run past 1 minor mobile ranged threat
     * to reach an exposed mineral line (still refusing to charge into static defense walls).
     */
    public static double maxTolerableRaidPathThreat(int nearbyAlliedVultures, boolean speedResearched) {
        if (nearbyAlliedVultures >= 3 && speedResearched) return 55.0;
        if (nearbyAlliedVultures >= 2 && speedResearched) return 32.0;
        if (speedResearched) return 18.0;
        return 10.0;
    }

    public static double maxTolerableStaticPeakThreat(int nearbyAlliedVultures, boolean speedResearched) {
        // Static defenses (Cannons/Sunkens/Bunkers = 26) & Sieged Tanks (24)
        if (nearbyAlliedVultures >= 4 && speedResearched) return 28.0; // can dart past edge of 1 defense if wide
        return 18.0; // solo/small group never runs through static defense fire
    }

    public static boolean isRaidPathViable(
            boolean reachable,
            double pathTotalThreat,
            double pathPeakStaticThreat,
            int nearbyAlliedVultures,
            boolean speedResearched) {
        if (!reachable) return false;
        if (pathPeakStaticThreat > maxTolerableStaticPeakThreat(nearbyAlliedVultures, speedResearched)) {
            return false;
        }
        return pathTotalThreat <= maxTolerableRaidPathThreat(nearbyAlliedVultures, speedResearched);
    }

    /**
     * Pure tactical decision function for a Vulture.
     */
    public static VultureAction decideAction(VultureDecisionContext ctx) {
        // 0. Post-drop mineral-line assassination mode: prioritize slaughtering workers over retreating out of enemy main
        if (ctx.inDropRaidMode && ctx.hasWorkerTarget) {
            if (ctx.weaponCooldown == 0) {
                return VultureAction.ATTACK_TARGET;
            }
            if (!ctx.hasActiveThreatNearby || (ctx.targetMovingAway && ctx.closestThreatDist > ctx.myGroundRange * 0.6)) {
                return VultureAction.CHASE_TARGET;
            }
            if (ctx.canPatrolShot && ctx.onlyKiteableMelees && !ctx.nearOwnTank) {
                return VultureAction.PATROL_SHOT;
            }
            return VultureAction.KITE_SAFE;
        }

        // 1. Self-preservation: damaged Vultures retreat safely to our base for repair (never suicide!)
        if (ctx.allowRepairRetreat) {
            if (ctx.retreatingForRepair) {
                if (ctx.hp < REPAIRED_RESUME_THRESHOLD) {
                    return VultureAction.RETREAT_REPAIR;
                }
            } else if (ctx.hp <= LOW_HP_RETREAT_THRESHOLD) {
                return VultureAction.RETREAT_REPAIR;
            }
        }

        // 2. Active enemies nearby
        if (ctx.hasEnemiesNearby) {
            // Cornered / stuck Vulture unable to move or flee: never sit frozen taking free damage — shoot back!
            if (ctx.corneredOrStuck && ctx.anyGroundTargetInRange && ctx.weaponCooldown == 0) {
                return VultureAction.ATTACK_TARGET;
            }
            boolean packRunByViable = ctx.nearbyAlliedVultures >= 3
                    && ctx.speedResearched
                    && ctx.hasViableRaidPath
                    && !ctx.hasStaticDefenseThreat
                    && ctx.currentTileStaticThreat < 14.0
                    && ctx.hp >= 60;

            boolean supportedFight = ctx.hasFriendlyArmySupport && !ctx.simLose && ctx.hasGoodTarget;

            // Never stand in static defense fire or fight losing ranged battles head-on
            if ((ctx.currentTileStaticThreat >= 16.0 || ctx.hasStaticDefenseThreat)
                    && !ctx.canOverwhelmStaticDefense
                    && !supportedFight) {
                if (ctx.hasGoodTarget && ctx.targetInRange && ctx.weaponCooldown == 0
                        && ctx.currentTileStaticThreat < 16.0) {
                    return VultureAction.ATTACK_TARGET;
                }
                return VultureAction.EVADE_THREAT;
            }

            if (!ctx.onlyKiteableMelees && ctx.simLose && !packRunByViable) {
                // In our own base we can kite defenders; outside we disengage cleanly
                return ctx.inOurBases ? VultureAction.KITE_SAFE : VultureAction.EVADE_THREAT;
            }

            // If we have no favorable Concussive target (e.g. only Dragoons/Tanks), don't trade poorly
            if (!ctx.hasGoodTarget) {
                return packRunByViable ? VultureAction.RAID_SAFE_PATH : VultureAction.EVADE_THREAT;
            }

            // Cooldown or enemy too close -> kite safely (never kite away from harmless or fleeing targets!)
            if (ctx.weaponCooldown > 0) {
                if (!ctx.simLose && !ctx.onlyKiteableMelees
                        && (ctx.nearbyAlliedVultures >= 3 || ctx.hasFriendlyArmySupport)
                        && ctx.hasGoodTarget && !ctx.inDropRaidMode) {
                    return VultureAction.CHASE_TARGET;
                }
                if (!ctx.hasActiveThreatNearby
                        || (!ctx.targetCanAttackMe && ctx.closestThreatDist > ctx.myGroundRange * 0.75)
                        || (ctx.targetMovingAway && ctx.closestThreatDist > ctx.myGroundRange * 0.65)) {
                    return VultureAction.CHASE_TARGET;
                }
                if (ctx.canPatrolShot && ctx.onlyKiteableMelees && !ctx.nearOwnTank) {
                    return VultureAction.PATROL_SHOT;
                }
                return VultureAction.KITE_SAFE;
            }

            if (ctx.hasActiveThreatNearby && ctx.closestThreatDist < ctx.myGroundRange * 0.55 && ctx.onlyKiteableMelees) {
                return VultureAction.KITE_SAFE;
            }

            if (ctx.canPatrolShot && ctx.onlyKiteableMelees && !ctx.nearOwnTank && ctx.hasActiveThreatNearby) {
                return VultureAction.PATROL_SHOT;
            }

            return VultureAction.ATTACK_TARGET;
        }

        // 3. No immediate combat: one scout watches the exit of the enemy, the other one looks for a third base
        if (ctx.isDesignatedScout) {
            return ctx.hasProactiveMineTarget ? VultureAction.LAY_MAP_MINE : VultureAction.WATCH_POST;
        }
        if (ctx.isSecondaryScout) {
            if (ctx.hasProactiveMineTarget) {
                return VultureAction.LAY_MAP_MINE;
            }
            return VultureAction.MAP_CONTROL_SCOUT;
        }

        // 4. Standing on known remembered static threat -> step out cleanly
        if (ctx.currentTileStaticThreat >= 16.0) {
            return VultureAction.EVADE_THREAT;
        }

        // 5. Group up into a 3+ Vulture raid pack before diving unprotected enemy bases together
        if (ctx.shouldGroupForRaid) {
            // Waiting for the pack wastes mines that could block enemy expansions and exits
            if (ctx.hasProactiveMineTarget) return VultureAction.LAY_MAP_MINE;
            return VultureAction.RALLY_RAID_PACK;
        }

        // 6. Raid best unprotected enemy mineral line along safe ThreatMap path if viable
        if (ctx.hasViableRaidPath && !ctx.waitsForPack) {
            return VultureAction.RAID_SAFE_PATH;
        }

        // 7. Proactively deploy Spider Mines on chokes/expansions instead of sitting on unused mines
        if (ctx.hasProactiveMineTarget) {
            return VultureAction.LAY_MAP_MINE;
        }

        // 8. Support active combat squads when raid paths are walled, or stage/scout as before
        if (ctx.hasActiveSquadToSupport) return VultureAction.SUPPORT_SQUAD;
        return ctx.totalActiveVultures >= 3 || ctx.waitsForPack ? VultureAction.RALLY_RAID_PACK : VultureAction.MAP_CONTROL_SCOUT;
    }

    /** Our sight is 8 tiles, and a Dragoon with the range upgrade reaches 6. */
    private static final int WATCH_TILES_FROM_EXIT = 7;

    /** @return index of the tile where a Vulture sees the enemy leave its natural, on the path from there to us */
    public static int watchTileIndex(List<int[]> path, Predicate<int[]> insideNatural) {
        int exit = 0;
        while (exit < path.size() && insideNatural.test(path.get(exit))) exit++;
        return Math.min(path.size() - 1, exit + WATCH_TILES_FROM_EXIT);
    }

    /**
     * Controls expansion scouting cadence: immediately visits unmined expansions if the scout has a mine
     * to plant there, otherwise avoids hyper-frequent re-scouting (75s unmined, 120s when guarded by a mine).
     */
    public static boolean isExpansionStaleForScout(
            int framesSinceVisible,
            boolean hasFriendlyMine,
            boolean scoutHasMines) {
        if (!hasFriendlyMine && scoutHasMines) return true;
        int minInterval = hasFriendlyMine ? SCOUT_REVISIT_MINED_FRAMES : SCOUT_REVISIT_UNMINED_FRAMES;
        return framesSinceVisible >= minInterval;
    }

    /**
     * Decides when non-scout Vultures should rally together into a 3+ pack before launching a raid.
     */
    public static boolean shouldRallyBeforeRaid(
            int totalActiveVultures,
            int nearbyAlliedVultures,
            boolean hasPackViableRaidTarget,
            double distToRaidGoalPx) {
        return shouldRallyBeforeRaidWithHysteresis(
                totalActiveVultures, nearbyAlliedVultures, nearbyAlliedVultures,
                hasPackViableRaidTarget, distToRaidGoalPx, true);
    }

    /**
     * Hysteresis-backed raid pack rally check: forms a 3+ pack within tight radius (320px),
     * then stays committed to raiding while at least 2 allies remain within wide radius (512px)
     * so front Vultures never ping-pong back and forth at the 320px boundary.
     */
    public static boolean shouldRallyBeforeRaidWithHysteresis(
            int totalActiveVultures,
            int nearbyTightAlliedVultures,
            int nearbyWideAlliedVultures,
            boolean hasPackViableRaidTarget,
            double distToRaidGoalPx,
            boolean currentlyRallying) {
        if (totalActiveVultures < 3 || !hasPackViableRaidTarget || distToRaidGoalPx <= 520.0) {
            return false;
        }
        if (currentlyRallying) {
            return nearbyTightAlliedVultures < 3;
        }
        return nearbyWideAlliedVultures < 2;
    }

    /**
     * Returns true if a neutral expansion is clearly on our side of the map (our own next natural/3rd),
     * so Vultures do not plant Spider Mines on top of our own future Command Center site.
     */
    public static boolean shouldSkipMiningOwnExpansion(int groundDistToOurMain, int groundDistToEnemyMain) {
        return shouldSkipMiningOwnExpansion(groundDistToOurMain, groundDistToEnemyMain, false, Double.MAX_VALUE, Double.MAX_VALUE);
    }

    public static boolean shouldSkipMiningOwnExpansion(
            int groundDistToOurMain,
            int groundDistToEnemyMain,
            boolean isNaturalOrPendingCC,
            double airDistToOurMain,
            double airDistToEnemyMain) {
        if (isNaturalOrPendingCC) return true;
        if (groundDistToOurMain != Integer.MAX_VALUE) {
            if (groundDistToOurMain <= 1250) return true;
            return groundDistToEnemyMain != Integer.MAX_VALUE
                    && groundDistToOurMain < (int) (groundDistToEnemyMain * 0.72);
        }
        // Fallback to Euclidean distance if BWEM ground distance is unavailable (e.g. walled main choke)
        if (airDistToOurMain <= 1150.0) return true;
        return airDistToEnemyMain < Double.MAX_VALUE && airDistToOurMain < airDistToEnemyMain * 0.72;
    }

    /**
     * High-value ground targets that justify dropping a combat Spider Mine even 1v1 while kiting.
     */
    public static int shotsWithin(double frames, int cooldown, int reload) {
        return frames < cooldown ? 0 : 1 + (int) ((frames - cooldown) / reload);
    }

    /** Faster enemies follow the Vulture, so it does not leave their reach in time. */
    public static double framesInReach(double rangePx, double distPx, double speed, double enemySpeed) {
        if (distPx > rangePx) return -1;
        return speed <= enemySpeed ? MAX_FRAMES_IN_REACH : Math.min(MAX_FRAMES_IN_REACH, (rangePx - distPx) / (speed - enemySpeed));
    }

    public static boolean isHighValueMineTarget(UnitType type) {
        return type == UnitType.Protoss_Dragoon
                || type == UnitType.Terran_Siege_Tank_Tank_Mode
                || type == UnitType.Terran_Siege_Tank_Siege_Mode
                || type == UnitType.Terran_Goliath
                || type == UnitType.Protoss_Zealot
                || type == UnitType.Protoss_Archon
                || type == UnitType.Protoss_Reaver
                || type == UnitType.Zerg_Ultralisk
                || type == UnitType.Zerg_Lurker
                || type == UnitType.Terran_Vulture;
    }

    /**
     * Pure combat Spider Mine trigger: actively uses mines against pursuing Dragoons/Tanks/Zealots/groups
     * instead of holding 3 unused mines all game.
     */
    public static final int MINE_ORDER_LATENCY_PROTECT_FRAMES = 10;
    public static final int MINE_ORDER_MAX_DURATION_FRAMES = 72;

    /**
     * Pure guard protecting an active or just-issued Spider Mine order from being cancelled
     * during BWAPI command latency (before Order.PlaceMine registers) or aborted on losing combat sims
     * when the Vulture is already at the drop spot planting a combat mine under pursuers.
     */
    public static boolean shouldKeepActiveMineOrder(
            boolean isOrderPlaceMine,
            int framesSinceMineOrder,
            double distToMineTargetPx,
            int vultureHp,
            boolean underImmediateLethalFire,
            boolean enemyMeleeTouching) {
        if (framesSinceMineOrder > MINE_ORDER_MAX_DURATION_FRAMES) {
            return false;
        }
        if (framesSinceMineOrder >= 0 && framesSinceMineOrder <= MINE_ORDER_LATENCY_PROTECT_FRAMES) {
            return !(vultureHp <= 20 && underImmediateLethalFire);
        }
        if (!isOrderPlaceMine) {
            return false;
        }
        // Already at the drop spot: let the ~10f mine plant complete unless literally 1 shot from death
        if (distToMineTargetPx <= 48.0) {
            return !(vultureHp <= 20 && underImmediateLethalFire);
        }
        // Still travelling to a remote mine point: abort only if taking lethal fire or melee is on top of us
        return !underImmediateLethalFire && !enemyMeleeTouching;
    }

    /**
     * Computes a small forward-in-stride drop offset (28px away from the closest pursuer) so a
     * retreating Vulture plants a combat Spider Mine along its escape vector without turning around.
     */
    public static int[] computeCombatMineDropPos(int myX, int myY, int pursuerX, int pursuerY) {
        double dx = myX - pursuerX;
        double dy = myY - pursuerY;
        double len = Math.hypot(dx, dy);
        if (len < 1.0) {
            return new int[]{myX, myY};
        }
        return new int[]{
                (int) Math.round(myX + (dx / len) * 28.0),
                (int) Math.round(myY + (dy / len) * 28.0)
        };
    }

    /**
     * Checks whether a Vulture should use +30 deg patrol-micro glide-shooting.
     * Disabled within 8 tiles of friendly Siege Tanks (prevents pulling melee into splash or drifting
     * off focus) and whenever the closest enemy has a different unit type than the chosen target.
     */
    public static boolean canUsePatrolMicro(
            boolean nearOwnTank,
            boolean closestEnemyMatchesTargetType,
            boolean onlyKiteableMelees,
            double distToTargetPx,
            double myRangePx,
            int weaponCooldown,
            double mySpeedPxPerFrame) {
        if (nearOwnTank || !closestEnemyMatchesTargetType || !onlyKiteableMelees) {
            return false;
        }
        // Ready (or almost ready) to glide-shoot while kiting inside weapon range
        if (weaponCooldown <= 2 && distToTargetPx <= myRangePx + 32.0 && distToTargetPx >= myRangePx * 0.45) {
            return true;
        }
        // Approaching firing range just as cooldown finishes
        if (weaponCooldown > 0 && mySpeedPxPerFrame > 0.001) {
            return Math.max(0.0, distToTargetPx - myRangePx) / mySpeedPxPerFrame >= weaponCooldown;
        }
        return false;
    }

    /**
     * Computes a +30 deg (or -30 deg, whichever aligns better with current velocity) patrol waypoint
     * so a kiting Vulture glides at ~86% speed while firing instead of braking to a full stop.
     */
    public static int[] computePatrolPosition30Deg(
            int myX,
            int myY,
            int targetX,
            int targetY,
            double velX,
            double velY,
            double rangePx) {
        double dx = targetX - myX;
        double dy = targetY - myY;
        double dist = Math.hypot(dx, dy);
        if (dist < 1.0) {
            return new int[]{myX, myY};
        }
        // When inside weapon range, kite away at +/-30 deg; when outside range, glide toward at +/-30 deg
        double baseX = (dist <= rangePx + 16.0 ? -dx : dx) / dist;
        double baseY = (dist <= rangePx + 16.0 ? -dy : dy) / dist;
        double cos = Math.cos(PATROL_ANGLE_RAD);
        double sin = Math.sin(PATROL_ANGLE_RAD);
        double rx1 = baseX * cos - baseY * sin;
        double ry1 = baseX * sin + baseY * cos;
        double rx2 = baseX * cos + baseY * sin;
        double ry2 = -baseX * sin + baseY * cos;
        double dot1 = rx1 * velX + ry1 * velY;
        double dot2 = rx2 * velX + ry2 * velY;
        double dirX = dot1 >= dot2 ? rx1 : rx2;
        double dirY = dot1 >= dot2 ? ry1 : ry2;
        double scale = Math.max(64.0, rangePx - 8.0);
        return new int[]{
                (int) Math.round(myX + dirX * scale),
                (int) Math.round(myY + dirY * scale)
        };
    }

    /**
     * Prevents a lone Vulture from driving inside Dragoon weapon range to drop a combat mine
     * without another Vulture sharing fire or a Tank/Bunker anchoring the engagement.
     */
    public static boolean isSoloDragoonMineBlocked(
            UnitType pursuerType,
            double distToPursuerPx,
            int nearbyAlliedVultures,
            boolean hasNearbyTankOrBunkerSupport) {
        if (pursuerType != UnitType.Protoss_Dragoon) return false;
        if (distToPursuerPx > DRAGOON_CLOSE_MINE_RANGE_PX) return false;
        return nearbyAlliedVultures < 2 && !hasNearbyTankOrBunkerSupport;
    }

    public static boolean shouldLayCombatMine(
            int spiderMineCount,
            boolean minesResearched,
            boolean underLethalFire,
            int framesSinceMineCancel,
            int pursuingGroundEnemies,
            boolean hasHighValueGroundThreat,
            boolean losingSim,
            boolean hasFriendlyMineNearby) {
        return shouldLayCombatMine(
                spiderMineCount, minesResearched, underLethalFire, framesSinceMineCancel,
                pursuingGroundEnemies, hasHighValueGroundThreat, losingSim, hasFriendlyMineNearby, false);
    }

    public static boolean shouldLayCombatMine(
            int spiderMineCount,
            boolean minesResearched,
            boolean underLethalFire,
            int framesSinceMineCancel,
            int pursuingGroundEnemies,
            boolean hasHighValueGroundThreat,
            boolean losingSim,
            boolean hasFriendlyMineNearby,
            boolean soloInsideDragoonRange) {
        if (spiderMineCount <= 0 || !minesResearched || underLethalFire
                || hasFriendlyMineNearby || soloInsideDragoonRange) {
            return false;
        }
        if (framesSinceMineCancel < 24 * 3) return false;
        return pursuingGroundEnemies >= 2 || hasHighValueGroundThreat || (pursuingGroundEnemies >= 1 && losingSim);
    }

    /**
     * Returns true when a friendly Spider Mine has unburrowed and is actively chasing an enemy unit.
     */
    public static boolean isFriendlyMineActivelyChasing(
            boolean isSpiderMine,
            boolean isBurrowed,
            boolean hasTargetEnemy,
            boolean isMoving,
            double closestEnemyGroundDistPx) {
        if (!isSpiderMine || isBurrowed) return false;
        if (hasTargetEnemy) return true;
        return isMoving && closestEnemyGroundDistPx <= 160.0;
    }

    /**
     * Returns true when an allied ground unit should immediately pull back (< 6 tiles) from an enemy
     * being chased by a friendly Spider Mine to avoid taking 125 friendly splash damage.
     */
    public static boolean shouldFleeFriendlyMineSplash(
            boolean myUnitIsFlying,
            boolean myUnitIsSiegedTank,
            double distToMineHazardPx) {
        if (myUnitIsFlying || myUnitIsSiegedTank) return false;
        return distToMineHazardPx < FRIENDLY_MINE_FLEE_RADIUS_PX;
    }

    /**
     * Returns true when a ranged ground unit should shoot a detected enemy Spider Mine immediately
     * from outside its 3-tile trigger radius (or at any range if already unburrowed).
     */
    public static boolean shouldClearEnemyMineNow(
            UnitType targetType,
            boolean visible,
            boolean undetected,
            boolean burrowed,
            double myGroundRangePx,
            double distToMinePx) {
        if (targetType != UnitType.Terran_Vulture_Spider_Mine || !visible || undetected) {
            return false;
        }
        if (myGroundRangePx < SAFE_MINE_CLEAR_MIN_DIST_PX) {
            return false;
        }
        if (!burrowed) {
            return distToMinePx <= myGroundRangePx + 16.0;
        }
        return distToMinePx >= SAFE_MINE_CLEAR_MIN_DIST_PX && distToMinePx <= myGroundRangePx + 16.0;
    }

    /**
     * Scores an enemy base for Vulture raiding: strongly favors lightly defended expansions
     * with low static ground threat and safe flanking paths.
     */
    public static double scoreRaidBase(
            int estimatedWorkers,
            double mineralLineGroundThreat,
            double pathTotalThreat,
            double pathPeakStaticThreat,
            double distancePx) {
        double value = Math.max(3, estimatedWorkers) * 28.0;
        return value - mineralLineGroundThreat * 16.0 - pathTotalThreat * 5.0 - pathPeakStaticThreat * 12.0 - distancePx * 0.02;
    }

    /**
     * Scores a ground target exploiting Vulture's Concussive damage profile
     * (100% vs Small, 50% vs Medium, 25% vs Large) and rejecting targets covered by static defense.
     */
    public static double scoreVultureTarget(
            UnitType type,
            int health,
            int maxHealth,
            double distancePx,
            double targetTileStaticThreat,
            double targetTileGroundThreat) {
        return scoreVultureTarget(type, health, maxHealth, distancePx,
                targetTileStaticThreat, targetTileGroundThreat, false, true, 1, false);
    }

    /**
     * Scores a ground target exploiting Vulture's Concussive damage profile
     * (100% vs Small, 50% vs Medium, 25% vs Large). When {@code inDropRaidMode} is true
     * (just unloaded by a Dropship behind enemy minerals), workers receive overwhelming priority
     * over defenders/buildings while still preferring workers outside static defense fire first.
     */
    public static double scoreVultureTarget(
            UnitType type,
            int health,
            int maxHealth,
            double distancePx,
            double targetTileStaticThreat,
            double targetTileGroundThreat,
            boolean inDropRaidMode) {
        return scoreVultureTarget(type, health, maxHealth, distancePx,
                targetTileStaticThreat, targetTileGroundThreat, inDropRaidMode, true, 1, false);
    }

    /**
     * Scores a ground target with pack/squad-support awareness so winning Vulture packs or
     * combined-arms Vultures can engage Reavers, heavy units, and static defenses cleanly.
     */
    public static double scoreVultureTarget(
            UnitType type,
            int health,
            int maxHealth,
            double distancePx,
            double targetTileStaticThreat,
            double targetTileGroundThreat,
            boolean inDropRaidMode,
            boolean simLose,
            int nearbyAlliedVultures,
            boolean hasFriendlyArmySupport) {
        if (type == null || type == UnitType.None) return -1e9;
        double baseValue = getConcussiveTargetValue(type);
        boolean overwhelmStatic = canEngageStaticDefense(simLose, nearbyAlliedVultures, hasFriendlyArmySupport);
        boolean winningGroup = !inDropRaidMode && !simLose && (nearbyAlliedVultures >= 3 || hasFriendlyArmySupport);
        boolean isStatic = type == UnitType.Protoss_Photon_Cannon
                || type == UnitType.Zerg_Sunken_Colony
                || type == UnitType.Terran_Bunker;
        if (!inDropRaidMode) {
            if (type == UnitType.Protoss_Reaver
                    && canEngageHeavyOrReaver(type, simLose, nearbyAlliedVultures, hasFriendlyArmySupport)) {
                baseValue = 23.0;
            } else if (isStatic && overwhelmStatic) {
                baseValue = 16.0;
            } else if (baseValue < 0.0
                    && canEngageHeavyOrReaver(type, simLose, nearbyAlliedVultures, hasFriendlyArmySupport)) {
                baseValue = 15.0;
            }
        }
        if (baseValue <= 0.0) return -1e9;

        int safeHp = Math.max(1, health);
        int safeMaxHp = Math.max(safeHp, maxHealth);
        double killBonus = Math.min(2.2, (double) safeMaxHp / safeHp);
        double rangeFactor = distancePx <= 160.0 ? 1.4 : Math.max(0.45, 1.1 - distancePx / 650.0);

        if (inDropRaidMode) {
            boolean isWorker = type == UnitType.Terran_SCV || type == UnitType.Protoss_Probe || type == UnitType.Zerg_Drone;
            if (isWorker) {
                return (baseValue + 45.0) * killBonus * rangeFactor - targetTileStaticThreat * 0.8;
            }
            // Strongly deprioritize non-workers during a mineral-line drop so Vultures focus workers
            return baseValue * killBonus * rangeFactor - 20.0 - targetTileStaticThreat * 2.5;
        }

        double effectiveGroundThreat = overwhelmStatic
                ? Math.max(0.0, targetTileGroundThreat - targetTileStaticThreat)
                : targetTileGroundThreat;
        double staticWeight = overwhelmStatic ? 0.45 : 2.8;
        double groundWeight = winningGroup ? 0.2 : 0.9;
        double score = baseValue * killBonus * rangeFactor
                - targetTileStaticThreat * staticWeight
                - Math.max(0.0, effectiveGroundThreat - 12.0) * groundWeight;

        // Hard rejection of targets parked inside Photon Cannon / Sunken / Bunker / Siege Tank zones
        if (!overwhelmStatic && targetTileStaticThreat >= 18.0) {
            score -= 45.0;
        }
        return score;
    }

    public static double getConcussiveTargetValue(UnitType type) {
        // Small high-priority targets (100% Concussive damage: 20 dmg/shot, 2-3 shots kill workers!)
        if (type == UnitType.Terran_SCV || type == UnitType.Protoss_Probe || type == UnitType.Zerg_Drone) return 28.0;
        if (type == UnitType.Protoss_High_Templar || type == UnitType.Zerg_Defiler || type == UnitType.Protoss_Dark_Templar) return 24.0;
        if (type == UnitType.Terran_Vulture_Spider_Mine) return 22.0;
        if (type == UnitType.Terran_Marine || type == UnitType.Terran_Medic || type == UnitType.Terran_Firebat) return 18.0;
        if (type == UnitType.Protoss_Zealot || type == UnitType.Zerg_Zergling) return 16.0;
        // Medium targets (50% Concussive damage)
        if (type == UnitType.Zerg_Hydralisk || type == UnitType.Terran_Vulture) return 9.0;
        // Large armored counters (25% Concussive damage - avoid trading!)
        if (type == UnitType.Protoss_Dragoon || type == UnitType.Terran_Siege_Tank_Tank_Mode
                || type == UnitType.Terran_Siege_Tank_Siege_Mode || type == UnitType.Terran_Goliath
                || type == UnitType.Protoss_Archon || type == UnitType.Zerg_Ultralisk
                || type == UnitType.Protoss_Reaver || type == UnitType.Zerg_Lurker) {
            return -15.0;
        }
        // Static defenses: never trade a Vulture into Cannons/Sunkens/Bunkers
        if (type == UnitType.Protoss_Photon_Cannon || type == UnitType.Zerg_Sunken_Colony || type == UnitType.Terran_Bunker) {
            return -35.0;
        }
        return 2.0;
    }

    /**
     * Returns true if ALL enemy ground threats are strictly kiteable melee units
     * (and no ranged/static threat is within weaponRange + RANGED_DANGER_BUFFER_PX).
     */
    public static boolean isRangedThreatInDangerRange(double enemyGroundRange, boolean isBunker, double distancePx) {
        boolean isRanged = enemyGroundRange > 32.0 || isBunker;
        if (!isRanged) return false;
        double effectiveRange = isBunker ? Math.max(enemyGroundRange, 192.0) : enemyGroundRange;
        return distancePx <= effectiveRange + RANGED_DANGER_BUFFER_PX;
    }

    public static final double SIM_ENEMY_MAX_DIST_PX = 480.0;
    public static final int RETREAT_REPAIR_ENROUTE_TIMEOUT_FRAMES = 24 * 20;
    public static final int RETREAT_REPAIR_ARRIVAL_RADIUS_PX = 280;
    public static final int RETREAT_REPAIR_RETRY_BLOCK_FRAMES = 24 * 45;
    public static final double RALLY_MAX_GROUND_THREAT = 8.0;
    public static final double RALLY_MAX_STATIC_THREAT = 12.0;

    /** Filters distant/invalid simulation enemies so far-away clusters don't trigger EVADE_THREAT. */
    public static boolean isSimEnemyRelevantForVulture(boolean lastPositionValid, double distancePx) {
        return lastPositionValid && distancePx <= SIM_ENEMY_MAX_DIST_PX;
    }

    /** Prevents Vultures blocked en route to a CC from remaining in RETREAT_REPAIR indefinitely. */
    public static boolean isRetreatRepairEnRouteTimedOut(int startFrame, int currentFrame) {
        return startFrame >= 0 && currentFrame - startFrame >= RETREAT_REPAIR_ENROUTE_TIMEOUT_FRAMES;
    }

    /** Checks both mobile and static ground threat before staging a raid pack in mid-map. */
    public static boolean isRallyPointSafe(double mobileGroundThreat, double staticGroundThreat) {
        return mobileGroundThreat < RALLY_MAX_GROUND_THREAT && staticGroundThreat < RALLY_MAX_STATIC_THREAT;
    }

    /**
     * Detects a Vulture wedged on terrain/buildings/choke corners while attempting to move.
     */
    public static boolean isStuck(
            int curX,
            int curY,
            int refX,
            int refY,
            int elapsedFrames,
            boolean attemptingMove) {
        if (!attemptingMove || elapsedFrames < 30) return false;
        return Math.hypot(curX - refX, curY - refY) < 24.0;
    }
}
