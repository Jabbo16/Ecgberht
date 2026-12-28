package ecgberht.BehaviourTrees.tech;

import bwapi.TilePosition;
import bwapi.UnitType;
import ecgberht.BehaviourTrees.tech.buildingLot.ChooseBuildingLot;
import ecgberht.Util.ThreatMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ChooseBuildingLotTest {

    private final TilePosition site = new TilePosition(20, 20);
    private final ThreatMap threats = new ThreatMap(64, 64);

    @Test
    void unfinishedBuildingsWaitWhileEnemiesCanKillTheBuilder() {
        assertFalse(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Command_Center, site, threats, 1));

        threats.stampGroundThreat(19, 21, 79, 4.0, false); // a Zergling beside the building
        assertTrue(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Command_Center, site, threats, 1));
        assertTrue(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Starport, site, threats, 1));

        assertFalse(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Missile_Turret, site, threats, 5));
        assertFalse(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Barracks, site, threats, 1));
        assertFalse(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Supply_Depot, site, threats, 5));
    }

    @Test
    void theBunkerWaitsAfterTwoBuildersDie() {
        assertFalse(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Bunker, site, threats, 2));

        threats.stampGroundThreat(19, 21, 224, 8.0, false);
        assertFalse(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Bunker, site, threats, 1));
        assertTrue(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Bunker, site, threats, 2));
        assertTrue(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Barracks, site, threats, 2));
    }

    @Test
    void unfinishedBuildingsWaitForFastEnemiesThatAreNear() {
        TilePosition mapCorner = new TilePosition(0, 0);
        assertFalse(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Factory, mapCorner, threats, 1));

        threats.stampGroundThreat(33, 21, 160, 8.0, false); // a Mutalisk 11 tiles from the centre
        assertTrue(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Factory, site, threats, 1));
        assertFalse(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Factory, new TilePosition(10, 20), threats, 1));
    }

    @Test
    void staticDefenseOnlyMattersWhenItReachesTheBuilding() {
        threats.stampGroundThreat(35, 21, 288, 20.0, true);
        assertFalse(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Factory, site, threats, 1));

        threats.stampGroundThreat(30, 21, 288, 20.0, true);
        assertTrue(ChooseBuildingLot.waitsForSafety(UnitType.Terran_Factory, site, threats, 1));
    }
}
