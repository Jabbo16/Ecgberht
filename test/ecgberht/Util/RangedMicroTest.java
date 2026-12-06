package ecgberht.Util;

import ecgberht.Util.RangedMicro.RangedAction;
import ecgberht.Util.RangedMicro.RangedDecisionContext;
import org.junit.jupiter.api.Test;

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
}
