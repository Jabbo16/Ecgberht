package ecgberht;

import org.junit.jupiter.api.Test;
import bwapi.UnitType;

import static org.junit.jupiter.api.Assertions.*;

public class UnitStorageAndInfoTest {

    @Test
    void undetectedCloakedOrBurrowedDoesNotOverwriteHealthWithZero() {
        assertTrue(UnitInfo.isUndetected(true, false, false));
        assertTrue(UnitInfo.isUndetected(false, true, false));
        assertFalse(UnitInfo.isUndetected(true, false, true));
        assertFalse(UnitInfo.isUndetected(false, false, false));

        // Undetected DT with no prior HP -> defaults to max HP (80) instead of BWAPI 0
        assertEquals(80, UnitInfo.resolveVisibleVital(true, 0, 0, 80));
        // Undetected Lurker previously seen at 75 HP -> keeps 75 HP instead of BWAPI 0
        assertEquals(75, UnitInfo.resolveVisibleVital(true, 0, 75, 125));
        // Detected unit -> trusts raw BWAPI HP even if damaged or low
        assertEquals(42, UnitInfo.resolveVisibleVital(false, 42, 75, 125));
    }

    @Test
    void estimateCompletionFrameAndInferCompletedInFog() {
        // Building with 1000 max HP (starts at 100 HP), 1000 build frames:
        // at 550 HP (50% progress) on frame 2000 -> ~500 frames remaining -> frame 2500
        int est = UnitInfo.estimateCompletionFrame(2000, 1000, 1000, 550, -1);
        assertEquals(2500, est);

        // If building takes damage later (looks like 30% HP at frame 2100 -> 2800), keep earlier min (2500)
        int estAfterDamage = UnitInfo.estimateCompletionFrame(2100, 1000, 1000, 370, est);
        assertEquals(2500, estAfterDamage);

        // In fog, infer completion once currentFrame reaches estimatedCompletionFrame
        assertFalse(UnitInfo.shouldInferCompletedInFog(false, est, 2499));
        assertTrue(UnitInfo.shouldInferCompletedInFog(false, est, 2500));
        assertFalse(UnitInfo.shouldInferCompletedInFog(true, est, 2600));
        assertFalse(UnitInfo.shouldInferCompletedInFog(false, -1, 5000));
    }

    @Test
    void estimateEnemyEnergyStartsAt50AndRestartsFromZeroWhenDrained() {
        assertEquals(50, UnitInfo.estimateEnemyEnergy(1000, -1, 1000, 200));
        assertEquals(75, UnitInfo.estimateEnemyEnergy(1000, -1, 1800, 200));
        assertEquals(200, UnitInfo.estimateEnemyEnergy(0, -1, 20000, 200));
        assertEquals(25, UnitInfo.estimateEnemyEnergy(1000, 5000, 5800, 200));
    }

    @Test
    void fogPositionInvalidationRequiresTwoVisibleFramesAndRespectsBurrowDetection() {
        // Single visible frame (prev=false) must NOT invalidate yet (Stardust 2-frame guard)
        assertFalse(UnitInfo.shouldInvalidateFogPosition(true, false, 100, 110, false, false, 100));
        // Two consecutive visible frames for normal mobile unit -> invalidate
        assertTrue(UnitInfo.shouldInvalidateFogPosition(true, true, 100, 110, false, false, 100));
        // Just seen last frame -> do not invalidate yet
        assertFalse(UnitInfo.shouldInvalidateFogPosition(true, true, 109, 110, false, false, 100));

        // Burrowed unit on visible tile WITHOUT friendly detection -> stays valid!
        assertFalse(UnitInfo.shouldInvalidateFogPosition(true, true, 100, 120, true, false, 125));
        // Burrowed unit on visible tile WITH friendly detection -> invalidated (it's gone/dead)
        assertTrue(UnitInfo.shouldInvalidateFogPosition(true, true, 100, 120, true, true, 125));
        // Burrowed unit doomed to 0 HP -> invalidated even without detection
        assertTrue(UnitInfo.shouldInvalidateFogPosition(true, true, 100, 120, true, false, 0));

        // Observed burrowing right before disappearing on a visible tile -> infer burrowed
        assertTrue(UnitInfo.shouldInferBurrowedInFog(100, 101, false, true));
        assertFalse(UnitInfo.shouldInferBurrowedInFog(100, 101, true, true));
        assertFalse(UnitInfo.shouldInferBurrowedInFog(100, 101, false, false));
        assertFalse(UnitInfo.shouldInferBurrowedInFog(100, 110, false, true));
    }

    @Test
    void enemyMemoryRetentionDistinguishesStaticBuildingsFromMobileUnits() {
        assertFalse(UnitStorage.isLiftableBuildingType(UnitType.Protoss_Gateway));
        assertFalse(UnitStorage.isLiftableBuildingType(UnitType.Protoss_Photon_Cannon));
        assertFalse(UnitStorage.isLiftableBuildingType(UnitType.Zerg_Hatchery));
        assertTrue(UnitStorage.isLiftableBuildingType(UnitType.Terran_Barracks));
        assertTrue(UnitStorage.isLiftableBuildingType(UnitType.Terran_Command_Center));
        assertTrue(UnitStorage.isLiftableBuildingType(UnitType.Terran_Factory));
        assertFalse(UnitStorage.isLiftableBuildingType(UnitType.Protoss_Dragoon));

        assertTrue(UnitStorage.isStaticBuilding(true, false));
        assertFalse(UnitStorage.isStaticBuilding(true, true));
        assertFalse(UnitStorage.isStaticBuilding(false, false));

        // Static building whose footprint was seen empty -> remove immediately
        assertTrue(UnitStorage.shouldRemoveEnemyFromMemory(true, false, false, 10));
        // Static building still in fog -> keep
        assertFalse(UnitStorage.shouldRemoveEnemyFromMemory(true, false, true, 5000));

        // Mobile unit whose last tile was seen empty -> KEEP for army/tech memory until stale timeout
        assertFalse(UnitStorage.shouldRemoveEnemyFromMemory(false, false, false, 24 * 60));
        assertTrue(UnitStorage.shouldRemoveEnemyFromMemory(false, false, false, UnitStorage.STALE_MISSING_MOBILE_FRAMES));
        // Visible unit is never removed
        assertFalse(UnitStorage.shouldRemoveEnemyFromMemory(true, true, false, 999999));
    }

    @Test
    void wrapperIdentityPreservedOnReappearAndSiegeToggleReplacedOnMorph() {
        assertTrue(UnitStorage.shouldPreserveWrapperOnShowOrMorph(
                UnitType.Protoss_Dragoon, UnitType.Protoss_Dragoon, false));
        assertTrue(UnitStorage.shouldPreserveWrapperOnShowOrMorph(
                UnitType.Terran_Siege_Tank_Tank_Mode, UnitType.Terran_Siege_Tank_Siege_Mode, true));
        // Unknown/None raw type in fog must never discard stored wrapper
        assertTrue(UnitStorage.shouldPreserveWrapperOnShowOrMorph(
                UnitType.Protoss_Probe, UnitType.Unknown, false));
        // Genuine morph (Hatchery -> Lair, Hydralisk -> Lurker Egg) replaces wrapper
        assertFalse(UnitStorage.shouldPreserveWrapperOnShowOrMorph(
                UnitType.Zerg_Hatchery, UnitType.Zerg_Lair, false));
        assertFalse(UnitStorage.shouldPreserveWrapperOnShowOrMorph(
                UnitType.Zerg_Drone, UnitType.Zerg_Spawning_Pool, false));
    }
}
