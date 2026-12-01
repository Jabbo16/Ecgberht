package ecgberht.Agents;

import ecgberht.Agents.VultureDropTactics.TrainDropContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class VultureDropTacticsTest {

    private TrainDropContext readyDropCtx() {
        TrainDropContext ctx = new TrainDropContext();
        ctx.stratName = "FullMech";
        ctx.completedCCs = 2;
        ctx.availableVultures = 4;
        ctx.existingDropships = 0;
        ctx.vultureSpeedOrMinesReady = true;
        return ctx;
    }

    @Test
    void trainTrigger_trainsInMechOnTwoBasesAndNeverDelaysFirstVesselAgainstDTs() {
        TrainDropContext ctx = readyDropCtx();
        assertTrue(VultureDropTactics.shouldTrainOffensiveDropship(ctx));

        // Do not train in pure Bio or when already have a Dropship or on 1 base
        ctx.stratName = "FullBio";
        assertFalse(VultureDropTactics.shouldTrainOffensiveDropship(ctx));

        ctx = readyDropCtx();
        ctx.existingDropships = 1;
        assertFalse(VultureDropTactics.shouldTrainOffensiveDropship(ctx));

        ctx = readyDropCtx();
        ctx.completedCCs = 1;
        assertFalse(VultureDropTactics.shouldTrainOffensiveDropship(ctx));

        // Against Dark Templars with 0 Science Vessels -> prioritize Vessel first!
        ctx = readyDropCtx();
        ctx.enemyHasDarkTemplar = true;
        ctx.vesselCount = 0;
        assertFalse(VultureDropTactics.shouldTrainOffensiveDropship(ctx));
        ctx.vesselCount = 1;
        assertTrue(VultureDropTactics.shouldTrainOffensiveDropship(ctx));
    }

    @Test
    void targetScoring_prefersUndefendedWorkerBaseOverTurretedBase() {
        double openThird = VultureDropTactics.scoreDropBase(10, 0.0, 0.0, 5.0, 1800.0);
        double turretedMain = VultureDropTactics.scoreDropBase(14, 24.0, 26.0, 30.0, 1200.0);
        assertTrue(openThird > turretedMain);
        assertTrue(turretedMain < 0.0);
    }

    @Test
    void launchAndAbortDecisions_preventStalledPickupsAndSuicidalDrops() {
        assertTrue(VultureDropTactics.shouldLaunchDrop(4, 0, 0));
        assertTrue(VultureDropTactics.shouldLaunchDrop(3, 0, 0));
        assertFalse(VultureDropTactics.shouldLaunchDrop(2, 2, 24 * 3));
        assertTrue(VultureDropTactics.shouldLaunchDrop(2, 2, VultureDropTactics.PICKUP_PARTIAL_LAUNCH_FRAMES));

        assertTrue(VultureDropTactics.shouldAbortDrop(60, 0.0, true));
        assertTrue(VultureDropTactics.shouldAbortDrop(100, 24.0, true));
        assertFalse(VultureDropTactics.shouldAbortDrop(145, 10.0, true));
        assertFalse(VultureDropTactics.shouldAbortDrop(50, 24.0, false));
    }
}
