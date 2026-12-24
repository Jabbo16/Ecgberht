package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Modules.MacroManager;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainAction;
import ecgberht.brain.BrainStatus;
import bwapi.Race;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

public class ChooseBay extends BrainAction {

    private final boolean urgentOnly;

    public ChooseBay(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseBay(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    /**
     * In non-proxy TvZ, start Engineering Bay proactively around 03:30-04:00 once core gas/tech
     * (Refinery + Academy/Factory) is underway so Missile Turrets finish before 05:00 Lurkers/Mutas
     * without delaying Refinery, Academy, or 2nd Barracks.
     */
    public static boolean needsProactiveTvZBay(
            Race enemyRace,
            boolean isProxy,
            int frameCount,
            boolean hasAcademy,
            boolean enemyHasLair) {
        return needsProactiveTvZBay(enemyRace, isProxy, frameCount, hasAcademy, false, true, enemyHasLair);
    }

    public static boolean needsProactiveTvZBay(
            Race enemyRace,
            boolean isProxy,
            int frameCount,
            boolean hasAcademy,
            boolean hasFactory,
            boolean hasRefinery,
            boolean enemyHasLair) {
        if (enemyRace != Race.Zerg || isProxy) return false;
        if (!hasRefinery && frameCount < 24 * 240) return false;
        if (enemyHasLair && (hasAcademy || hasFactory || frameCount >= 24 * 210)) return true;
        if (hasAcademy && frameCount >= 24 * 210) return true;
        return frameCount >= 24 * 240;
    }

    /**
     * In non-proxy TvP, start Engineering Bay proactively when Protoss Citadel/Templar Archives
     * is scouted, or around 05:00-05:20 once Refinery + tech is up, so a choke Missile Turret
     * is ready before unscouted Fast Dark Templars arrive (~05:45-06:30).
     */
    public static boolean needsProactiveTvPBay(
            Race enemyRace,
            boolean isProxy,
            int frameCount,
            boolean hasRefinery,
            boolean hasFactoryOrAcademy,
            boolean enemyHasCitadelOrArchives,
            int numCCs) {
        return needsProactiveTvPBay(enemyRace, isProxy, frameCount, hasRefinery, hasFactoryOrAcademy,
                enemyHasCitadelOrArchives, numCCs, false, 2);
    }

    /**
     * Same as above, but a Protoss that fast-expanded (Nexus first) without any
     * scouted Citadel/Archives cannot field Dark Templars at the 1-base DT timing, so the blind
     * anti-DT Engineering Bay is delayed to 06:15 instead of wasting ~125-250 minerals at 05:00.
     */
    public static boolean needsProactiveTvPBay(
            Race enemyRace,
            boolean isProxy,
            int frameCount,
            boolean hasRefinery,
            boolean hasFactoryOrAcademy,
            boolean enemyHasCitadelOrArchives,
            int numCCs,
            boolean enemyFastExpandedNoCitadel,
            int dragoonsSeen) {
        if (enemyRace != Race.Protoss || isProxy || !hasRefinery) return false;
        if (enemyHasCitadelOrArchives && (hasFactoryOrAcademy || frameCount >= 24 * 240)) return true;
        if (!hasFactoryOrAcademy) return false;
        if (enemyFastExpandedNoCitadel) return frameCount >= 24 * 375;
        return (numCCs >= 2 && frameCount >= 24 * 300) || frameCount >= blindDarkTemplarFrame(dragoonsSeen);
    }

    /** Dragoons use the same gas as Dark Templar, so each one we see gives us 30 more seconds. */
    static int blindDarkTemplarFrame(int dragoonsSeen) {
        return 24 * Math.min(320, 245 + 30 * dragoonsSeen);
    }

    /**
     * In TvZ Bio/BioMech (Academy->E-Bay 87.5% WR vs E-Bay->Academy 54.1%), defer proactive Engineering Bay
     * until Academy is started unless Spire or confirmed Mutas/Lurkers are already seen or past 04:20.
     * A raw Lair alone still has ~2 minutes before Mutas/Lurkers arrive, so starting Academy first is safer.
     */
    public static boolean shouldDeferBayForAcademyInTvZ(
            Race enemyRace,
            boolean stratWantsAcademy,
            boolean hasAcademy,
            boolean enemyHasSpireOrConfirmedThreat,
            int frameCount) {
        if (enemyRace != Race.Zerg || !stratWantsAcademy || hasAcademy) return false;
        if (enemyHasSpireOrConfirmedThreat) return false;
        return frameCount < 24 * 260;
    }

    @Override
    public BrainStatus execute() {
        try {
            boolean airOrCloak = IntelligenceAgency.enemyHasAirOrCloakedThreats();
            boolean hasAcademy = Util.countBuildingAll(UnitType.Terran_Academy) > 0;
            boolean hasFactory = Util.countBuildingAll(UnitType.Terran_Factory) > 0;
            boolean hasRefinery = Util.countBuildingAll(UnitType.Terran_Refinery) > 0;
            boolean enemyHasLair = IntelligenceAgency.enemyHasType(UnitType.Zerg_Lair, UnitType.Zerg_Spire);
            boolean enemyHasProtossCloakTech = IntelligenceAgency.enemyHasType(
                    UnitType.Protoss_Citadel_of_Adun, UnitType.Protoss_Templar_Archives);
            boolean proactiveTvZ = needsProactiveTvZBay(
                    gameState.enemyRace, gameState.getStrat().proxy, gameState.frameCount,
                    hasAcademy, hasFactory, hasRefinery, enemyHasLair);
            boolean enemyExpandedFirst = !enemyHasProtossCloakTech && gameState.protossExpandedFirst();
            boolean proactiveTvP = needsProactiveTvPBay(
                    gameState.enemyRace, gameState.getStrat().proxy, gameState.frameCount,
                    hasRefinery, hasAcademy || hasFactory, enemyHasProtossCloakTech, Util.getNumberCCs(),
                    enemyExpandedFirst,
                    IntelligenceAgency.countKnownEnemies(UnitType.Protoss_Dragoon));
            boolean urgentNeed = airOrCloak || proactiveTvZ || proactiveTvP;
            // Do not starve Refinery / first production building for an early Engineering Bay before 04:00
            // unless confirmed cloaked/air combat units are already on the map.
            boolean confirmedActiveThreat = IntelligenceAgency.enemyHasType(
                    UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg, UnitType.Zerg_Mutalisk,
                    UnitType.Protoss_Dark_Templar, UnitType.Terran_Wraith);
            if (urgentOnly && urgentNeed && !confirmedActiveThreat && !hasRefinery && gameState.frameCount < 24 * 240) {
                return BrainStatus.FAILURE;
            }
            // In TvZ Bio/BioMech (Academy->E-Bay 87.5% WR vs E-Bay->Academy 54.1%), start Academy before proactive E-Bay
            // unless Spire or confirmed Mutas/Lurkers are already on the map or we are past 04:20.
            boolean stratWantsAcademy = gameState.getStrat().buildUnits.contains(UnitType.Terran_Academy);
            boolean enemyHasSpire = IntelligenceAgency.enemyHasType(UnitType.Zerg_Spire);
            if (shouldDeferBayForAcademyInTvZ(
                    gameState.enemyRace, stratWantsAcademy, hasAcademy,
                    enemyHasSpire || confirmedActiveThreat, gameState.frameCount)) {
                return BrainStatus.FAILURE;
            }
            int existingBays = Util.countBuildingAll(UnitType.Terran_Engineering_Bay);
            if (urgentOnly) {
                if (!urgentNeed || existingBays > 0) return BrainStatus.FAILURE;
            }
            MacroManager.MacroContext ctx = gameState.macro.buildContext(gameState);
            if (!urgentNeed) {
                if (gameState.macro.shouldDelayNonEssentialTech(ctx)) return BrainStatus.FAILURE;
                if (gameState.getArmySize() < gameState.getStrat().armyForBay) return BrainStatus.FAILURE;
                if (gameState.getStrat().name.contains("BioMech") && gameState.CCs.size() < 2) return BrainStatus.FAILURE;
            }
            if (existingBays >= 1 && !gameState.macro.shouldBuildSecondBay(ctx)) {
                return BrainStatus.FAILURE;
            }
            if (Util.countUnitTypeSelf(UnitType.Terran_Engineering_Bay) < gameState.getStrat().numBays) {
                for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                    if (w.first == UnitType.Terran_Engineering_Bay) return BrainStatus.FAILURE;
                }
                for (Unit w : gameState.eco.workerTask.values()) {
                    if (w.getType() == UnitType.Terran_Engineering_Bay) return BrainStatus.FAILURE;
                }
                gameState.chosenToBuild = UnitType.Terran_Engineering_Bay;
                return BrainStatus.SUCCESS;
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}
