package ecgberht;

import ecgberht.Agents.DropShipAgent;
import ecgberht.BehaviourTrees.Build.ChoosePosition;
import ecgberht.BehaviourTrees.IslandExpansion.CheckBlockingMinerals;
import ecgberht.BehaviourTrees.Training.ChooseSituationalUnit;
import ecgberht.Modules.MacroManager;
import ecgberht.Modules.MacroManager.MacroContext;
import org.junit.jupiter.api.Test;
import org.openbw.bwapi4j.type.Order;

import static org.junit.jupiter.api.Assertions.*;

public class IslandExpansionTest {

    @Test
    void isPureIslandMap_distinguishesPureIslandFromHybridAndLand() {
        // Pure land map (no island bases) -> false
        assertFalse(GameState.isPureIslandMap(6, 0, true));
        assertFalse(GameState.isPureIslandMap(1, 0, false));

        // Hybrid map: corner islands exist, start area has ground neighbors and multiple land bases -> false
        assertFalse(GameState.isPureIslandMap(10, 2, true));
        assertFalse(GameState.isPureIslandMap(2, 2, true));

        // Pure island map: islands exist and start area has no neighbors -> true
        assertTrue(GameState.isPureIslandMap(1, 4, false));
        assertTrue(GameState.isPureIslandMap(3, 2, false));

        // Pure island-like start: only 1 land base (start) even if neighbor flag were true -> true
        assertTrue(GameState.isPureIslandMap(1, 2, true));
    }

    @Test
    void shouldTrainIslandDropship_respectsHybridLandPriorityAndUrgentVessel() {
        // No islands, already have Dropship, or urgent Science Vessel needed -> false
        assertFalse(ChooseSituationalUnit.shouldTrainIslandDropship(true, 0, 0, false, 1, false, false, false));
        assertFalse(ChooseSituationalUnit.shouldTrainIslandDropship(true, 2, 1, false, 1, false, false, false));
        assertFalse(ChooseSituationalUnit.shouldTrainIslandDropship(true, 2, 0, true, 1, false, false, false));

        // Pure island map: train Dropship even on 1 base (unless urgent Vessel or already have Dropship)
        assertTrue(ChooseSituationalUnit.shouldTrainIslandDropship(true, 3, 0, false, 1, false, true, true));

        // Hybrid map with 1 land CC and safe land base available -> do not rush Dropship
        assertFalse(ChooseSituationalUnit.shouldTrainIslandDropship(false, 2, 0, false, 1, true, false, false));

        // Hybrid map under defense or enemy rush -> wait before training island Dropship
        assertFalse(ChooseSituationalUnit.shouldTrainIslandDropship(false, 2, 0, false, 2, true, true, false));
        assertFalse(ChooseSituationalUnit.shouldTrainIslandDropship(false, 2, 0, false, 2, true, false, true));

        // Hybrid map safe with 2+ land CCs OR no safe untaken land base -> allow island Dropship
        assertTrue(ChooseSituationalUnit.shouldTrainIslandDropship(false, 2, 0, false, 2, true, false, false));
        assertTrue(ChooseSituationalUnit.shouldTrainIslandDropship(false, 2, 0, false, 1, false, false, false));
    }

    @Test
    void shouldPreferIslandExpansionOverLand_requiresAssetAndRespectsLandPriority() {
        // Without idle Dropship or stranded island worker -> never switch to island expansion
        assertFalse(ChoosePosition.shouldPreferIslandExpansionOverLand(false, 3, false, false));
        assertFalse(ChoosePosition.shouldPreferIslandExpansionOverLand(true, 4, false, false));

        // No safe untaken land base left and we have an idle Dropship or stranded worker -> take island
        assertTrue(ChoosePosition.shouldPreferIslandExpansionOverLand(false, 1, false, true));
        assertTrue(ChoosePosition.shouldPreferIslandExpansionOverLand(false, 1, true, false));

        // Hybrid map with safe land bases available: prefer land until 3 land CCs are owned
        assertFalse(ChoosePosition.shouldPreferIslandExpansionOverLand(true, 1, false, true));
        assertFalse(ChoosePosition.shouldPreferIslandExpansionOverLand(true, 2, true, true));
        assertTrue(ChoosePosition.shouldPreferIslandExpansionOverLand(true, 3, false, true));
        assertTrue(ChoosePosition.shouldPreferIslandExpansionOverLand(true, 3, true, false));
    }

