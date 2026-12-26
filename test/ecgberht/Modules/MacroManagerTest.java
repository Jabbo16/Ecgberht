package ecgberht.Modules;

import ecgberht.IntelligenceAgency;
import ecgberht.Modules.MacroManager.MacroContext;
import ecgberht.Modules.MacroManager.MacroPosture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import bwapi.Race;
import bwapi.UnitType;

import static org.junit.jupiter.api.Assertions.*;

public class MacroManagerTest {

    private MacroManager macro;

    @BeforeEach
    void setUp() {
        macro = new MacroManager();
    }

    private MacroContext standardBioCtx() {
        MacroContext ctx = new MacroContext();
        ctx.stratName = "FullBio";
        ctx.raxPerCC = 3;
        ctx.facPerCC = 0;
        ctx.portPerCC = 0;
        ctx.armyForAttack = 32;
        ctx.armyForExpand = 15;
        ctx.availMinerals = 200;
        ctx.availGas = 100;
        ctx.supplyLeft = 10;
        ctx.myBases = 1;
        ctx.miningWorkers = 16;
        ctx.refineries = 1;
        ctx.myArmySize = 8;
        ctx.completedBarracks = 2;
        ctx.idleBarracks = 0;
        ctx.busyBarracks = 2;
        ctx.pendingBarracks = 0;
        ctx.enemyBases = 1;
        ctx.enemyArmySupply = 4;
        ctx.enemyRace = Race.Zerg;
        ctx.posture = macro.evaluatePosture(ctx);
        return ctx;
    }

    private MacroContext standardMechCtx() {
        MacroContext ctx = new MacroContext();
        ctx.stratName = "FullMech";
        ctx.isMech = true;
        ctx.raxPerCC = 1;
        ctx.facPerCC = 2;
        ctx.portPerCC = 0;
        ctx.armyForAttack = 30;
        ctx.armyForExpand = 8;
        ctx.availMinerals = 250;
        ctx.availGas = 150;
        ctx.supplyLeft = 12;
        ctx.myBases = 2;
        ctx.miningWorkers = 22;
        ctx.refineries = 2;
        ctx.myArmySize = 12;
        ctx.tankCount = 3;
        ctx.hasSiegeStartedOrDone = true;
        ctx.completedBarracks = 1;
        ctx.completedFactories = 2;
        ctx.idleFactories = 0;
        ctx.busyFactories = 2;
        ctx.pendingFactories = 0;
        ctx.machineShops = 1;
        ctx.enemyBases = 2;
        ctx.enemyArmySupply = 8;
        ctx.enemyRace = Race.Protoss;
        ctx.posture = macro.evaluatePosture(ctx);
        return ctx;
    }

    // ==================== POSTURE EVALUATION (OPPONENT-AWARE) ====================

    @Test
    void evaluatePosture_emergencyDefenseWhenUnderAttackOrRushed() {
        MacroContext ctx = standardBioCtx();
        ctx.underAttack = true;
        assertEquals(MacroPosture.EMERGENCY_DEFENSE, macro.evaluatePosture(ctx));

        ctx.underAttack = false;
        ctx.enemyIsRushing = true;
        assertEquals(MacroPosture.EMERGENCY_DEFENSE, macro.evaluatePosture(ctx));
    }

    @Test
    void evaluatePosture_emergencyDefenseWhenHeavilyOutgunned() {
        MacroContext ctx = standardBioCtx();
        ctx.myArmySize = 8;
        ctx.enemyArmySupply = 14; // > 8 * 1.35 = 10.8
        assertEquals(MacroPosture.EMERGENCY_DEFENSE, macro.evaluatePosture(ctx));
    }

    @Test
    void evaluatePosture_armyFirstAgainstAggressiveEnemyStratOrPressure() {
        MacroContext ctx = standardBioCtx();
        ctx.enemyStrat = IntelligenceAgency.EnemyStrats.MutaliskRush;
        assertEquals(MacroPosture.ARMY_FIRST, macro.evaluatePosture(ctx));

        ctx.enemyStrat = IntelligenceAgency.EnemyStrats.Unknown;
        ctx.myArmySize = 10;
        ctx.enemyArmySupply = 10; // >= 0.9 * 10 and >= 8, below armyForAttack
        assertEquals(MacroPosture.ARMY_FIRST, macro.evaluatePosture(ctx));

        // 1-base enemy out-producing us early
        ctx.enemyArmySupply = 0;
        ctx.myArmySize = 6;
        ctx.completedBarracks = 1;
        ctx.enemyBases = 1;
        ctx.enemyProductionBuildings = 3;
        assertEquals(MacroPosture.ARMY_FIRST, macro.evaluatePosture(ctx));
    }

