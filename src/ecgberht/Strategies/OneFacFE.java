package ecgberht.Strategies;

import ecgberht.Openings.OpeningBook;
import ecgberht.Openings.OpeningPlan;
import ecgberht.Strategy;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.type.UpgradeType;

public class OneFacFE extends Strategy {

    public OneFacFE() {
        super();
        initStrategy();
    }

    @Override
    public void initStrategy() {
        name = "OneFacFE";
        bunker = false;
        raxPerCC = 1;
        facPerCC = 2;
        portPerCC = 0;
        numRaxForFac = 1;
        numRaxForAca = 1;
        numCCForPort = 2;
        numFacForPort = 2;
        numCCForScience = 2;
        facForArmory = 2;
        numArmories = 1;
        numBays = 1;
        supplyForFirstRefinery = 24;
        armyForAttack = 28;
        armyForExpand = 4;
        armyForBay = 15;
        armyForTurret = 10;
        initTrainUnits();
        initBuildUnits();
        initBuildAddons();
        initTechToResearch();
        initUpgradesToResearch();
    }

    @Override
    public void initTrainUnits() {
        trainUnits.add(UnitType.Terran_Marine);
        trainUnits.add(UnitType.Terran_Vulture);
        trainUnits.add(UnitType.Terran_Siege_Tank_Tank_Mode);
        trainUnits.add(UnitType.Terran_Goliath);
        trainUnits.add(UnitType.Terran_Wraith);
    }

    @Override
    public void initBuildUnits() {
        buildUnits.add(UnitType.Terran_Armory);
        buildUnits.add(UnitType.Terran_Engineering_Bay);
        buildUnits.add(UnitType.Terran_Missile_Turret);
        buildUnits.add(UnitType.Terran_Factory);
        buildUnits.add(UnitType.Terran_Academy);
        buildUnits.add(UnitType.Terran_Starport);
        buildUnits.add(UnitType.Terran_Science_Facility);
    }

    @Override
    public void initBuildAddons() {
        buildAddons.add(UnitType.Terran_Comsat_Station);
        buildAddons.add(UnitType.Terran_Machine_Shop);
        buildAddons.add(UnitType.Terran_Control_Tower);
    }

    @Override
    public void initTechToResearch() {
        techToResearch.add(TechType.Tank_Siege_Mode);
        techToResearch.add(TechType.Spider_Mines);
    }

    @Override
    public void initUpgradesToResearch() {
        upgradesToResearch.add(UpgradeType.Ion_Thrusters);
        upgradesToResearch.add(UpgradeType.Terran_Vehicle_Weapons);
        upgradesToResearch.add(UpgradeType.Terran_Vehicle_Plating);
        upgradesToResearch.add(UpgradeType.Charon_Boosters);
    }

    @Override
    public OpeningPlan getOpeningPlan() {
        return OpeningBook.oneFacFE();
    }

    @Override
    public String getMidgameTransitionName(Race enemyRace) {
        return enemyRace == Race.Zerg ? "BioMechFE" : "FullMech";
    }
}
