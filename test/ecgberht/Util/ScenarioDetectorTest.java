package ecgberht.Util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class ScenarioDetectorTest {

    @Test
    void islandClassification_doesNotMarkFlatSingleAreaMapBasesAsIslands() {
        // Flat 1-area custom map (0 chokes -> accessibleNeighbors == 0) -> NOT an island!
        assertFalse(ScenarioDetector.isIslandArea(1, 0, false));
        assertFalse(ScenarioDetector.isIslandArea(1, 0, true));

        // Multi-area map: base in our start area is never an island; disconnected area IS an island
        assertFalse(ScenarioDetector.isIslandArea(6, 0, true));
        assertTrue(ScenarioDetector.isIslandArea(6, 0, false));
        assertFalse(ScenarioDetector.isIslandArea(6, 2, false));
    }

    @Test
    void customScenarioDetection_identifiesSmallAndMicroMapsWithoutAffectingStandardMelee() {
        // Standard 128x128 melee map with 12 bases, 1 CC, 4 SCVs, 0 combat units -> standard melee
        assertFalse(ScenarioDetector.isCustomTestScenario(false, 12, 128, 128, true, true, false));

        // Explicit config override -> test scenario
        assertTrue(ScenarioDetector.isCustomTestScenario(true, 12, 128, 128, true, true, false));

        // 0 or 1 ground bases -> test scenario
        assertTrue(ScenarioDetector.isCustomTestScenario(false, 0, 128, 128, false, false, true));
        assertTrue(ScenarioDetector.isCustomTestScenario(false, 1, 96, 96, true, true, false));

        // Small <= 64x64 map -> test scenario
        assertTrue(ScenarioDetector.isCustomTestScenario(false, 4, 64, 64, true, true, false));
        assertTrue(ScenarioDetector.isCustomTestScenario(false, 2, 32, 32, false, false, true));

        // Large map with pre-spawned combat army and no CC/SCVs -> micro test scenario
        assertTrue(ScenarioDetector.isCustomTestScenario(false, 4, 128, 128, false, false, true));
    }

    @Test
    void scenarioHelpers_enableAutoAttackAndDisableImpossibleRepairOrScouting() {
        // Pure micro arena (no CCs/workers) with 4 units and visible enemy -> auto attack!
        assertTrue(ScenarioDetector.shouldAutoAttackInScenario(true, false, 4, true));
        // No enemies known -> don't force attack
        assertFalse(ScenarioDetector.shouldAutoAttackInScenario(true, false, 4, false));
        // Standard melee with CCs and workers -> defer to normal MacroManager.shouldAttack
        assertFalse(ScenarioDetector.shouldAutoAttackInScenario(false, true, 4, true));

        // 0 SCVs -> disable retreat-for-repair so damaged agents don't fly to (0,0)
        assertTrue(ScenarioDetector.shouldDisableRepairRetreat(0));
        assertFalse(ScenarioDetector.shouldDisableRepairRetreat(1));

        // 0 scouting bases / start locations -> never steal a combat Marine for BaseScoutAgent
        assertTrue(ScenarioDetector.shouldSkipBaseScouting(false, 0, 0));
        assertTrue(ScenarioDetector.shouldSkipBaseScouting(true, 1, 0));
        assertFalse(ScenarioDetector.shouldSkipBaseScouting(false, 6, 3));
    }
}