    @Test
    void evaluatePosture_punishOrMatchGreedWhenEnemyFastExpands() {
        MacroContext ctx = standardBioCtx();
        ctx.myBases = 1;
        ctx.enemyBases = 2;
        ctx.myArmySize = 10;
        ctx.enemyArmySupply = 4;
        assertEquals(MacroPosture.PUNISH_OR_MATCH_GREED, macro.evaluatePosture(ctx));

        ctx.enemyBases = 1;
        ctx.enemyStrat = IntelligenceAgency.EnemyStrats.ProtossFE;
        assertEquals(MacroPosture.PUNISH_OR_MATCH_GREED, macro.evaluatePosture(ctx));
    }

    @Test
    void evaluatePosture_standardMacroInBalancedGame() {
        MacroContext ctx = standardBioCtx();
        assertEquals(MacroPosture.STANDARD_MACRO, macro.evaluatePosture(ctx));
    }

    // ==================== BARRACKS SCALING & ANTI-SPAM ====================

    @Test
    void barracks_allowsFirstAndProxyBBSSecond() {
        MacroContext ctx = standardBioCtx();
        ctx.completedBarracks = 0;
        assertTrue(macro.shouldBuildDuplicateBarracks(ctx, 0, 3));

        ctx.stratName = "ProxyBBS";
        ctx.miningWorkers = 6;
        ctx.myArmySize = 0;
        ctx.idleBarracks = 1;
        assertTrue(macro.shouldBuildDuplicateBarracks(ctx, 1, 2));
    }

    @Test
    void barracks_blocksDuplicateWhenExistingIdleOrPending() {
        MacroContext ctx = standardBioCtx();
        ctx.idleBarracks = 1;
        assertFalse(macro.shouldBuildDuplicateBarracks(ctx, 2, 6));

        ctx.idleBarracks = 0;
        ctx.pendingBarracks = 1;
        assertFalse(macro.shouldBuildDuplicateBarracks(ctx, 2, 6));
    }

    @Test
    void barracks_blocksBurstSpamOnEmptySecondBase() {
        // Just completed 2nd CC with 18 mining SCVs -> strategyMax jumps to 6, must NOT spam 4th-6th Rax
        MacroContext ctx = standardBioCtx();
        ctx.myBases = 2;
        ctx.miningWorkers = 18;
        ctx.completedBarracks = 3;
        ctx.busyBarracks = 3;
        ctx.myArmySize = 12;
        assertFalse(macro.shouldBuildDuplicateBarracks(ctx, 3, 6)); // 4th Rax needs >= 22 mining SCVs

        ctx.miningWorkers = 22;
        assertTrue(macro.shouldBuildDuplicateBarracks(ctx, 3, 6));
    }

    @Test
    void barracks_requiresMinimumArmyBeforeThirdBarracks() {
        MacroContext ctx = standardBioCtx();
        ctx.miningWorkers = 18;
        ctx.myArmySize = 3; // too little army for 3rd Rax
        assertFalse(macro.shouldBuildDuplicateBarracks(ctx, 2, 3));

        ctx.myArmySize = 6;
        assertTrue(macro.shouldBuildDuplicateBarracks(ctx, 2, 3));

        // Under ARMY_FIRST posture, threshold rises to 8
        ctx.posture = MacroPosture.ARMY_FIRST;
        assertFalse(macro.shouldBuildDuplicateBarracks(ctx, 2, 3));
        ctx.myArmySize = 8;
        assertTrue(macro.shouldBuildDuplicateBarracks(ctx, 2, 3));
    }

