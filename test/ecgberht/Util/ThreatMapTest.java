package ecgberht.Util;

import org.junit.jupiter.api.Test;
import bwapi.Position;
import bwapi.UnitType;

import static org.junit.jupiter.api.Assertions.*;

public class ThreatMapTest {

    @Test
    void pathGoesAroundTilesToAvoid() {
        ThreatMap tm = new ThreatMap(30, 30);
        for (int x = 0; x < 30; x++) for (int y = 0; y < 30; y++) tm.setWalkable(x, y, true);
        boolean[][] avoid = new boolean[30][30];
        for (int y = 5; y < 25; y++) avoid[15][y] = true;

        ThreatMap.SafePathResult path = tm.findSafePath(10, 14, 20, 14, false, false, 5.0, false, avoid);

        assertTrue(path.reachable);
        assertTrue(path.tiles.stream().noneMatch(t -> avoid[t[0]][t[1]]));
    }

    @Test
    void airAStar_routesAroundAntiAirTurretWallToMineralLine() {
        ThreatMap tm = new ThreatMap(30, 30);
        // Place a line of Missile Turrets across the middle at y = 15, x = 8..22
        tm.stampAirThreat(12, 15, 224, 22.0);
        tm.stampAirThreat(18, 15, 224, 22.0);

        ThreatMap.SafePathResult path = tm.findSafePath(15, 4, 15, 26, true, false, 5.0);
        assertTrue(path.reachable, "Wraith should find a safe route around the turrets");
        assertTrue(path.maxTileThreat < 10.0, "Safe air path should skirt around turret centers instead of flying over them, peak=" + path.maxTileThreat);
        assertNotNull(path.getLookaheadWaypoint(4));
    }

    @Test
    void cloakedWraith_ignoresUndetectedAirThreatButAvoidsDetectors() {
        ThreatMap tm = new ThreatMap(30, 30);
        // Marines (non-detector AA) at (15, 15)
        tm.stampAirThreat(15, 15, 192, 12.0);
        // Missile Turret (detector + AA) at (25, 15) - outside its 7-tile detection radius from (15, 15)
        tm.stampAirThreat(25, 15, 224, 22.0);
        tm.stampDetectorCircle(25, 15, 224);

        // Uncloaked Wraith sees threat at both
        assertTrue(tm.getEffectiveThreat(15, 15, true, false) > 0.0);
        assertTrue(tm.getEffectiveThreat(25, 15, true, false) > 0.0);

        // Safely cloaked Wraith sees 0 threat over Marines, but high threat over Turret!
        assertEquals(0.0, tm.getEffectiveThreat(15, 15, true, true), 1e-6);
        assertTrue(tm.getEffectiveThreat(25, 15, true, true) >= 20.0);
    }

    @Test
    void groundAStar_flanksAroundStaticDefenseAtChoke() {
        ThreatMap tm = new ThreatMap(30, 30);
        // Build a wall across y=15 with two paths: main choke at x=15 (guarded by Cannon) and flank at x=4 (open)
        for (int x = 0; x < 30; x++) {
            if (x != 4 && x != 5 && x != 15 && x != 16) {
                tm.setWalkable(x, 15, false);
            }
        }
        // Stamp Photon Cannon guarding main choke (x=15, y=15)
        tm.stampGroundThreat(15, 15, 224, 26.0, true);

        ThreatMap.SafePathResult path = tm.findSafePath(15, 5, 15, 25, false, false, 6.0);
        assertTrue(path.reachable);
        assertTrue(path.maxTileThreat < 10.0, "Vulture should take the open flank at x=4..5 instead of walking through Cannon at x=15");
        boolean usedFlank = path.tiles.stream().anyMatch(t -> t[0] <= 6 && t[1] == 15);
        assertTrue(usedFlank, "Expected Vulture route to pass through the safe flank opening");
    }

