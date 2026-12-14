package ecgberht.Util;

import ecgberht.Squad;
import ecgberht.Util.TankMicro.TankAction;
import ecgberht.Util.TankMicro.TankDecisionContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openbw.bwapi4j.type.UnitType;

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
}