    @Test
    void shouldUsePerimeterRouteForDropship_fliesDirectWhenIslandRouteIsClear() {
        // Offensive harass always uses perimeter routing
        assertTrue(DropShipAgent.shouldUsePerimeterRouteForDropship(DropShipAgent.Role.VULTURE_HARASS, 0.0));
        assertTrue(DropShipAgent.shouldUsePerimeterRouteForDropship(DropShipAgent.Role.VULTURE_HARASS, 5.0));

        // Island expansion flies direct when direct line has 0 air threat, perimeter when threatened
        assertFalse(DropShipAgent.shouldUsePerimeterRouteForDropship(DropShipAgent.Role.ISLAND_EXPANSION, 0.0));
        assertTrue(DropShipAgent.shouldUsePerimeterRouteForDropship(DropShipAgent.Role.ISLAND_EXPANSION, 0.1));
        assertTrue(DropShipAgent.shouldUsePerimeterRouteForDropship(DropShipAgent.Role.ISLAND_EXPANSION, 4.0));
    }

    @Test
    void canIssueBlockingMineralGather_enforcesCooldownAndTargetCheck() {
        assertFalse(CheckBlockingMinerals.canIssueBlockingMineralGather(100, 95, true));
        assertFalse(CheckBlockingMinerals.canIssueBlockingMineralGather(100, 90, true));
        assertFalse(CheckBlockingMinerals.canIssueBlockingMineralGather(100, 93, false));
        assertTrue(CheckBlockingMinerals.canIssueBlockingMineralGather(100, 92, false));
        assertTrue(CheckBlockingMinerals.canIssueBlockingMineralGather(200, 100, false));
    }

    @Test
    void shouldPauseTrainingForExpand_savesForIslandCommandCenterWhenSafeAndBanking200() {
        MacroManager macro = new MacroManager();
        MacroContext ctx = new MacroContext();
        ctx.stratName = "FullMech";
        ctx.myBases = 2;
        ctx.islandExpand = true;
        ctx.underAttack = false;
        ctx.availMinerals = 200;
        assertTrue(macro.shouldPauseTrainingForExpand(ctx));

        // Below 200 minerals or under attack -> keep training
        ctx.availMinerals = 199;
        assertFalse(macro.shouldPauseTrainingForExpand(ctx));

        ctx.availMinerals = 250;
        ctx.underAttack = true;
        assertFalse(macro.shouldPauseTrainingForExpand(ctx));

        // Pure 1-base island waiting for 400m -> pause at >= 200m
        ctx.myBases = 1;
        ctx.underAttack = false;
        assertTrue(macro.shouldPauseTrainingForExpand(ctx));

        // Without islandExpand on 2 bases -> never pause
        ctx.myBases = 2;
        ctx.islandExpand = false;
        assertFalse(macro.shouldPauseTrainingForExpand(ctx));
    }

    @Test
    void shouldSendNewDropshipWorkerToIsland_onlyWhenNoWorkersOnIsland() {
        assertTrue(GameState.shouldSendNewDropshipWorkerToIsland(0));
        assertFalse(GameState.shouldSendNewDropshipWorkerToIsland(1));
        assertFalse(GameState.shouldSendNewDropshipWorkerToIsland(2));
        assertFalse(GameState.shouldSendNewDropshipWorkerToIsland(3));
    }

    @Test
    void shouldStopWorkerAfterClearingMinerals_checksMiningOrdersAndCooldown() {
        // Active mineral orders with frame delta >= 8 -> true
        assertTrue(CheckBlockingMinerals.shouldStopWorkerAfterClearingMinerals(Order.ReturnMinerals, 108, 100));
        assertTrue(CheckBlockingMinerals.shouldStopWorkerAfterClearingMinerals(Order.MoveToMinerals, 120, 100));
        assertTrue(CheckBlockingMinerals.shouldStopWorkerAfterClearingMinerals(Order.MiningMinerals, 108, 100));
        assertTrue(CheckBlockingMinerals.shouldStopWorkerAfterClearingMinerals(Order.WaitForMinerals, 150, 100));

        // Cooldown delta < 8 -> false
        assertFalse(CheckBlockingMinerals.shouldStopWorkerAfterClearingMinerals(Order.ReturnMinerals, 107, 100));
        assertFalse(CheckBlockingMinerals.shouldStopWorkerAfterClearingMinerals(Order.MiningMinerals, 100, 100));

        // Non-mineral orders or null -> false
        assertFalse(CheckBlockingMinerals.shouldStopWorkerAfterClearingMinerals(Order.PlayerGuard, 120, 100));
        assertFalse(CheckBlockingMinerals.shouldStopWorkerAfterClearingMinerals(Order.Move, 120, 100));
        assertFalse(CheckBlockingMinerals.shouldStopWorkerAfterClearingMinerals(Order.PlaceBuilding, 120, 100));
        assertFalse(CheckBlockingMinerals.shouldStopWorkerAfterClearingMinerals(null, 120, 100));
    }
}
