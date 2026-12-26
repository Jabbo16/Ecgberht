package ecgberht.Modules;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Openings.OpeningExecutor;
import ecgberht.Squad;
import ecgberht.Strategy;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import bwapi.Race;
import bwapi.TechType;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * Centralized Brood War macro decision engine.
 * Enforces "production first, duplicate infrastructure second", SCV-based saturation curves,
 * and opponent-state-aware macro postures.
 */
public class MacroManager {

    private int cachedFrame = -1;
    private MacroContext cachedContext = null;
    private final Map<Integer, Integer> facilityLastTrainFrame = new HashMap<>();

    public void invalidateCache() {
        cachedFrame = -1;
        cachedContext = null;
    }

    public void recordFacilityTrainOrder(int facilityId, int frame) {
        facilityLastTrainFrame.put(facilityId, frame);
    }

    public boolean isFacilityRecentlyOrdered(int facilityId, int currentFrame, int remainingLatencyFrames) {
        Integer last = facilityLastTrainFrame.get(facilityId);
        if (last == null) return false;
        int guard = Math.max(4, remainingLatencyFrames + 2);
        return currentFrame >= last && (currentFrame - last) < guard;
    }

    public boolean canFacilityTrainNow(GameState gs, Unit f, UnitType type) {
        if (gs == null || f == null || type == null || type == UnitType.None) return false;
        if (!f.exists() || !f.isCompleted() || f.isTraining()) return false;
        if (f.getType().isBuilding() && f.isFlying()) return false;
        if (f.getType().canBuildAddon() && Util.isBuildingAddon(f)) return false;
        int remLat = gs.getGame() != null ? gs.getGame().getRemainingLatencyFrames() : 2;
        if (isFacilityRecentlyOrdered(f.getID(), gs.frameCount, remLat)) return false;
        if (gs.getSupply() < type.supplyRequired()) return false;
        return f.canTrain(type);
    }

    public enum MacroPosture {
        EMERGENCY_DEFENSE,
        ARMY_FIRST,
        PUNISH_OR_MATCH_GREED,
        STANDARD_MACRO
    }

    /**
     * Pure value snapshot of game & opponent state used for deterministic, unit-testable macro decisions.
     */
    public static class MacroContext {
        public String stratName = "";
        public boolean proxy = false;
        public boolean isBioMech = false;
        public boolean isMech = false;
        public int raxPerCC = 0;
        public int facPerCC = 0;
        public int portPerCC = 0;
        public int armyForAttack = 30;
        public int armyForExpand = 15;
        public boolean iReallyWantToExpand = false;
        public boolean fastNexus = false;
        public boolean nextBaseUnsafe = false;
        public boolean islandExpand = false;

        public int availMinerals = 0;
        public int availGas = 0;
        public int supplyLeft = 0;
        public int frameCount = 0;

        public int myBases = 1;
        public int miningWorkers = 0;
        public int mineralPatches = 0;
        public int totalWorkers = 0;
        public int refineries = 0;
        public int myArmySize = 0;
        public int myArmySupply = 0;
        public boolean simLosing = false;
        public int tankCount = 0;
        public boolean hasSiegeStartedOrDone = false;
        public boolean hasStimStartedOrDone = false;

        public int completedBarracks = 0;
        public int idleBarracks = 0;
        public int busyBarracks = 0;
        public int pendingBarracks = 0;

        public int completedFactories = 0;
        public int idleFactories = 0;
        public int busyFactories = 0;
        public int pendingFactories = 0;
        public int machineShops = 0;

        public int completedStarports = 0;
        public int idleStarports = 0;
        public int pendingStarports = 0;

        public int completedBays = 0;

        // Opponent state
        public Race enemyRace = Race.Unknown;
        public IntelligenceAgency.EnemyStrats enemyStrat = IntelligenceAgency.EnemyStrats.Unknown;
        public boolean underAttack = false;
        public boolean enemyIsRushing = false;
        public boolean enemyHasAirOrCloaked = false;
        public boolean cannotSeeDarkTemplars = false;
        public int enemyBases = 1;
        public int enemyArmySupply = 0;
        public int enemyProductionBuildings = 0;
        public int enemyStaticDefenseCount = 0;

        public MacroPosture posture = MacroPosture.STANDARD_MACRO;
    }

    public int getAvailableMinerals(GameState gs) {
        return gs.getPlayer().minerals() - gs.eco.deltaCash.first;
    }

    public int getAvailableGas(GameState gs) {
        return gs.getPlayer().gas() - gs.eco.deltaCash.second;
    }

    public boolean canAfford(GameState gs, int minerals, int gas) {
        return getAvailableMinerals(gs) >= minerals && getAvailableGas(gs) >= gas;
    }

    public boolean canAffordUnit(GameState gs, UnitType type) {
        if (type == null || type == UnitType.None) return false;
        // The first Marines take the minerals that wait for the Command Center
        if (type == UnitType.Terran_Marine && gs.isOpeningWaitingForMarine()) {
            return gs.getPlayer().minerals() >= type.mineralPrice();
        }
        return canAfford(gs, type.mineralPrice(), type.gasPrice());
    }

    public int getMiningWorkerCount(GameState gs) {
        return gs.eco.workerMining.size() + gs.workerIdle.size();
    }

    public int countIdleBarracks(GameState gs) {
        int idle = 0;
        for (Unit b : gs.tech.MBs) {
            if (!b.isTraining() && !b.isFlying() && !gs.mil.agents.containsKey(b)) idle++;
        }
        return idle;
    }

    public int countIdleFactories(GameState gs) {
        int idle = 0;
        for (Unit f : gs.tech.Fs) {
            if (!f.isTraining() && !Util.isBuildingAddon(f)) idle++;
        }
        return idle;
    }

    public int countIdleStarports(GameState gs) {
        int idle = 0;
        for (Unit p : gs.tech.Ps) {
            if (!p.isTraining() && !Util.isBuildingAddon(p)) idle++;
        }
        return idle;
    }

    public int countPendingBuildings(GameState gs, UnitType type) {
        int pending = 0;
        for (MutablePair<UnitType, TilePosition> w : gs.eco.workerBuild.values()) {
            if (w.first == type) pending++;
        }
        for (Unit b : gs.eco.workerTask.values()) {
            if (b.getType() == type && !b.isCompleted()) pending++;
        }
        for (Unit b : gs.tech.buildingLot) {
            if (b.getType() == type && !b.isCompleted()) pending++;
        }
        return pending;
    }

