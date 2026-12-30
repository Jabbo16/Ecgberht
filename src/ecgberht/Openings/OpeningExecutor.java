package ecgberht.Openings;

import bwapi.UnitType;

/**
 * Pure static evaluator for {@link OpeningPlan} progression, prerequisites, unit-training pauses,
 * marine caps, and rush/completion handoffs.
 */
public final class OpeningExecutor {

    private static final OpeningStep BASE_BEFORE_FACTORY = OpeningStep.step(15, UnitType.Terran_Command_Center, 2);
    /** The first tank comes this much later when the base goes before the Factory. */
    private static final int BASE_FIRST_EXTRA_FRAMES = 24 * 60;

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
                if (step.building == UnitType.Terran_Factory && baseGoesFirst(plan, snap)) return BASE_BEFORE_FACTORY;
                // The next building does not wait for a busy Barracks
                if (step.building == UnitType.Terran_Marine && !snap.canTrainMarine) continue;
                if (step.building == UnitType.Terran_Command_Center && !snap.hasAvailableExpansion
                        || step.building == UnitType.Terran_Bunker && snap.fastNexus) {
                    continue;
                }
                return step;
            }
        }
        return null;
    }

    /** A Protoss that expanded first attacks later and with more, so we expand before the Factory. */
    private static boolean baseGoesFirst(OpeningPlan plan, OpeningSnapshot snap) {
        return snap.fastNexus && hasPrerequisites(UnitType.Terran_Command_Center, snap)
                && snap.countTotal(UnitType.Terran_Command_Center) < 2
                && plan.steps.stream().anyMatch(s -> s.building == UnitType.Terran_Command_Center);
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
        // Factories make these themselves, and the next buildings wait for them
        if (!next.building.isBuilding() || next.building.isAddon()) {
            return UnitType.None;
        }
        if (!hasPrerequisites(next.building, snap)) {
            return UnitType.None;
        }
        return next.building;
    }

    /** Whether the opening still has to start this building or unit. */
    public static boolean isPending(OpeningPlan plan, OpeningSnapshot snap, UnitType type) {
        if (plan == null || snap == null || snap.underRealAttack || isOpeningComplete(plan, snap)) return false;
        return plan.steps.stream().anyMatch(s -> s.building == type && snap.countTotal(type) < s.targetCount);
    }

    /** The Marine of the next step goes before any other building. */
    public static boolean waitsForMarine(OpeningPlan plan, OpeningSnapshot snap) {
        if (plan == null || snap == null || isOpeningComplete(plan, snap)) return false;
        return findNextUnmetStep(plan, snap).building == UnitType.Terran_Marine;
    }

    /** Openings with a tank step pay for that tank and the next base before any research, unless the base has to wait for enemies. */
    public static boolean savesForTankAndBase(OpeningPlan plan, OpeningSnapshot snap) {
        return hasTankStep(plan) && (isPending(plan, snap, UnitType.Terran_Siege_Tank_Tank_Mode)
                || !snap.naturalThreatened && isPending(plan, snap, UnitType.Terran_Command_Center));
    }

    public static boolean hasTankStep(OpeningPlan plan) {
        return plan != null && plan.steps.stream().anyMatch(s -> s.building == UnitType.Terran_Siege_Tank_Tank_Mode);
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

    /** Marines and gas wait only while the base is the next thing to build. */
    public static boolean savesForFirstBase(OpeningPlan plan, OpeningSnapshot snap) {
        return findNextUnmetStep(plan, snap) == BASE_BEFORE_FACTORY;
    }

    public static boolean shouldCapMarines(OpeningPlan plan, OpeningSnapshot snap) {
        if (savesForFirstBase(plan, snap)) return true;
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
                && ((snap.underRealAttack && !snap.loneInvader) || (snap.enemyIsRushing && !snap.wallStopsRush) || snap.ccCancelCooldown);
    }

    public static boolean isOpeningComplete(OpeningPlan plan, OpeningSnapshot snap) {
        return plan == null
                || snap == null
                || snap.frameCount >= plan.maxFrame + (snap.fastNexus && hasTankStep(plan) ? BASE_FIRST_EXTRA_FRAMES : 0)
                || snap.supplyUsed >= plan.maxSupply * 2
                || findNextUnmetStep(plan, snap) == null;
    }
}
