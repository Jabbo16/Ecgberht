package ecgberht.Agents;

import ecgberht.Agents.FloatingBarracksTactics.FloatingAction;
import ecgberht.Agents.FloatingBarracksTactics.FloatingContext;
import ecgberht.Agents.FloatingBarracksTactics.LiftContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class FloatingBarracksTacticsTest {

    private LiftContext readyMechLiftCtx() {
        LiftContext ctx = new LiftContext();
        ctx.stratName = "FullMech";
        ctx.frameCount = 24 * 60 * 6;
        ctx.completedFactories = 2;
        ctx.tankCount = 3;
        ctx.barracksCompleted = true;
        ctx.barracksTraining = false;
        ctx.barracksFlying = false;
        return ctx;
    }

    @Test
    void liftGate_onlyLiftsInMechWhenSafeAndRespectsWallTiming() {
        LiftContext ctx = readyMechLiftCtx();
        assertTrue(FloatingBarracksTactics.shouldLiftBarracksForMech(ctx));

        // Never lifts in Bio strategies
        ctx.stratName = "FullBio";
        assertFalse(FloatingBarracksTactics.shouldLiftBarracksForMech(ctx));

        // Never lifts during rush or defense
        ctx = readyMechLiftCtx();
        ctx.enemyIsRushing = true;
        assertFalse(FloatingBarracksTactics.shouldLiftBarracksForMech(ctx));
        ctx.enemyIsRushing = false;
        ctx.globalDefense = true;
        assertFalse(FloatingBarracksTactics.shouldLiftBarracksForMech(ctx));

        // Wall piece waits until 5:00 and >= 2 tanks
        ctx = readyMechLiftCtx();
        ctx.isWallPiece = true;
        ctx.frameCount = 24 * 60 * 3;
        assertFalse(FloatingBarracksTactics.shouldLiftBarracksForMech(ctx));
        ctx.frameCount = 24 * 60 * 6;
        assertTrue(FloatingBarracksTactics.shouldLiftBarracksForMech(ctx));

        // Never lifts a second Barracks when one is already floating
        ctx.alreadyHasFloatingBarracks = true;
        assertFalse(FloatingBarracksTactics.shouldLiftBarracksForMech(ctx));
    }

    @Test
    void floatingDecisions_prioritizeRepairEvadeTankSpottingAndScouting() {
        FloatingContext ctx = new FloatingContext();
        ctx.isFlying = false;
        assertEquals(FloatingAction.LIFT_OFF, FloatingBarracksTactics.decideAction(ctx));

        ctx.isFlying = true;
        ctx.hasTankPushToSpot = true;
        ctx.hasScoutTarget = true;
        assertEquals(FloatingAction.SPOT_FOR_TANKS, FloatingBarracksTactics.decideAction(ctx));

        // When tanks aren't pushing, scout enemy expansions
        ctx.hasTankPushToSpot = false;
        assertEquals(FloatingAction.SCOUT_ENEMY, FloatingBarracksTactics.decideAction(ctx));

        // Heavy AA -> evade!
        ctx.currentTileAirThreat = 26.0;
        assertEquals(FloatingAction.EVADE_AA, FloatingBarracksTactics.decideAction(ctx));

        // Low HP -> retreat for SCV repair and stay until >= 850 HP
        ctx.currentTileAirThreat = 0.0;
        ctx.hp = 400;
        assertEquals(FloatingAction.RETREAT_REPAIR, FloatingBarracksTactics.decideAction(ctx));

        ctx.retreatingForRepair = true;
        ctx.hp = 700;
        assertEquals(FloatingAction.RETREAT_REPAIR, FloatingBarracksTactics.decideAction(ctx));

        ctx.hp = 900;
        ctx.hasTankPushToSpot = true;
        assertEquals(FloatingAction.SPOT_FOR_TANKS, FloatingBarracksTactics.decideAction(ctx));
    }
}