    @Test
    void barracks_blockedUnderEmergencyDefenseUnlessBankedSurplus() {
        MacroContext ctx = standardBioCtx();
        ctx.posture = MacroPosture.EMERGENCY_DEFENSE;
        ctx.availMinerals = 200;
        assertFalse(macro.shouldBuildDuplicateBarracks(ctx, 2, 6));

        ctx.availMinerals = 380;
        assertTrue(macro.shouldBuildDuplicateBarracks(ctx, 2, 6));
    }

    @Test
    void barracks_surplusBypassAndHardCap() {
        MacroContext ctx = standardBioCtx();
        ctx.myArmySize = 2;
        ctx.miningWorkers = 14;
        ctx.availMinerals = 460;
        ctx.idleBarracks = 0;
        ctx.pendingBarracks = 0;
        ctx.supplyLeft = 8;
        assertTrue(macro.shouldBuildDuplicateBarracks(ctx, 2, 3));

        // Above strategyMax=6: requires >= 600m, capped at strategyMax+2=8
        ctx.availMinerals = 550;
        assertFalse(macro.shouldBuildDuplicateBarracks(ctx, 6, 6));
        ctx.availMinerals = 650;
        assertTrue(macro.shouldBuildDuplicateBarracks(ctx, 6, 6));
        assertFalse(macro.shouldBuildDuplicateBarracks(ctx, 8, 6));
    }

    // ==================== FACTORY SCALING & ANTI-SPAM ====================

    @Test
    void factory_blocksWhenIdlePendingLowWorkersOrLowGas() {
        MacroContext ctx = standardMechCtx();
        assertTrue(macro.shouldBuildDuplicateFactory(ctx, 2, 4)); // 22 SCVs >= 20, 2 ref, 12 army

        ctx.idleFactories = 1;
        assertFalse(macro.shouldBuildDuplicateFactory(ctx, 2, 4));

        ctx.idleFactories = 0;
        ctx.pendingFactories = 1;
        assertFalse(macro.shouldBuildDuplicateFactory(ctx, 2, 4));

        ctx.pendingFactories = 0;
        ctx.miningWorkers = 17; // < 20 for 3rd Factory
        assertFalse(macro.shouldBuildDuplicateFactory(ctx, 2, 4));

        ctx.miningWorkers = 22;
        ctx.refineries = 1;
        ctx.availGas = 100; // cannot sustain 3rd Factory on 1 refinery without gas surplus
        assertFalse(macro.shouldBuildDuplicateFactory(ctx, 2, 4));

        ctx.refineries = 2;
        ctx.myArmySize = 4; // too small army for 3rd Factory
        assertFalse(macro.shouldBuildDuplicateFactory(ctx, 2, 4));
    }

    @Test
    void factory_supportsTwoFacOpenersProperly() {
        MacroContext ctx = standardMechCtx();
        ctx.stratName = "VultureRush";
        ctx.myBases = 1;
        ctx.miningWorkers = 12;
        ctx.completedFactories = 1;
        ctx.busyFactories = 1;
        ctx.idleFactories = 0;
        ctx.pendingFactories = 0;
        ctx.myArmySize = 0;
        assertTrue(macro.shouldBuildDuplicateFactory(ctx, 1, 2));

        // Cannot build 3rd Factory on 1 base in VultureRush (strategyMax=2) without huge surplus
        assertFalse(macro.shouldBuildDuplicateFactory(ctx, 2, 2));
    }

    // ==================== MACHINE SHOPS, BAYS, STARPORTS ====================

    @Test
    void machineShop_ratioSavesGasAndLeavesVultureFactoriesFree() {
        assertEquals(1, macro.desiredMachineShopCount("FullMech", 1, false));
        assertEquals(2, macro.desiredMachineShopCount("FullMech", 2, false));
        assertEquals(2, macro.desiredMachineShopCount("FullMech", 3, false));
        assertEquals(3, macro.desiredMachineShopCount("FullMech", 4, false));
        assertEquals(3, macro.desiredMachineShopCount("FullMech", 5, false));
        assertEquals(4, macro.desiredMachineShopCount("FullMech", 6, false));

        assertEquals(1, macro.desiredMachineShopCount("VultureRush", 3, false));
        assertEquals(2, macro.desiredMachineShopCount("BioMech", 2, true));

        // Second Machine Shop waits for 1st Tank / Siege / gas >= 150
        MacroContext ctx = standardMechCtx();
        ctx.completedFactories = 2;
        ctx.machineShops = 1;
        ctx.tankCount = 0;
        ctx.hasSiegeStartedOrDone = false;
        ctx.availGas = 80;
        assertFalse(macro.shouldBuildMachineShop(ctx));

        ctx.tankCount = 1;
        assertTrue(macro.shouldBuildMachineShop(ctx));
    }

