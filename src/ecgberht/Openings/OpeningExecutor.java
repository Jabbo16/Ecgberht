package ecgberht.Openings;

import org.openbw.bwapi4j.type.UnitType;

/**
 * Pure static evaluator for {@link OpeningPlan} progression, prerequisites, unit-training pauses,
 * marine caps, and rush/completion handoffs.
 */
public final class OpeningExecutor {

    private OpeningExecutor() {
    }

    public static boolean hasPrerequisites(UnitType building, OpeningSnapshot snap) {
        if (snap == null || building == null || building == UnitType.None) {
            return false;
        }
        switch (building) {
            case Terran_Factory:
            case Terran_Bunker:
            case Terran_Academy:
                return snap.completedBarracks >= 1;
            case Terran_Starport:
            case Terran_Armory:
                return snap.completedFactories >= 1;
            case Terran_Engineering_Bay:
                return snap.completedCCs >= 1;
            case Terran_Refinery:
                return snap.freeGeysers > 0;
            case Terran_Command_Center:
                return !snap.underRealAttack
                        && !snap.enemyIsRushing
                        && !snap.naturalThreatened
                        && !snap.ccCancelCooldown
                        && snap.hasAvailableExpansion;
            case Terran_Supply_Depot:
            case Terran_Barracks:
                return true;
            default:
                return true;
        }
    }

    public static OpeningStep findNextUnmetStep(OpeningPlan plan, OpeningSnapshot snap) {
        if (plan == null || snap == null || plan.steps == null) {
            return null;
        }
        for (OpeningStep step : plan.steps) {
            if (snap.countTotal(step.building) < step.targetCount) {
                if (step.building == UnitType.Terran_Command_Center && !snap.hasAvailableExpansion) {
                    continue;
                }
                return step;
            }
        }
        return null;
    }

    public static UnitType evaluateNextBuilding(OpeningPlan plan, OpeningSnapshot snap) {
        if (plan == null || snap == null || shouldAbortOpening(plan, snap) || isOpeningComplete(plan, snap)) {
            return UnitType.None;
        }
        OpeningStep next = findNextUnmetStep(plan, snap);
        if (next == null) {
            return UnitType.None;
        }
        if (snap.supplyUsed < next.triggerSupply * 2) {
            return UnitType.None;
        }
        if (!hasPrerequisites(next.building, snap)) {
            return UnitType.None;
        }
        return next.building;
    }

    public static boolean shouldPauseTrainingForNextStep(OpeningPlan plan, OpeningSnapshot snap) {
        if (plan == null || snap == null || snap.underRealAttack || snap.enemyIsRushing || isOpeningComplete(plan, snap)) {
            return false;
        }
        OpeningStep next = findNextUnmetStep(plan, snap);
        if (next == null || !next.pauseUnitsForStep) {
            return false;
        }
        if (snap.supplyUsed < next.triggerSupply * 2) {
            return false;
        }
        if (next.building == UnitType.Terran_Command_Center
                && (snap.naturalThreatened || snap.ccCancelCooldown || !snap.hasAvailableExpansion)) {
            return false;
        }
        int requiredGas = Math.max(0, resolveGasPrice(next.building) - 25);
        if (snap.availGas < requiredGas) {
            return false;
        }
        return snap.availMinerals < resolveMineralPrice(next.building) + 50;
    }

    public static boolean shouldCapMarines(OpeningPlan plan, OpeningSnapshot snap) {
        return plan != null
                && snap != null
                && plan.marineCap > 0
                && !snap.underRealAttack
                && !snap.enemyIsRushing
                && !isOpeningComplete(plan, snap)
                && snap.marineCount >= plan.marineCap;
    }

    public static boolean shouldAbortOpening(OpeningPlan plan, OpeningSnapshot snap) {
        return plan != null
                && snap != null
                && plan.abortOnRushOrAttack
                && (snap.underRealAttack || (snap.enemyIsRushing && !snap.wallStopsRush) || snap.ccCancelCooldown);
    }

    public static boolean isOpeningComplete(OpeningPlan plan, OpeningSnapshot snap) {
        return plan == null
                || snap == null
                || snap.frameCount >= plan.maxFrame
                || snap.supplyUsed >= plan.maxSupply * 2
                || findNextUnmetStep(plan, snap) == null;
    }

    /**
     * Uses BWAPI4J's live {@link UnitType#mineralPrice()} when initialized, falling back to
     * standard Brood War building costs so pure unit tests work without loading OpenBW native.
     */
    static int resolveMineralPrice(UnitType type) {
        if (type == null || type == UnitType.None) {
            return 0;
        }
        int price = type.mineralPrice();
        if (price > 0) {
            return price;
        }
        switch (type) {
            case Terran_Command_Center:
                return 400;
            case Terran_Factory:
                return 200;
            case Terran_Barracks:
            case Terran_Starport:
            case Terran_Academy:
                return 150;
            case Terran_Engineering_Bay:
                return 125;
            case Terran_Supply_Depot:
            case Terran_Refinery:
            case Terran_Bunker:
            case Terran_Armory:
            case Terran_Science_Facility:
            case Terran_Nuclear_Silo:
                return 100;
            case Terran_Missile_Turret:
                return 75;
            case Terran_Comsat_Station:
            case Terran_Control_Tower:
            case Terran_Covert_Ops:
            case Terran_Physics_Lab:
            case Terran_Machine_Shop:
                return 50;
            default:
                return 0;
        }
    }

    /**
     * Uses BWAPI4J's live {@link UnitType#gasPrice()} when initialized, falling back to
     * standard Brood War building costs so pure unit tests work without loading OpenBW native.
     */
    static int resolveGasPrice(UnitType type) {
        if (type == null || type == UnitType.None) {
            return 0;
        }
        int price = type.gasPrice();
        if (price > 0) {
            return price;
        }
        switch (type) {
            case Terran_Science_Facility:
                return 150;
            case Terran_Factory:
            case Terran_Starport:
            case Terran_Nuclear_Silo:
                return 100;
            case Terran_Armory:
            case Terran_Comsat_Station:
            case Terran_Control_Tower:
            case Terran_Covert_Ops:
            case Terran_Physics_Lab:
            case Terran_Machine_Shop:
                return 50;
            default:
                return 0;
        }
    }
}
