package ecgberht;

import ecgberht.Agents.FloatingBarracksTactics;
import ecgberht.Agents.VultureTactics;
import ecgberht.Agents.WraithTactics;
import ecgberht.BehaviourTrees.Build.Build;
import ecgberht.Util.RangedMicro;
import ecgberht.Util.ThreatMap;
import org.junit.jupiter.api.Test;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;

import static org.junit.jupiter.api.Assertions.*;

public class CoreAuditFixesTest {

    @Test
    void strategyManagerUCB_neverReturnsNaNAndHandlesZeroWins() {
        double unplayed = StrategyManager.computeUCB(0, 0, 10, 0.75);
        assertEquals(0.85, unplayed, 1e-9);

        // Even if totalGamesPlayed < sGamesPlayed (corrupt history), never NaN
        double corruptTotal = StrategyManager.computeUCB(0, 3, 1, 0.75);
        assertTrue(Double.isFinite(corruptTotal), "UCB must never be NaN or Infinite");
        assertEquals(0.0, corruptTotal, 1e-9);

        // Normal winning strategy beats losing strategy
        double winner = StrategyManager.computeUCB(4, 1, 10, 0.75);
        double loser = StrategyManager.computeUCB(1, 4, 10, 0.75);
        assertTrue(winner > loser);
    }

    @Test
    void unitInfoExpectedRegen_isLinearNotQuadraticInFog() {
        // Zerg regen: 4/256 HP per frame -> after 256 frames, +4 HP
        int after256 = UnitInfo.computeExpectedHealth(true, 100, 50, 256);
        assertEquals(54, after256);
        // Repeated queries at frame +256 with immutable baseHealth stay 54 (no quadratic accumulation)
        assertEquals(54, UnitInfo.computeExpectedHealth(true, 100, 50, 256));
        // Capped at maxHP
        assertEquals(100, UnitInfo.computeExpectedHealth(true, 100, 99, 512));

        // Protoss shield regen: 7/256 per frame -> after 256 frames, +7 shields
        assertEquals(27, UnitInfo.computeExpectedShields(true, 80, 20, 256));
        assertEquals(80, UnitInfo.computeExpectedShields(true, 80, 78, 512));
    }

    @Test
    void learningManagerSanitizeFileName_stripsInvalidChars() {
        assertEquals("Unknown", LearningManager.sanitizeFileName(null));
        assertEquals("Unknown", LearningManager.sanitizeFileName("   "));
        assertEquals("Bot_Name_v1.2", LearningManager.sanitizeFileName("Bot/Name:v1.2"));
    }

    @Test
    void rangedMicro_neverKitesBackwardAgainstLongerRangeEnemy() {
        // Marine (range 128) vs Dragoon (range 192) during cooldown at dist 110 -> do NOT kite backward out of own range
        RangedMicro.RangedDecisionContext ctx = new RangedMicro.RangedDecisionContext();
        ctx.myRange = 128.0;
        ctx.mySpeed = 4.0;
        ctx.targetRange = 192.0;
        ctx.targetTopSpeed = 5.0;
        ctx.targetCanAttackMe = true;
        ctx.weaponCooldown = 10;
        ctx.remainingLatencyFrames = 2;
        ctx.distToTarget = 110.0;

        assertEquals(RangedMicro.RangedAction.SHOOT_TARGET, RangedMicro.decideRangedAction(ctx),
                "Marine must not kite backward out of range against a longer-range Dragoon");
    }

    @Test
    void repairBlockOverride_stillAllowsCloakAndThreatEvasion() {
        // Wraith with low HP & allowRepairRetreat=false still cloaks or dodges AA instead of suiciding
        WraithTactics.WraithDecisionContext wCtx = new WraithTactics.WraithDecisionContext();
        wCtx.hp = 30;
        wCtx.energy = 60;
        wCtx.cloakResearched = true;
        wCtx.allowRepairRetreat = false;
        wCtx.currentTileAirThreat = 15.0;
        wCtx.hasNonDetectorAirThreatNearby = true;
        assertEquals(WraithTactics.WraithAction.CLOAK, WraithTactics.decideAction(wCtx));

        wCtx.cloakResearched = false;
        assertEquals(WraithTactics.WraithAction.DODGE_AA, WraithTactics.decideAction(wCtx));

        // Healthy uncloaked Wraith can engage a single medium AA unit (threat 12.0)
        WraithTactics.WraithDecisionContext engage = new WraithTactics.WraithDecisionContext();
        engage.hp = 120;
        engage.currentTileAirThreat = 0.0;
        engage.hasValidTarget = true;
        engage.targetInWeaponRange = true;
        engage.targetTileAirThreat = 12.0;
        assertEquals(WraithTactics.WraithAction.ATTACK_TARGET, WraithTactics.decideAction(engage));

        // Vulture with low HP & allowRepairRetreat=false still evades lethal ranged threat
        VultureTactics.VultureDecisionContext vCtx = new VultureTactics.VultureDecisionContext();
        vCtx.hp = 20;
        vCtx.allowRepairRetreat = false;
        vCtx.hasEnemiesNearby = true;
        vCtx.onlyKiteableMelees = false;
        vCtx.simLose = true;
        vCtx.currentTileGroundThreat = 14.0;
        assertEquals(VultureTactics.VultureAction.EVADE_THREAT, VultureTactics.decideAction(vCtx));

        // Floating Barracks with low HP & allowRepairRetreat=false still evades heavy AA
        FloatingBarracksTactics.FloatingContext fCtx = new FloatingBarracksTactics.FloatingContext();
        fCtx.hp = 300;
        fCtx.allowRepairRetreat = false;
        fCtx.currentTileAirThreat = 24.0;
        assertEquals(FloatingBarracksTactics.FloatingAction.EVADE_AA, FloatingBarracksTactics.decideAction(fCtx));
    }