    @Test
    void secondBay_blockedEarlyOrUnderPressure() {
        MacroContext ctx = standardBioCtx();
        ctx.completedBays = 1;
        ctx.myBases = 1;
        ctx.miningWorkers = 18;
        assertFalse(macro.shouldBuildSecondBay(ctx));

        ctx.myBases = 2;
        ctx.miningWorkers = 26;
        assertTrue(macro.shouldBuildSecondBay(ctx));

        ctx.posture = MacroPosture.ARMY_FIRST;
        assertFalse(macro.shouldBuildSecondBay(ctx));

        ctx.posture = MacroPosture.EMERGENCY_DEFENSE;
        ctx.availMinerals = 500;
        ctx.availGas = 300;
        assertFalse(macro.shouldBuildSecondBay(ctx));
    }

    @Test
    void starport_onlyDuplicatesInAirOpenersOrLateSurplus() {
        MacroContext ctx = standardMechCtx();
        assertFalse(macro.shouldBuildDuplicateStarport(ctx, 1, 0));

        ctx.stratName = "TwoPortWraith";
        ctx.pendingStarports = 1; // 1st Starport still building -> 2nd Starport still allowed back-to-back
        assertTrue(macro.shouldBuildDuplicateStarport(ctx, 1, 2));
        assertFalse(macro.shouldBuildDuplicateStarport(ctx, 2, 2));
    }

    // ==================== EXPANSION & ATTACK TIMINGS ====================

    @Test
    void expand_adjustsThresholdToOpponentStateAndOnlyPausesOnOneBaseFE() {
        MacroContext ctx = standardBioCtx();
        ctx.posture = MacroPosture.STANDARD_MACRO;
        assertEquals(15, macro.effectiveArmyForExpand(ctx, 15));

        ctx.posture = MacroPosture.PUNISH_OR_MATCH_GREED;
        assertEquals(10, macro.effectiveArmyForExpand(ctx, 15)); // faster expansion to match greedy enemy

        ctx.posture = MacroPosture.EMERGENCY_DEFENSE;
        ctx.enemyArmySupply = 18;
        assertTrue(macro.effectiveArmyForExpand(ctx, 15) >= 24);

        // Pause training for expand: ONLY safe 1-base GreedyFE / 14CC / iReallyWantToExpand
        ctx.stratName = "BioGreedyFE";
        ctx.myBases = 1;
        ctx.underAttack = false;
        ctx.enemyIsRushing = false;
        assertTrue(macro.shouldPauseTrainingForExpand(ctx));

        ctx.myBases = 2; // never freeze army for 3rd+ base while the current ones have free patches
        ctx.mineralPatches = 17;
        ctx.totalWorkers = 20;
        assertFalse(macro.shouldPauseTrainingForExpand(ctx));

        ctx.myBases = 1;
        ctx.underAttack = true;
        assertFalse(macro.shouldPauseTrainingForExpand(ctx));
    }

    @Test
    void attack_punishesGreedyEnemyAndRespectsLargerEnemyArmy() {
        MacroContext ctx = standardBioCtx();
        ctx.armyForAttack = 30;
        ctx.myArmySize = 22; // below 0.85 * 30 = 25.5
        ctx.enemyBases = 2;
        ctx.enemyArmySupply = 6;
        ctx.enemyStaticDefenseCount = 1;
        ctx.posture = MacroPosture.PUNISH_OR_MATCH_GREED;
        assertTrue(macro.shouldAttack(ctx, true)); // punishes greedy enemy early!
        assertFalse(macro.shouldAttack(ctx, false)); // still respects required units/tech (e.g. Stim/Medics)

        // Hold back when known enemy army is much larger
        ctx.posture = MacroPosture.STANDARD_MACRO;
        ctx.myArmySize = 26;
        ctx.enemyArmySupply = 40; // > 26 * 1.35 = 35.1
        assertFalse(macro.shouldAttack(ctx, true));

        // Attack once exceeding 120% threshold
        ctx.myArmySize = 37;
        assertTrue(macro.shouldAttack(ctx, true));

        ctx.cannotSeeDarkTemplars = true;
        assertFalse(macro.shouldAttack(ctx, true));
    }

