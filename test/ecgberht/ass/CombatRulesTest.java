package ecgberht.ass;

import bwapi.UnitType;
import org.bk.ass.collection.UnorderedCollection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The expected numbers come from the source of OpenBW. */
class CombatRulesTest {
    private final JBWAPIAgentFactory factory = new JBWAPIAgentFactory(null);
    private final Simulator simulator = new Simulator.Builder().build();

    private Agent unit(UnitType type, int x) {
        return factory.of(type).setX(x).setY(1000);
    }

    @Test
    void explosiveDamageLosesOneQuarterAgainstMediumUnits() {
        Agent vulture = unit(UnitType.Terran_Vulture, 1100);
        simulator.addAgentA(unit(UnitType.Protoss_Dragoon, 1000)).addAgentB(vulture);
        simulator.simulate(1);
        assertEquals(80 - 20 * 3 / 4, vulture.getHealth());
    }

    @Test
    void medicHealsTwoHitPointsPerEnergyPoint() {
        Agent marine = unit(UnitType.Terran_Marine, 1000).setHealth(1).setCanStim(false);
        Agent medic = unit(UnitType.Terran_Medic, 1010).setEnergy(50);
        simulator.addAgentA(marine).addAgentA(medic).addAgentB(unit(UnitType.Terran_Supply_Depot, 5000));
        int energyBefore = medic.energyShifted;
        simulator.simulate(32);
        assertEquals(1 + 200 * 32 / 256, marine.getHealth());
        assertEquals((100 - 8) * 32, energyBefore - medic.energyShifted); // It regains 8 per frame
    }

    @Test
    void stimLastsLongerThanTheTimerValue() {
        Agent marine = unit(UnitType.Terran_Marine, 1000).setCanStim(true);
        simulator.addAgentA(marine).addAgentB(unit(UnitType.Terran_Supply_Depot, 1060));
        simulator.simulate(200);
        assertEquals(30, marine.getHealth());
        assertTrue(marine.stimTimer > 0);
    }

    @Test
    void rangedUnitsStopWhenTheTargetIsInRange() {
        Agent goliath = unit(UnitType.Terran_Goliath, 1000);
        simulator.addAgentA(goliath).addAgentB(unit(UnitType.Terran_Supply_Depot, 1150));
        simulator.simulate(20);
        assertEquals(1000, goliath.x);
    }

    @Test
    void weaponRangeCountsTheSizeOfTheUnits() {
        Agent depot = unit(UnitType.Terran_Supply_Depot, 1000 + 224 + 20);
        Agent tank = unit(UnitType.Terran_Siege_Tank_Tank_Mode, 1000);
        int healthBefore = depot.getHealth();
        simulator.addAgentA(tank).addAgentB(depot);
        simulator.simulate(1);
        assertTrue(depot.getHealth() < healthBefore);
    }

    @Test
    void twoMedicsDoNotHealTheSameUnitAtOnce() {
        Agent marine = unit(UnitType.Terran_Marine, 1000).setHealth(1).setCanStim(false);
        simulator.addAgentA(marine).addAgentA(unit(UnitType.Terran_Medic, 1010)).addAgentA(unit(UnitType.Terran_Medic, 990))
                .addAgentB(unit(UnitType.Terran_Supply_Depot, 5000));
        simulator.simulate(32);
        assertEquals(1 + 200 * 32 / 256, marine.getHealth());
    }

    @Test
    void woundedMedicLeavesATargetWithFullHealth() {
        Agent healthy = unit(UnitType.Terran_Marine, 1000).setHealth(39).setCanStim(false);
        Agent wounded = unit(UnitType.Terran_Marine, 1100).setHealth(1).setCanStim(false);
        simulator.addAgentA(healthy).addAgentA(wounded).addAgentA(unit(UnitType.Terran_Medic, 1005).setHealth(30))
                .addAgentB(unit(UnitType.Terran_Supply_Depot, 100));
        simulator.simulate(100);
        assertTrue(wounded.getHealth() > 20, "health " + wounded.getHealth());
    }

    @Test
    void reaversShootFromEightTiles() {
        Agent depot = unit(UnitType.Terran_Supply_Depot, 1000 + 8 * 32);
        int healthBefore = depot.getHealth();
        simulator.addAgentA(unit(UnitType.Protoss_Reaver, 1000)).addAgentB(depot);
        simulator.simulate(1);
        assertTrue(depot.getHealth() < healthBefore);
    }

    @Test
    void longStepsShootAsOftenAsShortOnes() {
        for (UnitType type : new UnitType[]{UnitType.Terran_Marine, UnitType.Terran_Siege_Tank_Tank_Mode, UnitType.Zerg_Zergling}) {
            assertEquals(shots(type, 1), shots(type, 4), 1, type.toString());
        }
    }

    private int shots(UnitType type, int frameSkip) {
        Agent shooter = unit(type, 1000).setCanStim(false);
        new Simulator.Builder().withFrameSkip(frameSkip).build()
                .addAgentA(shooter).addAgentB(unit(UnitType.Terran_Command_Center, 1010)).simulate(400);
        return shooter.getAttackCounter();
    }

    @Test
    void spiderMinesExplodeWithinOneLongStep() {
        Agent mine = unit(UnitType.Terran_Vulture_Spider_Mine, 1000);
        UnorderedCollection<Agent> enemies = new UnorderedCollection<>();
        enemies.add(unit(UnitType.Terran_Vulture, 1030)); // The mine moves 16 pixels per frame
        new SuiciderBehavior().simUnit(4, mine, new UnorderedCollection<>(), enemies);
        assertEquals(0, mine.getHealth());
    }
}
