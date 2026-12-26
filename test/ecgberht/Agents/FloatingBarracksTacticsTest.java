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

        // Trains the 4 Marines of the Bunker first
        ctx.nexusBunker = true;
        ctx.marineCount = 3;
        assertFalse(FloatingBarracksTactics.shouldLiftBarracksForMech(ctx));
        ctx.marineCount = 4;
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

    @Test
    void tankSpotPosition_providesExtendedSiegeRangeAndHighGroundVision() {
        // Sieged tank line at (1000, 1000) aiming East (2000, 1000):
        // Barracks leads by 220px -> at (1220, 1000), giving vision out to 1220 + 256 = 1476 (> 1384 siege max range!)
        int[] siegedSpot = FloatingBarracksTactics.computeTankSpotPosition(
                1000, 1000, 2000, 1000,
                true, false, false,
                false, 0, 0,
                0.0, 1000);
        assertEquals(1220, siegedSpot[0]);
        assertEquals(1000, siegedSpot[1]);
        assertTrue((siegedSpot[0] - 1000) + FloatingBarracksTactics.BARRACKS_SIGHT_RANGE_PX
                >= FloatingBarracksTactics.SIEGE_TANK_FIRE_RANGE_PX,
                "Barracks sight must cover full 12-tile (384px) Siege Tank range");

        // Fogged high-ground Cannon at (1360, 1000) (360px away - inside 384px siege range, outside 320px tank sight):
        // Barracks positions itself so the Cannon is comfortably inside its 256px sight radius without diving on top of it
        int[] fogSpot = FloatingBarracksTactics.computeTankSpotPosition(
                1000, 1000, 2000, 1000,
                true, false, false,
                true, 1360, 1000,
                12.0, 900);
        double distBarracksToCannon = Math.hypot(1360 - fogSpot[0], 1000 - fogSpot[1]);
        assertTrue(distBarracksToCannon < FloatingBarracksTactics.BARRACKS_SIGHT_RANGE_PX,
                "Fogged high-ground target must be revealed by Barracks sight");
        assertTrue(distBarracksToCannon >= 120.0,
                "Barracks should spot from safe distance rather than hovering directly over the Cannon");

        // During REGROUP, Barracks pulls back with the tank anchor instead of staying exposed in front
        int[] regroupSpot = FloatingBarracksTactics.computeTankSpotPosition(
                1000, 1000, 2000, 1000,
                false, true, false,
                false, 0, 0,
                0.0, 1000);
        assertEquals(1000, regroupSpot[0]);
        assertEquals(1000, regroupSpot[1]);
    }

    @Test
    void aaSurvivalAndActiveSquadPriority_evadeSingleRangedAAAndPreferActivePush() {
        FloatingContext ctx = new FloatingContext();
        ctx.isFlying = true;
        ctx.hp = 900;
        ctx.hasTankPushToSpot = true;
        ctx.currentTileAirThreat = 12.0; // Single Dragoon/Hydra/Muta
        assertEquals(FloatingAction.EVADE_AA, FloatingBarracksTactics.decideAction(ctx));

        ctx.currentTileAirThreat = 0.0;
        ctx.predictiveAirThreat = 12.0;
        assertEquals(FloatingAction.EVADE_AA, FloatingBarracksTactics.decideAction(ctx));

        ctx.predictiveAirThreat = 0.0;
        ctx.underAttack = true;
        ctx.hp = 800;
        assertEquals(FloatingAction.EVADE_AA, FloatingBarracksTactics.decideAction(ctx));

        // Defense aborts liftoff
        ctx.isFlying = false;
        ctx.abortLiftForDefense = true;
        assertEquals(FloatingAction.HOLD_HOME, FloatingBarracksTactics.decideAction(ctx));

        // Active 3-tank pushing squad outranks idle 4-tank home guard
        int activeScore = FloatingBarracksTactics.scoreTankSquadForSpotting(3, true, true);
        int idleScore = FloatingBarracksTactics.scoreTankSquadForSpotting(4, true, false);
        assertTrue(activeScore > idleScore);
    }
}