    @Test
    void combatUnitWeights_filtersNonCombatAndWeightsProperly() {
        assertEquals(0, MacroManager.getCombatUnitWeight(UnitType.Terran_SCV));
        assertEquals(0, MacroManager.getCombatUnitWeight(UnitType.Zerg_Overlord));
        assertEquals(0, MacroManager.getCombatUnitWeight(UnitType.Zerg_Larva));
        assertEquals(0, MacroManager.getCombatUnitWeight(UnitType.Terran_Vulture_Spider_Mine));
        assertEquals(0, MacroManager.getCombatUnitWeight(UnitType.Protoss_Pylon));
        assertEquals(1, MacroManager.getCombatUnitWeight(UnitType.Terran_Marine));
        assertEquals(2, MacroManager.getCombatUnitWeight(UnitType.Protoss_Dragoon));
        assertEquals(3, MacroManager.getCombatUnitWeight(UnitType.Terran_Siege_Tank_Siege_Mode));
        assertEquals(5, MacroManager.getCombatUnitWeight(UnitType.Protoss_Carrier));
    }

    // ==================== PRODUCTION ANTI-DEADLOCK GUARDS ====================

    @Test
    void tankAndVultureProduction_neverDeadlocksWithZeroMarinesOrAddonFreeFactories() {
        // Pure Mech strategies must keep producing Tanks even when 0 Marines exist (e.g., Barracks floated or Marines died)
        assertTrue(MacroManager.canTrainTankByRatio("FullMech", 4, 0));
        assertTrue(MacroManager.canTrainTankByRatio("MechGreedyFE", 6, 0));
        assertTrue(MacroManager.canTrainTankByRatio("JoyORush", 2, 0));
        // BioMech also never deadlocks at 0 Marines
        assertTrue(MacroManager.canTrainTankByRatio("BioMech", 2, 0));

        // Addon-free Factory must keep building Vultures when low on gas or floating minerals
        assertTrue(MacroManager.canTrainVultureNow("FullMech", 4, 1, true, 250, 40));
        assertTrue(MacroManager.canTrainVultureNow("FullMech", 4, 1, true, 220, 150));
        // Without addon-free Factory and above Vulture:Tank ratio, defer to Tanks
        assertFalse(MacroManager.canTrainVultureNow("FullMech", 4, 1, false, 220, 150));
    }

    @Test
    void criticalTechSaving_neverDeadlocksWithoutIdleTechOrGasOrDuringDefense() {
        // Pause 0-gas training when Academy is idle, gas is close, minerals tight, not under defense
        assertTrue(MacroManager.shouldPauseForCriticalTech(true, false, false, true, true, 90, 80, 100, 100, false));
        // Never pause when under defense
        assertFalse(MacroManager.shouldPauseForCriticalTech(true, false, false, true, true, 90, 80, 100, 100, true));
        // Never pause when no idle tech building exists (e.g. researching another upgrade or no Machine Shop)
        assertFalse(MacroManager.shouldPauseForCriticalTech(true, false, false, false, true, 90, 80, 100, 100, false));
        // Never pause when gas is far away (e.g. 0 gas / refinery lost)
        assertFalse(MacroManager.shouldPauseForCriticalTech(true, false, false, true, false, 90, 0, 100, 100, false));
        assertFalse(MacroManager.shouldPauseForCriticalTech(true, false, false, true, true, 90, 20, 100, 100, false));

        // Gas saving stops once we have plenty of gas above tech cost + buffer
        assertTrue(MacroManager.shouldSaveGasForTech(true, false, false, true, true, 120, 150));
        assertFalse(MacroManager.shouldSaveGasForTech(true, false, false, true, true, 250, 150));
        assertFalse(MacroManager.shouldSaveGasForTech(true, false, false, false, true, 120, 150));
    }

