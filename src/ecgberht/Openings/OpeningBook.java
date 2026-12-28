package ecgberht.Openings;

import bwapi.UnitType;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static ecgberht.Openings.OpeningStep.step;
import static ecgberht.Openings.OpeningStep.stepPause;

/**
 * Curated catalog of professional Brood War Terran opening build orders.
 */
public final class OpeningBook {

    private OpeningBook() {
    }

    public static OpeningPlan oneRaxFE() {
        return new OpeningPlan(
                "OneRaxFE",
                Arrays.asList(
                        step(9, UnitType.Terran_Supply_Depot, 1),
                        step(11, UnitType.Terran_Barracks, 1),
                        // The first Zerglings lose only against a Bunker with 4 Marines
                        step(14, UnitType.Terran_Marine, 1),
                        stepPause(15, UnitType.Terran_Command_Center, 2),
                        step(15, UnitType.Terran_Marine, 2),
                        step(15, UnitType.Terran_Supply_Depot, 2),
                        step(16, UnitType.Terran_Marine, 3),
                        step(16, UnitType.Terran_Bunker, 1),
                        step(16, UnitType.Terran_Marine, 4),
                        step(17, UnitType.Terran_Barracks, 2),
                        step(20, UnitType.Terran_Refinery, 1),
                        step(21, UnitType.Terran_Academy, 1),
                        step(24, UnitType.Terran_Engineering_Bay, 1),
                        step(26, UnitType.Terran_Barracks, 3)
                ),
                24 * 300,
                34,
                0,
                true,
                "BioGreedyFE"
        );
    }

    public static OpeningPlan twoRaxAcademy() {
        return new OpeningPlan(
                "TwoRaxAcademy",
                Arrays.asList(
                        step(9, UnitType.Terran_Supply_Depot, 1),
                        step(11, UnitType.Terran_Barracks, 1),
                        step(13, UnitType.Terran_Barracks, 2),
                        step(15, UnitType.Terran_Supply_Depot, 2),
                        step(16, UnitType.Terran_Refinery, 1),
                        step(18, UnitType.Terran_Academy, 1),
                        step(20, UnitType.Terran_Bunker, 1),
                        step(22, UnitType.Terran_Engineering_Bay, 1),
                        stepPause(24, UnitType.Terran_Command_Center, 2)
                ),
                24 * 300,
                34,
                0,
                false,
                "FullBioFE"
        );
    }

    public static OpeningPlan bioMechFE() {
        return new OpeningPlan(
                "BioMechFE",
                Arrays.asList(
                        step(9, UnitType.Terran_Supply_Depot, 1),
                        step(11, UnitType.Terran_Barracks, 1),
                        step(12, UnitType.Terran_Refinery, 1),
                        step(15, UnitType.Terran_Supply_Depot, 2),
                        stepPause(16, UnitType.Terran_Factory, 1),
                        step(18, UnitType.Terran_Bunker, 1),
                        stepPause(20, UnitType.Terran_Command_Center, 2),
                        step(22, UnitType.Terran_Barracks, 2),
                        step(24, UnitType.Terran_Academy, 1),
                        step(26, UnitType.Terran_Engineering_Bay, 1)
                ),
                24 * 315,
                36,
                0,
                false,
                "BioMechFE"
        );
    }

    public static OpeningPlan twoPortWraith() {
        return new OpeningPlan(
                "TwoPortWraith",
                Arrays.asList(
                        step(9, UnitType.Terran_Supply_Depot, 1),
                        step(11, UnitType.Terran_Barracks, 1),
                        step(12, UnitType.Terran_Refinery, 1),
                        step(15, UnitType.Terran_Supply_Depot, 2),
                        stepPause(16, UnitType.Terran_Factory, 1),
                        stepPause(20, UnitType.Terran_Starport, 1),
                        step(22, UnitType.Terran_Starport, 2)
                ),
                24 * 300,
                32,
                3,
                false,
                null
        );
    }