    @Test
    void multiThreatSteering_escapesBetweenTwoTurretsWithoutFlyingIntoSecond() {
        ThreatMap tm = new ThreatMap(30, 30);
        // Turret #1 to the east (18, 15), Turret #2 to the west (12, 15)
        tm.stampAirThreat(18, 15, 224, 22.0);
        tm.stampAirThreat(12, 15, 224, 22.0);

        Position cur = new Position(15 * 32 + 16, 15 * 32 + 16);
        Position safePos = tm.computeSafeSteering(cur, null, true, false, 0.0, 96);
        assertNotNull(safePos);
        // Should steer north or south (y changes significantly), NOT east or west into either turret!
        int dx = Math.abs(safePos.getX() - cur.getX());
        int dy = Math.abs(safePos.getY() - cur.getY());
        assertTrue(dy > dx, "Steering between east/west turrets must escape north/south, dx=" + dx + " dy=" + dy);
    }

    @Test
    void staticHelperWeights_distinguishDetectorsAndThreatTypes() {
        assertTrue(ThreatMap.isDetectorType(UnitType.Terran_Missile_Turret));
        assertTrue(ThreatMap.isDetectorType(UnitType.Protoss_Photon_Cannon));
        assertTrue(ThreatMap.isDetectorType(UnitType.Zerg_Spore_Colony));
        assertFalse(ThreatMap.isDetectorType(UnitType.Terran_Marine));
        assertFalse(ThreatMap.isDetectorType(UnitType.Zerg_Hydralisk));

        assertTrue(ThreatMap.getAirThreatWeight(UnitType.Terran_Missile_Turret) > ThreatMap.getAirThreatWeight(UnitType.Terran_Marine));
        assertTrue(ThreatMap.getGroundThreatWeight(UnitType.Protoss_Photon_Cannon) > ThreatMap.getGroundThreatWeight(UnitType.Protoss_Zealot));
        assertEquals(0.0, ThreatMap.getAirThreatWeight(UnitType.Protoss_Zealot));
    }

    @Test
    void edgeHuggingAirPath_skirtsInferredCenterDangerTowardMapEdge() {
        ThreatMap tm = new ThreatMap(40, 40);
        // Stamp inferred enemy front/choke danger in the center along the direct line from (4, 4) to (4, 35)
        tm.stampInferredAirDanger(12, 20, 256, 4.0);
        tm.stampInferredAirDanger(20, 20, 256, 4.0);

        ThreatMap.SafePathResult edgePath = tm.findSafePath(16, 4, 16, 35, true, false, 5.0, true);
        assertTrue(edgePath.reachable);
        boolean huggedEdge = edgePath.tiles.stream().anyMatch(t -> t[0] <= 6 || t[0] >= 33);
        assertTrue(huggedEdge, "Edge-hugging Wraith path should route near map edges around inferred front danger");

        // Large 128x128 corner-to-corner edge-hugging path must succeed without exhausting A* expansions
        ThreatMap bigMap = new ThreatMap(128, 128);
        bigMap.stampAirThreat(64, 64, 320, 22.0);
        ThreatMap.SafePathResult longEdge = bigMap.findSafePath(8, 8, 118, 118, true, false, 5.5, true);
        assertTrue(longEdge.reachable, "128x128 corner-to-corner edge-hugging air path must remain reachable");
        assertTrue(longEdge.maxTileThreat < 10.0);
    }

    @Test
    void dynamicLookaheadWaypoint_advancesFromCurrentUnitPosition() {
        ThreatMap tm = new ThreatMap(40, 10);
        ThreatMap.SafePathResult path = tm.findSafePath(2, 5, 30, 5, true, false, 5.0, false);
        assertTrue(path.reachable);

        // Near start -> lookahead 7 should land around tile x=9
        Position wpNearStart = path.getLookaheadWaypoint(new Position(2 * 32 + 16, 5 * 32 + 16), 7);
        assertNotNull(wpNearStart);
        assertEquals(9, wpNearStart.getX() / 32);

        // Midway along path (x=15) -> lookahead 7 must advance to x=22 instead of returning x=9!
        Position wpMidway = path.getLookaheadWaypoint(new Position(15 * 32 + 16, 5 * 32 + 16), 7);
        assertNotNull(wpMidway);
        assertEquals(22, wpMidway.getX() / 32);

        // Near end (x=27) -> clamps to final goal tile x=30
        Position wpNearEnd = path.getLookaheadWaypoint(new Position(27 * 32 + 16, 5 * 32 + 16), 7);
        assertNotNull(wpNearEnd);
        assertEquals(30, wpNearEnd.getX() / 32);
    }

