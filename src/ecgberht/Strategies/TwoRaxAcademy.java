package ecgberht.Strategies;

import ecgberht.Openings.OpeningBook;
import ecgberht.Openings.OpeningPlan;
import ecgberht.Strategy;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.type.UpgradeType;

public class TwoRaxAcademy extends Strategy {

    public TwoRaxAcademy() {
        super();
        initStrategy();
    }

    @Override
    public void initStrategy() {
        name = "TwoRaxAcademy";
        bunker = true;
        raxPerCC = 3;
        facPerCC = 0;
        numBays = 2;
        numRaxForAca = 2;
        numRaxForFac = 3;
        numCCForPort = 2;
        numCCForScience = 2;
        supplyForFirstRefinery = 32;
        armyForAttack = 24;
        armyForExpand = 8;
        armyForBay = 15;
        armyForTurret = 10;
        portPerCC = 0;
        facForArmory = 0;
        numArmories = 0;
        initTrainUnits();
        initBuildUnits();
        initBuildAddons();
        initTechToResearch();
        initUpgradesToResearch();
    }

    @Override
    public void initTrainUnits() {
        trainUnits.add(UnitType.Terran_Marine);
        trainUnits.add(UnitType.Terran_Firebat);
        trainUnits.add(UnitType.Terran_Medic);
    }

    @Override
    public void initBuildUnits() {
        buildUnits.add(UnitType.Terran_Academy);
        buildUnits.add(UnitType.Terran_Engineering_Bay);
        buildUnits.add(UnitType.Terran_Missile_Turret);
        buildUnits.add(UnitType.Terran_Factory);
        buildUnits.add(UnitType.Terran_Starport);
        buildUnits.add(UnitType.Terran_Science_Facility);
    }

    @Override
    public void initBuildAddons() {
        buildAddons.add(UnitType.Terran_Comsat_Station);
        buildAddons.add(UnitType.Terran_Control_Tower);
    }

    @Override
    public void initTechToResearch() {
        techToResearch.add(TechType.Stim_Packs);
    }

    @Override
    public void initUpgradesToResearch() {
        upgradesToResearch.add(UpgradeType.Terran_Infantry_Weapons);
        upgradesToResearch.add(UpgradeType.Terran_Infantry_Armor);
        upgradesToResearch.add(UpgradeType.U_238_Shells);
    }

    @Override
    public OpeningPlan getOpeningPlan() {
        return OpeningBook.twoRaxAcademy();
    }

    @Override
    public String getMidgameTransitionName(Race enemyRace) {
        return enemyRace == Race.Zerg ? "FullBioFE" : "BioMechFE";
    }
}
