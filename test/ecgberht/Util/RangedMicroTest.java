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
}