    public boolean isUnderCombatPressure(GameState gs) {
        return gs.mil.defense || IntelligenceAgency.enemyIsRushing();
    }

    /**
     * Estimates enemy combat army size on a scale comparable to Ecgberht's getArmySize()
     * (1 per small infantry/ling-pair, 2 per Tank/Vulture/Dragoon/Muta/Lurker, etc.).
     */
    public int estimateEnemyArmySize(GameState gs) {
        return armySupply(gs.unitStorage.getEnemyUnits().values());
    }

    private static int armySupply(Collection<UnitInfo> units) {
        return units.stream().mapToInt(u -> getCombatUnitWeight(u.unitType)).sum();
    }

    public static int getCombatUnitWeight(UnitType type) {
        if (type == null || type == UnitType.None || type.isBuilding() || type.isWorker()) return 0;
        if (type == UnitType.Zerg_Larva || type == UnitType.Zerg_Egg || type == UnitType.Zerg_Overlord
                || type == UnitType.Terran_Vulture_Spider_Mine || type == UnitType.Protoss_Observer
                || type == UnitType.Protoss_Shuttle || type == UnitType.Terran_Dropship) {
            return 0;
        }
        if (type == UnitType.Zerg_Zergling || type == UnitType.Zerg_Scourge) return 1;
        if (type == UnitType.Terran_Marine || type == UnitType.Terran_Medic || type == UnitType.Terran_Firebat
                || type == UnitType.Zerg_Hydralisk) {
            return 1;
        }
        if (type == UnitType.Protoss_Zealot || type == UnitType.Protoss_Dragoon || type == UnitType.Protoss_Dark_Templar
                || type == UnitType.Terran_Vulture || type == UnitType.Terran_Goliath || type == UnitType.Terran_Wraith
                || type == UnitType.Zerg_Mutalisk || type == UnitType.Zerg_Lurker || type == UnitType.Zerg_Lurker_Egg) {
            return 2;
        }
        if (type == UnitType.Terran_Siege_Tank_Tank_Mode || type == UnitType.Terran_Siege_Tank_Siege_Mode
                || type == UnitType.Protoss_High_Templar || type == UnitType.Protoss_Archon
                || type == UnitType.Protoss_Reaver || type == UnitType.Zerg_Ultralisk
                || type == UnitType.Zerg_Guardian || type == UnitType.Zerg_Defiler) {
            return 3;
        }
        if (type == UnitType.Protoss_Carrier || type == UnitType.Terran_Battlecruiser) return 5;
        if (type.canAttack()) return 2;
        return 0;
    }

    public int countEnemyProductionBuildings(GameState gs) {
        int count = 0;
        for (UnitInfo u : gs.unitStorage.getEnemyUnits().values()) {
            UnitType t = u.unitType;
            if (t == UnitType.Terran_Barracks || t == UnitType.Terran_Factory || t == UnitType.Terran_Starport
                    || t == UnitType.Protoss_Gateway || t == UnitType.Protoss_Robotics_Facility || t == UnitType.Protoss_Stargate
                    || t == UnitType.Zerg_Hatchery || t == UnitType.Zerg_Lair || t == UnitType.Zerg_Hive) {
                count++;
            }
        }
        return count;
    }

    public int countEnemyStaticDefense(GameState gs) {
        int count = 0;
        for (UnitInfo u : gs.unitStorage.getEnemyUnits().values()) {
            if (Util.isStaticDefense(u.unitType)) count++;
        }
        return count;
    }

    public MacroContext buildContext(GameState gs) {
        if (cachedContext != null && cachedFrame == gs.frameCount) {
            cachedContext.availMinerals = getAvailableMinerals(gs);
            cachedContext.availGas = getAvailableGas(gs);
            cachedContext.supplyLeft = gs.getSupply();
            cachedContext.idleBarracks = countIdleBarracks(gs);
            cachedContext.busyBarracks = cachedContext.completedBarracks - cachedContext.idleBarracks;
            cachedContext.idleFactories = countIdleFactories(gs);
            cachedContext.busyFactories = cachedContext.completedFactories - cachedContext.idleFactories;
            cachedContext.idleStarports = countIdleStarports(gs);
            cachedContext.islandExpand = gs.islandExpand && gs.chosenWorkerDrop != null && gs.mil.chosenDropShip == null;
            cachedContext.posture = evaluatePosture(cachedContext);
            return cachedContext;
        }
        MacroContext ctx = new MacroContext();
        Strategy strat = gs.getStrat();
        ctx.stratName = strat.name;
        ctx.proxy = strat.proxy;
        ctx.isBioMech = strat.name.contains("BioMech");
        ctx.isMech = strat.isMechStrategy();
        ctx.raxPerCC = strat.raxPerCC;
        ctx.facPerCC = strat.facPerCC;
        ctx.portPerCC = strat.portPerCC;
        ctx.armyForAttack = strat.armyForAttack;
        ctx.armyForExpand = strat.armyForExpand;
        ctx.iReallyWantToExpand = gs.iReallyWantToExpand;
        ctx.fastNexus = gs.isFastNexus();
        ctx.nextBaseUnsafe = gs.isNaturalThreatened() || gs.frameCount - gs.lastCancelledCCFrame < 24 * 60;
        ctx.islandExpand = gs.islandExpand && gs.chosenWorkerDrop != null && gs.mil.chosenDropShip == null;

        ctx.availMinerals = getAvailableMinerals(gs);
        ctx.availGas = getAvailableGas(gs);
        ctx.supplyLeft = gs.getSupply();
        ctx.frameCount = gs.frameCount;

        ctx.myBases = Math.max(1, Util.getNumberCCs());
        ctx.miningWorkers = getMiningWorkerCount(gs);
        ctx.mineralPatches = gs.eco.mineralsAssigned.size();
        ctx.totalWorkers = Util.countUnitTypeSelf(UnitType.Terran_SCV);
        ctx.refineries = gs.eco.refineriesAssigned.size();
        ctx.myArmySize = gs.getArmySize();
        ctx.myArmySupply = armySupply(gs.unitStorage.getAllyUnits().values());
        ctx.simLosing = gs.sqManager.squads.values().stream().anyMatch(s -> s != null && !s.isMedicOnly() && s.status == Squad.Status.REGROUP);
        ctx.tankCount = Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode);
        ctx.hasSiegeStartedOrDone = gs.getPlayer().hasResearched(TechType.Tank_Siege_Mode)
                || gs.getPlayer().isResearching(TechType.Tank_Siege_Mode);
        ctx.hasStimStartedOrDone = gs.getPlayer().hasResearched(TechType.Stim_Packs)
                || gs.getPlayer().isResearching(TechType.Stim_Packs);

