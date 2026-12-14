package ecgberht.Agents;

import org.openbw.bwapi4j.type.UnitType;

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

    public enum VultureAction {
        RETREAT_REPAIR,
        EVADE_THREAT,
        ATTACK_TARGET,
        CHASE_TARGET,
        KITE_SAFE,
        PATROL_SHOT,
        RAID_SAFE_PATH,
        RALLY_RAID_PACK,
        LAY_MAP_MINE,
        MAP_CONTROL_SCOUT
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
        public boolean hasViableRaidPath = false;
        public double raidPathTotalThreat = 0.0;
        public double raidPathPeakStaticThreat = 0.0;
        public boolean inDropRaidMode = false;
        public boolean corneredOrStuck = false;
        public boolean anyGroundTargetInRange = false;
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
            if (ctx.canPatrolShot && ctx.onlyKiteableMelees) {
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

            // Never stand in static defense fire or fight losing ranged battles head-on
            if (ctx.currentTileStaticThreat >= 16.0 || ctx.hasStaticDefenseThreat) {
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
                if (!ctx.hasActiveThreatNearby
                        || (!ctx.targetCanAttackMe && ctx.closestThreatDist > ctx.myGroundRange * 0.75)
                        || (ctx.targetMovingAway && ctx.closestThreatDist > ctx.myGroundRange * 0.65)) {
                    return VultureAction.CHASE_TARGET;
                }
                if (ctx.canPatrolShot && ctx.onlyKiteableMelees) {
                    return VultureAction.PATROL_SHOT;
                }
                return VultureAction.KITE_SAFE;
            }

            if (ctx.hasActiveThreatNearby && ctx.closestThreatDist < ctx.myGroundRange * 0.55 && ctx.onlyKiteableMelees) {
                return VultureAction.KITE_SAFE;
            }

            return VultureAction.ATTACK_TARGET;
        }

        // 3. No immediate combat: at most 1-2 designated scouts patrol stale expansions & plant 1 mine per base
        if (ctx.isDesignatedScout || ctx.isSecondaryScout) {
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
            return VultureAction.RALLY_RAID_PACK;
        }

        // 6. Raid best unprotected enemy mineral line along safe ThreatMap path if viable
        if (ctx.hasViableRaidPath) {
            return VultureAction.RAID_SAFE_PATH;
        }

        // 7. Proactively deploy Spider Mines on chokes/expansions instead of sitting on unused mines
        if (ctx.hasProactiveMineTarget) {
            return VultureAction.LAY_MAP_MINE;
        }

        // 8. When 3+ Vultures exist, keep non-scouts grouped at a forward staging point instead of sending everyone to scout
        return ctx.totalActiveVultures >= 3 ? VultureAction.RALLY_RAID_PACK : VultureAction.MAP_CONTROL_SCOUT;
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
        return totalActiveVultures >= 3
                && nearbyAlliedVultures < 3
                && hasPackViableRaidTarget
                && distToRaidGoalPx > 520.0;
    }

    /**
     * High-value ground targets that justify dropping a combat Spider Mine even 1v1 while kiting.
     */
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

    public static boolean shouldLayCombatMine(
            int spiderMineCount,
            boolean minesResearched,
            boolean underLethalFire,
            int framesSinceMineCancel,
            int pursuingGroundEnemies,
            boolean hasHighValueGroundThreat,
            boolean losingSim,
            boolean hasFriendlyMineNearby) {
        if (spiderMineCount <= 0 || !minesResearched || underLethalFire || hasFriendlyMineNearby) return false;
        if (framesSinceMineCancel < 24 * 3) return false;
        return pursuingGroundEnemies >= 2 || hasHighValueGroundThreat || (pursuingGroundEnemies >= 1 && losingSim);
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
        return scoreVultureTarget(type, health, maxHealth, distancePx, targetTileStaticThreat, targetTileGroundThreat, false);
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
        if (type == null || type == UnitType.None) return -1e9;
        double baseValue = getConcussiveTargetValue(type);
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

        double score = baseValue * killBonus * rangeFactor
                - targetTileStaticThreat * 2.8
                - Math.max(0.0, targetTileGroundThreat - 12.0) * 0.9;

        // Hard rejection of targets parked inside Photon Cannon / Sunken / Bunker / Siege Tank zones
        if (targetTileStaticThreat >= 18.0) {
            score -= 45.0;
        }
        return score;
    }

    public static double getConcussiveTargetValue(UnitType type) {
        // Small high-priority targets (100% Concussive damage: 20 dmg/shot, 2-3 shots kill workers!)
        if (type == UnitType.Terran_SCV || type == UnitType.Protoss_Probe || type == UnitType.Zerg_Drone) return 28.0;
        if (type == UnitType.Protoss_High_Templar || type == UnitType.Zerg_Defiler || type == UnitType.Protoss_Dark_Templar) return 24.0;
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
