package ecgberht.brain;

import ecgberht.Modules.EconomyManager;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

public class BrainTreeTest {

    @Test
    void sequence_stopsOnFirstFailure() {
        List<String> executed = new ArrayList<>();
        BrainSequence seq = new BrainSequence("Seq",
                new BrainActionLambda("A", () -> { executed.add("A"); return BrainStatus.SUCCESS; }),
                new BrainActionLambda("B", () -> { executed.add("B"); return BrainStatus.FAILURE; }),
                new BrainActionLambda("C", () -> { executed.add("C"); return BrainStatus.SUCCESS; })
        );
        assertEquals(BrainStatus.FAILURE, seq.evaluate());
        assertEquals(Arrays.asList("A", "B"), executed);
    }

    @Test
    void selector_returnsFirstSuccessAndSkipsFallbackOnUncheckedSuccess() {
        List<String> executed = new ArrayList<>();
        BrainSelector sel = new BrainSelector("Sel",
                new BrainActionLambda("MedicFailNoGas", () -> { executed.add("Medic"); return BrainStatus.FAILURE; }),
                new BrainActionLambda("MarineAffordable", () -> { executed.add("Marine"); return BrainStatus.SUCCESS; }),
                new BrainActionLambda("Unused", () -> { executed.add("Unused"); return BrainStatus.SUCCESS; })
        );
        assertEquals(BrainStatus.SUCCESS, sel.evaluate());
        assertEquals(Arrays.asList("Medic", "Marine"), executed);
    }

    @Test
    void inverterAndSucceederAndCondition_workAsExpected() {
        BrainCondition trueCond = new BrainCondition("True", () -> true);
        BrainCondition falseCond = new BrainCondition("False", () -> false);

        assertEquals(BrainStatus.SUCCESS, trueCond.evaluate());
        assertEquals(BrainStatus.FAILURE, falseCond.evaluate());
        assertEquals(BrainStatus.FAILURE, new BrainInverter("InvT", trueCond).evaluate());
        assertEquals(BrainStatus.SUCCESS, new BrainInverter("InvF", falseCond).evaluate());
        assertEquals(BrainStatus.SUCCESS, new BrainSucceeder("SuccF", falseCond).evaluate());
    }

    @Test
    void parallel_isolatesExceptionsSoSubsequentTreesStillRun() {
        AtomicBoolean trainRan = new AtomicBoolean(false);
        BrainParallel parallel = new BrainParallel("MainLoop", 0,
                new BrainActionLambda("FaultyTree", () -> { throw new RuntimeException("simulated error"); }),
                new BrainActionLambda("TrainTree", () -> { trainRan.set(true); return BrainStatus.SUCCESS; })
        );
        assertEquals(BrainStatus.SUCCESS, parallel.evaluate());
        assertTrue(trainRan.get(), "Train tree must still execute if an earlier tree throws");
    }

    @Test
    void twoTierMacroLoop_trainsUnitsBeforeDuplicateBuildingsWithSharedIntraFrameBudget() {
        EconomyManager eco = new EconomyManager();
        final int[] rawMinerals = {160};
        final boolean[] urgentNeeded = {false};
        final boolean[] pendingUrgent = {false};
        AtomicInteger unitsTrained = new AtomicInteger(0);
        AtomicInteger duplicateRaxBuilt = new AtomicInteger(0);

        BrainActionLambda preFrame = new BrainActionLambda("PreFrame", () -> {
            eco.resetFrameSpend();
            pendingUrgent[0] = false;
            return BrainStatus.SUCCESS;
        });

        BrainActionLambda urgentBuild = new BrainActionLambda("UrgentBuild", () -> {
            if (!urgentNeeded[0]) return BrainStatus.FAILURE;
            int avail = rawMinerals[0] - eco.deltaCash.first - eco.frameSpentMinerals;
            if (avail >= 100) {
                eco.deltaCash.first += 100;
                return BrainStatus.SUCCESS;
            }
            pendingUrgent[0] = true;
            return BrainStatus.FAILURE;
        });

        BrainActionLambda trainUnit = new BrainActionLambda("TrainUnit", () -> {
            int avail = rawMinerals[0] - eco.deltaCash.first - eco.frameSpentMinerals;
            if (avail >= 50) {
                eco.recordFrameSpend(50, 0);
                unitsTrained.incrementAndGet();
                return BrainStatus.SUCCESS;
            }
            return BrainStatus.FAILURE;
        });

        BrainSequence macroBuild = new BrainSequence("MacroBuild",
                new BrainCondition("NoPendingUrgent", () -> !pendingUrgent[0]),
                new BrainActionLambda("DuplicateRax", () -> {
                    int avail = rawMinerals[0] - eco.deltaCash.first - eco.frameSpentMinerals;
                    if (avail >= 150) {
                        eco.deltaCash.first += 150;
                        duplicateRaxBuilt.incrementAndGet();
                        return BrainStatus.SUCCESS;
                    }
                    return BrainStatus.FAILURE;
                })
        );

        BrainTree mainTree = new BrainTree("Test Main AI Tree");
        mainTree.addSubNode(new BrainParallel("Loop", 0, preFrame, urgentBuild, trainUnit, macroBuild));

        // Frame 1: 160m, no urgent building -> trains Marine (50m) leaving 110m -> duplicate Rax (150m) yields!
        mainTree.executeTree();
        assertEquals(1, unitsTrained.get());
        assertEquals(0, duplicateRaxBuilt.get());

        // Frame 2: 210m, no urgent building -> trains Marine (50m) leaving 160m -> NOW duplicate Rax (150m) can build!
        rawMinerals[0] = 210;
        mainTree.executeTree();
        assertEquals(2, unitsTrained.get());
        assertEquals(1, duplicateRaxBuilt.get());

        // Frame 3: Urgent Supply Depot needed with 80m -> pendingUrgent blocks macroBuild!
        eco.deltaCash.first = 0;
        rawMinerals[0] = 80;
        urgentNeeded[0] = true;
        mainTree.executeTree();
        assertEquals(3, unitsTrained.get());
        assertEquals(1, duplicateRaxBuilt.get());
    }
}
