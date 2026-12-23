package ecgberht.Openings;

import bwapi.UnitType;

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
        int requiredGas = Math.max(0, next.building.gasPrice() - 25);
        if (snap.availGas < requiredGas) {
            return false;
        }
        return snap.availMinerals < next.building.mineralPrice() + 50;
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
}
