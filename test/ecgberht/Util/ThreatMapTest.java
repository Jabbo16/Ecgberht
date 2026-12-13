package ecgberht.Util;

import org.junit.jupiter.api.Test;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.UnitType;

import static org.junit.jupiter.api.Assertions.*;

public class ThreatMapTest {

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
}
