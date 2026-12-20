package ecgberht.Strategies;

import ecgberht.Openings.OpeningBook;
import ecgberht.Openings.OpeningPlan;
import ecgberht.Strategy;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;

public class TwoPortWraith extends Strategy {

    public TwoPortWraith() {
        super();
        initStrategy();
    }

    @Override
    public void initStrategy() {
        name = "TwoPortWraith";
        armyForBay = 15;
        armyForTurret = 10;
        numBays = 1;
        raxPerCC = 1;
        facPerCC = 1;
        numRaxForAca = 1;
        numRaxForFac = 1;
        numCCForPort = 1;
        numCCForScience = 2;
        portPerCC = 2;
        harass = false;
        bunker = false;
        supplyForFirstRefinery = 26;
        armyForAttack = 25;
        armyForExpand = 14;
        extraSCVs = 1;
        facForArmory = 2;
        workerGas = 3;
        numArmories = 1;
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
        trainUnits.add(UnitType.Terran_Wraith);
    }

    @Override
    public void initBuildUnits() {
        buildUnits.add(UnitType.Terran_Factory);
        buildUnits.add(UnitType.Terran_Starport);
    }

    @Override
    public void initBuildAddons() {
        buildAddons.add(UnitType.Terran_Control_Tower);
    }

    @Override
    public void initTechToResearch() {
        techToResearch.add(TechType.Cloaking_Field);
    }

    @Override
    public void initUpgradesToResearch() {
    }

    @Override
    public OpeningPlan getOpeningPlan() {
        return OpeningBook.twoPortWraith();
    }
}





