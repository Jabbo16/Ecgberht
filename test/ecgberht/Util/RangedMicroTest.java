package ecgberht.Util;

import ecgberht.Util.RangedMicro.IrradiateAction;
import ecgberht.Util.RangedMicro.RangedAction;
import ecgberht.Util.RangedMicro.RangedDecisionContext;
import org.junit.jupiter.api.Test;
import bwapi.UnitType;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class RangedMicroTest {

    private RangedDecisionContext marineVsZealotCtx(int cooldown, double dist) {
        RangedDecisionContext ctx = new RangedDecisionContext();
        ctx.myRange = 128.0;
        ctx.mySpeed = 4.0;
        ctx.targetRange = 15.0; // Zealot melee
        ctx.targetTopSpeed = 4.0;
        ctx.weaponCooldown = cooldown;
        ctx.remainingLatencyFrames = 2;
        ctx.distToTarget = dist;
        return ctx;
    }

    @Test
    void marineVsZealot_stutterStepsDuringFullCooldownAndShootsWhenReady() {
        // Weapon ready (cooldown <= 3 with latency 2 -> effectiveCooldown <= 1) -> SHOOT!
        assertEquals(RangedAction.SHOOT_TARGET, RangedMicro.decideRangedAction(marineVsZealotCtx(0, 110)));
        assertEquals(RangedAction.SHOOT_TARGET, RangedMicro.decideRangedAction(marineVsZealotCtx(3, 110)));

        // Immediately after firing (cooldown 14 down to 4 -> effectiveCooldown 12..2) -> KITE_BACK!
        // Works for both normal Marine (15f cooldown) and Stimmed Marine (7-8f cooldown) with NO 10-frame lock!
        assertEquals(RangedAction.KITE_BACK, RangedMicro.decideRangedAction(marineVsZealotCtx(14, 110)));
        assertEquals(RangedAction.KITE_BACK, RangedMicro.decideRangedAction(marineVsZealotCtx(7, 110)));
        assertEquals(RangedAction.KITE_BACK, RangedMicro.decideRangedAction(marineVsZealotCtx(4, 110)));
    }

    @Test
    void attackAnimation_neverInterruptsShot() {
        RangedDecisionContext ctx = marineVsZealotCtx(14, 40);
        ctx.isAttackFrame = true;
        assertEquals(RangedAction.WAIT_ATTACK_ANIMATION, RangedMicro.decideRangedAction(ctx));

        ctx.isAttackFrame = false;
        ctx.isStartingAttack = true;
        assertEquals(RangedAction.WAIT_ATTACK_ANIMATION, RangedMicro.decideRangedAction(ctx));
    }

    @Test
    void marineVsSiegedTankAndBuildings_movesCloserWhenSafeAndKitesIfMeleeNearby() {
        RangedDecisionContext ctx = new RangedDecisionContext();
        ctx.myRange = 128.0;
        ctx.targetRange = 384.0;
        ctx.targetTopSpeed = 0.0;
        ctx.weaponCooldown = 10;
        ctx.remainingLatencyFrames = 2;
        ctx.distToTarget = 120.0;
        ctx.targetIsSiegedTank = true;

        assertEquals(RangedAction.MOVE_CLOSER, RangedMicro.decideRangedAction(ctx));

        // An unsieged Siege Tank fighting in Tank Mode must NEVER dive into 32px melee of an enemy Sieged Tank!
        RangedDecisionContext tankCtx = new RangedDecisionContext();
        tankCtx.isTankMode = true;
        tankCtx.myRange = 224.0;
        tankCtx.targetRange = 384.0;
        tankCtx.targetTopSpeed = 0.0;
        tankCtx.weaponCooldown = 25;
        tankCtx.remainingLatencyFrames = 2;
        tankCtx.distToTarget = 200.0;
        tankCtx.distToSquadCenter = 240.0;
        tankCtx.targetIsSiegedTank = true;
        assertEquals(RangedAction.SHOOT_TARGET, RangedMicro.decideRangedAction(tankCtx),
                "Unsieged Tank must never MOVE_CLOSER into melee of an enemy Sieged Tank");

        // If a Zealot/Zergling gets close while fighting the tank, kite away instead of walking into melee!
        ctx.hasCloseMeleeThreat = true;
        ctx.closestMeleeDist = 60.0;
        assertEquals(RangedAction.KITE_BACK, RangedMicro.decideRangedAction(ctx));
    }

    @Test
    void bunkerPlacement_doesNotBuildNaturalBunkerWhenDefendingMainAgainstZealotRush() {
        // Zealot rush detected -> defendPosition at mainChoke, 1 CC, not expanding -> MAIN bunker!
        assertFalse(RangedMicro.shouldPlaceBunkerAtNatural(true, true, false, true, 1, false, false, false));

        // 2 CCs or actively expanding -> NATURAL bunker!
        assertTrue(RangedMicro.shouldPlaceBunkerAtNatural(true, false, true, false, 2, false, false, false));
        assertTrue(RangedMicro.shouldPlaceBunkerAtNatural(true, false, false, false, 1, true, false, false));

        // GreedyFE / 14CC with no rush -> NATURAL bunker!
        assertTrue(RangedMicro.shouldPlaceBunkerAtNatural(true, false, false, false, 1, false, false, true));
    }

    @Test
    void bunkerGarrison_preGarrisonsDuringRushDefenseOrApproachingEnemies() {
        assertTrue(RangedMicro.shouldGarrisonBunker(false, true, false, false));
        assertTrue(RangedMicro.shouldGarrisonBunker(false, false, true, false));
        assertTrue(RangedMicro.shouldGarrisonBunker(false, false, false, true));
        assertTrue(RangedMicro.shouldGarrisonBunker(true, false, false, false));
        assertFalse(RangedMicro.shouldGarrisonBunker(false, false, false, false));
    }

    @Test
    void bunkerGarrison_ignoresMutalisksOutOfItsRange() {
        assertFalse(RangedMicro.threatensBunker(true, true, 400, 640));
        assertTrue(RangedMicro.threatensBunker(true, false, 200, 640));
        assertFalse(RangedMicro.threatensBunker(true, false, 260, 640));
        assertTrue(RangedMicro.threatensBunker(true, true, 260, 640));
        assertTrue(RangedMicro.threatensBunker(false, false, 400, 640));
        assertFalse(RangedMicro.threatensBunker(false, true, 700, 640));
    }

    @Test
    void antiLurkerMicro_retreatsFromUndetectedOrSmallGroupsAndSpreadsLaterally() {
        RangedDecisionContext undetected = marineVsZealotCtx(0, 160);
        undetected.nearUndetectedLurker = true;
        assertEquals(RangedAction.KITE_BACK, RangedMicro.decideRangedAction(undetected));

        // Do not trickle 2 Marines into a burrowed Lurker
        RangedDecisionContext smallBio = marineVsZealotCtx(0, 150);
        smallBio.targetIsBurrowedLurker = true;
        smallBio.nearbyAlliedAttackers = 2;
        assertEquals(RangedAction.KITE_BACK, RangedMicro.decideRangedAction(smallBio));

        // Mass bio (>= 4 attackers) with weapon ready shoots detected Lurker, spreads on cooldown
        smallBio.nearbyAlliedAttackers = 6;
        assertEquals(RangedAction.SHOOT_TARGET, RangedMicro.decideRangedAction(smallBio));
        smallBio.weaponCooldown = 10;
        assertEquals(RangedAction.KITE_BACK, RangedMicro.decideRangedAction(smallBio));

        // Even and odd unit IDs fan to opposite sides perpendicular to the Lurker spine line
        int[] left = RangedMicro.computeLurkerSpreadOffset(500, 500, 500, 350, 10, 160);
        int[] right = RangedMicro.computeLurkerSpreadOffset(500, 500, 500, 350, 11, 160);
        assertTrue((left[0] - 500) * (right[0] - 500) < 0, "Units must fan to opposite lateral sides of the Lurker");
    }

    @Test
    void neverKitesNonAttackingOrFleeingTargets() {
        // Vector fleeing detection
        assertTrue(RangedMicro.isTargetFleeing(100, 100, 200, 100, 3.0, 0.0), "Target running away -> fleeing");
        assertFalse(RangedMicro.isTargetFleeing(100, 100, 200, 100, -3.0, 0.0), "Target charging toward us -> not fleeing");
        assertFalse(RangedMicro.isTargetFleeing(100, 100, 200, 100, 0.0, 0.0), "Stationary target -> not fleeing");

        // Harmless target (e.g. Overlord/Shuttle/Medic/High Templar: targetCanAttackMe = false, targetRange = 0)
        RangedDecisionContext harmless = new RangedDecisionContext();
        harmless.myRange = 128.0;
        harmless.targetRange = 0.0;
        harmless.targetTopSpeed = 3.5;
        harmless.targetCanAttackMe = false;
        harmless.weaponCooldown = 12;
        harmless.remainingLatencyFrames = 2;
        harmless.distToTarget = 110.0;
        assertNotEquals(RangedAction.KITE_BACK, RangedMicro.decideRangedAction(harmless),
                "Must never kite a unit that cannot attack us");
        assertEquals(RangedAction.MOVE_CLOSER, RangedMicro.decideRangedAction(harmless));

        // Fleeing melee enemy (e.g. Zealot/Zergling running away) -> chase, NEVER kite back!
        RangedDecisionContext fleeingZealot = marineVsZealotCtx(12, 100.0);
        fleeingZealot.targetMovingAway = true;
        assertNotEquals(RangedAction.KITE_BACK, RangedMicro.decideRangedAction(fleeingZealot),
                "Must never kite a fleeing enemy");
        assertEquals(RangedAction.MOVE_CLOSER, RangedMicro.decideRangedAction(fleeingZealot));

        // Even a fleeing enemy close to us -> shoot/wait, NEVER kite back!
        fleeingZealot.distToTarget = 60.0;
        assertNotEquals(RangedAction.KITE_BACK, RangedMicro.decideRangedAction(fleeingZealot));
    }

    @Test
    void lurkerSpineLine40px_detectsCorridorAndSidestepsPerpendicularly() {
        // Lurker at (500, 500) firing east toward Marine at (620, 500)
        // Second Marine at (660, 530) is 30px off centerline (<= 40px) and 160px along ray -> IN SPINE LINE!
        assertTrue(RangedMicro.isInLurkerSpineLine(660, 530, 500, 500, 620, 500, RangedMicro.LURKER_SPINE_HALF_WIDTH_PX));
        // Marine at (660, 555) is 55px off centerline (> 40px) -> SAFE!
        assertFalse(RangedMicro.isInLurkerSpineLine(660, 555, 500, 500, 620, 500, RangedMicro.LURKER_SPINE_HALF_WIDTH_PX));
        // Marine behind the Lurker at (420, 500) -> SAFE!
        assertFalse(RangedMicro.isInLurkerSpineLine(420, 500, 500, 500, 620, 500, RangedMicro.LURKER_SPINE_HALF_WIDTH_PX));
        // Marine beyond spine reach at (760, 500) (260px > 216px) -> SAFE!
        assertFalse(RangedMicro.isInLurkerSpineLine(760, 500, 500, 500, 620, 500, RangedMicro.LURKER_SPINE_HALF_WIDTH_PX));

        // Unit already leaning south (+20px) steps further south out of the 40px corridor
        int[] southStep = RangedMicro.computePerpendicularSpineSidestep(620, 520, 500, 500, 620, 500, 1, 64.0);
        assertTrue(southStep[1] > 560, "Unit leaning south should step further south, got y=" + southStep[1]);
        assertFalse(RangedMicro.isInLurkerSpineLine(southStep[0], southStep[1], 500, 500, 620, 500, RangedMicro.LURKER_SPINE_HALF_WIDTH_PX));

        // Dead-center units with even/odd IDs split to opposite perpendicular sides
        int[] evenStep = RangedMicro.computePerpendicularSpineSidestep(620, 500, 500, 500, 620, 500, 10, 64.0);
        int[] oddStep = RangedMicro.computePerpendicularSpineSidestep(620, 500, 500, 500, 620, 500, 11, 64.0);
        assertTrue((evenStep[1] - 500) * (oddStep[1] - 500) < 0, "Dead-center Marines must split to opposite sides");
    }

    @Test
    void multiLurkerStaging_clearsAllRememberedLurkersWithoutFleeingToMain() {
        // Two burrowed undetected Lurkers forming a wall ahead; Main base is far south at (500, 3000)
        List<int[]> lurkers = Arrays.asList(new int[]{420, 500}, new int[]{580, 500});
        // Marine at (500, 680) is inside 288px danger radius of BOTH Lurkers
        assertTrue(RangedMicro.isInsideAnyLurkerDanger(500, 680, lurkers, RangedMicro.LURKER_SAFE_STAGE_RADIUS_PX));

        int[] stage = RangedMicro.computeMultiLurkerSafeStagePos(
                500, 680, 500, 3000, lurkers, RangedMicro.LURKER_SAFE_STAGE_RADIUS_PX);
        // Must clear ALL remembered Lurkers (>= 288px from each)
        assertFalse(RangedMicro.isInsideAnyLurkerDanger(stage[0], stage[1], lurkers, RangedMicro.LURKER_SAFE_STAGE_RADIUS_PX),
                "Stage point must be outside danger radius of ALL Lurkers");
        // Must stay poised nearby (not fleeing all the way to Main at y=3000!)
        assertTrue(Math.hypot(stage[0] - 500, stage[1] - 680) < 320.0,
                "Stage point should stay poised just outside Lurker range rather than running to Main");

        // Once at the stage point, shouldHoldLurkerStaging holds poised for Scan/Vessel unless non-Lurker attacks
        assertTrue(RangedMicro.shouldHoldLurkerStaging(stage[0], stage[1], lurkers, false));
        assertFalse(RangedMicro.shouldHoldLurkerStaging(stage[0], stage[1], lurkers, true));
        // Still inside danger radius -> must NOT hold yet (must finish stepping out)
        assertFalse(RangedMicro.shouldHoldLurkerStaging(500, 680, lurkers, false));

        // 15s Lurker bio memory
        assertTrue(RangedMicro.isRememberedUndetectedLurkerForBio(true, true, true, false, true, 24 * 12, 300.0));
        assertFalse(RangedMicro.isRememberedUndetectedLurkerForBio(true, true, true, true, true, 10, 300.0));
        assertFalse(RangedMicro.isRememberedUndetectedLurkerForBio(true, true, false, false, true, 24 * 16, 300.0));
    }

    @Test
    void medicEnergyBudgetedStim_respectsSpareEnergyAndAllowsEmergencyFullHpStim() {
        // 1 Medic with 40 energy and 30 missing organic HP -> 15 energy needed for wounds, 25 spare -> 5 Stims!
        assertEquals(5, RangedMicro.computeAvailableStimBudget(40.0, 30));
        // 1 Medic with 12 energy and 30 missing HP -> 0 spare Stims
        assertEquals(0, RangedMicro.computeAvailableStimBudget(12.0, 30));

        // Healthy Marine with nearby Medic and spare budget -> STIM
        assertTrue(RangedMicro.shouldStimWithMedicBudget(40, 40, false, true, 1, 3, false));
        // Marine with nearby Medic out of spare energy (non-emergency) -> DO NOT STIM
        assertFalse(RangedMicro.shouldStimWithMedicBudget(40, 40, false, true, 1, 0, false));
        // Same full-HP Marine in emergency fight -> STIM allowed!
        assertTrue(RangedMicro.shouldStimWithMedicBudget(40, 40, false, true, 1, 0, true));
        // Already wounded 30 HP Marine with 0 Medics even in emergency -> DO NOT burn down to 20 HP!
        assertFalse(RangedMicro.shouldStimWithMedicBudget(30, 40, false, true, 0, 0, true));
        // Already stimmed or <= 25 HP -> never stim
        assertFalse(RangedMicro.shouldStimWithMedicBudget(25, 40, false, true, 2, 10, true));
        assertFalse(RangedMicro.shouldStimWithMedicBudget(40, 40, true, true, 2, 10, true));
    }

    @Test
    void lowHpMarinePullbackAndIdleMedicBehindFront_protectBioVanguard() {
        // Wounded Marine (15 HP < 20) near Medic (120px) under enemy threat -> PULL BACK!
        assertTrue(RangedMicro.shouldLowHpMarinePullback(true, 15, true, 120.0, true, false));
        // Hysteresis: once pulling back, stays pulling back at 22 HP until healed >= 30 HP!
        assertTrue(RangedMicro.shouldLowHpMarinePullback(true, 22, true, 120.0, true, true));
        assertFalse(RangedMicro.shouldLowHpMarinePullback(true, 30, true, 120.0, true, true));
        // 20 HP or healthy (when not already pulling back) -> stay fighting
        assertFalse(RangedMicro.shouldLowHpMarinePullback(true, 20, true, 120.0, true, false));
        // Stationary non-attacking building already well in range does NOT spam MOVE_CLOSER every cooldown
        RangedDecisionContext bldg = new RangedDecisionContext();
        bldg.myRange = 160.0;
        bldg.distToTarget = 110.0;
        bldg.weaponCooldown = 10;
        bldg.remainingLatencyFrames = 2;
        bldg.targetCanAttackMe = false;
        bldg.targetIsNonAttackingBuilding = true;
        assertEquals(RangedAction.SHOOT_TARGET, RangedMicro.decideRangedAction(bldg));
        // No nearby Medic with energy or Medic too far -> don't run across map
        assertFalse(RangedMicro.shouldLowHpMarinePullback(true, 15, false, 120.0, true));
        assertFalse(RangedMicro.shouldLowHpMarinePullback(true, 15, true, 320.0, true));

        // Threat at east (700, 500), Medic at (500, 500) -> pullback point is west behind Medic (~452, 500)
        int[] pull = RangedMicro.computePullbackBehindMedicPos(580, 500, 500, 500, 700, 500, 48.0);
        assertEquals(452, pull[0]);
        assertEquals(500, pull[1]);

        // Idle Medic staging behind vanguard: vanguard at (500, 500), threat at (700, 500) -> rear at (436, 500)
        int[] rear = RangedMicro.computeMedicBehindFrontPosition(500, 500, 700, 500, RangedMicro.MEDIC_BEHIND_FRONT_OFFSET_PX);
        assertEquals(436, rear[0]);
        assertEquals(500, rear[1]);

        // Medic at (520, 500) is ahead of vanguard toward east threat; Medic at (440, 500) is safely behind
        assertTrue(RangedMicro.isMedicAheadOfVanguard(520, 500, 500, 500, 700, 500));
        assertFalse(RangedMicro.isMedicAheadOfVanguard(440, 500, 500, 500, 700, 500));
    }

    @Test
    void defensiveLeash_firesInRangeFirstAndRefusesToChaseDragoonsBeyondCover() {
        RangedDecisionContext ctx = new RangedDecisionContext();
        ctx.myRange = 128.0;
        ctx.targetRange = 192.0; // Dragoon outranges Marine
        ctx.targetTopSpeed = 5.0;
        ctx.weaponCooldown = 0;
        ctx.remainingLatencyFrames = 2;
        ctx.defensiveLeashActive = true;
        ctx.targetBeyondDefensiveLeash = true;
        ctx.targetOutrangesOrHarasses = true;

        // Dragoon poking from 220px outside Marine range beyond Bunker/Tank cover -> HOLD_DEFENSIVE_LEASH!
        ctx.distToTarget = 220.0;
        assertEquals(RangedAction.HOLD_DEFENSIVE_LEASH, RangedMicro.decideRangedAction(ctx));

        // Dragoon steps into Marine weapon range (120px <= 128px) -> canFire wins -> SHOOT_TARGET!
        ctx.distToTarget = 120.0;
        assertEquals(RangedAction.SHOOT_TARGET, RangedMicro.decideRangedAction(ctx));

        // Enemy inside defensive leash (e.g. hitting our Bunker) -> engage normally!
        ctx.distToTarget = 180.0;
        ctx.targetBeyondDefensiveLeash = false;
        assertEquals(RangedAction.SHOOT_TARGET, RangedMicro.decideRangedAction(ctx));
    }

    @Test
    void retreatReadyVolley_shootsInRangeOnZeroCooldownUnlessCriticalHpOrHazard() {
        // Healthy Marine retreating with weapon ready (cd=2 <= latency=2) and enemy inside 128px range -> FIRE!
        assertTrue(RangedMicro.canFireRetreatVolley(false, false, 2, 2, 120.0, 128.0, 0.75, false));
        // Weapon on cooldown -> keep moving
        assertFalse(RangedMicro.canFireRetreatVolley(false, false, 8, 2, 120.0, 128.0, 0.75, false));
        // Enemy outside range (requires walking back toward enemy) -> do NOT stop retreating
        assertFalse(RangedMicro.canFireRetreatVolley(false, false, 0, 2, 145.0, 128.0, 0.75, false));
        // Critically low HP (< 35%) -> prioritize survival over stopping to shoot
        assertFalse(RangedMicro.canFireRetreatVolley(false, false, 0, 2, 100.0, 128.0, 0.25, false));
        // Inside Psionic Storm or undetected Lurker hazard -> never stop to shoot
        assertFalse(RangedMicro.canFireRetreatVolley(false, false, 0, 2, 100.0, 128.0, 0.90, true));
    }

    @Test
    void scarabScatter_movesBystandersAwayFromImpactAndDragsTargetAwayFromAllies() {
        // Mobile ground unit within 96px of impact scatters; flyers and sieged tanks do not
        assertTrue(RangedMicro.shouldScatterFromScarab(false, false, 60.0, 150.0));
        assertTrue(RangedMicro.shouldScatterFromScarab(false, false, 150.0, 60.0));
        assertFalse(RangedMicro.shouldScatterFromScarab(false, false, 140.0, 150.0));
        assertFalse(RangedMicro.shouldScatterFromScarab(true, false, 20.0, 20.0));
        assertFalse(RangedMicro.shouldScatterFromScarab(false, true, 20.0, 20.0));

        // Bystander east of impact (540, 500 vs impact 500, 500) scatters further east (> 600)
        int[] bystanderDest = RangedMicro.computeScarabScatterPos(540, 500, 500, 500, 400, 500, false, 520, 500, 3, 80.0);
        assertTrue(bystanderDest[0] >= 615, "Bystander should scatter east away from impact, got x=" + bystanderDest[0]);

        // Targeted unit at (500, 500) with allies to the west at (440, 500) drags Scarab EAST away from allies!
        int[] targetDest = RangedMicro.computeScarabScatterPos(500, 500, 500, 500, 480, 450, true, 440, 500, 4, 80.0);
        assertTrue(targetDest[0] > 540, "Targeted unit must drag Scarab away from allies, got x=" + targetDest[0]);
    }

    @Test
    void irradiateMicro_rushesEnemyOrganicsWhenSafeOrIsolatesAwayFromAllies() {
        assertTrue(RangedMicro.isOrganicUnitType(UnitType.Terran_Marine));
        assertTrue(RangedMicro.isOrganicUnitType(UnitType.Zerg_Hydralisk));
        assertTrue(RangedMicro.isOrganicUnitType(UnitType.Protoss_High_Templar));
        assertFalse(RangedMicro.isOrganicUnitType(UnitType.Terran_Siege_Tank_Tank_Mode));
        assertFalse(RangedMicro.isOrganicUnitType(UnitType.Protoss_Dragoon));

        // Irradiated Marine near enemy Hydras without crossing own Marines -> RUSH_ENEMY_ORGANIC!
        assertEquals(IrradiateAction.RUSH_ENEMY_ORGANIC,
                RangedMicro.decideIrradiatedUnitAction(true, true, 180.0, false, true));
        // Path to enemy crosses friendly Marines -> ISOLATE_FROM_ALLIES instead!
        assertEquals(IrradiateAction.ISOLATE_FROM_ALLIES,
                RangedMicro.decideIrradiatedUnitAction(true, true, 180.0, true, true));
        // No enemy organics nearby, friendly Marines close -> ISOLATE_FROM_ALLIES!
        assertEquals(IrradiateAction.ISOLATE_FROM_ALLIES,
                RangedMicro.decideIrradiatedUnitAction(true, false, Double.MAX_VALUE, false, true));
        // Already safely isolated away from allies -> NONE (can keep shooting from isolation)
        assertEquals(IrradiateAction.NONE,
                RangedMicro.decideIrradiatedUnitAction(true, false, Double.MAX_VALUE, false, false));

        // Isolation steps directly away from friendly organic centroid
        int[] iso = RangedMicro.computeIrradiateIsolatePos(540, 500, 500, 500, 7, 96.0);
        assertEquals(636, iso[0]);
        assertEquals(500, iso[1]);
    }

    @Test
    void marinesDoNotWalkToTheBunkerOverALurker() {
        assertTrue(RangedMicro.isLurkerOnTheWay(0, 0, 800, 0, 400, 100));
        assertFalse(RangedMicro.isLurkerOnTheWay(0, 0, 800, 0, 400, 300));
        assertFalse(RangedMicro.isLurkerOnTheWay(700, 0, 800, 0, 800, 100), "It is at the door");
        assertFalse(RangedMicro.isLurkerOnTheWay(0, 0, 800, 0, 950, 0), "It is behind the Bunker");
        assertFalse(RangedMicro.isLurkerOnTheWay(0, 0, 800, 0, 100, 0), "To stop there is worse");
    }
}
