package ecgberht.Util;

import ecgberht.Squad;
import ecgberht.Util.TankMicro.TankAction;
import ecgberht.Util.TankMicro.TankDecisionContext;
import ecgberht.Util.TankMicro.WithdrawGuardCandidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import bwapi.UnitType;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

public class TankMicroTest {

    @BeforeEach
    void setUp() {
        TankMicro.resetStaticState();
    }

    private TankDecisionContext baseCombatCtx(boolean sieged) {
        TankDecisionContext ctx = new TankDecisionContext();
        ctx.squadStatus = Squad.Status.ATTACK;
        ctx.frameCount = 5000;
        ctx.isSieged = sieged;
        ctx.siegeResearched = true;
        ctx.lastSiegeFrame = 4000;
        ctx.lastUnsiegeFrame = 4000;
        ctx.lastThreatSeenFrame = 4000;
        return ctx;
    }

    @Test
    void transitioningOrAttackFrame_alwaysWaits() {
        TankDecisionContext ctx = baseCombatCtx(false);
        ctx.hasSiegeWorthyThreatInTriggerRange = true;
        ctx.isTransitioning = true;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(ctx));

        ctx.isTransitioning = false;
        ctx.isAttackingFrame = true;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(ctx));
    }

    @Test
    void attackAndDefense_siegesOnThreatAndFiresEvenInDefense() {
        // Unsieged tank sees threat in trigger range -> SIEGE
        TankDecisionContext ctx = baseCombatCtx(false);
        ctx.squadStatus = Squad.Status.DEFENSE;
        ctx.hasSiegeWorthyThreatInTriggerRange = true;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(ctx));

        // Sieged tank in DEFENSE with target in range -> FIRE_SIEGED (never unsieges due to defendPosition distance!)
        ctx.isSieged = true;
        ctx.hasAnyValidSiegeTarget = true;
        ctx.hasCombatSiegeTarget = true;
        ctx.distToMoveTarget = 900; // far from choke defendPosition
        assertEquals(TankAction.FIRE_SIEGED, TankMicro.decideAction(ctx));
    }

    @Test
    void attack_hysteresisAndHoldLockPreventYoYoOscillation() {
        TankDecisionContext ctx = baseCombatCtx(true);
        ctx.hasAnyValidSiegeTarget = false;

        // 1. Enemy just stepped slightly outside 384px into keep range (<= 448px) -> WAIT, don't unsiege!
        ctx.hasThreatInKeepRange = true;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(ctx));

        // 2. Enemy flickered into fog 10 frames ago (< TARGET_LOST_GRACE_FRAMES) -> WAIT!
        ctx.hasThreatInKeepRange = false;
        ctx.lastThreatSeenFrame = ctx.frameCount - 10;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(ctx));

        // 3. Tank only sieged 40 frames ago (< MIN_SIEGE_HOLD_FRAMES) -> WAIT!
        ctx.lastThreatSeenFrame = ctx.frameCount - 200;
        ctx.lastSiegeFrame = ctx.frameCount - 40;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(ctx));

        // 4. All timers elapsed and no threats anywhere -> UNSIEGE cleanly!
        ctx.lastSiegeFrame = ctx.frameCount - 200;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(ctx));
    }

    @Test
    void attack_unsiegeCooldownPreventsImmediateResiegeUnlessStaticDefenseOrEnemyTank() {
        TankDecisionContext ctx = baseCombatCtx(false);
        ctx.hasSiegeWorthyThreatInTriggerRange = true;
        ctx.lastUnsiegeFrame = ctx.frameCount - 20; // < MIN_UNSIEGE_REENGAGE_FRAMES (48)

        // Normal mobile threat right after unsieging -> fight in Tank Mode instead of yo-yoing
        assertEquals(TankAction.TANK_MODE_COMBAT, TankMicro.decideAction(ctx));

        // High-priority enemy static defense / sieged tank -> allowed to re-siege immediately
        ctx.hasHighPriorityStaticOrSiegedTarget = true;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(ctx));
    }

    @Test
    void attack_meleeInsideMinRange_keepsFiringWithEscortsAndUnsiegesWhenUnpeeledOrSwarmed() {
        TankDecisionContext ctx = baseCombatCtx(true);
        ctx.hasAnyValidSiegeTarget = true;
        ctx.hasCombatSiegeTarget = true;
        ctx.hasDangerousMeleeInsideMinRange = true;
        ctx.meleeInsideMinRangeCount = 1;

        // With nearby Marines/Vultures peeling and combat targets in siege range -> KEEP FIRING!
        ctx.nearbyAlliedEscorts = 3;
        assertEquals(TankAction.FIRE_SIEGED, TankMicro.decideAction(ctx));

        // Swarmed by 3+ melee units inside minRange -> UNSIEGE
        ctx.meleeInsideMinRangeCount = 3;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(ctx));

        // Alone with 0 escorts and melee inside minRange -> UNSIEGE
        ctx.meleeInsideMinRangeCount = 1;
        ctx.nearbyAlliedEscorts = 0;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(ctx));

        // Only melee inside minRange and no combat targets in siege range -> UNSIEGE
        ctx.nearbyAlliedEscorts = 2;
        ctx.hasCombatSiegeTarget = false;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(ctx));
    }

    @Test
    void attack_siegedTankFiresAtFallbackBuildingOrWorkerInsteadOfUnsieging() {
        TankDecisionContext ctx = baseCombatCtx(true);
        ctx.hasAnyValidSiegeTarget = true; // e.g., enemy Nexus or repairing SCV in range
        ctx.hasCombatSiegeTarget = false;
        ctx.hasDangerousMeleeInsideMinRange = false;
        assertEquals(TankAction.FIRE_SIEGED, TankMicro.decideAction(ctx));
    }

    @Test
    void attack_unsiegedTankDoesNotSiegeWhenEnemyTooClose() {
        TankDecisionContext ctx = baseCombatCtx(false);
        ctx.hasSiegeWorthyThreatInTriggerRange = true;
        ctx.hasEnemyCloseWhenUnsieged = true;
        assertEquals(TankAction.TANK_MODE_COMBAT, TankMicro.decideAction(ctx));
    }

    @Test
    void regroup_givesCoveringFireWhenSafeAndUnsiegesWhenThreatened() {
        TankDecisionContext ctx = baseCombatCtx(true);
        ctx.squadStatus = Squad.Status.REGROUP;
        ctx.farFromFight = true;
        ctx.hasAnyValidSiegeTarget = true;

        // Safe distance while regrouping -> shoot covering fire!
        assertEquals(TankAction.FIRE_SIEGED, TankMicro.decideAction(ctx));

        // Enemy closing into weapon range -> unsiege to retreat!
        ctx.farFromFight = false;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(ctx));

        // Defense Matrixed -> keep firing even if taking hits
        ctx.defenseMatrixed = true;
        assertEquals(TankAction.FIRE_SIEGED, TankMicro.decideAction(ctx));

        // Just sieged (< MIN_SIEGE_HOLD_FRAMES) with valid target -> fire instead of thrashing Siege->Unsiege
        ctx.defenseMatrixed = false;
        ctx.farFromFight = false;
        ctx.lastSiegeFrame = ctx.frameCount - 30;
        ctx.hasCombatSiegeTarget = true;
        assertEquals(TankAction.FIRE_SIEGED, TankMicro.decideAction(ctx));

        // Hold elapsed, but weapon is ready to fire a 70-dmg volley -> fire before unsieging!
        ctx.lastSiegeFrame = ctx.frameCount - 300;
        ctx.hasReadySiegeShot = true;
        assertEquals(TankAction.FIRE_SIEGED, TankMicro.decideAction(ctx));

        // Overkill penalty strongly prefers fresh target over one with lethal damage already reserved
        int freshScore = TankMicro.scoreSiegeTarget(9, 240, true, 0, 0, 0, false, 100, 0);
        int doomedScore = TankMicro.scoreSiegeTarget(9, 240, true, 0, 0, 0, false, 60, 70);
        assertTrue(freshScore > doomedScore + 500, "Second tank should avoid overkilling an already-doomed target");
    }

    @Test
    void regroupAndAdvance_unsiegedTankSiegesAgainstStaticDefense() {
        // Unsieged tank in REGROUP, safely outside static defense range -> SIEGE instead of idling!
        TankDecisionContext regroupCtx = baseCombatCtx(false);
        regroupCtx.squadStatus = Squad.Status.REGROUP;
        regroupCtx.farFromFight = true;
        regroupCtx.hasHighPriorityStaticOrSiegedTarget = true;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(regroupCtx));

        // If enemy is actively hitting us in REGROUP (!farFromFight) -> retreat instead of sieging
        regroupCtx.farFromFight = false;
        assertEquals(TankAction.MOVE_TO_POSITION, TankMicro.decideAction(regroupCtx));

        // Unsieged tank in ADVANCE spotting static defense -> SIEGE at max range instead of walking in!
        TankDecisionContext advanceCtx = baseCombatCtx(false);
        advanceCtx.squadStatus = Squad.Status.ADVANCE;
        advanceCtx.hasHighPriorityStaticOrSiegedTarget = true;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(advanceCtx));

        // No static defense in ADVANCE -> keep advancing
        advanceCtx.hasHighPriorityStaticOrSiegedTarget = false;
        assertEquals(TankAction.MOVE_TO_POSITION, TankMicro.decideAction(advanceCtx));
    }

    @Test
    void leapfrogPush_maintainsCoveringFireAndAdvancesAlternately() {
        // 4 tanks entering push zone with 0 sieged -> rearguard anchors first, vanguard keeps advancing
        TankDecisionContext rear = baseCombatCtx(false);
        rear.squadStatus = Squad.Status.ADVANCE;
        rear.inPushZone = true;
        rear.totalSquadTanks = 4;
        rear.siegedSquadTanks = 0;
        rear.isVanguardTank = false;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(rear));

        TankDecisionContext vanguard = baseCombatCtx(false);
        vanguard.squadStatus = Squad.Status.ADVANCE;
        vanguard.inPushZone = true;
        vanguard.totalSquadTanks = 4;
        vanguard.siegedSquadTanks = 2;
        vanguard.isVanguardTank = true;
        vanguard.farAheadOfSiegeLine = false;
        assertEquals(TankAction.MOVE_TO_POSITION, TankMicro.decideAction(vanguard));

        // Once vanguard bounds >= 160px ahead of rear siege line -> vanguard sieges up!
        vanguard.farAheadOfSiegeLine = true;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(vanguard));

        // Now all 4 tanks are sieged -> vanguard stays sieged covering (within hold cap), rearguard unsieges
        vanguard.isSieged = true;
        vanguard.lastSiegeFrame = vanguard.frameCount - 100; // > MIN_SIEGE_HOLD_FRAMES (84), < MAX_VANGUARD_HOLD (144)
        vanguard.siegedSquadTanks = 4;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(vanguard));

        // After LEAPFROG_MAX_VANGUARD_HOLD_FRAMES with no targets -> vanguard unsieges instead of deadlocking!
        vanguard.lastSiegeFrame = vanguard.frameCount - TankMicro.LEAPFROG_MAX_VANGUARD_HOLD_FRAMES - 10;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(vanguard));

        rear.isSieged = true;
        rear.siegedSquadTanks = 4;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(rear));

        // High-ground defense ahead -> unsieged tank sieges at base of ramp (respecting unsiege cooldown!)
        TankDecisionContext hg = baseCombatCtx(false);
        hg.squadStatus = Squad.Status.ADVANCE;
        hg.hasHighGroundDefenseAhead = true;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(hg));

        hg.lastUnsiegeFrame = hg.frameCount - 10; // within unsiege cooldown -> must NOT infinitely re-siege!
        assertEquals(TankAction.MOVE_TO_POSITION, TankMicro.decideAction(hg));

        // Escort tether holds frontline units that push > 200px ahead of tanks without immediate close threat
        assertTrue(TankMicro.shouldEscortHoldForTanks(240.0, true, false));
        assertFalse(TankMicro.shouldEscortHoldForTanks(120.0, true, false));
        assertFalse(TankMicro.shouldEscortHoldForTanks(240.0, true, true));
        assertFalse(TankMicro.shouldEscortHoldForTanks(240.0, false, false));
    }

    @Test
    void advance_respectsGraceTimerAndRememberedThreatsBeforeUnsieging() {
        TankDecisionContext ctx = baseCombatCtx(true);
        ctx.squadStatus = Squad.Status.ADVANCE;

        // Remembered enemy Cannon/Tank in fog ahead -> stay sieged
        ctx.hasRememberedThreatAhead = true;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(ctx));

        // Recently saw threat 15 frames ago -> stay sieged
        ctx.hasRememberedThreatAhead = false;
        ctx.lastThreatSeenFrame = ctx.frameCount - 15;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(ctx));

        // Coast is clear and timers elapsed -> unsiege to advance
        ctx.lastThreatSeenFrame = ctx.frameCount - 100;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(ctx));
    }

    @Test
    void idle_avoidsBlockingChokeAndUsesHysteresisRange() {
        TankDecisionContext ctx = baseCombatCtx(false);
        ctx.squadStatus = Squad.Status.IDLE;
        ctx.hasMoveTarget = true;
        ctx.canStopHere = true;

        // Far from defend position -> move there
        ctx.distToMoveTarget = 400;
        assertEquals(TankAction.MOVE_TO_POSITION, TankMicro.decideAction(ctx));

        // Inside range, but sitting on choke -> reposition instead of blocking choke!
        ctx.distToMoveTarget = 120;
        ctx.blockingChoke = true;
        assertEquals(TankAction.MOVE_TO_POSITION, TankMicro.decideAction(ctx));

        // Clear of choke and in defend zone -> SIEGE
        ctx.blockingChoke = false;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(ctx));

        // Already sieged at 300px (between 240 and 360 hysteresis band) -> stay sieged (WAIT)
        ctx.isSieged = true;
        ctx.distToMoveTarget = 300;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(ctx));

        // Defend position moved far away (> 360px) and not currently defending -> UNSIEGE
        ctx.distToMoveTarget = 420;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(ctx));
    }

    @Test
    void splashAwareScoring_prefersEnemyClustersAndPenalizesFriendlySplash() {
        int clusterScore = TankMicro.scoreSiegeTarget(9, 250, true, 3, 0, 0, false);
        int isolatedScore = TankMicro.scoreSiegeTarget(9, 250, true, 0, 0, 0, false);
        assertTrue(clusterScore > isolatedScore, "Clustered enemies should score higher for splash damage");

        int safeTargetScore = TankMicro.scoreSiegeTarget(9, 250, true, 0, 0, 0, false);
        int friendlySplashScore = TankMicro.scoreSiegeTarget(9, 250, true, 0, 2, 1, false);
        assertTrue(safeTargetScore > friendlySplashScore, "Targets near friendly units must be heavily penalized");

        // High-priority enemy Siege Tank outranks a Marine
        assertTrue(TankMicro.getSiegeBasePriority(UnitType.Terran_Siege_Tank_Siege_Mode, false)
                > TankMicro.getSiegeBasePriority(UnitType.Terran_Marine, false));
    }

    @Test
    void tankStateTracking_recordsAndResetsCleanly() {
        TankMicro.recordSiege(42, 1000);
        TankMicro.recordUnsiege(42, 1200);
        TankMicro.recordThreatSeen(42, 1250);

        TankMicro.TankState st = TankMicro.getOrCreateState(42);
        assertEquals(1000, st.lastSiegeFrame);
        assertEquals(1200, st.lastUnsiegeFrame);
        assertEquals(1250, st.lastThreatSeenFrame);

        TankMicro.resetStaticState();
        assertEquals(-1000, TankMicro.getOrCreateState(42).lastSiegeFrame);
    }

    @Test
    void flatGroundOutnumbered_siegesInActiveCombatInsteadOfDrivingIntoMelee() {
        // Helper still computes local flat-ground force ratio accurately
        assertTrue(TankMicro.isOutnumberedOnFlatGround(3, 4, false, false));
        assertFalse(TankMicro.isOutnumberedOnFlatGround(3, 4, true, false));
        assertFalse(TankMicro.isOutnumberedOnFlatGround(3, 4, false, true));
        assertFalse(TankMicro.isOutnumberedOnFlatGround(5, 4, false, false));

        // In ATTACK/DEFENSE at safe distance, even when outnumbered on flat ground,
        // tanks MUST siege up instead of driving forward in Tank Mode into melee!
        TankDecisionContext ctx = baseCombatCtx(false);
        ctx.hasSiegeWorthyThreatInTriggerRange = true;
        ctx.outnumberedOnFlatGround = true;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(ctx));

        ctx.squadStatus = Squad.Status.DEFENSE;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(ctx));
    }

    @Test
    void predictedDistance24f_blocksSiegeAgainstClosingMeleeButNotDistantRanged() {
        // Melee enemy 220px east, charging west toward tank at -5.0 px/frame -> 24f later at 100px (< 128px) -> TOO CLOSE!
        double closingDist = TankMicro.computePredictedDistance(100, 100, 320, 100, -5.0, 0.0, 220, 24);
        assertEquals(100.0, closingDist, 0.5);
        assertTrue(TankMicro.isPredictedTooCloseToSiege(220, closingDist, true, false));
        // Ranged enemy at 220px moving toward tank stops at its firing range -> SAFE TO SIEGE!
        assertFalse(TankMicro.isPredictedTooCloseToSiege(220, closingDist, false, false));
        // Ranged enemy already inside 96px (< SIEGE_MIN_RANGE + 32) -> TOO CLOSE!
        assertTrue(TankMicro.isPredictedTooCloseToSiege(88, 88.0, false, false));

        // Enemy stationary at 220px -> exact current distance preserved, safe to siege
        double stationaryDist = TankMicro.computePredictedDistance(100, 100, 320, 100, 0.0, 0.0, 220, 24);
        assertEquals(220.0, stationaryDist, 0.01);
        assertFalse(TankMicro.isPredictedTooCloseToSiege(220, stationaryDist, true, false));

        // Enemy running away at +5.0 px/frame -> 340px, safe to siege
        double fleeingDist = TankMicro.computePredictedDistance(100, 100, 320, 100, 5.0, 0.0, 220, 24);
        assertTrue(fleeingDist > 300.0);
        assertFalse(TankMicro.isPredictedTooCloseToSiege(220, fleeingDist, true, false));

        // Static defense never triggers too-close check
        assertFalse(TankMicro.isPredictedTooCloseToSiege(80, 80.0, false, true));
    }

    @Test
    void blockingBuildOrAddon_clearsInIdleAndNonCombatAdvanceButNeverBlocksCombatSiege() {
        // Factory 4x3 at tile (10, 10) -> addon 2x2 is at tiles (14..15, 11..12) = pixels [448..512] x [352..416]
        assertTrue(TankMicro.overlapsAddonFootprint(460, 380, 10, 10, 4, 3));
        assertFalse(TankMicro.overlapsAddonFootprint(600, 380, 10, 10, 4, 3));

        // Planned 3x2 Supply Depot at tile (5, 5) = pixels [160..256] x [160..224]
        assertTrue(TankMicro.overlapsBuildingFootprint(200, 190, 5, 5, 3, 2));
        assertFalse(TankMicro.overlapsBuildingFootprint(320, 190, 5, 5, 3, 2));

        // Landing Barracks 4x3 centered at (500, 500) = [436..564] x [452..548]
        assertTrue(TankMicro.overlapsCenteredFootprint(510, 510, 500, 500, 4, 3));
        assertFalse(TankMicro.overlapsCenteredFootprint(620, 510, 500, 500, 4, 3));

        // In ATTACK/DEFENSE, combat survival wins -> still SIEGE instead of driving into melee!
        TankDecisionContext atk = baseCombatCtx(false);
        atk.hasSiegeWorthyThreatInTriggerRange = true;
        atk.blockingBuildOrAddon = true;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(atk));

        // In IDLE, unsieged tank sitting on addon moves off; sieged tank unsieges once hold lock elapses
        TankDecisionContext idle = baseCombatCtx(false);
        idle.squadStatus = Squad.Status.IDLE;
        idle.blockingBuildOrAddon = true;
        assertEquals(TankAction.MOVE_TO_POSITION, TankMicro.decideAction(idle));

        idle.isSieged = true;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(idle));

        // IDLE choke pullback only triggers once inside IDLE_SIEGE_MAX_DIST (not while transiting through mainChoke)
        assertTrue(TankMicro.shouldPullBackFromChokeInIdle(true, 120));
        assertFalse(TankMicro.shouldPullBackFromChokeInIdle(true, 600),
                "Tank transiting through rear choke toward a further defend position must not bounce back");
        assertFalse(TankMicro.shouldPullBackFromChokeInIdle(false, 120));
    }

    @Test
    void transitionCap_staggersVoluntaryUnsiegeAndLeapfrogWithoutSendingCombatTanksIntoMelee() {
        // Single tank always allowed
        assertTrue(TankMicro.canStartModeTransition(1, 0));
        // 2 or 3 tanks: max 1 at a time (<= 50%)
        assertTrue(TankMicro.canStartModeTransition(2, 0));
        assertFalse(TankMicro.canStartModeTransition(2, 1));
        assertTrue(TankMicro.canStartModeTransition(3, 0));
        assertFalse(TankMicro.canStartModeTransition(3, 1));
        // 4 tanks: max 2 at a time (<= 50%)
        assertTrue(TankMicro.canStartModeTransition(4, 1));
        assertFalse(TankMicro.canStartModeTransition(4, 2));

        // Pending transition latency check
        assertTrue(TankMicro.isTransitioningOrPending(false, false, 1000, 500, 1005));
        assertFalse(TankMicro.isTransitioningOrPending(false, false, 1000, 500, 1020));
        assertTrue(TankMicro.isTransitioningOrPending(true, false, 500, 1000, 1008));

        // In active ATTACK/DEFENSE, unsieged tanks in trigger range MUST siege even if 2 others are transitioning,
        // instead of driving 260px forward in Tank Mode during the 65-frame siege animation!
        TankDecisionContext siegeCtx = baseCombatCtx(false);
        siegeCtx.totalSquadTanks = 4;
        siegeCtx.transitioningSquadTanks = 2;
        siegeCtx.hasSiegeWorthyThreatInTriggerRange = true;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(siegeCtx));

        // In ADVANCE, spotting a siege-worthy enemy army also triggers immediate SIEGE instead of walking in!
        TankDecisionContext advThreat = baseCombatCtx(false);
        advThreat.squadStatus = Squad.Status.ADVANCE;
        advThreat.hasSiegeWorthyThreatInTriggerRange = true;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(advThreat));

        // Sieged tank still delays voluntary unsiege when cap is reached, EXCEPT unpeeled melee swarm!
        TankDecisionContext unsiegeCtx = baseCombatCtx(true);
        unsiegeCtx.totalSquadTanks = 4;
        unsiegeCtx.transitioningSquadTanks = 2;
        unsiegeCtx.hasAnyValidSiegeTarget = false;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(unsiegeCtx));

        unsiegeCtx.hasDangerousMeleeInsideMinRange = true;
        unsiegeCtx.nearbyAlliedEscorts = 0;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(unsiegeCtx));
    }

    @Test
    void withdrawRearguard_selectsFrontmostSiegedTankAndHoldsFireInRegroup() {
        WithdrawGuardCandidate front = new WithdrawGuardCandidate(10, true, true, false, 200, 0.85);
        WithdrawGuardCandidate rear = new WithdrawGuardCandidate(11, true, true, false, 310, 1.0);
        WithdrawGuardCandidate lowHp = new WithdrawGuardCandidate(12, true, true, false, 150, 0.20);

        // Front-most healthy sieged tank selected (lowHp < 30% skipped)
        assertEquals(10, TankMicro.selectWithdrawGuardTankId(Arrays.asList(rear, lowHp, front), true));
        // If no allies need cover or lone tank -> -1 (no sacrifice)
        assertEquals(-1, TankMicro.selectWithdrawGuardTankId(Arrays.asList(rear, front), false));
        assertEquals(-1, TankMicro.selectWithdrawGuardTankId(Collections.singletonList(front), true));

        // Rearguard tank in REGROUP holds covering fire even when !farFromFight and holdLock elapsed
        TankDecisionContext ctx = baseCombatCtx(true);
        ctx.squadStatus = Squad.Status.REGROUP;
        ctx.farFromFight = false;
        ctx.hasAnyValidSiegeTarget = true;
        ctx.hasCombatSiegeTarget = true;
        ctx.isRetreatRearguard = true;
        assertEquals(TankAction.FIRE_SIEGED, TankMicro.decideAction(ctx));

        // Non-rearguard tank in same REGROUP situation unsieges to retreat
        ctx.isRetreatRearguard = false;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(ctx));

        // Rearguard still unsieges if swarmed inside minRange without escorts
        ctx.isRetreatRearguard = true;
        ctx.hasDangerousMeleeInsideMinRange = true;
        ctx.nearbyAlliedEscorts = 0;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(ctx));
    }

    @Test
    void lurkerMemory15s_keepsTanksSiegedAcrossScanGapAndFog() {
        // Burrowed undetected Lurker at 12 tiles (384px) seen 10s ago (240f <= 360f) -> remembered threat!
        assertTrue(TankMicro.isRememberedLurkerThreat(
                UnitType.Zerg_Lurker, true, true, false, true, 240, 384));
        // Fogged Lurker seen 14s ago (336f <= 360f) at 14 tiles (448px) -> remembered threat!
        assertTrue(TankMicro.isRememberedLurkerThreat(
                UnitType.Zerg_Lurker, true, false, false, true, 336, 448));
        // Expired after 15s (361f > 360f) -> false
        assertFalse(TankMicro.isRememberedLurkerThreat(
                UnitType.Zerg_Lurker, true, false, false, true, 361, 300));
        // Beyond 14 tiles (460px > 448px) -> false
        assertFalse(TankMicro.isRememberedLurkerThreat(
                UnitType.Zerg_Lurker, true, false, false, true, 100, 460));
        // Invalidated fog position -> false
        assertFalse(TankMicro.isRememberedLurkerThreat(
                UnitType.Zerg_Lurker, true, false, false, false, 100, 300));

        // In ATTACK, ADVANCE, and safe REGROUP, remembered Lurker keeps sieged tank from unsieging
        for (Squad.Status st : new Squad.Status[]{ Squad.Status.ATTACK, Squad.Status.DEFENSE, Squad.Status.ADVANCE }) {
            TankDecisionContext ctx = baseCombatCtx(true);
            ctx.squadStatus = st;
            ctx.hasAnyValidSiegeTarget = false;
            ctx.hasRememberedLurkerNearby = true;
            assertEquals(TankAction.WAIT, TankMicro.decideAction(ctx), "Should hold siege in " + st);
        }

        TankDecisionContext reg = baseCombatCtx(true);
        reg.squadStatus = Squad.Status.REGROUP;
        reg.farFromFight = true;
        reg.hasAnyValidSiegeTarget = false;
        reg.hasRememberedLurkerNearby = true;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(reg));
    }

    @Test
    void contain_siegesAtThePlaceAndLeavesOnlyWhenFarFromIt() {
        TankDecisionContext ctx = baseCombatCtx(false);
        ctx.squadStatus = Squad.Status.CONTAIN;
        ctx.distToMoveTarget = 300;
        ctx.hasSiegeWorthyThreatInTriggerRange = true;
        assertEquals(TankAction.MOVE_TO_POSITION, TankMicro.decideAction(ctx), "300 px away their Cannons may reach us");

        ctx.distToMoveTarget = 100;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(ctx));
        ctx.hasEnemyCloseWhenUnsieged = true;
        assertEquals(TankAction.TANK_MODE_COMBAT, TankMicro.decideAction(ctx));

        ctx = baseCombatCtx(true);
        ctx.squadStatus = Squad.Status.CONTAIN;
        ctx.distToMoveTarget = 300;
        assertEquals(TankAction.WAIT, TankMicro.decideAction(ctx), "without enemies it stays sieged");
        ctx.hasAnyValidSiegeTarget = true;
        assertEquals(TankAction.FIRE_SIEGED, TankMicro.decideAction(ctx));
        ctx.distToMoveTarget = 400;
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(ctx), "the army left it behind");
        ctx.lastSiegeFrame = ctx.frameCount - 40;
        assertEquals(TankAction.FIRE_SIEGED, TankMicro.decideAction(ctx));
    }

    private TankDecisionContext lineCtx(boolean sieged, int lineDist) {
        TankDecisionContext ctx = baseCombatCtx(sieged);
        ctx.squadStatus = Squad.Status.REGROUP;
        ctx.lineDist = lineDist;
        return ctx;
    }

    @Test
    void line_siegesOutsideTheRangeOfTheirTanks() {
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(lineCtx(false, 450)));
        assertEquals(TankAction.MOVE_TO_POSITION, TankMicro.decideAction(lineCtx(false, 400)), "their Tanks reach it");
        assertEquals(TankAction.MOVE_TO_POSITION, TankMicro.decideAction(lineCtx(false, 800)), "too far to help");

        TankDecisionContext ctx = lineCtx(false, 550);
        ctx.blockingChoke = true;
        assertEquals(TankAction.MOVE_TO_POSITION, TankMicro.decideAction(ctx));
        ctx.lineDist = 450;
        assertEquals(TankAction.SIEGE, TankMicro.decideAction(ctx), "there is no room ahead");
    }

    @Test
    void line_staysSiegedWithoutTargetsWhateverTheSquadDoes() {
        for (Squad.Status status : Squad.Status.values()) {
            TankDecisionContext ctx = lineCtx(true, 600);
            ctx.squadStatus = status;
            ctx.noValidTargetSinceFrame = 0;
            assertEquals(TankAction.WAIT, TankMicro.decideAction(ctx), status.toString());
            ctx.hasAnyValidSiegeTarget = true;
            assertEquals(TankAction.FIRE_SIEGED, TankMicro.decideAction(ctx), status.toString());
        }
        assertEquals(TankAction.UNSIEGE, TankMicro.decideAction(lineCtx(true, 800)), "their Tanks moved back");
    }
}