    @Test
    void supplyGateAndFacilityLatency_preventTrainingStallsAndDoubleQueueing() {
        // Physically cannot train if supplyLeft < unit supply
        assertTrue(MacroManager.shouldBlockTrainingForSupply(2, 4, true, 200, 500, 150));
        // With supplyLeft=4 and NO depot pending, block if low minerals (save for 100m depot)
        assertTrue(MacroManager.shouldBlockTrainingForSupply(4, 2, false, 100, 90, 50));
        // With supplyLeft=4 and plenty of minerals for BOTH depot + unit -> do NOT deadlock production!
        assertFalse(MacroManager.shouldBlockTrainingForSupply(4, 2, false, 100, 200, 50));
        // With depot pending and enough supply -> allow training
        assertFalse(MacroManager.shouldBlockTrainingForSupply(4, 4, true, 100, 150, 150));

        // Per-facility latency guard prevents double-queueing the same building on consecutive frames
        macro.recordFacilityTrainOrder(77, 1000);
        assertTrue(macro.isFacilityRecentlyOrdered(77, 1002, 2));
        assertFalse(macro.isFacilityRecentlyOrdered(77, 1005, 2));
        assertFalse(macro.isFacilityRecentlyOrdered(88, 1002, 2));
    }

    @Test
    void oneBaseTankSiegeAndLateExpand_neverDeadlockOnBioProduction() {
        // 1-base Siege Mode saving is enabled once a Machine Shop is already built and idle
        assertTrue(MacroManager.shouldConsiderSiegeModeSaving(true, 1, true));
        assertFalse(MacroManager.shouldConsiderSiegeModeSaving(true, 1, false));
        assertTrue(MacroManager.shouldConsiderSiegeModeSaving(true, 2, false));
        assertFalse(MacroManager.shouldConsiderSiegeModeSaving(false, 2, true));

        // Bio yields minerals briefly to an idle Tank Factory with >=100 gas even before Siege starts
        assertTrue(MacroManager.shouldYieldBioForTank(true, true, false, true, 100, 120, 8, false));
        assertTrue(MacroManager.shouldYieldBioForTank(true, true, false, true, 100, 120, 6, true));
        // Emergency defense with <4 Marines must still train Marines
        assertFalse(MacroManager.shouldYieldBioForTank(true, true, false, true, 100, 120, 2, true));
        // Do not yield when already floating >=200 minerals or lacking 100 gas
        assertFalse(MacroManager.shouldYieldBioForTank(true, true, false, true, 220, 120, 8, false));
        assertFalse(MacroManager.shouldYieldBioForTank(true, true, false, true, 100, 80, 8, false));

        // 1-base FullBio/BioMech past 06:00 with healthy army pauses training briefly to expand
        MacroContext late1Base = standardBioCtx();
        late1Base.stratName = "FullBio";
        late1Base.myBases = 1;
        late1Base.frameCount = 24 * 60 * 6;
        late1Base.myArmySize = 12;
        late1Base.availMinerals = 200;
        late1Base.underAttack = false;
        late1Base.enemyIsRushing = false;
        assertTrue(macro.shouldPauseTrainingForExpand(late1Base));

        late1Base.underAttack = true;
        assertFalse(macro.shouldPauseTrainingForExpand(late1Base));
        late1Base.underAttack = false;
        late1Base.proxy = true;
        assertFalse(macro.shouldPauseTrainingForExpand(late1Base));
    }

    @Test
    void singleScoutingWorkerDoesNotTriggerRealBaseAttack() {
        // Lone scouting Probe/SCV/Drone orbiting main base must not trigger underAttack / EMERGENCY_DEFENSE
        assertFalse(MacroManager.isUnderRealBaseAttack(false, 0, 0, 0));
        assertFalse(MacroManager.isUnderRealBaseAttack(true, 0, 0, 0));
        assertFalse(MacroManager.isUnderRealBaseAttack(true, 0, 0, 1));
        // 2+ enemy workers (worker rush), any enemy building (proxy/cannon), or any combat unit DOES trigger
        assertTrue(MacroManager.isUnderRealBaseAttack(true, 0, 0, 2));
        assertTrue(MacroManager.isUnderRealBaseAttack(true, 0, 1, 0));
        assertTrue(MacroManager.isUnderRealBaseAttack(true, 1, 0, 0));
        assertFalse(MacroManager.isUnderRealBaseAttack(false, 2, 1, 3));
    }

