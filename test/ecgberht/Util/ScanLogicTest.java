package ecgberht.Util;

import ecgberht.Util.ScanLogic.CloakedScanContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import bwapi.Position;
import bwapi.UnitType;

import static org.junit.jupiter.api.Assertions.*;

public class ScanLogicTest {

    @BeforeEach
    void setUp() {
        ScanLogic.resetStaticState();
    }

    @Test
    void cloakedScan_requiresEnoughFirepowerToKillAndSkipsWhenVesselOrActiveScanCovers() {
        CloakedScanContext ctx = new CloakedScanContext();
        ctx.targetType = UnitType.Zerg_Lurker;
        ctx.inOurBase = false;
        ctx.readyAlliedFirepower = 1; // single Marine passing by -> DO NOT waste scan!
        assertFalse(ScanLogic.shouldScanCloakedTarget(ctx));

        ctx.readyAlliedFirepower = 5; // mass Marines / Tanks ready -> SCAN!
        assertTrue(ScanLogic.shouldScanCloakedTarget(ctx));

        // Friendly Science Vessel already nearby -> don't waste Comsat energy
        ctx.hasNearbyAlliedVessel = true;
        assertFalse(ScanLogic.shouldScanCloakedTarget(ctx));

        // Active scan already covering area -> don't double-scan
        ctx.hasNearbyAlliedVessel = false;
        ctx.coveredByActiveScan = true;
        assertFalse(ScanLogic.shouldScanCloakedTarget(ctx));
    }

    @Test
    void cloakedScan_prioritizesBaseDefenseAndLurkerClustersOverLowThreatBurrowed() {
        CloakedScanContext dtInBase = new CloakedScanContext();
        dtInBase.targetType = UnitType.Protoss_Dark_Templar;
        dtInBase.inOurBase = true;
        dtInBase.readyAlliedFirepower = 2;
        assertTrue(ScanLogic.shouldScanCloakedTarget(dtInBase));

        CloakedScanContext lurkerCluster = new CloakedScanContext();
        lurkerCluster.targetType = UnitType.Zerg_Lurker;
        lurkerCluster.nearbyCloakedCount = 3;
        lurkerCluster.readyAlliedFirepower = 6;

        CloakedScanContext burrowedLing = new CloakedScanContext();
        burrowedLing.targetType = UnitType.Zerg_Zergling;
        burrowedLing.readyAlliedFirepower = 6;
        burrowedLing.totalAvailableScans = 1;
        assertFalse(ScanLogic.shouldScanCloakedTarget(burrowedLing));

        burrowedLing.totalAvailableScans = 4;
        assertTrue(ScanLogic.scoreCloakedScanCandidate(dtInBase) > ScanLogic.scoreCloakedScanCandidate(burrowedLing));
        assertTrue(ScanLogic.scoreCloakedScanCandidate(lurkerCluster) > ScanLogic.scoreCloakedScanCandidate(burrowedLing));
    }

    @Test
    void burrowedUnitsStayScanTargetsUntilTheirPositionIsInvalid() {
        assertTrue(ScanLogic.isStillThere(true, true, 24 * 60));
        assertFalse(ScanLogic.isStillThere(true, false, 24 * 60));
        assertTrue(ScanLogic.isStillThere(false, true, 24 * 5));
        assertFalse(ScanLogic.isStillThere(false, true, 24 * 60));
    }

    @Test
    void scanRevealsThatAnEnemyLeftOnlyAfterItStarts() {
        Position p = new Position(1000, 1000);
        ScanLogic.recordScan(p, 500);
        assertFalse(ScanLogic.hasRevealed(p, 510));
        assertTrue(ScanLogic.hasRevealed(p, 560));
        assertFalse(ScanLogic.hasRevealed(new Position(1600, 1000), 560));
        assertFalse(ScanLogic.hasRevealed(p, 500 + ScanLogic.SCAN_DURATION_FRAMES));
    }

    @Test
    void activeScanDeduplication_tracksOverlapAndExpiry() {
        Position p = new Position(1000, 1000);
        assertFalse(ScanLogic.hasActiveScanNear(p, 500));

        ScanLogic.recordScan(p, 500);
        assertTrue(ScanLogic.hasActiveScanNear(new Position(1150, 1050), 600));
        assertFalse(ScanLogic.hasActiveScanNear(new Position(1600, 1000), 600));
        assertFalse(ScanLogic.hasActiveScanNear(p, 500 + ScanLogic.SCAN_DURATION_FRAMES + 1));
    }

    @Test
    void tankAndScoutScans_respectTankReadinessAndCloakedTechReserves() {
        // A single sieged tank needs the energy of another scan
        assertFalse(ScanLogic.shouldScanForTanks(0, false, 200, false));
        assertFalse(ScanLogic.shouldScanForTanks(1, false, 99, false));
        assertTrue(ScanLogic.shouldScanForTanks(1, false, 100, false));
        assertTrue(ScanLogic.shouldScanForTanks(2, false, 50, false));
        // Against cloaked tech, reserve 1 scan (require >= 100 energy)
        assertFalse(ScanLogic.shouldScanForTanks(2, false, 75, true));
        assertTrue(ScanLogic.shouldScanForTanks(2, false, 100, true));

        // Scout scans never burn the last scan against DTs/Lurkers
        assertFalse(ScanLogic.shouldScoutScan(185, 2, true));
        assertTrue(ScanLogic.shouldScoutScan(198, 4, true));
        assertTrue(ScanLogic.shouldScoutScan(185, 3, false));
    }
}