    @Test
    void predictiveFlyerLookahead16f_detectsUpcomingAirThreatDetectorAndStorm() {
        ThreatMap tm = new ThreatMap(40, 40);
        // Turret at tile (22, 15) with 7-tile radius -> tile (14, 15) is safe (0), tile (17, 15) is dangerous
        tm.stampAirThreat(22, 15, 224, 22.0);
        tm.stampDetectorCircle(22, 15, 224);

        Position cur = new Position(14 * 32 + 16, 15 * 32 + 16);
        assertEquals(0.0, tm.getAirThreatAtPos(cur), 1e-6);
        assertFalse(tm.isDetectedAtPos(cur));

        // Flying east at 6.5 px/frame -> +16f is +104px (~3.25 tiles east into Turret radius!)
        assertTrue(tm.getPredictiveAirThreat(cur, 6.5, 0.0, false) > 0.0,
                "Predictive +16f check must detect AA before flyer enters range");
        assertTrue(tm.isPredictivelyDetected(cur, 6.5, 0.0),
                "Predictive +16f check must detect upcoming detector before cloaked flyer enters it");
        // Flying west away from Turret -> still safe
        assertEquals(0.0, tm.getPredictiveAirThreat(cur, -6.5, 0.0, false), 1e-6);

        // Predictive Storm check: 160px west of Storm, flying east at 6.0 px/f -> +16f is 64px from Storm center!
        assertTrue(ThreatMap.isPredictiveStormHazard(340, 500, 6.0, 0.0, 500, 500, 108.0));
        assertFalse(ThreatMap.isPredictiveStormHazard(340, 500, -6.0, 0.0, 500, 500, 108.0));
    }

    @Test
    void cornerSafeRetreatAnd360Escape_avoidCornersAndEscapeWhenCutOff() {
        // Near top-left map corner (100, 100), threat at (220, 220), home at (1000, 1000) ->
        // pure away would slam into (0, 0) corner, whereas corner-safe retreat steers away from corner!
        int[] cornerEsc = ThreatMap.computeCornerSafeRetreatPos(100, 100, 220, 220, 1000, 1000, 2048, 2048, 128.0);
        assertTrue(cornerEsc[0] > 80 && cornerEsc[1] > 80,
                "Corner-safe retreat must not slam into top-left corner, got (" + cornerEsc[0] + "," + cornerEsc[1] + ")");

        // 360-degree escape when enemy blocks direct path south toward home
        ThreatMap tm = new ThreatMap(30, 30);
        tm.stampAirThreat(15, 18, 192, 24.0); // enemy blocking south path to home
        Position cur = new Position(15 * 32 + 16, 15 * 32 + 16);
        Position threat = new Position(15 * 32 + 16, 18 * 32 + 16);
        Position home = new Position(15 * 32 + 16, 28 * 32 + 16);

        Position esc = tm.compute360EscapePosition(cur, threat, home, true, false, 0.0, 0.0, null, 128);
        assertNotNull(esc);
        assertTrue(tm.getAirThreatAtPos(esc) < 10.0, "360-degree escape must avoid enemy blocking south path");
    }