    @Test
    void threatMap_snapsUnwalkableStartAndScoresMissingGroundThreats() {
        // Missing ground threat weights now covered
        assertTrue(ThreatMap.getGroundThreatWeight(UnitType.Protoss_High_Templar) > 0.0);
        assertTrue(ThreatMap.getGroundThreatWeight(UnitType.Zerg_Guardian) > 0.0);
        assertTrue(ThreatMap.getGroundThreatWeight(UnitType.Protoss_Carrier) > 0.0);
        assertTrue(ThreatMap.getGroundThreatWeight(UnitType.Terran_Battlecruiser) > 0.0);
        assertTrue(ThreatMap.getGroundThreatWeight(UnitType.Terran_Ghost) > 0.0);
        assertTrue(ThreatMap.getGroundThreatWeight(UnitType.Terran_Wraith) > 0.0);

        // Ground path from an unwalkable start tile snaps to adjacent walkable tile and reaches goal
        ThreatMap tm = new ThreatMap(16, 16);
        tm.setWalkable(2, 2, false); // start tile is unwalkable (e.g. ramp corner)
        ThreatMap.SafePathResult path = tm.findSafePath(2, 2, 12, 12, false, false, 5.0);
        assertTrue(path.reachable, "findSafePath must snap an unwalkable start tile to nearest walkable tile");
        assertFalse(path.tiles.isEmpty());
    }

    @Test
    void buildRetryCooldownAndStandardBuildingAbort_rotateBlockedTilesFaster() {
        assertEquals(24, Build.BUILD_RETRY_COOLDOWN_FRAMES);
        assertEquals(48, Build.STANDARD_BUILD_RETRY_COOLDOWN_FRAMES);
        assertTrue(Build.canAttemptBuildNow(6334, 6296, 6310, 1, false));
        assertFalse(Build.canAttemptBuildNow(6334, 6296, 6310, 1, true));
        assertTrue(Build.canAttemptBuildNow(6358, 6296, 6310, 1, true));

        // 4-arg legacy overload preserves CC/Refinery thresholds (4 attempts / 3 unbuildable)
        assertFalse(Build.shouldAbortBuild(2, 100, 64.0, true));
        assertTrue(Build.shouldAbortBuild(3, 100, 64.0, true));
        assertFalse(Build.shouldAbortBuild(3, 100, 64.0, false));
        assertTrue(Build.shouldAbortBuild(4, 100, 64.0, false));

        // 5-arg overload for standard buildings (non-CC, non-Refinery) aborts earlier (3 attempts / 2 unbuildable)
        assertFalse(Build.shouldAbortBuild(1, 100, 64.0, true, true));
        assertTrue(Build.shouldAbortBuild(2, 100, 64.0, true, true));
        assertFalse(Build.shouldAbortBuild(2, 100, 64.0, false, true));
        assertTrue(Build.shouldAbortBuild(3, 100, 64.0, false, true));

        // Non-standard buildings (CC / Refinery) keep higher retry tolerance
        assertFalse(Build.shouldAbortBuild(2, 100, 64.0, true, false));
        assertFalse(Build.shouldAbortBuild(3, 100, 64.0, false, false));

        // ProxyEightRax vs Protoss Forge+Cannons pivots to FullMech before 05:00
        assertTrue(Ecgberht.shouldTransitionProxyEightRaxToFullMechVsForgeCannons(
                "ProxyEightRax", Race.Protoss, 24 * 180, true, 1));
        assertTrue(Ecgberht.shouldTransitionProxyEightRaxToFullMechVsForgeCannons(
                "ProxyEightRax", Race.Protoss, 24 * 180, false, 2));
        assertFalse(Ecgberht.shouldTransitionProxyEightRaxToFullMechVsForgeCannons(
                "ProxyEightRax", Race.Protoss, 24 * 180, true, 0));
        assertFalse(Ecgberht.shouldTransitionProxyEightRaxToFullMechVsForgeCannons(
                "ProxyEightRax", Race.Protoss, 24 * 60 * 5 + 1, true, 2));
        assertFalse(Ecgberht.shouldTransitionProxyEightRaxToFullMechVsForgeCannons(
                "ProxyBBS", Race.Protoss, 24 * 180, true, 2));
        assertFalse(Ecgberht.shouldTransitionProxyEightRaxToFullMechVsForgeCannons(
                "ProxyEightRax", Race.Zerg, 24 * 180, true, 2));
    }
}