    @Test
    void fullBioFEAndBioMechFE_pauseTrainingToAccelerateNaturalExpand() {
        MacroContext ctx = standardBioCtx();
        ctx.stratName = "FullBioFE";
        ctx.myBases = 1;
        ctx.underAttack = false;
        ctx.enemyIsRushing = false;
        ctx.completedBarracks = 2;
        ctx.frameCount = 24 * 200;
        ctx.myArmySize = 6;
        assertTrue(macro.shouldPauseTrainingForExpand(ctx));

        ctx.stratName = "BioMechFE";
        ctx.myArmySize = 2;
        ctx.frameCount = 24 * 255;
        assertTrue(macro.shouldPauseTrainingForExpand(ctx));

        ctx.completedBarracks = 1;
        assertFalse(macro.shouldPauseTrainingForExpand(ctx));

        ctx.completedBarracks = 2;
        ctx.underAttack = true;
        assertFalse(macro.shouldPauseTrainingForExpand(ctx));

        ctx.underAttack = false;
        ctx.enemyIsRushing = true;
        assertFalse(macro.shouldPauseTrainingForExpand(ctx));

        ctx.enemyIsRushing = false;
        ctx.myBases = 2;
        ctx.mineralPatches = 17;
        ctx.totalWorkers = 20;
        assertFalse(macro.shouldPauseTrainingForExpand(ctx));
    }

    @Test
    void nextBase_afterAnEarlyNexusComparesSupplyWithSupply() {
        MacroContext ctx = nexusThirdCtx();
        ctx.posture = macro.evaluatePosture(ctx);
        assertEquals(MacroPosture.EMERGENCY_DEFENSE, ctx.posture);
        assertTrue(MacroManager.shouldTakeNextBase(ctx));
        assertTrue(macro.shouldPauseTrainingForExpand(ctx));

        ctx.fastNexus = false;
        assertFalse(MacroManager.shouldTakeNextBase(ctx));

        ctx = nexusThirdCtx();
        ctx.enemyArmySupply = 28; // more than 1.35 times our 20
        assertFalse(MacroManager.shouldTakeNextBase(ctx));

        ctx = nexusThirdCtx();
        ctx.myBases = 3;
        ctx.posture = MacroPosture.EMERGENCY_DEFENSE;
        assertFalse(MacroManager.shouldTakeNextBase(ctx));
    }

    @Test
    void nextBase_afterAnEarlyNexusKeepsTheOtherGuards() {
        MacroContext ctx = nexusThirdCtx();
        ctx.nextBaseUnsafe = true;
        assertFalse(MacroManager.shouldTakeNextBase(ctx));
        assertFalse(macro.shouldPauseTrainingForExpand(ctx)); // no Command Center comes, so units go on

        ctx = nexusThirdCtx();
        ctx.underAttack = true;
        assertFalse(MacroManager.shouldTakeNextBase(ctx));

        ctx = nexusThirdCtx();
        ctx.enemyIsRushing = true;
        assertFalse(MacroManager.shouldTakeNextBase(ctx));

        ctx = nexusThirdCtx();
        ctx.simLosing = true;
        assertFalse(MacroManager.shouldTakeNextBase(ctx));
    }

    // 8 units with Tanks against 12 Dragoons
    private MacroContext nexusThirdCtx() {
        MacroContext ctx = twoBaseCtx(34);
        ctx.fastNexus = true;
        ctx.myArmySize = 8;
        ctx.enemyArmySupply = 24;
        return ctx;
    }