    @Test
    void kiteCandidateScoring_prefersHighGroundAndDivergenceFromClumpedAllies() {
        double flatCost = ThreatMap.scoreKiteCandidate(0.0, 120.0, 500.0, 0.0, 1, 1, false);
        double highGroundCost = ThreatMap.scoreKiteCandidate(0.0, 120.0, 500.0, 0.0, 1, 2, false);
        double lowGroundCost = ThreatMap.scoreKiteCandidate(0.0, 120.0, 500.0, 0.0, 2, 1, false);
        assertTrue(highGroundCost < flatCost, "Kiting onto high ground must score better (lower cost) than flat ground");
        assertTrue(flatCost < lowGroundCost, "Stepping down off high ground must be discouraged");

        double divergingCost = ThreatMap.scoreKiteCandidate(0.0, 120.0, 500.0, 1.0, 1, 1, false);
        double clumpingCost = ThreatMap.scoreKiteCandidate(0.0, 120.0, 500.0, -1.0, 1, 1, false);
        assertTrue(divergingCost < clumpingCost, "Diverging away from clumped allies must score better than clumping");
    }

    @Test
    void neutralStaticBlocker_blocksGroundBridgeAndReopensWhenDestroyed() {
        // Construct a map split by a cliff wall at x=15 with two bridges:
        // - Top bridge (y=4..6): sealed by a 3x3 neutral static building at (14, 4)
        // - Bottom bridge (y=24..26): open
        ThreatMap tm = new ThreatMap(32, 32);
        for (int y = 0; y < 32; y++) {
            boolean topBridge = y >= 4 && y <= 6;
            boolean bottomBridge = y >= 24 && y <= 26;
            if (!topBridge && !bottomBridge) {
                tm.setWalkable(15, y, false);
            }
        }
        tm.stampStaticBlocker(14, 4, 3, 3);
        assertTrue(tm.isStaticBlockerTile(15, 5));
        assertFalse(tm.isWalkable(15, 5), "Neutral static building footprint must be unwalkable");
        assertTrue(tm.lineCrossesStaticBlocker(10 * 32 + 16, 5 * 32 + 16, 20 * 32 + 16, 5 * 32 + 16),
                "Straight line across sealed bridge must detect neutral blocker");

        // Ground path from (10, 5) to (20, 5) MUST detour through open bottom bridge (y=24..26)
        ThreatMap.SafePathResult detour = tm.findSafePath(10, 5, 20, 5, false, false, 0.0);
        assertTrue(detour.reachable, "Ground unit must find open detour around blocked bridge");
        boolean wentThroughBottomBridge = detour.tiles.stream().anyMatch(t -> t[0] == 15 && t[1] >= 24 && t[1] <= 26);
        boolean wentThroughBlockedTop = detour.tiles.stream().anyMatch(t -> t[0] == 15 && t[1] >= 4 && t[1] <= 6);
        assertTrue(wentThroughBottomBridge, "Detour must cross the open bottom bridge");
        assertFalse(wentThroughBlockedTop, "Detour must never cross neutral building tiles");

        // Stacked neutral buildings stay blocked until all stacked blockers are cleared
        tm.stampStaticBlocker(14, 4, 3, 3);
        tm.clearStaticBlocker(14, 4, 3, 3);
        assertFalse(tm.isWalkable(15, 5), "Stacked neutral building must keep tile blocked until second dies");
        tm.clearStaticBlocker(14, 4, 3, 3);
        assertTrue(tm.isWalkable(15, 5), "Clearing last neutral building must reopen bridge tile");
        assertFalse(tm.lineCrossesStaticBlocker(10 * 32 + 16, 5 * 32 + 16, 20 * 32 + 16, 5 * 32 + 16));

        // After destruction, path takes the short top bridge again
        ThreatMap.SafePathResult reopened = tm.findSafePath(10, 5, 20, 5, false, false, 0.0);
        assertTrue(reopened.reachable);
        assertTrue(reopened.tiles.size() < detour.tiles.size(),
                "Reopened bridge path must be shorter than previous detour");
    }

    @Test
    void siegedTanksAreNotForgottenLikeMovingUnits() {
        assertEquals(1, ThreatMap.memoryFactor(UnitType.Terran_Siege_Tank_Siege_Mode, 24 * 30));
        assertEquals(0, ThreatMap.memoryFactor(UnitType.Terran_Siege_Tank_Siege_Mode, 24 * 61));
        assertEquals(0, ThreatMap.memoryFactor(UnitType.Terran_Goliath, 24 * 30));
    }
}
