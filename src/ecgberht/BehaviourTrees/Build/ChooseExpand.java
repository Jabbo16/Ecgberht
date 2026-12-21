package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import bwem.Base;
import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Modules.MacroManager;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainAction;
import ecgberht.brain.BrainStatus;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Attacker;
import org.openbw.bwapi4j.unit.Building;
import org.openbw.bwapi4j.unit.CommandCenter;
import org.openbw.bwapi4j.unit.SiegeTank;
import org.openbw.bwapi4j.unit.Worker;

public class ChooseExpand extends BrainAction {

    private final boolean urgentOnly;

    public ChooseExpand(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseExpand(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    /**
     * Safety-gated early natural expansion check for non-FE strategies (FullMech, FullBio, BioMech).
     * Never expands early if under attack, facing a detected rush, enemies threaten the natural, or combat sim is losing.
     */
    public static boolean isSafeToTakeEarlyNatural(
            String stratName,
            int completedCCs,
            int armySize,
            int availableMinerals,
            int completedFactories,
            int completedBarracks,
            boolean underDefense,
            boolean enemyIsRushing,
            boolean enemyNearNatural,
            boolean simLosing,
            boolean hasBunkerOrTank) {
        if (completedCCs != 1 || availableMinerals < 400) return false;
        if (underDefense || enemyIsRushing || enemyNearNatural || simLosing) return false;
        if ("FullMech".equals(stratName)) {
            return completedFactories >= 1 && (hasBunkerOrTank || armySize >= 4);
        }
        if ("FullBio".equals(stratName) || "BioMech".equals(stratName)) {
            return completedBarracks >= 2 && (hasBunkerOrTank || armySize >= 6);
        }
        return false;
    }

    /**
     * Prevents getting trapped on 1 base past 06:00 after surviving an early rush or air harass
     * (when SCV count was trimmed below 16 and continuous unit production keeps minerals < 400).
     */
    public static boolean shouldForceLateNaturalExpand(
            String stratName,
            int completedCCs,
            int frameCount,
            int armySize,
            int availableMinerals,
            boolean underDefense,
            boolean enemyNearNatural,
            boolean simLosing) {
        if (completedCCs != 1 || frameCount < 24 * 60 * 6 || availableMinerals < 400) return false;
        if ("ProxyBBS".equals(stratName) || "ProxyEightRax".equals(stratName)) return false;
        if (underDefense || enemyNearNatural || simLosing) return false;
        return armySize >= 8;
    }

    /**
     * Triggers urgent saving for a natural CC when trapped on 1 base past 06:00 with a solid army
     * and safe natural so Barracks production pauses briefly to reach 400 minerals.
     */
    public static boolean shouldSaveForLateNaturalExpand(
            String stratName,
            int completedCCs,
            int frameCount,
            int armySize,
            int availableMinerals,
            boolean underDefense,
            boolean enemyIsRushing,
            boolean enemyNearNatural,
            boolean simLosing) {
        if (completedCCs != 1 || frameCount < 24 * 60 * 6 || availableMinerals < 150) return false;
        if ("ProxyBBS".equals(stratName) || "ProxyEightRax".equals(stratName)) return false;
        if (underDefense || enemyIsRushing || enemyNearNatural || simLosing) return false;
        return armySize >= 10;
    }

    public static boolean canUrgentFastExpand(
            int completedCCs,
            boolean underAttack,
            boolean enemyIsRushing,
            boolean natThreatened,
            boolean ccCancelCooldown) {
        return completedCCs == 1 && !underAttack && !enemyIsRushing && !natThreatened && !ccCancelCooldown;
    }

    /**
     * Accelerates natural expansion for FullBioFE / BioMechFE once 2 Barracks are up and
     * either 04:15 (24*255) has elapsed or a minimal 6-supply defending force exists.
     */
    public static boolean shouldFastExpandTwoRaxFE(
            String stratName,
            int completedBarracks,
            int frameCount,
            int armySize) {
        return ("FullBioFE".equals(stratName) || "BioMechFE".equals(stratName))
                && completedBarracks >= 2
                && (frameCount >= 24 * 255 || armySize >= 6);
    }

    /**
     * Breaks the 2-base mineral-floating / dry-gas deadlock (e.g. 42 SCVs banking >800m with
     * depleted gas) by taking a 3rd+ Command Center for fresh gas and mineral income.
     */
    public static boolean shouldExpandOnMineralSurplusAndLowGas(
            int completedCCs,
            int availMinerals,
            int availGas,
            boolean underAttack,
            int armySize) {
        return completedCCs >= 2
                && !underAttack
                && ((availMinerals >= 800 && availGas <= 120 && armySize >= 6) || availMinerals >= 1000);
    }

    /**
     * Delays FullMech's natural expansion until Siege Tank + Siege Mode are ready,
     * unless safeEarlyNat holds, a natural CC was already cancelled/lost, or 06:00 has passed.
     */
    public static boolean shouldDelayFullMechExpandForSiege(
            String stratName,
            boolean safeEarlyNat,
            boolean hasSiegeTank,
            boolean hasResearchedSiege,
            boolean firstExpand,
            int lastCancelledCCFrame,
            int frameCount) {
        if (!"FullMech".equals(stratName) || safeEarlyNat || !firstExpand) {
            return false;
        }
        if (lastCancelledCCFrame > 0 || frameCount >= 24 * 60 * 6) {
            return false;
        }
        return !hasSiegeTank || !hasResearchedSiege;
    }

    private boolean isNaturalThreatened() {
        if (gameState.naturalArea == null || gameState.bwem == null || gameState.bwem.getMap() == null) {
            return false;
        }
        Base natBase = gameState.BLs.size() > 1 ? gameState.BLs.get(1) : null;
        for (UnitInfo e : gameState.unitStorage.getEnemyUnits().values()) {
            if (e == null || e.lastPosition == null || e.unitType == null || !e.lastPositionValid) continue;
            if (e.unitType.isWorker() || e.unitType == UnitType.Zerg_Overlord) continue;
            if (!e.unitType.isBuilding() && !(e.unit instanceof Attacker)) continue;
            if (gameState.frameCount - e.lastVisibleFrame > 24 * 15) continue;
            bwem.Area eArea = e.lastTileposition != null && gameState.getGame().getBWMap().isValidPosition(e.lastTileposition)
                    ? gameState.bwem.getMap().getArea(e.lastTileposition) : null;
            if (gameState.naturalArea.equals(eArea)) return true;
            if (natBase != null && e.lastPosition.getDistance(natBase.getCenter()) <= 384) return true;
        }
        return false;
    }

    @Override
    public BrainStatus execute() {
        try {
            String strat = gameState.getStrat().name;
            if (strat.equals("ProxyBBS") || strat.equals("ProxyEightRax")
                    || ((strat.equals("JoyORush") || strat.equals("TheNitekat")) && gameState.getCash().first <= 550)) {
                return BrainStatus.FAILURE;
            }
            for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                if (w.first == UnitType.Terran_Command_Center) return BrainStatus.FAILURE;
            }
            for (Building w : gameState.eco.workerTask.values()) {
                if (w instanceof CommandCenter) return BrainStatus.FAILURE;
            }
            if (strat.equals("PlasmaWraithHell") && Util.countUnitTypeSelf(UnitType.Terran_Command_Center) > 2) {
                return BrainStatus.FAILURE;
            }

            MacroManager.MacroContext ctx = gameState.macro.buildContext(gameState);
            boolean hasTankOrBunker = !gameState.tech.DBs.isEmpty()
                    || gameState.mil.myArmy.stream().anyMatch(u -> u.unit instanceof SiegeTank);
            boolean simLosing = gameState.sqManager != null
                    && gameState.sqManager.squads.values().stream().anyMatch(s -> s != null && s.status == ecgberht.Squad.Status.REGROUP);
            boolean natThreatened = isNaturalThreatened();
            boolean safeEarlyNat = isSafeToTakeEarlyNatural(
                    strat,
                    gameState.CCs.size(),
                    gameState.getArmySize(),
                    ctx.availMinerals,
                    gameState.tech.Fs.size(),
                    gameState.tech.MBs.size(),
                    ctx.underAttack,
                    ctx.enemyIsRushing || IntelligenceAgency.enemyIsRushing(),
                    natThreatened,
                    simLosing,
                    hasTankOrBunker);

            boolean hasSiegeTank = gameState.mil.myArmy.stream().anyMatch(u -> u.unit instanceof SiegeTank);
            boolean hasResearchedSiege = gameState.getPlayer().hasResearched(TechType.Tank_Siege_Mode);
            if (shouldDelayFullMechExpandForSiege(
                    strat,
                    safeEarlyNat,
                    hasSiegeTank,
                    hasResearchedSiege,
                    gameState.firstExpand,
                    gameState.lastCancelledCCFrame,
                    gameState.frameCount)) {
                return BrainStatus.FAILURE;
            }

            boolean lateNaturalSave = shouldSaveForLateNaturalExpand(
                    strat,
                    gameState.CCs.size(),
                    gameState.frameCount,
                    gameState.getArmySize(),
                    ctx.availMinerals,
                    ctx.underAttack,
                    ctx.enemyIsRushing || IntelligenceAgency.enemyIsRushing(),
                    natThreatened,
                    simLosing);
            boolean isUrgentFastExpand = canUrgentFastExpand(
                    gameState.CCs.size(),
                    ctx.underAttack,
                    ctx.enemyIsRushing || IntelligenceAgency.enemyIsRushing(),
                    natThreatened,
                    gameState.frameCount - gameState.lastCancelledCCFrame < 24 * 60) && (
                    gameState.iReallyWantToExpand
                            || lateNaturalSave
                            || (strat.equals("14CC") && gameState.supplyMan.getSupplyUsed() >= 28)
                            || ((strat.equals("BioGreedyFE") || strat.equals("MechGreedyFE")
                            || strat.equals("BioMechGreedyFE") || strat.equals("PlasmaWraithHell"))
                            && !gameState.tech.MBs.isEmpty())
                            || shouldFastExpandTwoRaxFE(
                            strat, gameState.tech.MBs.size(), gameState.frameCount, gameState.getArmySize())
            );
            if (urgentOnly) {
                if (isUrgentFastExpand) {
                    gameState.chosenToBuild = UnitType.Terran_Command_Center;
                    return BrainStatus.SUCCESS;
                }
                return BrainStatus.FAILURE;
            }
            boolean lateNaturalExpand = shouldForceLateNaturalExpand(
                    strat,
                    gameState.CCs.size(),
                    gameState.frameCount,
                    gameState.getArmySize(),
                    ctx.availMinerals,
                    ctx.underAttack,
                    natThreatened,
                    simLosing);
            boolean surplusOrDryGasExpand = shouldExpandOnMineralSurplusAndLowGas(
                    gameState.CCs.size(),
                    ctx.availMinerals,
                    ctx.availGas,
                    ctx.underAttack,
                    gameState.getArmySize());
            if (isUrgentFastExpand || safeEarlyNat || lateNaturalExpand || surplusOrDryGasExpand) {
                gameState.chosenToBuild = UnitType.Terran_Command_Center;
                return BrainStatus.SUCCESS;
            }
            int effectiveArmyReq = gameState.macro.effectiveArmyForExpand(ctx, gameState.getStrat().armyForExpand);
            if (ctx.posture == MacroManager.MacroPosture.EMERGENCY_DEFENSE && ctx.availMinerals < 650) {
                return BrainStatus.FAILURE;
            }
            if (gameState.iReallyWantToExpand || (ctx.availMinerals >= 550 && gameState.getArmySize() >= effectiveArmyReq)) {
                gameState.chosenToBuild = UnitType.Terran_Command_Center;
                return BrainStatus.SUCCESS;
            }
            int workers = gameState.workerIdle.size();
            for (Integer wt : gameState.eco.mineralsAssigned.values()) workers += wt;
            if (gameState.eco.mineralsAssigned.size() * 2 <= workers - 1 &&
                    gameState.getArmySize() >= effectiveArmyReq) {
                gameState.chosenToBuild = UnitType.Terran_Command_Center;
                return BrainStatus.SUCCESS;
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}
