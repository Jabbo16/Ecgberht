package ecgberht.Openings;

import org.openbw.bwapi4j.type.UnitType;

/**
 * Immutable step in a structured Brood War opening build order.
 */
public final class OpeningStep {

    /**
     * Human supply threshold at which this building should be started (e.g. 9, 11, 15).
     */
    public final int triggerSupply;

    /**
     * Target building type for this step.
     */
    public final UnitType building;

    /**
     * Target total count of this building type (including completed, in-progress, and queued).
     */
    public final int targetCount;

    /**
     * Whether worker/unit training should pause slightly early to bank minerals for this step.
     */
    public final boolean pauseUnitsForStep;

    public OpeningStep(int triggerSupply, UnitType building, int targetCount, boolean pauseUnitsForStep) {
        if (building == null) {
            throw new IllegalArgumentException("building must not be null");
        }
        if (triggerSupply < 0) {
            throw new IllegalArgumentException("triggerSupply must be >= 0, got " + triggerSupply);
        }
        if (targetCount < 1) {
            throw new IllegalArgumentException("targetCount must be >= 1, got " + targetCount);
        }
        this.triggerSupply = triggerSupply;
        this.building = building;
        this.targetCount = targetCount;
        this.pauseUnitsForStep = pauseUnitsForStep;
    }

    public static OpeningStep step(int supply, UnitType building, int targetCount) {
        return new OpeningStep(supply, building, targetCount, false);
    }

    public static OpeningStep stepPause(int supply, UnitType building, int targetCount) {
        return new OpeningStep(supply, building, targetCount, true);
    }

    @Override
    public String toString() {
        return triggerSupply + " " + building + " #" + targetCount + (pauseUnitsForStep ? " (pause)" : "");
    }
}