    /** Two bases with 17 patches, an even army and as many bases as the enemy. */
    private MacroContext twoBaseCtx(int mineralWorkers) {
        MacroContext ctx = standardBioCtx();
        ctx.stratName = "SiegeExpand";
        ctx.armyForExpand = 4;
        ctx.myBases = 2;
        ctx.enemyBases = 2;
        ctx.mineralPatches = 17;
        ctx.refineries = 2;
        ctx.totalWorkers = mineralWorkers + 6;
        ctx.myArmySize = 20;
        ctx.myArmySupply = 20;
        ctx.enemyArmySupply = 20;
        ctx.underAttack = false;
        ctx.enemyIsRushing = false;
        ctx.enemyRace = Race.Protoss;
        ctx.enemyStrat = IntelligenceAgency.EnemyStrats.Unknown;
        ctx.posture = MacroPosture.STANDARD_MACRO;
        return ctx;
    }

    @Test
    void nextBase_waitsForFullBasesAndThenSavesForIt() {
        assertFalse(MacroManager.shouldTakeNextBase(twoBaseCtx(30)));

        MacroContext full = twoBaseCtx(31);
        assertTrue(MacroManager.shouldTakeNextBase(full));
        assertTrue(macro.shouldPauseTrainingForExpand(full));

        full.miningWorkers = 10; // SCVs that repair or fight still count
        assertTrue(MacroManager.shouldTakeNextBase(full));

        MacroContext fourBases = twoBaseCtx(0); // with 75 places, SCV training stops at 65
        fourBases.myBases = 4;
        fourBases.mineralPatches = 33;
        fourBases.refineries = 4;
        fourBases.totalWorkers = 61;
        assertFalse(MacroManager.shouldTakeNextBase(fourBases));
        fourBases.totalWorkers = 62;
        assertTrue(MacroManager.shouldTakeNextBase(fourBases));

        full.myBases = 1; // the natural has its own rules
        assertFalse(MacroManager.shouldTakeNextBase(full));
    }

    @Test
    void nextBase_isNotTakenWhileDefendingOrWithASmallerArmy() {
        MacroContext ctx = twoBaseCtx(34);
        ctx.posture = MacroPosture.EMERGENCY_DEFENSE;
        assertFalse(MacroManager.shouldTakeNextBase(ctx));

        ctx = twoBaseCtx(34);
        ctx.simLosing = true;
        assertFalse(MacroManager.shouldTakeNextBase(ctx));

        ctx = twoBaseCtx(34);
        ctx.enemyArmySupply = 24;
        assertFalse(MacroManager.shouldTakeNextBase(ctx));

        ctx = twoBaseCtx(34);
        ctx.armyForExpand = 21;
        assertFalse(MacroManager.shouldTakeNextBase(ctx));
    }

    @Test
    void nextBase_matchesTheEnemyEarlierUnlessWeCanPressWithABiggerArmy() {
        MacroContext ctx = twoBaseCtx(26);
        assertFalse(MacroManager.shouldTakeNextBase(ctx));
        ctx.enemyBases = 3;
        assertTrue(MacroManager.shouldTakeNextBase(ctx));

        ctx.myArmySupply = 30; // first press with two bases
        assertFalse(MacroManager.shouldTakeNextBase(ctx));
        ctx.totalWorkers = 40; // and expand behind the attack once they are full
        assertTrue(MacroManager.shouldTakeNextBase(ctx));
    }

    @Test
    void nextBase_dependsOnTheEnemyRaceAndStrategy() {
        MacroContext zerg = twoBaseCtx(26);
        zerg.enemyRace = Race.Zerg;
        zerg.enemyBases = 3; // one more than ours is normal for Zerg
        assertFalse(MacroManager.shouldTakeNextBase(zerg));
        zerg.enemyBases = 4;
        assertTrue(MacroManager.shouldTakeNextBase(zerg));
        zerg.myArmySize = 19;
        assertFalse(MacroManager.shouldTakeNextBase(zerg));

        MacroContext terran = twoBaseCtx(34);
        terran.enemyRace = Race.Terran;
        assertTrue(MacroManager.shouldTakeNextBase(terran));
        terran.enemyArmySupply = 21;
        assertFalse(MacroManager.shouldTakeNextBase(terran));

        MacroContext push = twoBaseCtx(34);
        push.enemyStrat = IntelligenceAgency.EnemyStrats.MechRush;
        assertFalse(MacroManager.shouldTakeNextBase(push));
        push.myArmySupply = 22;
        assertTrue(MacroManager.shouldTakeNextBase(push));
    }
}