        ctx.completedBarracks = gs.tech.MBs.size();
        ctx.idleBarracks = countIdleBarracks(gs);
        ctx.busyBarracks = ctx.completedBarracks - ctx.idleBarracks;
        ctx.pendingBarracks = countPendingBuildings(gs, UnitType.Terran_Barracks);

        ctx.completedFactories = gs.tech.Fs.size();
        ctx.idleFactories = countIdleFactories(gs);
        ctx.busyFactories = ctx.completedFactories - ctx.idleFactories;
        ctx.pendingFactories = countPendingBuildings(gs, UnitType.Terran_Factory);
        int shops = 0;
        for (Unit f : gs.tech.Fs) {
            if (f.getAddon() != null) shops++;
        }
        ctx.machineShops = shops;

        ctx.completedStarports = gs.tech.Ps.size();
        ctx.idleStarports = countIdleStarports(gs);
        ctx.pendingStarports = countPendingBuildings(gs, UnitType.Terran_Starport);

        int bays = 0;
        for (Unit rf : gs.tech.UBs) {
            if (rf.getType() == UnitType.Terran_Engineering_Bay) bays++;
        }
        ctx.completedBays = bays;

        ctx.enemyRace = gs.enemyRace;
        ctx.enemyStrat = IntelligenceAgency.getEnemyStrat();
        ctx.underAttack = isUnderRealBaseAttack(gs);
        ctx.enemyIsRushing = IntelligenceAgency.enemyIsRushing();
        ctx.enemyHasAirOrCloaked = IntelligenceAgency.enemyHasAirOrCloakedThreats();
        ctx.cannotSeeDarkTemplars = gs.unitStorage.getEnemyUnits().values().stream().anyMatch(u ->
                u.unitType == UnitType.Protoss_Dark_Templar && gs.frameCount - u.lastVisibleFrame < 24 * 300)
                && gs.countMyUnits(UnitType.Terran_Science_Vessel, true) == 0 && gs.tech.availableScans() < 2;

        int knownBases = Math.max(
                IntelligenceAgency.getNumEnemyBases(gs.getGame().enemy()),
                gs.baseManager != null ? gs.baseManager.getEnemyBases().size() : 0
        );
        ctx.enemyBases = Math.max(1, knownBases);
        ctx.enemyArmySupply = estimateEnemyArmySize(gs);
        ctx.enemyProductionBuildings = countEnemyProductionBuildings(gs);
        ctx.enemyStaticDefenseCount = countEnemyStaticDefense(gs);

