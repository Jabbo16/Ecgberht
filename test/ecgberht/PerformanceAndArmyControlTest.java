package ecgberht;

import bwapi.Position;
import ecgberht.Agents.VesselAgent;
import ecgberht.Simulation.SimulationTheory;
import ecgberht.Util.SquadMovement;
import ecgberht.Util.TankMicro;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.UtilMicro;
import ecgberht.Util.UtilMicro.CommandKind;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class PerformanceAndArmyControlTest {

    @Test
    void threatMapAstarBudget_capsCallsPerFrameAndResetsOnNextFrame() {
        ThreatMap tm = new ThreatMap(32, 32);
        tm.beginFrame(100);
        for (int i = 0; i < ThreatMap.MAX_ASTAR_CALLS_PER_FRAME; i++) {
            ThreatMap.SafePathResult res = tm.findSafePath(1, 1, 20, 20, false, false, 0.0);
            assertTrue(res.reachable);
        }
        assertEquals(ThreatMap.MAX_ASTAR_CALLS_PER_FRAME, tm.getAstarCallsThisFrame());
        assertNull(tm.findSafePath(1, 1, 20, 20, false, false, 0.0), "Not searched is not the same as unreachable");

        // Next frame resets the budget
        tm.beginFrame(101);
        assertEquals(0, tm.getAstarCallsThisFrame());
        assertTrue(tm.findSafePath(1, 1, 20, 20, false, false, 0.0).reachable);
    }

    @Test
    void recentPathToTheSameGoalStaysWhenTheFrameHasNoSearchesLeft() {
        ThreatMap tm = new ThreatMap(32, 32);
        tm.beginFrame(100);
        ThreatMap.SafePathResult found = tm.findSafePath(1, 1, 20, 20, false, false, 0.0);
        while (tm.tryConsumeAstarBudget()) ;
        ThreatMap.SafePathResult notSearched = tm.findSafePath(1, 1, 20, 20, false, false, 0.0);

        assertTrue(ThreatMap.shouldReplacePath(found, false, 24));
        assertFalse(ThreatMap.shouldReplacePath(notSearched, false, 24));
        assertTrue(ThreatMap.shouldReplacePath(notSearched, true, 24), "The old path leads to another goal");
        assertTrue(ThreatMap.shouldReplacePath(notSearched, false, 1000), "The old path may start far from the unit");
    }

    @Test
    void cachedSimEnemy_survivesFogWhenTrackedInMemoryWithValidPosition() {
        // Fogged static defense / burrowed / sieged tank remain valid indefinitely while tracked + valid pos
        assertTrue(SimulationTheory.isCachedEnemyStillValid(true, true, true, false, false, 500));
        assertTrue(SimulationTheory.isCachedEnemyStillValid(true, true, false, true, false, 500));
        assertTrue(SimulationTheory.isCachedEnemyStillValid(true, true, false, false, true, 500));
        // Mobile enemy remains valid for 6 seconds in memory
        assertTrue(SimulationTheory.isCachedEnemyStillValid(true, true, false, false, false, 24 * 4));
        assertFalse(SimulationTheory.isCachedEnemyStillValid(true, true, false, false, false, 24 * 7));
        // Destroyed or invalidated position is pruned immediately
        assertFalse(SimulationTheory.isCachedEnemyStillValid(false, true, true, false, false, 1));
        assertFalse(SimulationTheory.isCachedEnemyStillValid(true, false, true, false, false, 1));
    }

    @Test
    void chokeWaypointAndFormationGuard_preventTankChokeDeadlock() {
        // Intermediate choke waypoint (> 160px from final attack) must NOT get -120px tank formation bias
        assertFalse(Squad.shouldApplyFormationOffset(600.0));
        assertTrue(Squad.shouldApplyFormationOffset(120.0));

        // Unit already closer to next waypoint than choke center advances past choke
        assertTrue(SquadMovement.hasPassedChoke(200.0, 400.0, 500.0));
        assertFalse(SquadMovement.hasPassedChoke(200.0, 600.0, 500.0));
        assertTrue(SquadMovement.hasPassedChoke(96.0, 600.0, 500.0));

        // ADVANCE -> IDLE hysteresis prevents rapid flickering
        assertEquals(Squad.Status.ADVANCE,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.ADVANCE, Squad.Status.IDLE, 5, false));
        assertEquals(Squad.Status.IDLE,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.ADVANCE, Squad.Status.IDLE, 12, false));
    }

    @Test
    void stopToAttackPosCooldown_blocksConsecutiveFrameThrashing() {
        assertTrue(UtilMicro.shouldSkipPositionCommand(
                CommandKind.STOP, 100, 0, 0,
                CommandKind.ATTACK_POS, 101, 500, 500,
                false, false, 0, 0, 14, 84));
        assertFalse(UtilMicro.shouldSkipPositionCommand(
                CommandKind.STOP, 100, 0, 0,
                CommandKind.ATTACK_POS, 106, 500, 500,
                false, false, 0, 0, 14, 84));
    }

    @Test
    void tankMicro_preventsRegroupIdleAndSilentSiegeFreezes() {
        // Unsieged tank in REGROUP farFromFight moves instead of returning WAIT forever
        TankMicro.TankDecisionContext regroupCtx = new TankMicro.TankDecisionContext();
        regroupCtx.squadStatus = Squad.Status.REGROUP;
        regroupCtx.isSieged = false;
        regroupCtx.farFromFight = true;
        assertEquals(TankMicro.TankAction.MOVE_TO_POSITION, TankMicro.decideAction(regroupCtx));

        // Sieged tank with no valid target for >= 6s unsieges even if threat hovers in keep range
        TankMicro.TankDecisionContext silentCtx = new TankMicro.TankDecisionContext();
        silentCtx.squadStatus = Squad.Status.ATTACK;
        silentCtx.isSieged = true;
        silentCtx.hasThreatInKeepRange = true;
        silentCtx.hasAnyValidSiegeTarget = false;
        silentCtx.frameCount = 500;
        silentCtx.lastSiegeFrame = 100;
        silentCtx.noValidTargetSinceFrame = 300; // 200f >= 144f
        assertEquals(TankMicro.TankAction.UNSIEGE, TankMicro.decideAction(silentCtx));

        // IDLE unsieged tank that cannot stop moves instead of returning WAIT
        TankMicro.TankDecisionContext idleCtx = new TankMicro.TankDecisionContext();
        idleCtx.squadStatus = Squad.Status.IDLE;
        idleCtx.isSieged = false;
        idleCtx.hasMoveTarget = true;
        idleCtx.distToMoveTarget = 100;
        idleCtx.canStopHere = false;
        assertEquals(TankMicro.TankAction.MOVE_TO_POSITION, TankMicro.decideAction(idleCtx));
    }

    @Test
    void vesselLooksFromAheadOfTheTanksButOutOfReachOfAntiAir() {
        Position tank = new Position(1000, 1000);
        Position aim = new Position(1384, 1000);
        assertEquals(new Position(1160, 1000), VesselAgent.spotAhead(tank, aim, 160, p -> true));
        assertEquals(new Position(1096, 1000), VesselAgent.spotAhead(tank, aim, 160, p -> p.getX() < 1100));
        assertEquals(tank, VesselAgent.spotAhead(tank, tank, 160, p -> true));
        assertNull(VesselAgent.spotAhead(tank, aim, 160, p -> false));
    }

    @Test
    void vesselPositionStatus_hysteresisPreventsFollowHoverAndKiteOscillation() {
        assertEquals(VesselAgent.Status.FOLLOW,
                VesselAgent.choosePositionStatus(VesselAgent.Status.HOVER, 270.0, false, false, false));
        assertEquals(VesselAgent.Status.FOLLOW,
                VesselAgent.choosePositionStatus(VesselAgent.Status.FOLLOW, 200.0, false, false, false));
        assertEquals(VesselAgent.Status.HOVER,
                VesselAgent.choosePositionStatus(VesselAgent.Status.FOLLOW, 150.0, false, false, false));
        assertEquals(VesselAgent.Status.KITE,
                VesselAgent.choosePositionStatus(VesselAgent.Status.KITE, 140.0, true, false, false));
        assertEquals(VesselAgent.Status.FOLLOW,
                VesselAgent.choosePositionStatus(VesselAgent.Status.KITE, 190.0, true, false, false));
    }
}
