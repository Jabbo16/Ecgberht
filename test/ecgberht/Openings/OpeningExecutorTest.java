package ecgberht.Openings;

import ecgberht.BehaviourTrees.Build.ChooseBunker;
import org.junit.jupiter.api.Test;
import bwapi.UnitType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class OpeningExecutorTest {

    private OpeningSnapshot baseSnap() {
        OpeningSnapshot s = new OpeningSnapshot();
        s.frameCount = 24 * 60;
        s.supplyUsed = 18; // 9 human supply
        s.availMinerals = 100;
        s.availGas = 0;
        s.marineCount = 0;
        s.totalCounts.put(UnitType.Terran_Command_Center, 1);
        s.completedCCs = 1;
        s.completedBarracks = 0;
        s.completedFactories = 0;
        s.completedStarports = 0;
        s.freeGeysers = 1;
        s.hasAvailableExpansion = true;
        return s;
    }

    @Test
    void openingStep_validatesArgumentsAndFactories() {
        OpeningStep normal = OpeningStep.step(9, UnitType.Terran_Supply_Depot, 1);
        assertEquals(9, normal.triggerSupply);
        assertEquals(UnitType.Terran_Supply_Depot, normal.building);
        assertEquals(1, normal.targetCount);
        assertFalse(normal.pauseUnitsForStep);

        OpeningStep paused = OpeningStep.stepPause(15, UnitType.Terran_Command_Center, 2);
        assertTrue(paused.pauseUnitsForStep);

        assertThrows(IllegalArgumentException.class, () -> new OpeningStep(9, null, 1, false));
        assertThrows(IllegalArgumentException.class, () -> new OpeningStep(-1, UnitType.Terran_Barracks, 1, false));
        assertThrows(IllegalArgumentException.class, () -> new OpeningStep(9, UnitType.Terran_Barracks, 0, false));
    }

    @Test
    void openingPlan_wrapsStepsUnmodifiably() {
        List<OpeningStep> mutable = new ArrayList<>();
        mutable.add(OpeningStep.step(9, UnitType.Terran_Supply_Depot, 1));
        OpeningPlan plan = new OpeningPlan("TestPlan", mutable, 24 * 180, 30, 0, false, null);

        mutable.add(OpeningStep.step(11, UnitType.Terran_Barracks, 1));
        assertEquals(1, plan.steps.size());
        assertThrows(UnsupportedOperationException.class,
                () -> plan.steps.add(OpeningStep.step(15, UnitType.Terran_Bunker, 1)));
    }

    @Test
    void openingBook_allPlansHaveValidInvariantsAndExpectedIdsAndMidgameTargets() {
        List<OpeningPlan> plans = OpeningBook.allOpenings();
        assertEquals(9, plans.size());

        for (OpeningPlan plan : plans) {
            assertNotNull(plan.openingId);
            assertFalse(plan.steps.isEmpty(), plan.openingId + " must have steps");
            assertTrue(plan.maxFrame > 0, plan.openingId + " maxFrame must be > 0");
            assertTrue(plan.maxSupply > 0, plan.openingId + " maxSupply must be > 0");

            int prevSupply = 0;
            for (OpeningStep step : plan.steps) {
                assertNotNull(step.building);
                assertTrue(step.triggerSupply >= prevSupply,
                        plan.openingId + " step " + step + " has decreasing triggerSupply");
                assertTrue(step.targetCount >= 1,
                        plan.openingId + " step " + step + " must have targetCount >= 1");
                prevSupply = step.triggerSupply;
            }
        }

        assertEquals("OneRaxFE", OpeningBook.oneRaxFE().openingId);
        assertEquals("BioGreedyFE", OpeningBook.oneRaxFE().defaultMidgameTarget);

        assertEquals("TwoRaxAcademy", OpeningBook.twoRaxAcademy().openingId);
        assertEquals("FullBioFE", OpeningBook.twoRaxAcademy().defaultMidgameTarget);

        assertEquals("BioMechFE", OpeningBook.bioMechFE().openingId);
        assertEquals("BioMechFE", OpeningBook.bioMechFE().defaultMidgameTarget);

        assertEquals("TwoPortWraith", OpeningBook.twoPortWraith().openingId);
        assertNull(OpeningBook.twoPortWraith().defaultMidgameTarget);

        assertEquals("SiegeExpand", OpeningBook.siegeExpand().openingId);
        assertEquals("FullMech", OpeningBook.siegeExpand().defaultMidgameTarget);

        assertEquals("TwoFacVultureTank", OpeningBook.twoFacVultureTank().openingId);
        assertEquals("FullMech", OpeningBook.twoFacVultureTank().defaultMidgameTarget);

        assertEquals("OneFacFE", OpeningBook.oneFacFE().openingId);
        assertEquals("FullMech", OpeningBook.oneFacFE().defaultMidgameTarget);

        assertEquals("OneOneOne", OpeningBook.oneOneOne().openingId);
        assertEquals("FullMech", OpeningBook.oneOneOne().defaultMidgameTarget);

        assertEquals("14CC", OpeningBook.fastCC().openingId);
        assertNull(OpeningBook.fastCC().defaultMidgameTarget);
    }

    @Test
    void hasPrerequisites_checksAllTerranBuildingsAndNullSafety() {
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Supply_Depot, null));
        OpeningSnapshot s = baseSnap();
        assertFalse(OpeningExecutor.hasPrerequisites(null, s));
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.None, s));

        // Always allowed
        assertTrue(OpeningExecutor.hasPrerequisites(UnitType.Terran_Supply_Depot, s));
        assertTrue(OpeningExecutor.hasPrerequisites(UnitType.Terran_Barracks, s));
        assertTrue(OpeningExecutor.hasPrerequisites(UnitType.Terran_Missile_Turret, s));

        // Engineering Bay needs completed CC
        assertTrue(OpeningExecutor.hasPrerequisites(UnitType.Terran_Engineering_Bay, s));
        s.completedCCs = 0;
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Engineering_Bay, s));
        s.completedCCs = 1;

        // Refinery needs free geyser
        assertTrue(OpeningExecutor.hasPrerequisites(UnitType.Terran_Refinery, s));
        s.freeGeysers = 0;
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Refinery, s));
        s.freeGeysers = 1;

        // Factory, Bunker, Academy need completed Barracks
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Factory, s));
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Bunker, s));
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Academy, s));
        s.completedBarracks = 1;
        assertTrue(OpeningExecutor.hasPrerequisites(UnitType.Terran_Factory, s));
        assertTrue(OpeningExecutor.hasPrerequisites(UnitType.Terran_Bunker, s));
        assertTrue(OpeningExecutor.hasPrerequisites(UnitType.Terran_Academy, s));

        // Starport, Armory need completed Factory
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Starport, s));
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Armory, s));
        s.completedFactories = 1;
        assertTrue(OpeningExecutor.hasPrerequisites(UnitType.Terran_Starport, s));
        assertTrue(OpeningExecutor.hasPrerequisites(UnitType.Terran_Armory, s));

        // Command Center requires safety flags and available expansion
        assertTrue(OpeningExecutor.hasPrerequisites(UnitType.Terran_Command_Center, s));
        s.underRealAttack = true;
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Command_Center, s));
        s.underRealAttack = false;
        s.enemyIsRushing = true;
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Command_Center, s));
        s.enemyIsRushing = false;
        s.naturalThreatened = true;
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Command_Center, s));
        s.naturalThreatened = false;
        s.ccCancelCooldown = true;
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Command_Center, s));
        s.ccCancelCooldown = false;
        s.hasAvailableExpansion = false;
        assertFalse(OpeningExecutor.hasPrerequisites(UnitType.Terran_Command_Center, s));
    }

    @Test
    void findNextUnmetStep_progressesAndSkipsCCOnlyWhenNoExpansionAvailable() {
        OpeningPlan plan = OpeningBook.oneRaxFE();
        OpeningSnapshot s = baseSnap();

        assertNull(OpeningExecutor.findNextUnmetStep(null, s));
        assertNull(OpeningExecutor.findNextUnmetStep(plan, null));

        // Step 1: 9 Depot
        OpeningStep step1 = OpeningExecutor.findNextUnmetStep(plan, s);
        assertNotNull(step1);
        assertEquals(UnitType.Terran_Supply_Depot, step1.building);
        assertEquals(1, step1.targetCount);

        // Step 2: 11 Rax
        s.totalCounts.put(UnitType.Terran_Supply_Depot, 1);
        OpeningStep step2 = OpeningExecutor.findNextUnmetStep(plan, s);
        assertNotNull(step2);
        assertEquals(UnitType.Terran_Barracks, step2.building);

        // An idle Barracks trains the first Marine before the CC, and a busy one does not delay the CC
        s.totalCounts.put(UnitType.Terran_Barracks, 1);
        s.canTrainMarine = true;
        assertTrue(OpeningExecutor.waitsForMarine(plan, s));
        s.canTrainMarine = false;
        assertFalse(OpeningExecutor.waitsForMarine(plan, s));

        // Step 3: 15 CC #2 -> if naturalThreatened but expansion exists, do NOT skip CC
        s.naturalThreatened = true;
        OpeningStep step3 = OpeningExecutor.findNextUnmetStep(plan, s);
        assertNotNull(step3);
        assertEquals(UnitType.Terran_Command_Center, step3.building);

        // If no expansion available, skip CC #2 and advance to 15 Depot #2
        s.naturalThreatened = false;
        s.hasAvailableExpansion = false;
        OpeningStep skippedCC = OpeningExecutor.findNextUnmetStep(plan, s);
        assertNotNull(skippedCC);
        assertEquals(UnitType.Terran_Supply_Depot, skippedCC.building);
        assertEquals(2, skippedCC.targetCount);

        // All steps met -> null
        s.totalCounts.put(UnitType.Terran_Supply_Depot, 2);
        s.totalCounts.put(UnitType.Terran_Bunker, 1);
        s.totalCounts.put(UnitType.Terran_Refinery, 1);
        s.totalCounts.put(UnitType.Terran_Barracks, 3);
        s.totalCounts.put(UnitType.Terran_Academy, 1);
        s.totalCounts.put(UnitType.Terran_Engineering_Bay, 1);
        assertNull(OpeningExecutor.findNextUnmetStep(plan, s));
    }

    @Test
    void evaluateNextBuilding_respectsDoubledSupplyPrerequisitesAbortAndCompletion() {
        OpeningPlan plan = OpeningBook.oneFacFE();
        OpeningSnapshot s = baseSnap();

        // 8.5 human supply (17) -> below 9 Depot (18)
        s.supplyUsed = 17;
        assertEquals(UnitType.None, OpeningExecutor.evaluateNextBuilding(plan, s));

        // 9 human supply (18) -> Depot #1
        s.supplyUsed = 18;
        assertEquals(UnitType.Terran_Supply_Depot, OpeningExecutor.evaluateNextBuilding(plan, s));

        // Advance to Factory step at 16 supply (32), Barracks in progress but NOT completed
        s.totalCounts.put(UnitType.Terran_Supply_Depot, 2);
        s.totalCounts.put(UnitType.Terran_Barracks, 1);
        s.totalCounts.put(UnitType.Terran_Refinery, 1);
        s.completedBarracks = 0;
        s.supplyUsed = 32;
        assertEquals(UnitType.None, OpeningExecutor.evaluateNextBuilding(plan, s));

        // Once Barracks completes -> Factory
        s.completedBarracks = 1;
        assertEquals(UnitType.Terran_Factory, OpeningExecutor.evaluateNextBuilding(plan, s));

        // Abort on rush when abortOnRushOrAttack=true -> None
        s.enemyIsRushing = true;
        assertEquals(UnitType.None, OpeningExecutor.evaluateNextBuilding(plan, s));
        s.enemyIsRushing = false;

        // Complete by maxSupply -> None
        s.supplyUsed = plan.maxSupply * 2;
        assertEquals(UnitType.None, OpeningExecutor.evaluateNextBuilding(plan, s));
    }

    @Test
    void shouldPauseTrainingForNextStep_handlesSupplyGasMineralsCCSafetyAndDefense() {
        OpeningPlan plan = OpeningBook.oneFacFE();
        OpeningSnapshot s = baseSnap();

        // First step is 9 Depot (pause=false) -> false
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));

        // Advance to 16 Factory (pause=true, 200M / 100G -> gas guard >= 75, mineral threshold < 250)
        s.totalCounts.put(UnitType.Terran_Supply_Depot, 2);
        s.totalCounts.put(UnitType.Terran_Barracks, 1);
        s.totalCounts.put(UnitType.Terran_Refinery, 1);
        s.completedBarracks = 1;
        s.availMinerals = 180;
        s.availGas = 80;

        // Below 16 * 2 = 32 (including (16 - 1) * 2 = 30) -> false so SCV training is never frozen early
        s.supplyUsed = 30;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));

        // At 32 supply (16 * 2) with enough gas (80 >= 75) and low minerals (180 < 250) -> true
        s.supplyUsed = 32;
        assertTrue(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));

        // Gas not ready (74 < 75) -> false (keep training SCVs while mining gas)
        s.availGas = 74;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));
        s.availGas = 80;

        // Already have enough minerals + 50 buffer (250) -> false
        s.availMinerals = 250;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));
        s.availMinerals = 180;

        // Under attack / rushing -> false
        s.underRealAttack = true;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));
        s.underRealAttack = false;
        s.enemyIsRushing = true;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));
        s.enemyIsRushing = false;

        // Next step: 20 CC #2 (pause=true, 400M / 0G -> pause when supply >= 40 and minerals < 450)
        s.totalCounts.put(UnitType.Terran_Factory, 1);
        s.availGas = 0;
        s.availMinerals = 449;
        s.supplyUsed = 38;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));
        s.supplyUsed = 40;
        assertTrue(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));

        s.availMinerals = 450;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));
        s.availMinerals = 350;

        // CC safety flags block pausing
        s.naturalThreatened = true;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));
        s.naturalThreatened = false;

        s.ccCancelCooldown = true;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));
        s.ccCancelCooldown = false;

        // When !hasAvailableExpansion, CC step is skipped so Depot #3 (pause=false) is next -> false
        s.hasAvailableExpansion = false;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));

        // Check Starport gas readiness (150M / 100G)
        OpeningPlan wraith = OpeningBook.twoPortWraith();
        OpeningSnapshot ws = baseSnap();
        ws.totalCounts.put(UnitType.Terran_Supply_Depot, 2);
        ws.totalCounts.put(UnitType.Terran_Barracks, 1);
        ws.totalCounts.put(UnitType.Terran_Refinery, 1);
        ws.totalCounts.put(UnitType.Terran_Factory, 1);
        ws.supplyUsed = 38; // (20 - 1) * 2 -> false
        ws.availMinerals = 199;
        ws.availGas = 75;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(wraith, ws));
        ws.supplyUsed = 40; // 20 * 2 -> true
        assertTrue(OpeningExecutor.shouldPauseTrainingForNextStep(wraith, ws));
        ws.availMinerals = 200;
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(wraith, ws));
    }

    @Test
    void siegeExpand_takesTheFirstTankThenTheBaseThenSiegeMode() {
        OpeningPlan plan = OpeningBook.siegeExpand();
        OpeningSnapshot s = baseSnap();
        s.supplyUsed = 44;
        s.availMinerals = 300;
        s.availGas = 200;
        s.completedBarracks = 1;
        s.completedFactories = 1;
        s.totalCounts.put(UnitType.Terran_Supply_Depot, 2);
        s.totalCounts.put(UnitType.Terran_Barracks, 1);
        s.totalCounts.put(UnitType.Terran_Refinery, 1);
        s.totalCounts.put(UnitType.Terran_Factory, 1);

        // The Factory makes the Machine Shop and the tank, so SCVs build nothing and training goes on
        assertEquals(UnitType.None, OpeningExecutor.evaluateNextBuilding(plan, s));
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));
        assertTrue(OpeningExecutor.isPending(plan, s, UnitType.Terran_Siege_Tank_Tank_Mode));

        // A Protoss that expanded first needs no Bunker
        s.totalCounts.put(UnitType.Terran_Machine_Shop, 1);
        assertEquals(UnitType.Terran_Bunker, OpeningExecutor.evaluateNextBuilding(plan, s));
        s.fastNexus = true;
        assertEquals(UnitType.None, OpeningExecutor.evaluateNextBuilding(plan, s));

        s.totalCounts.put(UnitType.Terran_Siege_Tank_Tank_Mode, 1);
        assertFalse(OpeningExecutor.isPending(plan, s, UnitType.Terran_Siege_Tank_Tank_Mode));
        assertTrue(OpeningExecutor.savesForTankAndBase(plan, s));
        s.naturalThreatened = true;
        assertFalse(OpeningExecutor.savesForTankAndBase(plan, s));
        s.naturalThreatened = false;
        assertEquals(UnitType.Terran_Command_Center, OpeningExecutor.evaluateNextBuilding(plan, s));
        assertTrue(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));

        s.totalCounts.put(UnitType.Terran_Command_Center, 2);
        assertFalse(OpeningExecutor.savesForTankAndBase(plan, s));

        // An attack ends the opening, so nothing waits for the tank any more
        s.totalCounts.put(UnitType.Terran_Siege_Tank_Tank_Mode, 0);
        s.underRealAttack = true;
        assertFalse(OpeningExecutor.isPending(plan, s, UnitType.Terran_Siege_Tank_Tank_Mode));
        s.underRealAttack = false;
        s.totalCounts.put(UnitType.Terran_Command_Center, 1);
        assertTrue(OpeningExecutor.savesForTankAndBase(plan, s));
        assertTrue(OpeningExecutor.isPending(OpeningBook.oneFacFE(), s, UnitType.Terran_Siege_Tank_Tank_Mode));
        assertFalse(OpeningExecutor.savesForTankAndBase(OpeningBook.oneRaxFE(), s));
    }

    @Test
    void siegeExpand_expandsBeforeTheFactoryAgainstAFastNexus() {
        OpeningPlan plan = OpeningBook.siegeExpand();
        OpeningSnapshot s = baseSnap();
        s.supplyUsed = 32;
        s.availMinerals = 300;
        s.availGas = 100;
        s.completedBarracks = 1;
        s.totalCounts.put(UnitType.Terran_Supply_Depot, 2);
        s.totalCounts.put(UnitType.Terran_Barracks, 1);
        s.totalCounts.put(UnitType.Terran_Refinery, 1);
        assertEquals(UnitType.Terran_Factory, OpeningExecutor.evaluateNextBuilding(plan, s));

        s.fastNexus = true;
        assertEquals(UnitType.Terran_Command_Center, OpeningExecutor.evaluateNextBuilding(plan, s));
        // SCVs go on while Marines wait, and the opening lasts until the first tank
        assertFalse(OpeningExecutor.shouldPauseTrainingForNextStep(plan, s));
        assertTrue(OpeningExecutor.shouldCapMarines(plan, s));
        s.frameCount = plan.maxFrame;
        assertFalse(OpeningExecutor.isOpeningComplete(plan, s));
        s.fastNexus = false;
        assertTrue(OpeningExecutor.isOpeningComplete(plan, s));
        s.fastNexus = true;
        s.frameCount = 0;
        s.totalCounts.put(UnitType.Terran_Factory, 1);
        assertFalse(OpeningExecutor.shouldCapMarines(plan, s));
        s.totalCounts.put(UnitType.Terran_Factory, 0);

        // This opening goes on during an attack, which stops only the base
        OpeningPlan twoFac = OpeningBook.twoFacVultureTank();
        assertEquals(UnitType.Terran_Command_Center, OpeningExecutor.evaluateNextBuilding(twoFac, s));
        s.underRealAttack = true;
        assertEquals(UnitType.Terran_Factory, OpeningExecutor.evaluateNextBuilding(twoFac, s));
        s.underRealAttack = false;
        s.enemyIsRushing = true;
        assertEquals(UnitType.Terran_Factory, OpeningExecutor.evaluateNextBuilding(twoFac, s));
        s.enemyIsRushing = false;

        s.totalCounts.put(UnitType.Terran_Command_Center, 2);
        assertEquals(UnitType.Terran_Factory, OpeningExecutor.evaluateNextBuilding(plan, s));
    }

    @Test
    void shouldCapMarines_shouldAbortOpening_andIsOpeningComplete() {
        OpeningPlan bio = OpeningBook.oneRaxFE(); // marineCap=0, abortOnRushOrAttack=true
        OpeningPlan mech = OpeningBook.siegeExpand(); // marineCap=4, abortOnRushOrAttack=true
        OpeningPlan twoFac = OpeningBook.twoFacVultureTank(); // marineCap=3, abortOnRushOrAttack=false

        OpeningSnapshot s = baseSnap();
        s.marineCount = 4;

        // Bio uncapped
        assertFalse(OpeningExecutor.shouldCapMarines(bio, s));

        // Mech capped at 4 unless defending or complete
        assertTrue(OpeningExecutor.shouldCapMarines(mech, s));
        s.marineCount = 3;
        assertFalse(OpeningExecutor.shouldCapMarines(mech, s));
        s.marineCount = 5;
        s.underRealAttack = true;
        assertFalse(OpeningExecutor.shouldCapMarines(mech, s));
        s.underRealAttack = false;
        s.enemyIsRushing = true;
        assertFalse(OpeningExecutor.shouldCapMarines(mech, s));
        s.enemyIsRushing = false;
        s.frameCount = mech.maxFrame;
        assertFalse(OpeningExecutor.shouldCapMarines(mech, s));

        // Abort checks
        s = baseSnap();
        assertFalse(OpeningExecutor.shouldAbortOpening(bio, s));
        s.underRealAttack = true;
        assertTrue(OpeningExecutor.shouldAbortOpening(bio, s));
        assertFalse(OpeningExecutor.shouldAbortOpening(twoFac, s));
        s.loneInvader = true;
        assertFalse(OpeningExecutor.shouldAbortOpening(bio, s));
        s.loneInvader = false;
        s.underRealAttack = false;
        s.enemyIsRushing = true;
        assertTrue(OpeningExecutor.shouldAbortOpening(bio, s));
        s.wallStopsRush = true;
        assertFalse(OpeningExecutor.shouldAbortOpening(bio, s));
        s.enemyIsRushing = false;
        s.ccCancelCooldown = true;
        assertTrue(OpeningExecutor.shouldAbortOpening(bio, s));

        // Completion checks
        s = baseSnap();
        assertFalse(OpeningExecutor.isOpeningComplete(mech, s));
        s.frameCount = mech.maxFrame;
        assertTrue(OpeningExecutor.isOpeningComplete(mech, s));
        s.frameCount = 100;
        s.supplyUsed = mech.maxSupply * 2;
        assertTrue(OpeningExecutor.isOpeningComplete(mech, s));

        OpeningPlan empty = new OpeningPlan("Empty", Collections.emptyList(), 24 * 60, 20, 0, false, null);
        assertTrue(OpeningExecutor.isOpeningComplete(empty, baseSnap()));
        assertTrue(OpeningExecutor.isOpeningComplete(null, baseSnap()));
        assertTrue(OpeningExecutor.isOpeningComplete(mech, null));
    }

    @Test
    void chooseBunker_shouldBuildBunkerNow_gatesStratBunkerDuringActiveOpening() {
        // While opening is active, only emergency bunker needs bypass the plan
        assertFalse(ChooseBunker.shouldBuildBunkerNow(true, false, true));
        assertFalse(ChooseBunker.shouldBuildBunkerNow(true, false, false));
        assertTrue(ChooseBunker.shouldBuildBunkerNow(true, true, false));
        assertTrue(ChooseBunker.shouldBuildBunkerNow(true, true, true));

        // Once opening completes, either emergency or strat.bunker allows building
        assertFalse(ChooseBunker.shouldBuildBunkerNow(false, false, false));
        assertTrue(ChooseBunker.shouldBuildBunkerNow(false, false, true));
        assertTrue(ChooseBunker.shouldBuildBunkerNow(false, true, false));
        assertTrue(ChooseBunker.shouldBuildBunkerNow(false, true, true));
    }
}