        ctx.posture = evaluatePosture(ctx);
        cachedFrame = gs.frameCount;
        cachedContext = ctx;
        return ctx;
    }

    /**
     * Distinguishes a genuine base attack from a single enemy scouting worker orbiting our base.
     * A lone Probe/SCV/Drone scout should still be handled by defense micro, but must NOT trigger
     * EMERGENCY_DEFENSE macro posture or block Fast Expand / 14CC / tech decisions.
     */
    public static boolean isUnderRealBaseAttack(
            boolean defenseActive,
            int enemyNonWorkerAttackersInBase,
            int enemyBuildingsInBase,
            int enemyWorkersInBase) {
        if (!defenseActive) return false;
        return enemyNonWorkerAttackersInBase > 0 || enemyBuildingsInBase > 0 || enemyWorkersInBase >= 2;
    }

    public static boolean isUnderRealBaseAttack(GameState gs) {
        if (gs == null || gs.mil == null || !gs.mil.defense || gs.enemyInBase == null || gs.enemyInBase.isEmpty()) {
            return false;
        }
        int enemyNonWorkerAttackers = 0;
        int enemyBuildings = 0;
        int enemyWorkers = 0;
        for (UnitInfo info : gs.enemyInBase) {
            if (info == null) continue;
            UnitType t = info.unitType;
            if (t == null || t == UnitType.None || t == UnitType.Unknown) {
                // Unknown invader: be conservative and treat it as a real threat
                enemyNonWorkerAttackers++;
            } else if (t.isBuilding()) {
                enemyBuildings++;
            } else if (t.isWorker()) {
                enemyWorkers++;
            } else {
                enemyNonWorkerAttackers++;
            }
        }
        return isUnderRealBaseAttack(gs.mil.defense, enemyNonWorkerAttackers, enemyBuildings, enemyWorkers);
    }

    /**
     * Evaluates the strategic macro posture from current economy, army, and scouted opponent state.
     */
    public MacroPosture evaluatePosture(MacroContext ctx) {
        if (ctx.underAttack || ctx.enemyIsRushing) {
            return MacroPosture.EMERGENCY_DEFENSE;
        }
        if (ctx.enemyArmySupply >= 6 && ctx.myArmySize < 24 && ctx.enemyArmySupply > ctx.myArmySize * 1.35) {
            return MacroPosture.EMERGENCY_DEFENSE;
        }

        int myProd = ctx.completedBarracks + ctx.completedFactories + ctx.completedStarports;
        boolean enemyOutproducingOneBase = ctx.enemyBases <= 1
                && ctx.enemyProductionBuildings > Math.max(1, myProd)
                && ctx.myArmySize < 16;
        boolean enemyArmyPressure = ctx.enemyArmySupply >= 8
                && ctx.myArmySize < ctx.armyForAttack
                && ctx.enemyArmySupply >= ctx.myArmySize * 0.9;

        if (isAggressive(ctx.enemyStrat) || enemyOutproducingOneBase || enemyArmyPressure) {
            return MacroPosture.ARMY_FIRST;
        }

        boolean enemyGreedy = ctx.enemyBases > ctx.myBases
                || ctx.enemyStrat == IntelligenceAgency.EnemyStrats.FastHatch
                || ctx.enemyStrat == IntelligenceAgency.EnemyStrats.ProtossFE;
        if (enemyGreedy && ctx.myArmySize >= ctx.enemyArmySupply * 0.85) {
            return MacroPosture.PUNISH_OR_MATCH_GREED;
        }

        return MacroPosture.STANDARD_MACRO;
    }

    /**
     * Determines if adding another Barracks is economically and militarily sound.
     */
    public boolean shouldBuildDuplicateBarracks(MacroContext ctx, int currentTotal, int strategyMax) {
        if (currentTotal <= 0) return true;
        if ("ProxyBBS".equals(ctx.stratName) && currentTotal < 2) return true;

        int nextCount = currentTotal + 1;

        // Above nominal strategyMax: only allow surplus overflow with strict cap and full utilization
        if (currentTotal >= strategyMax) {
            int hardCap = Math.min(10, strategyMax + 2);
            if (currentTotal >= hardCap) return false;
            if (ctx.posture == MacroPosture.EMERGENCY_DEFENSE && ctx.availMinerals < 700) return false;
            return ctx.availMinerals >= 600
                    && ctx.idleBarracks == 0
                    && ctx.pendingBarracks == 0
                    && ctx.supplyLeft > 0;
        }

        // Real surplus bypass: if banking heavily and every Barracks is busy, expand capacity
        if (ctx.availMinerals >= 450 && ctx.idleBarracks == 0 && ctx.pendingBarracks == 0 && ctx.supplyLeft > 0) {
            return true;
        }

        // Under emergency defense, spend on units/bunkers first; allow faster 2nd Rax recovery for Bio/BioMech
        if (ctx.posture == MacroPosture.EMERGENCY_DEFENSE) {
            if (currentTotal == 1) {
                boolean fastBioRecovery = !ctx.isMech && (ctx.isBioMech || ctx.raxPerCC >= 2);
                int minMinerals = fastBioRecovery ? 175 : 250;
                int minWorkers = fastBioRecovery ? 8 : 10;
                return ctx.availMinerals >= minMinerals
                        && ctx.idleBarracks == 0
                        && ctx.pendingBarracks == 0
                        && ctx.miningWorkers >= minWorkers;
            }
            return ctx.availMinerals >= 350 && ctx.idleBarracks == 0 && ctx.pendingBarracks == 0;
        }

        // Utilization & anti-batch-spam gates
        if (ctx.idleBarracks > 0) return false;
        if (ctx.pendingBarracks > 0) return false;

        // BW SCV saturation curve: 10 (2nd), 16 (3rd), 22 (4th), 28 (5th), 34 (6th)...
        int requiredWorkers = 4 + 6 * (nextCount - 1);
        if (ctx.posture == MacroPosture.PUNISH_OR_MATCH_GREED && ctx.myBases >= 2) {
            requiredWorkers = Math.max(10, requiredWorkers - 2);
        }
        if (ctx.miningWorkers < requiredWorkers) return false;

        // Army-first gate: ensure we produce troops before multiplying duplicate Barracks
        if (nextCount == 2) {
            return ctx.myArmySize >= 1 || ctx.busyBarracks >= 1;
        }
        if (nextCount == 3) {
            int minArmy = (ctx.posture == MacroPosture.ARMY_FIRST) ? 8 : 6;
            return ctx.myArmySize >= minArmy;
        }
        int minArmy = 10 + (nextCount - 4) * 3;
        if (ctx.posture == MacroPosture.ARMY_FIRST) {
            minArmy = Math.max(minArmy + 4, (int) Math.ceil(ctx.enemyArmySupply * 1.1));
        }
        return ctx.myArmySize >= minArmy;
    }

    /**
     * Determines if adding another Factory is economically and militarily sound.
     */
    public boolean shouldBuildDuplicateFactory(MacroContext ctx, int currentTotal, int strategyMax) {
        if (currentTotal <= 0) return true;

        int nextCount = currentTotal + 1;

        // Above nominal strategyMax: only allow late-game Mech overflow on large mineral surplus
        if (currentTotal >= strategyMax) {
            if (ctx.facPerCC < 2) return false;
            int hardCap = Math.min(8, strategyMax + 2);
            if (currentTotal >= hardCap) return false;
            return ctx.availMinerals >= 650
                    && ctx.availGas >= 100
                    && ctx.idleFactories == 0
                    && ctx.pendingFactories == 0
                    && ctx.supplyLeft > 0;
        }

        // Dedicated 2-Factory openings (JoyORush, TheNitekat, VultureRush, TwoFacVultureTank)
        boolean twoFacOpener = "JoyORush".equals(ctx.stratName)
                || "TheNitekat".equals(ctx.stratName)
                || "VultureRush".equals(ctx.stratName)
                || "TwoFacVultureTank".equals(ctx.stratName);
        if (twoFacOpener && currentTotal == 1) {
            if (ctx.pendingFactories > 0) return false;
            return ctx.miningWorkers >= 11
                    && (ctx.busyFactories >= 1 || ctx.machineShops >= 1 || ctx.myArmySize >= 1 || ctx.availMinerals >= 300);
        }

        // Real surplus bypass (a Factory only costs 200m/100g and produces 75m/0g Vultures)
        if (ctx.availMinerals >= 500 && ctx.availGas >= 100
                && ctx.idleFactories == 0 && ctx.pendingFactories == 0 && ctx.supplyLeft > 0) {
            return true;
        }

        // Emergency defense gate
        if (ctx.posture == MacroPosture.EMERGENCY_DEFENSE) {
            if (currentTotal == 1) {
                return ctx.availMinerals >= 300 && ctx.availGas >= 125
                        && ctx.idleFactories == 0 && ctx.pendingFactories == 0 && ctx.miningWorkers >= 13;
            }
            return ctx.availMinerals >= 450 && ctx.availGas >= 200
                    && ctx.idleFactories == 0 && ctx.pendingFactories == 0;
        }

        // Utilization & anti-batch-spam gates
        if (ctx.idleFactories > 0) return false;
        if (ctx.pendingFactories > 0) return false;

        // BW SCV & gas saturation curve: 13 (2nd), 20 (3rd), 27 (4th), 34 (5th), 41 (6th)...
        int requiredWorkers = 6 + 7 * (nextCount - 1);
        if (ctx.posture == MacroPosture.PUNISH_OR_MATCH_GREED && ctx.myBases >= 2) {
            requiredWorkers = Math.max(13, requiredWorkers - 2);
        }
        if (ctx.miningWorkers < requiredWorkers) return false;

        if (nextCount >= 3 && ctx.refineries < 2 && ctx.availGas < 200) return false;
        if (nextCount >= 5 && ctx.refineries < 3 && ctx.availGas < 300) return false;

        // Army-first gate
        if (nextCount == 2) {
            return ctx.myArmySize >= 2 || ctx.busyFactories >= 1 || ctx.machineShops >= 1;
        }
        if (nextCount == 3) {
            int minArmy = (ctx.posture == MacroPosture.ARMY_FIRST) ? 14 : 10;
            return ctx.myArmySize >= minArmy;
        }
        int minArmy = 14 + (nextCount - 4) * 4;
        if (ctx.posture == MacroPosture.ARMY_FIRST) {
            minArmy = Math.max(minArmy + 4, (int) Math.ceil(ctx.enemyArmySupply * 1.1));
        }
        return ctx.myArmySize >= minArmy;
    }

    /**
     * Determines if adding another Starport is justified.
     */
    public boolean shouldBuildDuplicateStarport(MacroContext ctx, int currentTotal, int strategyMax) {
        if (currentTotal <= 0) return true;

        boolean airOpener = "TwoPortWraith".equals(ctx.stratName) || "PlasmaWraithHell".equals(ctx.stratName);
        if (airOpener) {
            if (currentTotal >= strategyMax) return false;
            if (currentTotal == 1) {
                return true;
            }
            return ctx.idleStarports == 0 && ctx.pendingStarports == 0
                    && ctx.miningWorkers >= 20 && ctx.refineries >= 2;
        }

        // Standard Bio/Mech/BioMech: avoid duplicate Starports unless strategy explicitly asks and economy is abundant
        if (currentTotal >= strategyMax) return false;
        if (ctx.posture == MacroPosture.EMERGENCY_DEFENSE) return false;
        return ctx.idleStarports == 0 && ctx.pendingStarports == 0
                && ctx.availMinerals >= 400 && ctx.availGas >= 250;
    }

    /**
     * Computes target Machine Shop count following BW Mech ratios (~60% of Factories in FullMech,
     * leaving ~40% addon-free for Vultures/Goliaths and saving gas/time).
     */
    public int desiredMachineShopCount(String stratName, int totalFactories, boolean isBioMech) {
        if (totalFactories <= 0) return 0;
        if ("VultureRush".equals(stratName) || "TheNitekat".equals(stratName)) return 1;
        if (isBioMech) return totalFactories;
        if ("FullMech".equals(stratName)
                || "MechGreedyFE".equals(stratName)
                || "SiegeExpand".equals(stratName)
                || "TwoFacVultureTank".equals(stratName)
                || "OneFacFE".equals(stratName)
                || "OneOneOne".equals(stratName)) {
            return Math.max(1, (int) Math.ceil(totalFactories * 0.6));
        }
        return totalFactories;
    }

    public boolean shouldBuildMachineShop(MacroContext ctx) {
        int desired = desiredMachineShopCount(ctx.stratName, ctx.completedFactories, ctx.isBioMech);
        if (ctx.machineShops >= desired) return false;
        if (ctx.machineShops == 0) return true;
        if (ctx.posture == MacroPosture.EMERGENCY_DEFENSE && ctx.availGas < 150) return false;
        if (ctx.isMech && ctx.machineShops == 1) {
            return ctx.tankCount >= 1 || ctx.hasSiegeStartedOrDone || ctx.availGas >= 150;
        }
        return true;
    }

    public boolean needsControlTower(GameState gs) {
        if (gs.getStrat().techToResearch.contains(TechType.Cloaking_Field)) return true;
        if (gs.maxValkyries > 0) return true;
        if (IntelligenceAgency.enemyHasType(UnitType.Protoss_Dark_Templar)) return true;
        if (ecgberht.Agents.VultureDropTactics.supportsVultureDrops(gs.getStrat().name)
                && Util.getNumberCCs() >= 2 && Util.countUnitTypeSelf(UnitType.Terran_Vulture) >= 3) return true;
        if (!gs.islandBases.isEmpty() && !gs.getStrat().name.equals("TwoPortWraith")) return true;
        if (Util.countBuildingAll(UnitType.Terran_Science_Facility) > 0) return true;
        for (Unit rf : gs.tech.UBs) {
            if (rf.getType() == UnitType.Terran_Science_Facility) return true;
        }
        return false;
    }

    public boolean shouldBuildSecondBay(MacroContext ctx) {
        if (ctx.completedBays < 1) return false;
        if (ctx.availMinerals >= 400 && ctx.availGas >= 250 && ctx.posture != MacroPosture.EMERGENCY_DEFENSE) {
            return true;
        }
        return ctx.myBases >= 2
                && ctx.miningWorkers >= 24
                && ctx.posture != MacroPosture.EMERGENCY_DEFENSE
                && ctx.posture != MacroPosture.ARMY_FIRST;
    }

    public boolean shouldDelayNonEssentialTech(MacroContext ctx) {
        return ctx.posture == MacroPosture.EMERGENCY_DEFENSE && ctx.availMinerals < 350;
    }

    /**
     * Adjusts army threshold for normal expansions based on opponent posture.
     */
    public int effectiveArmyForExpand(MacroContext ctx, int baseArmyForExpand) {
        if (ctx.posture == MacroPosture.EMERGENCY_DEFENSE) {
            return Math.max(baseArmyForExpand + 10, ctx.enemyArmySupply + 6);
        }
        if (ctx.posture == MacroPosture.ARMY_FIRST) {
            return Math.max(baseArmyForExpand, (int) Math.ceil(ctx.enemyArmySupply * 1.1));
        }
        if (ctx.posture == MacroPosture.PUNISH_OR_MATCH_GREED) {
            return Math.max(0, (int) Math.floor(baseArmyForExpand * 0.7));
        }
        return baseArmyForExpand;
    }

    private static boolean isAggressive(IntelligenceAgency.EnemyStrats strat) {
        return strat == IntelligenceAgency.EnemyStrats.BioPush
                || strat == IntelligenceAgency.EnemyStrats.MechRush
                || strat == IntelligenceAgency.EnemyStrats.MutaliskRush;
    }

    public static final int MAX_SCVS = 65;
    /** Free places for SCVs, at 2 per patch and 3 per Refinery, that full bases may still have. */
    private static final int FULL_BASES_FREE_SLOTS = 3;
    private static final double PRESSING_ARMY_RATIO = 1.5;
    /** Zerg armies are faster than ours, so a third base needs an army that can cover it. */
    private static final int MIN_ARMY_AGAINST_ZERG = 20;

    /** Share of the enemy army that ours needs before taking a base. */
    private static double armyRatioForNextBase(MacroContext ctx) {
        if (isAggressive(ctx.enemyStrat)) return 1.1;
        return ctx.enemyRace == Race.Terran ? 1.0 : 0.85;
    }

    /**
     * Takes the third and later bases when ours are full of SCVs, or half way there when the enemy has more bases.
     * Never while defending, losing a fight or behind in army.
     * With a much bigger army, pressing the enemy comes before matching their bases.
     */
    public static boolean shouldTakeNextBase(MacroContext ctx) {
        // The posture compares our unit count with enemy supply, so a third base after an early Nexus compares supplies
        boolean nexusThird = ctx.fastNexus && ctx.myBases == 2;
        boolean defending = nexusThird
                ? ctx.underAttack || ctx.enemyIsRushing || ctx.enemyArmySupply > ctx.myArmySupply * 1.35
                : ctx.posture == MacroPosture.EMERGENCY_DEFENSE;
        if (ctx.myBases < 2 || ctx.nextBaseUnsafe || ctx.simLosing || defending) return false;
        boolean zerg = ctx.enemyRace == Race.Zerg;
        int minArmy = zerg ? Math.max(ctx.armyForExpand, MIN_ARMY_AGAINST_ZERG) : ctx.armyForExpand;
        if (ctx.myArmySize < minArmy
                || !nexusThird && ctx.myArmySupply < ctx.enemyArmySupply * armyRatioForNextBase(ctx)) return false;
        int usualExtraBases = zerg ? 1 : 0;
        boolean matchEnemy = ctx.enemyBases > ctx.myBases + usualExtraBases
                && ctx.myArmySupply < ctx.enemyArmySupply * PRESSING_ARMY_RATIO;
        // All SCVs count, so the ones that build, repair or fight for a while do not stop the saving
        int freeSlots = Math.min(ctx.mineralPatches * 2 + ctx.refineries * 3, MAX_SCVS) - ctx.totalWorkers;
        return freeSlots <= (matchEnemy ? ctx.mineralPatches / 2 : FULL_BASES_FREE_SLOTS);
    }

    /**
     * Only pause unit training to bank 400m for intentional 1-base Fast Expansions when safe,
     * OR when stuck on 1 base past 06:00 with a healthy army so continuous Marine production
     * cannot trap us on 1 base forever, OR when it is time for the next base.
     */
    public boolean shouldPauseTrainingForExpand(MacroContext ctx) {
        if (ctx.islandExpand && !ctx.underAttack && ctx.availMinerals >= 200) {
            return true;
        }
        if (ctx.myBases != 1) return shouldTakeNextBase(ctx);
        if (ctx.underAttack || ctx.enemyIsRushing) return false;
        if ("14CC".equals(ctx.stratName)
                || ctx.stratName.contains("GreedyFE")
                || "OneRaxFE".equals(ctx.stratName)
                || "SiegeExpand".equals(ctx.stratName)
                || "OneFacFE".equals(ctx.stratName)
                || ctx.iReallyWantToExpand) {
            return true;
        }
        if (("FullBioFE".equals(ctx.stratName) || "BioMechFE".equals(ctx.stratName))
                && ctx.completedBarracks >= 2
                && (ctx.frameCount >= 24 * 255 || ctx.myArmySize >= 6)) {
            return true;
        }
        return !ctx.proxy && ctx.frameCount >= 24 * 60 * 6
                && ctx.myArmySize >= 10 && ctx.availMinerals >= 150;
    }

    /**
     * Opponent-aware attack readiness: preserves timing advantages when enemy is greedy
     * and avoids throwing away a smaller army into a larger known enemy force.
     */
    public boolean shouldAttack(MacroContext ctx, boolean requiredUnitsMet) {
        if (!requiredUnitsMet) return false;
        if ("ProxyBBS".equals(ctx.stratName) || "ProxyEightRax".equals(ctx.stratName)) {
            return ctx.myArmySize >= ctx.armyForAttack;
        }
        if (ctx.cannotSeeDarkTemplars) return false;
        if (ctx.myArmySize >= ctx.armyForAttack * 0.85) {
            // Avoid suiciding into a clearly larger known enemy force unless we've exceeded 120% attack threshold
            if (ctx.enemyArmySupply > 0
                    && ctx.enemyArmySupply > ctx.myArmySize * 1.35
                    && ctx.myArmySize < ctx.armyForAttack * 1.2) {
                return false;
            }
            return true;
        }
        // Punish greedy opponent early when holding a decisive army lead and low static defense
        if (ctx.posture == MacroPosture.PUNISH_OR_MATCH_GREED
                && ctx.myArmySize >= Math.max(12, (int) Math.ceil(ctx.armyForAttack * 0.65))
                && ctx.myArmySize >= ctx.enemyArmySupply * 1.5 + 4
                && ctx.enemyStaticDefenseCount <= 1) {
            return true;
        }
        return false;
    }

    private static final int SUPPLY_DEPOT_MINERAL_PRICE = 100;
    private static final int TANK_MINERAL_PRICE = 150;
    private static final int TANK_GAS_PRICE = 100;

    /**
     * Pure helper: determines whether training a unit should be blocked for supply / depot savings.
     * Never deadlocks when we have both enough supply for the unit AND enough minerals to afford
     * both a Supply Depot and the unit simultaneously.
     */
    public static boolean shouldBlockTrainingForSupply(
            int supplyLeft,
            int unitSupplyRequired,
            boolean supplyDepotPending,
            int supplyTotal,
            int availMinerals,
            int unitMineralPrice) {
        if (supplyLeft < unitSupplyRequired) return true;
        if (supplyTotal >= 400) return false;
        if (supplyLeft > 4 || supplyDepotPending) return false;
        return availMinerals < SUPPLY_DEPOT_MINERAL_PRICE + unitMineralPrice;
    }

    /**
     * Pure helper: prevents Tank production from deadlocking to 0 when Marines die or Barracks floats.
     */
    public static boolean canTrainTankByRatio(String stratName, int totalTanks, int marines) {
        if (stratName != null && (stratName.equals("FullMech") || stratName.equals("MechGreedyFE")
                || stratName.equals("SiegeExpand") || stratName.equals("TwoFacVultureTank")
                || stratName.equals("OneFacFE") || stratName.equals("OneOneOne")
                || stratName.equals("JoyORush") || stratName.equals("TheNitekat") || stratName.equals("VultureRush"))) {
            return true;
        }
        return totalTanks < Math.max(2, marines) * 2;
    }

    /**
     * Pure helper: allows Vulture production in VultureRush, within normal Tank:Vulture ratio,
     * OR whenever an addon-free Factory would otherwise sit idle while banking minerals or low on gas.
     */
    public static boolean canTrainVultureNow(
            String stratName,
            int vultures,
            int totalTanks,
            boolean hasIdleAddonFreeFactory,
            int availMinerals,
            int availGas) {
        if ("VultureRush".equals(stratName)) return true;
        if (vultures * 2 <= totalTanks + 2) return true;
        return hasIdleAddonFreeFactory && (availGas < TANK_GAS_PRICE || availMinerals >= 200);
    }

    /**
     * Pure helper: decides whether to pause 0-gas unit training briefly to afford critical tech (Stim/Siege).
     * Never pauses if under active defense, if no idle tech building exists, if gas is far away with no income,
     * or if we already have minerals above tech cost + buffer.
     */
    public static boolean shouldPauseForCriticalTech(
            boolean wantsTech,
            boolean researched,
            boolean researching,
            boolean hasIdleTechBuilding,
            boolean hasGasIncomeOrEnoughGas,
            int availMinerals,
            int availGas,
            int techMinerals,
            int techGas,
            boolean underDefense) {
        if (!wantsTech || researched || researching || !hasIdleTechBuilding || underDefense) return false;
        if (!hasGasIncomeOrEnoughGas) return false;
        // Only hold minerals when gas is already ready or close so we don't freeze production while waiting on gas
        if (availGas < Math.max(0, techGas - 40)) return false;
        return availMinerals < techMinerals + 50;
    }

    /**
     * Pure helper: decides whether to save gas for critical tech (Stim / Siege Mode).
     * Never deadlocks when no tech building can actually start the tech, when gas income is 0,
     * or when we already banked enough gas to afford both the tech and additional gas units.
     */
    public static boolean shouldSaveGasForTech(
            boolean wantsTech,
            boolean researched,
            boolean researching,
            boolean canStartTechOrAddon,
            boolean hasGasIncomeOrEnoughGas,
            int availGas,
            int techGas) {
        if (!wantsTech || researched || researching || !canStartTechOrAddon) return false;
        if (!hasGasIncomeOrEnoughGas) return false;
        return availGas < techGas + 75;
    }

    public boolean hasIdleAcademy(GameState gs) {
        for (Unit rf : gs.tech.UBs) {
            if (rf.getType() == UnitType.Terran_Academy && rf.exists() && rf.isCompleted() && !rf.isResearching() && !rf.isUpgrading()) {
                return true;
            }
        }
        return false;
    }

    public boolean hasIdleMachineShop(GameState gs) {
        for (Unit rf : gs.tech.UBs) {
            if (rf.getType() == UnitType.Terran_Machine_Shop && rf.exists() && rf.isCompleted() && !rf.isResearching() && !rf.isUpgrading()) {
                return true;
            }
        }
        return false;
    }

    public boolean hasGasIncomeOrGas(GameState gs, int neededGas) {
        return !gs.eco.workerGas.isEmpty() || !gs.eco.refineriesAssigned.isEmpty() || getAvailableGas(gs) >= neededGas;
    }

    /**
     * Pure helper: allows saving for Siege Mode on 2+ bases, OR on 1 base once a Machine Shop
     * is already completed and idle (e.g. BioMech vs Lurkers or FullMech after losing natural),
     * preventing 6+ minute Siege/Tank deadlocks on 1 base.
     */
    public static boolean shouldConsiderSiegeModeSaving(
            boolean wantsSiege,
            int numCCs,
            boolean hasIdleMachineShop) {
        if (!wantsSiege) return false;
        return numCCs >= 2 || hasIdleMachineShop;
    }

    /**
     * Pure helper: decides whether Barracks bio production (Marines/Medics) should yield minerals
     * briefly so an idle Machine-Shop Factory can train a Siege Tank (150m/100g) instead of
     * starving Tanks on 1-base income. Does not require Siege Mode to already be researching
     * (unlike the old gate that deadlocked 1-base BioMech at 0 Tanks).
     */
    public static boolean shouldYieldBioForTank(
            boolean wantsTanks,
            boolean hasIdleTankFactory,
            boolean savingGasForTech,
            boolean canTrainTankByRatio,
            int availMinerals,
            int availGas,
            int marines,
            boolean underDefense) {
        return shouldYieldBioForTank(
                wantsTanks, hasIdleTankFactory, savingGasForTech, canTrainTankByRatio,
                availMinerals, availGas, marines, underDefense, 1, false);
    }

    /**
     * Pure helper: yields Barracks bio production briefly so an idle Machine-Shop Factory can
     * train Siege Tanks (150m/100g). Against Lurkers, prioritizes getting the first 2 Tanks out
     * even under active defense instead of feeding single Marines into burrowed Lurkers.
     */
    public static boolean shouldYieldBioForTank(
            boolean wantsTanks,
            boolean hasIdleTankFactory,
            boolean savingGasForTech,
            boolean canTrainTankByRatio,
            int availMinerals,
            int availGas,
            int marines,
            boolean underDefense,
            int totalTanks,
            boolean enemyHasLurkers) {
        if (!wantsTanks || !hasIdleTankFactory || savingGasForTech || !canTrainTankByRatio) return false;
        if (availGas < TANK_GAS_PRICE) return false;
        if (availMinerals >= TANK_MINERAL_PRICE + 50) return false;
        if (enemyHasLurkers && totalTanks < 2) {
            return totalTanks == 0 || marines >= 2 || !underDefense;
        }
        // Never starve emergency early defense when we have almost no Marines to fill Bunkers/fight
        return marines >= 4 || !underDefense;
    }

    /**
     * Pure helper: prevents ChooseTank from deadlocking at 0 Tanks while saving gas for Siege Mode
     * (especially when ChooseSiegeMode is delaying Siege Mode for the first Tank under pressure).
     */
    public static boolean shouldBlockTankForCriticalTech(
            boolean savingForStim,
            boolean savingForSiege,
            int totalTanks,
            boolean enemyHasLurkers) {
        if (totalTanks <= 0) {
            // Never delay our very first Tank for Siege Mode; against Lurkers also prioritize Tank #1 over Stim
            return savingForStim && !enemyHasLurkers;
        }
        if (enemyHasLurkers && totalTanks < 2) {
            return false;
        }
        return savingForStim || savingForSiege;
    }

    /**
     * Pure helper: yields Barracks minerals briefly when Machine Shop is idle with enough gas for
     * Tank Siege Mode (150m/150g) so single-Marine spam cannot starve Siege Mode indefinitely.
     */
    public static final int SIEGE_MODE_MINERAL_PRICE = 150;
    public static final int SIEGE_MODE_GAS_PRICE = 150;

    public static boolean shouldYieldBioForSiegeMode(
            boolean wantsSiege,
            boolean siegeResearched,
            boolean siegeResearching,
            boolean hasIdleMachineShop,
            int availMinerals,
            int availGas,
            int totalTanks,
            int marines,
            boolean underDefense) {
        if (!wantsSiege || siegeResearched || siegeResearching || !hasIdleMachineShop) return false;
        if (totalTanks <= 0 && underDefense) return false; // train 1st Tank first under pressure
        if (availGas < SIEGE_MODE_GAS_PRICE) return false;
        if (availMinerals >= SIEGE_MODE_MINERAL_PRICE + 50) return false;
        return marines >= 3 || !underDefense;
    }

    public boolean wantsSiegeMode(GameState gs) {
        return gs.getStrat().techToResearch.contains(TechType.Tank_Siege_Mode)
                && !(gs.isOpeningActive()
                && OpeningExecutor.savesForTankAndBase(gs.getStrat().getOpeningPlan(), gs.buildOpeningSnapshot()));
    }

    /** Machine Shops research one thing at a time, so tank openings start Siege Mode before Spider Mines. */
    public boolean waitsForSiegeMode(GameState gs) {
        return gs.isOpeningActive() && OpeningExecutor.hasTankStep(gs.getStrat().getOpeningPlan())
                && !gs.getPlayer().hasResearched(TechType.Tank_Siege_Mode)
                && !gs.getPlayer().isResearching(TechType.Tank_Siege_Mode);
    }

    /**
     * Returns true if we should avoid training a Tank while saving gas for critical tech.
     */
    public boolean shouldSaveGasForTankTraining(GameState gs, int totalTanks) {
        Strategy strat = gs.getStrat();
        int availGas = getAvailableGas(gs);
        boolean savingStim = shouldSaveGasForTech(
                strat.techToResearch.contains(TechType.Stim_Packs),
                gs.getPlayer().hasResearched(TechType.Stim_Packs),
                gs.getPlayer().isResearching(TechType.Stim_Packs),
                hasIdleAcademy(gs),
                hasGasIncomeOrGas(gs, TechType.Stim_Packs.gasPrice()),
                availGas,
                TechType.Stim_Packs.gasPrice());
        boolean idleShop = hasIdleMachineShop(gs);
        boolean hasFactoryReadyForShop = gs.tech.Fs.stream()
                .anyMatch(f -> f != null && f.exists() && f.isCompleted() && !f.isFlying() && f.getAddon() == null && !Util.isBuildingAddon(f));
        boolean canStartSiege = idleShop
                || (gs.tech.UBs.stream().noneMatch(u -> u.getType() == UnitType.Terran_Machine_Shop) && hasFactoryReadyForShop);
        boolean savingSiege = shouldSaveGasForTech(
                shouldConsiderSiegeModeSaving(
                        wantsSiegeMode(gs),
                        Util.getNumberCCs(),
                        idleShop),
                gs.getPlayer().hasResearched(TechType.Tank_Siege_Mode),
                gs.getPlayer().isResearching(TechType.Tank_Siege_Mode),
                canStartSiege,
                hasGasIncomeOrGas(gs, TechType.Tank_Siege_Mode.gasPrice()),
                availGas,
                TechType.Tank_Siege_Mode.gasPrice());
        boolean enemyLurkers = IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.LurkerRush
                || IntelligenceAgency.enemyHasType(UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg);
        return shouldBlockTankForCriticalTech(savingStim, savingSiege, totalTanks, enemyLurkers);
    }

    /**
     * Returns true if we should avoid spending gas on non-critical units/upgrades while saving for Stim or Siege Mode.
     */
    public boolean shouldSaveGasForCriticalTech(GameState gs) {
        Strategy strat = gs.getStrat();
        int availGas = getAvailableGas(gs);
        if (shouldSaveGasForTech(
                strat.techToResearch.contains(TechType.Stim_Packs),
                gs.getPlayer().hasResearched(TechType.Stim_Packs),
                gs.getPlayer().isResearching(TechType.Stim_Packs),
                hasIdleAcademy(gs),
                hasGasIncomeOrGas(gs, TechType.Stim_Packs.gasPrice()),
                availGas,
                TechType.Stim_Packs.gasPrice())) {
            return true;
        }
        boolean idleShop = hasIdleMachineShop(gs);
        boolean hasFactoryReadyForShop = gs.tech.Fs.stream()
                .anyMatch(f -> f != null && f.exists() && f.isCompleted() && !f.isFlying() && f.getAddon() == null && !Util.isBuildingAddon(f));
        boolean canStartSiege = idleShop
                || (gs.tech.UBs.stream().noneMatch(u -> u.getType() == UnitType.Terran_Machine_Shop) && hasFactoryReadyForShop);
        if (shouldSaveGasForTech(
                shouldConsiderSiegeModeSaving(
                        wantsSiegeMode(gs),
                        Util.getNumberCCs(),
                        idleShop),
                gs.getPlayer().hasResearched(TechType.Tank_Siege_Mode),
                gs.getPlayer().isResearching(TechType.Tank_Siege_Mode),
                canStartSiege,
                hasGasIncomeOrGas(gs, TechType.Tank_Siege_Mode.gasPrice()),
                availGas,
                TechType.Tank_Siege_Mode.gasPrice())) {
            return true;
        }
        return false;
    }

    public boolean isFactoryOpeningStrategy(String stratName) {
        return "FullMech".equals(stratName)
                || "MechGreedyFE".equals(stratName)
                || "SiegeExpand".equals(stratName)
                || "TwoFacVultureTank".equals(stratName)
                || "OneFacFE".equals(stratName)
                || "OneOneOne".equals(stratName)
                || "TwoPortWraith".equals(stratName)
                || "VultureRush".equals(stratName)
                || "JoyORush".equals(stratName)
                || "TheNitekat".equals(stratName)
                || "PlasmaWraithHell".equals(stratName)
                || stratName.contains("BioMech");
    }

    public boolean isAirOpeningStrategy(String stratName) {
        return "TwoPortWraith".equals(stratName) || "PlasmaWraithHell".equals(stratName);
    }
}