    public static OpeningPlan siegeExpand() {
        return new OpeningPlan(
                "SiegeExpand",
                Arrays.asList(
                        step(9, UnitType.Terran_Supply_Depot, 1),
                        step(12, UnitType.Terran_Barracks, 1),
                        step(12, UnitType.Terran_Refinery, 1),
                        step(15, UnitType.Terran_Supply_Depot, 2),
                        stepPause(16, UnitType.Terran_Factory, 1),
                        step(16, UnitType.Terran_Machine_Shop, 1),
                        step(19, UnitType.Terran_Bunker, 1),
                        step(19, UnitType.Terran_Siege_Tank_Tank_Mode, 1),
                        stepPause(21, UnitType.Terran_Command_Center, 2),
                        step(24, UnitType.Terran_Supply_Depot, 3),
                        step(26, UnitType.Terran_Factory, 2)
                ),
                24 * 315,
                36,
                4,
                true,
                "FullMech"
        );
    }

    public static OpeningPlan twoFacVultureTank() {
        return new OpeningPlan(
                "TwoFacVultureTank",
                Arrays.asList(
                        step(9, UnitType.Terran_Supply_Depot, 1),
                        step(11, UnitType.Terran_Barracks, 1),
                        step(12, UnitType.Terran_Refinery, 1),
                        step(15, UnitType.Terran_Supply_Depot, 2),
                        stepPause(16, UnitType.Terran_Factory, 1),
                        step(19, UnitType.Terran_Factory, 2),
                        step(21, UnitType.Terran_Supply_Depot, 3),
                        stepPause(27, UnitType.Terran_Command_Center, 2)
                ),
                24 * 330,
                38,
                3,
                false,
                "FullMech"
        );
    }

    public static OpeningPlan oneFacFE() {
        return new OpeningPlan(
                "OneFacFE",
                Arrays.asList(
                        step(9, UnitType.Terran_Supply_Depot, 1),
                        step(11, UnitType.Terran_Barracks, 1),
                        step(12, UnitType.Terran_Refinery, 1),
                        step(15, UnitType.Terran_Supply_Depot, 2),
                        stepPause(16, UnitType.Terran_Factory, 1),
                        stepPause(20, UnitType.Terran_Command_Center, 2),
                        step(21, UnitType.Terran_Supply_Depot, 3),
                        step(21, UnitType.Terran_Siege_Tank_Tank_Mode, 1),
                        step(25, UnitType.Terran_Factory, 2)
                ),
                24 * 315,
                36,
                2,
                true,
                "FullMech"
        );
    }

    public static OpeningPlan oneOneOne() {
        return new OpeningPlan(
                "OneOneOne",
                Arrays.asList(
                        step(9, UnitType.Terran_Supply_Depot, 1),
                        step(11, UnitType.Terran_Barracks, 1),
                        step(12, UnitType.Terran_Refinery, 1),
                        step(15, UnitType.Terran_Supply_Depot, 2),
                        stepPause(16, UnitType.Terran_Factory, 1),
                        step(20, UnitType.Terran_Starport, 1),
                        step(21, UnitType.Terran_Supply_Depot, 3),
                        stepPause(25, UnitType.Terran_Command_Center, 2)
                ),
                24 * 330,
                36,
                2,
                false,
                "FullMech"
        );
    }

    public static OpeningPlan fastCC() {
        return new OpeningPlan(
                "14CC",
                Arrays.asList(
                        step(9, UnitType.Terran_Supply_Depot, 1),
                        stepPause(14, UnitType.Terran_Command_Center, 2),
                        step(15, UnitType.Terran_Barracks, 1),
                        step(16, UnitType.Terran_Supply_Depot, 2),
                        step(17, UnitType.Terran_Refinery, 1),
                        step(18, UnitType.Terran_Bunker, 1),
                        step(20, UnitType.Terran_Factory, 1)
                ),
                24 * 270,
                32,
                4,
                true,
                null
        );
    }

    public static List<OpeningPlan> allOpenings() {
        return Collections.unmodifiableList(Arrays.asList(
                oneRaxFE(),
                twoRaxAcademy(),
                bioMechFE(),
                twoPortWraith(),
                siegeExpand(),
                twoFacVultureTank(),
                oneFacFE(),
                oneOneOne(),
                fastCC()
        ));
    }
}
