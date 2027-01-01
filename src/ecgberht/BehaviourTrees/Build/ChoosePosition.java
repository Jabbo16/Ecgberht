package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import bwem.Base;
import ecgberht.Agents.Agent;
import ecgberht.Agents.DropShipAgent;
import ecgberht.BaseManager;
import ecgberht.GameState;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.bweb.BWEB;
import ecgberht.bweb.PathFind;
import ecgberht.brain.BrainAction;
import bwapi.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class ChoosePosition extends BrainAction {

    public ChoosePosition(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Prevents skipping our natural expansion for the 3rd base on a single-frame transient
     * !isBuildable check when expanding to our 2nd base. Only skips the natural if an actual
     * enemy building occupies the site or it was recently destroyed.
     */
    public static boolean shouldSkipExpansionForUnbuildableTile(
            boolean isNatural,
            int ownedCCCount,
            boolean isVisible,
            boolean isBuildable,
            boolean hasEnemyBuildingOnSite,
            boolean recentlyDestroyed) {
        if (!isVisible || isBuildable) return false;
        if (isNatural && ownedCCCount <= 1 && !hasEnemyBuildingOnSite && !recentlyDestroyed) {
            return false;
        }
        return true;
    }

    public static boolean hasEnemyBuildingOnBaseFootprint(GameState gs, TilePosition baseTile) {
        if (baseTile == null || gs == null || gs.unitStorage == null) return false;
        int bx = baseTile.getX();
        int by = baseTile.getY();
        int bw = UnitType.Terran_Command_Center.tileWidth();
        int bh = UnitType.Terran_Command_Center.tileHeight();
        for (UnitInfo ui : gs.unitStorage.getEnemyUnits().values()) {
            if (ui == null || ui.unitType == null || !ui.unitType.isBuilding() || !ui.lastPositionValid) continue;
            TilePosition ut = ui.visible && ui.tileposition != null ? ui.tileposition : ui.lastTileposition;
            if (ut == null) continue;
            int ux = ut.getX();
            int uy = ut.getY();
            int uw = ui.unitType.tileWidth();
            int uh = ui.unitType.tileHeight();
            boolean overlaps = ux < bx + bw && ux + uw > bx && uy < by + bh && uy + uh > by;
            if (overlaps) return true;
        }
        return false;
    }

    private boolean hasEnemyBuildingOnBaseFootprint(TilePosition baseTile) {
        return hasEnemyBuildingOnBaseFootprint(gameState, baseTile);
    }

    /**
     * Decides whether to expand to an island instead of a land base.
     * Prefers land bases on hybrid maps until 3 land CCs are owned (or no safe land base remains).
     */
    public static boolean shouldPreferIslandExpansionOverLand(
            boolean hasSafeUntakenLandBase,
            int ownedLandCCs,
            boolean hasStrandedIslandWorker,
            boolean hasIdleDropship) {
        if (!hasIdleDropship && !hasStrandedIslandWorker) return false;
        if (!hasSafeUntakenLandBase) return true;
        return ownedLandCCs >= 3;
    }

    private List<Base> findValidLandExpansionBases(TilePosition main) {
        List<Base> valid = new ArrayList<>();
        boolean isNaturalReserved = gameState.mil.agents.values().stream()
                .anyMatch(ag -> ag instanceof ecgberht.Agents.FloatingCommandCenterAgent);
        for (Base b : gameState.BLs) {
            if (isNaturalReserved && b.equals(gameState.BLs.get(1))) continue;
            if (!gameState.CCs.containsKey(b)
                    && !ecgberht.BuildingMap.isPlacementBlacklisted(
                            b.getLocation(), UnitType.Terran_Command_Center, gameState.frameCount)
                    && Util.isConnected(b.getLocation(), main)) {
                valid.add(b);
            }
        }
        List<Base> remove = new ArrayList<>();
        for (Base b : valid) {
            boolean isNatBase = gameState.naturalArea != null && gameState.naturalArea.equals(b.getArea());
            boolean isVisible = gameState.getGame().isVisible(b.getLocation());
            boolean isBuildable = !isVisible || gameState.getGame().isBuildable(b.getLocation(), true);
            boolean hasEnemyBuildingOnSite = isNatBase && !isBuildable
                    && hasEnemyBuildingOnBaseFootprint(b.getLocation());
            boolean recentlyDestroyed = isNatBase
                    && ecgberht.BuildingMap.isBaseRecentlyDestroyed(b.getLocation(), gameState.frameCount);
            if (shouldSkipExpansionForUnbuildableTile(
                    isNatBase, gameState.CCs.size(), isVisible, isBuildable,
                    hasEnemyBuildingOnSite, recentlyDestroyed)) {
                remove.add(b);
                continue;
            }
            if (b.getArea() != gameState.naturalArea) {
                for (UnitInfo ui : gameState.unitStorage.getEnemyUnits().values()) {
                    if (ui == null || ui.unitType == null || !ui.lastPositionValid) continue;
                    TilePosition uTile = ui.visible && ui.tileposition != null ? ui.tileposition : ui.lastTileposition;
                    if (uTile == null || !uTile.isValid(gameState.getGame())) continue;
                    bwem.Area uArea = gameState.bwem.getMap().getArea(uTile);
                    if (uArea == null || !uArea.equals(b.getArea())) continue;
                    boolean isEnemyBuilding = ui.unitType.isBuilding();
                    boolean isVisibleCombat = ui.visible && !ui.unitType.isWorker()
                            && (ui.unitType.canAttack() || ui.unitType.isSpellcaster());
                    if (isEnemyBuilding || isVisibleCombat) {
                        remove.add(b);
                        break;
                    }
                }
            }
        }
        valid.removeAll(remove);
        return valid;
    }

    /**
     * Pure expansion base scorer (lower is better): favors the natural for the 2nd base,
     * and for 3rd+ bases balances proximity to our main with safety away from the enemy
     * and avoidance of contested or recently destroyed expansion sites.
     */
    public static double scoreExpansionCandidate(
            double distToMyMain,
            double distToEnemyMain,
            double distToClosestEnemyBase,
            int nearbyEnemyThreats,
            boolean isNatural,
            boolean recentlyDestroyed,
            boolean hasGas) {
        if (isNatural && !recentlyDestroyed && nearbyEnemyThreats <= 1) {
            return distToMyMain - 2000.0 + nearbyEnemyThreats * 400.0;
        }
        double enemyRefDist = Math.min(distToEnemyMain, distToClosestEnemyBase);
        double score = distToMyMain - 0.55 * enemyRefDist;
        if (hasGas) score -= 150.0;
        if (recentlyDestroyed) score += 1600.0;
        score += nearbyEnemyThreats * 900.0;
        return score;
    }

    /**
     * Ensures Missile Turrets are spaced out cleanly instead of stacking tile-to-tile.
     */
    public static boolean isWellSpacedFromTurrets(
            TilePosition candidate,
            List<TilePosition> existingTurrets,
            double minSpacingTiles) {
        if (candidate == null) return false;
        if (existingTurrets == null || existingTurrets.isEmpty()) return true;
        for (TilePosition t : existingTurrets) {
            if (t != null && t.getDistance(candidate) < minSpacingTiles) return false;
        }
        return true;
    }

    /**
     * Prevents 2x2 Missile Turrets from clogging main/natural ramps and chokes or forming a sealed
     * diagonal wall flush against a choke Bunker (e.g. Heartbreak Ridge main choke Bunker (113,41)
     * with adjacent Turrets at (112,39) and (111,42)).
     */
    public static boolean isTurretBlockingChokeOrBunker(
            int turretX,
            int turretY,
            List<int[]> chokeCenters,
            List<int[]> chokeBunkerTiles) {
        double tx = turretX + 1.0;
        double ty = turretY + 1.0;
        if (chokeCenters != null) {
            for (int[] c : chokeCenters) {
                if (c == null || c.length < 2) continue;
                if (Math.hypot(tx - (c[0] + 0.5), ty - (c[1] + 0.5)) < 3.2) {
                    return true;
                }
            }
        }
        if (chokeBunkerTiles != null) {
            for (int[] b : chokeBunkerTiles) {
                if (b == null || b.length < 2) continue;
                int bx = b[0];
                int by = b[1];
                // 2x2 Turret [turretX, turretX+2) vs 3x2 Bunker [bx, bx+3): require >=2-tile gap around choke bunkers
                int dx = Math.max(0, Math.max(bx - (turretX + 2), turretX - (bx + 3)));
                int dy = Math.max(0, Math.max(by - (turretY + 2), turretY - (by + 2)));
                if (dx <= 1 && dy <= 1) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Pulls a choke turret anchor slightly behind the choke toward our base so searches naturally
     * favor safe interior tiles instead of radiating from radius 0 inside the ramp mouth.
     */
    public static TilePosition pullAnchorTowardBase(TilePosition chokeAnchor, TilePosition baseAnchor, double pullTiles) {
        if (chokeAnchor == null || baseAnchor == null) return chokeAnchor;
        double dx = baseAnchor.getX() - chokeAnchor.getX();
        double dy = baseAnchor.getY() - chokeAnchor.getY();
        double dist = Math.hypot(dx, dy);
        if (dist < 1.0) return chokeAnchor;
        double step = Math.min(pullTiles, dist * 0.5);
        return new TilePosition(
                (int) Math.round(chokeAnchor.getX() + (dx / dist) * step),
                (int) Math.round(chokeAnchor.getY() + (dy / dist) * step));
    }

    /**
     * Pure positional threat guard: rejects placing Bunkers, Missile Turrets, or other buildings
     * directly inside active enemy ground fire (especially burrowed Lurkers / Sieged Tanks).
     * Keeps Missile Turrets outside 6-tile Lurker spine range (~256px) while remaining well within
     * Turret's 11-tile (352px) detector sight range.
     */
    public static boolean isTileUnderEnemyGroundThreat(
            double distPx,
            UnitType enemyType,
            int framesSinceSeen) {
        if (enemyType == null || enemyType.isWorker() || enemyType == UnitType.Zerg_Overlord) return false;
        if (enemyType.isFlyer()) return false;
        boolean siegeOrLurker = enemyType == UnitType.Zerg_Lurker
                || enemyType == UnitType.Terran_Siege_Tank_Siege_Mode
                || enemyType == UnitType.Protoss_Reaver
                || enemyType == UnitType.Protoss_Dark_Templar;
        int maxStaleFrames = siegeOrLurker ? 24 * 45 : 24 * 12;
        if (enemyType == UnitType.Protoss_Dark_Templar) maxStaleFrames = 24 * 30;
        if (framesSinceSeen > maxStaleFrames) return false;
        if (!enemyType.canAttack() && !siegeOrLurker) return false;
        double dangerRadius;
        if (enemyType == UnitType.Zerg_Lurker) {
            dangerRadius = 256.0;
        } else if (enemyType == UnitType.Protoss_Dark_Templar) {
            dangerRadius = 224.0;
        } else if (enemyType == UnitType.Terran_Siege_Tank_Siege_Mode) {
            dangerRadius = 416.0;
        } else if (enemyType == UnitType.Protoss_Reaver) {
            dangerRadius = 320.0;
        } else {
            int groundRange = enemyType.groundWeapon() != null ? enemyType.groundWeapon().maxRange() : 32;
            dangerRadius = Math.max(160.0, groundRange + 96.0);
        }
        return distPx <= dangerRadius;
    }

    /**
     * Threat weight of an enemy flying unit against an unfinished Missile Turret:
     * Protoss Carriers have canAttack()==false in BWAPI (they attack via Interceptors), so they
     * MUST be weighted explicitly alongside Battlecruisers/Guardians/Mutalisks, while air-only
     * flyers (Corsairs, Valkyries, Scourge) cannot kill an unfinished Turret.
     */
    public static int airFlockThreatWeight(UnitType type) {
        if (type == null) return 0;
        if (type == UnitType.Protoss_Carrier || type == UnitType.Terran_Battlecruiser) return 4;
        if (type == UnitType.Zerg_Guardian) return 2;
        if (type == UnitType.Zerg_Mutalisk || type == UnitType.Terran_Wraith
                || type == UnitType.Protoss_Scout || type == UnitType.Protoss_Interceptor
                || type == UnitType.Protoss_Arbiter) {
            return 1;
        }
        if (!type.isFlyer()) return 0;
        if (type.groundWeapon() != null && type.groundWeapon() != WeaponType.None) {
            return 1;
        }
        return 0;
    }

    /**
     * Prevents feeding unfinished Missile Turrets directly underneath an overwhelming enemy air flock
     * (e.g. 4+ Mutalisks or 1+ Carrier camping a base with insufficient friendly anti-air cover).
     */
    public static boolean isTileUnderHeavyAirFlock(int nearbyEnemyCombatFlyers, int nearbyFriendlyAntiAir) {
        return nearbyEnemyCombatFlyers >= 4 && nearbyFriendlyAntiAir < 4;
    }

    private boolean isTileSafeFromEnemyGround(TilePosition tp, UnitType buildingType) {
        return isTileSafeFromEnemyGround(gameState, tp, buildingType);
    }

    public static boolean isTileSafeFromEnemyGround(GameState gameState, TilePosition tp, UnitType buildingType) {
        if (tp == null || buildingType == null) return false;
        if (buildingType != UnitType.Terran_Command_Center) {
            double killedRadius = (buildingType == UnitType.Terran_Supply_Depot) ? 3.5 : 4.5;
            if (ecgberht.BuildingMap.isNearKilledBuildingZone(tp, buildingType, gameState.frameCount, killedRadius)) {
                return false;
            }
        }
        Position bCenter = new Position(
                tp.getX() * 32 + buildingType.tileWidth() * 16,
                tp.getY() * 32 + buildingType.tileHeight() * 16);
        for (UnitInfo e : gameState.unitStorage.getEnemyUnits().values()) {
            if (e == null || e.lastPosition == null || e.unitType == null || !e.lastPositionValid) continue;
            if (isTileUnderEnemyGroundThreat(
                    e.lastPosition.getApproxDistance(bCenter), e.unitType, gameState.frameCount - e.lastVisibleFrame)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Picks the most exposed building/perimeter anchor (furthest from any existing turret,
     * requiring at least minUncoveredDistTiles) so perimeter turrets actually ring the base
     * against Mutalisk harass instead of clumping in one corner.
     */
    public static TilePosition pickMostExposedTurretAnchor(
            List<TilePosition> buildingAnchors,
            List<TilePosition> existingTurrets,
            double minUncoveredDistTiles) {
        if (buildingAnchors == null || buildingAnchors.isEmpty()) return null;
        TilePosition best = null;
        double bestMinDist = -1.0;
        for (TilePosition anchor : buildingAnchors) {
            if (anchor == null) continue;
            double nearest = Double.MAX_VALUE;
            if (existingTurrets != null) {
                for (TilePosition t : existingTurrets) {
                    if (t != null) nearest = Math.min(nearest, t.getDistance(anchor));
                }
            }
            if (nearest >= minUncoveredDistTiles && nearest > bestMinDist) {
                bestMinDist = nearest;
                best = anchor;
            }
        }
        return best;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenToBuild == UnitType.None) return BrainStatus.FAILURE;
            Player self = gameState.getPlayer();
            TilePosition origin;
            if (gameState.chosenToBuild.isRefinery()) {
                if (!gameState.vespeneGeysers.isEmpty()) {
                    for (Entry<Unit, Boolean> g : gameState.vespeneGeysers.entrySet()) {
                        if (!g.getValue()
                                && !ecgberht.BuildingMap.isPlacementBlacklisted(
                                        g.getKey().getInitialTilePosition(), gameState.chosenToBuild, gameState.frameCount)
                                && isTileSafeFromEnemyGround(g.getKey().getInitialTilePosition(), gameState.chosenToBuild)) {
                            gameState.chosenPosition = g.getKey().getInitialTilePosition();
                            return BrainStatus.SUCCESS;
                        }
                    }
                }
            } else if (gameState.chosenToBuild == UnitType.Terran_Command_Center) {
                if (gameState.wantsHomeExpansion()) {
                    TilePosition home = gameState.findHomeExpansion();
                    if (home != null) {
                        gameState.chosenPosition = home;
                        return BrainStatus.SUCCESS;
                    }
                    if (gameState.isNaturalThreatened()) {
                        gameState.chosenToBuild = UnitType.None;
                        return BrainStatus.FAILURE;
                    }
                }
                TilePosition main;
                if (gameState.mainCC != null) main = gameState.mainCC.second.getTilePosition();
                else main = gameState.getPlayer().getStartLocation();
                List<Base> valid = findValidLandExpansionBases(main);
                boolean hasSafeUntakenLandBase = !valid.isEmpty();
                int availMinerals = gameState.macro.getAvailableMinerals(gameState);
                if (gameState.islandExpand) {
                    if (!(hasSafeUntakenLandBase && availMinerals >= 800)) {
                        gameState.chosenToBuild = UnitType.None;
                        return BrainStatus.FAILURE;
                    }
                } else if (!gameState.islandBases.isEmpty() && gameState.islandCCs.size() < gameState.islandBases.size()) {
                    boolean hasStrandedIslandWorker = false;
                    for (Base b : gameState.islandBases) {
                        if (!gameState.isIslandBaseEligible(b)) continue;
                        if (gameState.findAvailableWorkerOnIsland(b) != null) {
                            hasStrandedIslandWorker = true;
                            break;
                        }
                    }
                    boolean hasUnstaffedIsland = false;
                    if (!hasStrandedIslandWorker) {
                        for (Base b : gameState.islandBases) {
                            if (!gameState.isIslandBaseEligible(b)) continue;
                            if (GameState.shouldSendNewDropshipWorkerToIsland(gameState.countWorkersOnIsland(b))) {
                                hasUnstaffedIsland = true;
                                break;
                            }
                        }
                    }
                    if (hasStrandedIslandWorker || hasUnstaffedIsland) {
                        boolean hasIdleDropship = false;
                        for (Agent u : gameState.mil.agents.values()) {
                            if (u instanceof DropShipAgent && ((DropShipAgent) u).isReadyForMission()) {
                                hasIdleDropship = true;
                                break;
                            }
                        }
                        if (shouldPreferIslandExpansionOverLand(
                                hasSafeUntakenLandBase,
                                gameState.CCs.size(),
                                hasStrandedIslandWorker,
                                hasIdleDropship && hasUnstaffedIsland)) {
                            gameState.islandExpand = true;
                            gameState.chosenToBuild = UnitType.None;
                            return BrainStatus.FAILURE;
                        }
                    }
                }
                if (gameState.getStrat().name.equals("PlasmaWraithHell")) {
                    for (Base b : gameState.specialBLs) {
                        if (!gameState.CCs.containsKey(b)) {
                            gameState.chosenPosition = b.getLocation();
                            return BrainStatus.SUCCESS;
                        }
                    }
                }
                if (valid.isEmpty()) {
                    gameState.chosenToBuild = UnitType.None;
                    return BrainStatus.FAILURE;
                }
                final Position myMainPos = main.toPosition();
                final Position enemyMainPos = gameState.enemyMainBase != null
                        ? gameState.enemyMainBase.getCenter() : null;
                final List<Position> enemyBasePositions = new ArrayList<>();
                if (gameState.baseManager != null) {
                    for (BaseManager.Garrison eg : gameState.baseManager.getEnemyBases()) {
                        if (eg != null && eg.base != null) enemyBasePositions.add(eg.base.getCenter());
                    }
                }
                valid.sort(Comparator.comparingDouble(b -> {
                    Position bCenter = b.getCenter();
                    double distMyMain = Util.getGroundDistance(myMainPos, bCenter);
                    if (distMyMain == Integer.MAX_VALUE) distMyMain = myMainPos.getApproxDistance(bCenter);
                    double distEnemyMain = enemyMainPos != null ? enemyMainPos.getApproxDistance(bCenter) : 2000.0;
                    double distClosestEnemy = distEnemyMain;
                    for (Position ep : enemyBasePositions) {
                        distClosestEnemy = Math.min(distClosestEnemy, ep.getApproxDistance(bCenter));
                    }
                    int nearbyThreats = 0;
                    for (UnitInfo e : gameState.unitStorage.getEnemyUnits().values()) {
                        if (e == null || e.lastPosition == null || e.unitType == null || !e.lastPositionValid) continue;
                        if (e.unitType.isWorker() || e.unitType == UnitType.Zerg_Overlord) continue;
                        if (gameState.frameCount - e.lastVisibleFrame > 24 * 30) continue;
                        if ((e.unitType.canAttack() || e.unitType.isBuilding()) && e.lastPosition.getApproxDistance(bCenter) <= 450.0) {
                            nearbyThreats++;
                        }
                    }
                    boolean isNat = gameState.naturalArea != null && gameState.naturalArea.equals(b.getArea());
                    // isNaturalThreatened already said that it is safe, and another first base leaves the army behind
                    if (isNat && gameState.CCs.size() <= 1) return Double.NEGATIVE_INFINITY;
                    boolean recentlyDestroyed = ecgberht.BuildingMap.isBaseRecentlyDestroyed(b.getLocation(), gameState.frameCount);
                    boolean hasGas = !b.getGeysers().isEmpty();
                    return scoreExpansionCandidate(
                            distMyMain, distEnemyMain, distClosestEnemy,
                            nearbyThreats, isNat, recentlyDestroyed, hasGas);
                }));
                gameState.chosenPosition = valid.get(0).getLocation();
                return BrainStatus.SUCCESS;
            } else {
                if (!gameState.eco.workerBuild.isEmpty()) {
                    for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                        gameState.testMap.updateMap(w.second, w.first, false);
                    }
                }

                // 1. BWEB Wall pieces (Barracks / Supply Depot) for non-proxy walling strategies
                ecgberht.bweb.Wall activeWall = ecgberht.bweb.Wall.Walls.getActiveWall(gameState.getStrat());

                if (activeWall != null && (gameState.chosenToBuild == UnitType.Terran_Barracks
                        || gameState.chosenToBuild == UnitType.Terran_Supply_Depot)) {
                    java.util.Map<TilePosition, UnitType> displays = (gameState.chosenToBuild.tileWidth() >= 4)
                            ? activeWall.getLargeDisplays()
                            : activeWall.getMediumDisplays();
                    for (java.util.Map.Entry<TilePosition, UnitType> entry : displays.entrySet()) {
                        if (entry.getValue() == gameState.chosenToBuild
                                && gameState.testMap.tileBuildableExact(entry.getKey(), gameState.chosenToBuild)
                                && isTileSafeFromEnemyGround(entry.getKey(), gameState.chosenToBuild)) {
                            gameState.resetTestMap();
                            gameState.chosenPosition = entry.getKey();
                            return BrainStatus.SUCCESS;
                        }
                    }
                }

                // 2. BWEB Wall Bunker behind wall only when the wall matches the area we want to defend
                boolean defendPosIsMainChoke = gameState.mainChoke != null && gameState.mil.defendPosition != null
                        && gameState.mil.defendPosition.getApproxDistance(gameState.mainChoke.getCenter().toPosition()) <= 96;
                boolean defendPosIsNaturalChoke = gameState.naturalChoke != null && gameState.mil.defendPosition != null
                        && gameState.mil.defendPosition.getApproxDistance(gameState.naturalChoke.getCenter().toPosition()) <= 96;
                boolean isGreedyOr14CC = gameState.getStrat().name.equals("MechGreedyFE")
                        || gameState.getStrat().name.equals("BioGreedyFE")
                        || gameState.getStrat().name.equals("14CC")
                        || gameState.getStrat().name.equals("BioMechGreedyFE")
                        || gameState.getStrat().isFastExpandOpening();
                boolean enemyThreatAtNatural = false;
                if (gameState.naturalChoke != null) {
                    Position natChokePos = gameState.naturalChoke.getCenter().toPosition();
                    for (UnitInfo e : gameState.unitStorage.getEnemyUnits().values()) {
                        if (e == null || e.lastPosition == null || e.unitType == null || !e.lastPositionValid) continue;
                        if (e.unitType.isWorker() || e.unitType == UnitType.Zerg_Overlord) continue;
                        if (!e.unitType.canAttack()) continue;
                        if (gameState.frameCount - e.lastVisibleFrame > 24 * 10) continue;
                        bwem.Area eArea = (e.lastTileposition != null && e.lastTileposition.isValid(gameState.getGame()))
                                ? gameState.bwem.getMap().getArea(e.lastTileposition) : null;
                        if ((gameState.naturalArea != null && gameState.naturalArea.equals(eArea))
                                || e.lastPosition.getApproxDistance(natChokePos) <= 384.0) {
                            enemyThreatAtNatural = true;
                            break;
                        }
                    }
                }
                boolean wantNaturalBunker = ecgberht.Util.RangedMicro.shouldPlaceBunkerAtNatural(
                        gameState.naturalChoke != null,
                        defendPosIsMainChoke,
                        defendPosIsNaturalChoke,
                        ecgberht.IntelligenceAgency.enemyIsRushing(),
                        gameState.CCs.size(),
                        gameState.isGoingToExpand() || gameState.wantsNexusBunker(),
                        gameState.getStrat().wallNatural,
                        isGreedyOr14CC,
                        enemyThreatAtNatural);
                if (gameState.chosenToBuild == UnitType.Terran_Bunker
                        && !(gameState.learningManager.isNaughty() && gameState.enemyRace == Race.Zerg)) {
                    ecgberht.bweb.Wall bunkerWall = wantNaturalBunker
                            ? ecgberht.bweb.Wall.Walls.getNaturalWall()
                            : (activeWall != null && activeWall == ecgberht.bweb.Wall.Walls.getMainWall() ? activeWall : null);
                    if (bunkerWall != null) {
                        for (TilePosition def : bunkerWall.getDefenses()) {
                            if (gameState.testMap.tileBuildableExact(def, UnitType.Terran_Bunker)
                                    && isTileSafeFromEnemyGround(def, UnitType.Terran_Bunker)) {
                                gameState.resetTestMap();
                                gameState.chosenPosition = def;
                                return BrainStatus.SUCCESS;
                            }
                        }
                    }
                }

                if (!gameState.chosenToBuild.equals(UnitType.Terran_Bunker) && !gameState.chosenToBuild.equals(UnitType.Terran_Missile_Turret)) {
                    if (gameState.getStrat().proxy && gameState.chosenToBuild == UnitType.Terran_Barracks) {
                        origin = gameState.mapCenter.toTilePosition();
                    } else if (gameState.mainCC != null && gameState.mainCC.first != null) {
                        origin = gameState.mainCC.first.getLocation();
                    } else origin = self.getStartLocation();
                } else if (gameState.chosenToBuild.equals(UnitType.Terran_Missile_Turret)) {
                    List<TilePosition> allTurrets = getAllPlannedAndBuiltTurretTiles();
                    TilePosition chokeOrigin;
                    if (gameState.mil.defendPosition != null) chokeOrigin = gameState.mil.defendPosition.toTilePosition();
                    else if (gameState.tech.DBs.isEmpty()) {
                        bwem.ChokePoint closest = Util.getClosestChokepoint(self.getStartLocation().toPosition());
                        chokeOrigin = closest != null ? closest.getCenter().toTilePosition() : self.getStartLocation();
                    } else {
                        chokeOrigin = gameState.tech.DBs.keySet().stream().findFirst().map(Unit::getTilePosition).orElse(self.getStartLocation());
                    }

                    TilePosition mainBaseTile = (gameState.mainCC != null && gameState.mainCC.first != null)
                            ? gameState.mainCC.first.getLocation() : self.getStartLocation();
                    TilePosition pulledChokeOrigin = pullAnchorTowardBase(chokeOrigin, mainBaseTile, 3.0);
                    origin = pulledChokeOrigin;
                    // Tier 1: Front choke turret (anti-Lurker / DT / front air), pulled cleanly behind the ramp
                    // First, because Dark Templar that walk arrive before the ones in a Shuttle
                    // Terrans attack the minerals with Wraiths, so there the choke gets no Turret of its own
                    // The second one goes to the minerals, even if the defence has moved to another choke since
                    boolean mineralsWait = gameState.enemyRace == Race.Protoss && !allTurrets.isEmpty()
                            && getTurretsNear(mainBaseTile, 9.5) == 0
                            && !isBaseUnderGroundAttack(gameState.mainCC != null ? gameState.mainCC.first : null);
                    if (!mineralsWait && gameState.enemyRace != Race.Terran && getTurretsNear(chokeOrigin, 9.5) == 0) {
                        TilePosition chokeSpot = gameState.enemyRace == Race.Zerg ? findTurretBesideBunker(chokeOrigin, allTurrets) : null;
                        if (chokeSpot == null) chokeSpot = findSpacedTurretPosition(pulledChokeOrigin, allTurrets, 4.5, 12);
                        if (chokeSpot != null) {
                            gameState.resetTestMap();
                            gameState.chosenPosition = chokeSpot;
                            return BrainStatus.SUCCESS;
                        }
                    }

                    // Tier 2: Established bases' mineral lines (Main -> Natural -> 3rd+), up to 2 well-spaced turrets each
                    List<BaseManager.Garrison> myBases = new ArrayList<>(gameState.baseManager.getMyBases());
                    TilePosition mainTile = (gameState.mainCC != null && gameState.mainCC.first != null)
                            ? gameState.mainCC.first.getLocation() : self.getStartLocation();
                    myBases.sort(Comparator.comparingDouble(b -> b.tile.getDistance(mainTile)));

                    for (BaseManager.Garrison b : myBases) {
                        if (b == null || b.depot == null || !b.depot.exists()) continue;
                        // Skip brand-new unestablished expansions until CC is nearly complete
                        if (!b.depot.isCompleted() && b.depot.getRemainingBuildTime() > 24 * 18) continue;
                        if (isBaseUnderGroundAttack(b.base)) continue;

                        ecgberht.bweb.Station st = ecgberht.bweb.Station.Stations.getStation(b.base);
                        TilePosition resAnchor = (st != null && st.getResourceCentroid() != null)
                                ? st.getResourceCentroid().toTilePosition() : b.tile;
                        if (getTurretsNear(resAnchor, 8.5) < 2) {
                            // Between the depot and its minerals, so it detects what attacks the SCVs
                            TilePosition depotTile = b.base.getCenter().toTilePosition();
                            TilePosition middle = new TilePosition((depotTile.getX() + resAnchor.getX()) / 2, (depotTile.getY() + resAnchor.getY()) / 2);
                            TilePosition mineralSpot = findSpacedTurretPosition(middle, allTurrets, 4.5, 8, b.base);
                            if (mineralSpot != null) {
                                gameState.resetTestMap();
                                gameState.chosenPosition = mineralSpot;
                                return BrainStatus.SUCCESS;
                            }
                        }
                    }

                    // Tier 3: Base perimeter & production ring (prevents Mutalisks flying freely into main/nat/production)
                    List<TilePosition> exposedAnchors = collectExposedBaseAndProductionAnchors();
                    TilePosition exposedAnchor = pickMostExposedTurretAnchor(exposedAnchors, allTurrets, 6.0);
                    if (exposedAnchor != null) {
                        TilePosition perimSpot = findSpacedTurretPosition(exposedAnchor, allTurrets, 4.8, 7);
                        if (perimSpot != null) {
                            gameState.resetTestMap();
                            gameState.chosenPosition = perimSpot;
                            return BrainStatus.SUCCESS;
                        }
                        origin = exposedAnchor;
                    } else {
                        // Fallback spaced search near choke / main
                        TilePosition fallbackSpot = findSpacedTurretPosition(origin, allTurrets, 4.0, 12);
                        if (fallbackSpot != null) {
                            gameState.resetTestMap();
                            gameState.chosenPosition = fallbackSpot;
                            return BrainStatus.SUCCESS;
                        }
                    }
                    // Never fall through to legacy findPositionNew for Turrets (which bypasses spacing & air-flock guards)
                    gameState.resetTestMap();
                    gameState.chosenToBuild = UnitType.None;
                    return BrainStatus.FAILURE;
                } else if (gameState.learningManager.isNaughty() && gameState.enemyRace == Race.Zerg) {
                    origin = gameState.getBunkerPositionAntiPool();
                    if (origin != null && isTileSafeFromEnemyGround(origin, UnitType.Terran_Bunker)) {
                        gameState.resetTestMap();
                        gameState.chosenPosition = origin;
                        return BrainStatus.SUCCESS;
                    } else {
                        origin = gameState.testMap.findBunkerPositionAntiPool();
                        if (origin != null && isTileSafeFromEnemyGround(origin, UnitType.Terran_Bunker)) {
                            gameState.resetTestMap();
                            gameState.chosenPosition = origin;
                            return BrainStatus.SUCCESS;
                        } else if (gameState.mainCC != null) origin = gameState.mainCC.second.getTilePosition();
                        else origin = gameState.getPlayer().getStartLocation();
                    }
                } else if (wantNaturalBunker) {
                    origin = gameState.testMap.findBunkerPosition(gameState.naturalChoke);
                    if (origin != null && isTileSafeFromEnemyGround(origin, UnitType.Terran_Bunker)) {
                        gameState.resetTestMap();
                        gameState.chosenPosition = origin;
                        return BrainStatus.SUCCESS;
                    } else {
                        origin = gameState.BLs.size() > 1
                                ? gameState.BLs.get(1).getLocation()
                                : gameState.naturalChoke.getCenter().toTilePosition();
                    }
                } else if (gameState.tech.Ts.isEmpty()) {
                    if (gameState.mainChoke != null) {
                        origin = gameState.testMap.findBunkerPosition(gameState.mainChoke);
                        if (origin != null && isTileSafeFromEnemyGround(origin, UnitType.Terran_Bunker)) {
                            gameState.resetTestMap();
                            gameState.chosenPosition = origin;
                            return BrainStatus.SUCCESS;
                        } else origin = gameState.mainChoke.getCenter().toTilePosition();
                    } else {
                        origin = self.getStartLocation();
                    }
                } else {
                    origin = gameState.tech.Ts.stream().findFirst().map(Unit::getTilePosition).orElse(self.getStartLocation());
                }

                // 3. BWEB Main Base Production & Supply Blocks (always falls back to legacy findPositionNew below)
                boolean isProxyRax = gameState.getStrat().proxy && gameState.chosenToBuild == UnitType.Terran_Barracks;
                if (!isProxyRax && gameState.chosenToBuild != UnitType.Terran_Missile_Turret
                        && gameState.chosenToBuild != UnitType.Terran_Bunker) {
                    for (ecgberht.bweb.Block b : ecgberht.bweb.Block.Blocks.getBlocks()) {
                        for (TilePosition placement : b.getPlacements(gameState.chosenToBuild)) {
                            if (gameState.testMap.tileBuildableExact(placement, gameState.chosenToBuild)
                                    && isTileSafeFromEnemyGround(placement, gameState.chosenToBuild)) {
                                gameState.resetTestMap();
                                gameState.chosenPosition = placement;
                                return BrainStatus.SUCCESS;
                            }
                        }
                    }
                }

                // 4. Universal legacy placement fallback for all building types
                TilePosition position = gameState.testMap.findPositionNew(gameState.chosenToBuild, origin);
                gameState.resetTestMap();
                if (position != null && (isProxyRax || isTileSafeFromEnemyGround(position, gameState.chosenToBuild))) {
                    gameState.chosenPosition = position;
                    return BrainStatus.SUCCESS;
                }
            }
            gameState.chosenToBuild = UnitType.None;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }

    private List<TilePosition> getAllPlannedAndBuiltTurretTiles() {
        List<TilePosition> list = new ArrayList<>();
        for (Unit turret : gameState.tech.Ts) {
            if (turret != null && turret.exists()) list.add(turret.getTilePosition());
        }
        for (Unit w : gameState.eco.workerTask.values()) {
            if (w.getType() == UnitType.Terran_Missile_Turret && w.exists()) list.add(w.getTilePosition());
        }
        for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
            if (w.first == UnitType.Terran_Missile_Turret && w.second != null) list.add(w.second);
        }
        return list;
    }

    /** Beside the Bunker it detects the Lurkers that the Bunker reaches. */
    private TilePosition findTurretBesideBunker(TilePosition anchor, List<TilePosition> turrets) {
        Unit bunker = gameState.tech.DBs.keySet().stream().filter(Unit::exists)
                .min(Comparator.comparingDouble((Unit u) -> u.getTilePosition().getDistance(anchor)).thenComparingInt(Unit::getID)).orElse(null);
        if (bunker == null) return null;
        Position center = bunker.getPosition();
        Position base = gameState.getNearestCC(center, false);
        Position door = Stream.of(gameState.mainChoke, gameState.naturalChoke).filter(Objects::nonNull)
                .map(c -> c.getCenter().toPosition()).min(Comparator.comparingDouble(c -> c.getDistance(center))).orElse(null);
        if (door == null || base == null) return null;
        TilePosition b = bunker.getTilePosition();
        PathFind.Path way = new PathFind.Path(door.toTilePosition(), base.toTilePosition(), UnitType.Terran_Siege_Tank_Tank_Mode, true, false);
        way.generateAS(t -> 0.0, t -> way.terrainWalkable(t) && isFreeOrDepot(t)
                && (t.getX() < b.getX() || t.getX() > b.getX() + 2 || t.getY() < b.getY() || t.getY() > b.getY() + 1));
        if (!way.isReachable()) return null;
        TilePosition best = null;
        double bestScore = Double.MAX_VALUE;
        for (int x = b.getX() - 2; x <= b.getX() + 3; x++) {
            for (int y = b.getY() - 2; y <= b.getY() + 2; y++) {
                TilePosition tile = new TilePosition(x, y);
                Position turret = Util.getUnitCenterPosition(tile.toPosition(), UnitType.Terran_Missile_Turret);
                double score = turret.getDistance(door) + turret.getDistance(center);
                if (score >= bestScore || tile.getDistance(anchor) >= 9.5 || turret.getDistance(door) < center.getDistance(door)
                        || isOnTheWay(x, y, way.getTiles()) || !isValidTurretTile(tile, turrets, 4.5, true)) continue;
                best = tile;
                bestScore = score;
            }
        }
        return best;
    }

    private static boolean isFreeOrDepot(TilePosition t) {
        UnitType used = BWEB.isUsed(t, 1, 1);
        return used == null || used == UnitType.Terran_Command_Center;
    }

    /** A Turret there would take the way or leave less than one tile beside it. */
    public static boolean isOnTheWay(int turretX, int turretY, List<TilePosition> way) {
        return way.stream().anyMatch(t -> t.getX() >= turretX - 1 && t.getX() <= turretX + 2
                && t.getY() >= turretY - 1 && t.getY() <= turretY + 2);
    }

    private boolean isValidTurretTile(TilePosition tp, List<TilePosition> existingTurrets, double minSpacingTiles) {
        return isValidTurretTile(tp, existingTurrets, minSpacingTiles, false);
    }

    private boolean isValidTurretTile(TilePosition tp, List<TilePosition> existingTurrets, double minSpacingTiles, boolean besideBunker) {
        if (tp == null) return false;
        if (!tp.isValid(gameState.getGame())) return false;
        if (gameState.getGame().hasCreep(tp)) return false;
        if (!isWellSpacedFromTurrets(tp, existingTurrets, minSpacingTiles)) return false;
        if (isTurretBlockingMapChokeOrRamp(tp, besideBunker)) return false;
        if (!isTileSafeFromEnemyGround(tp, UnitType.Terran_Missile_Turret)) return false;
        if (isTurretTileUnderAirFlock(tp)) return false;
        return gameState.testMap.tileBuildableExact(tp, UnitType.Terran_Missile_Turret);
    }

    private boolean isTurretBlockingMapChokeOrRamp(TilePosition tp, boolean besideBunker) {
        List<int[]> chokes = new ArrayList<>();
        if (gameState.mainChoke != null) {
            TilePosition mc = gameState.mainChoke.getCenter().toTilePosition();
            chokes.add(new int[]{mc.getX(), mc.getY()});
        }
        if (gameState.naturalChoke != null) {
            TilePosition nc = gameState.naturalChoke.getCenter().toTilePosition();
            chokes.add(new int[]{nc.getX(), nc.getY()});
        }
        List<int[]> chokeBunkers = new ArrayList<>();
        for (Unit b : gameState.tech.DBs.keySet()) {
            if (b == null || !b.exists()) continue;
            TilePosition bt = b.getTilePosition();
            if (isNearAnyChoke(bt, chokes, 7.5)) {
                chokeBunkers.add(new int[]{bt.getX(), bt.getY()});
            }
        }
        for (MutablePair<UnitType, TilePosition> wb : gameState.eco.workerBuild.values()) {
            if (wb.first == UnitType.Terran_Bunker && wb.second != null && isNearAnyChoke(wb.second, chokes, 7.5)) {
                chokeBunkers.add(new int[]{wb.second.getX(), wb.second.getY()});
            }
        }
        if (isTurretBlockingChokeOrBunker(tp.getX(), tp.getY(), chokes, besideBunker ? null : chokeBunkers)) {
            return true;
        }
        // Check exact BWEM choke geometry points for narrow main/natural ramps
        double cx = tp.getX() + 1.0;
        double cy = tp.getY() + 1.0;
        bwem.ChokePoint[] keyChokes = {gameState.mainChoke, gameState.naturalChoke};
        for (bwem.ChokePoint cp : keyChokes) {
            if (cp == null || cp.getGeometry() == null) continue;
            for (WalkPosition wp : cp.getGeometry()) {
                double gx = wp.getX() / 4.0;
                double gy = wp.getY() / 4.0;
                if (Math.hypot(cx - gx, cy - gy) < 2.5) {
                    return true;
                }
            }
        }
        // Avoid ramp lips: reject if walkable tiles in a 1-tile halo around the 2x2 turret change elevation
        Game bwMap = gameState.getGame();
        int baseHeight = bwMap.getGroundHeight(tp);
        for (int dx = -1; dx <= 2; dx++) {
            for (int dy = -1; dy <= 2; dy++) {
                TilePosition n = new TilePosition(tp.getX() + dx, tp.getY() + dy);
                if (!n.isValid(bwMap)) continue;
                WalkPosition w = new WalkPosition(n.getX() * 4 + 2, n.getY() * 4 + 2);
                if (w.isValid(bwMap) && bwMap.isWalkable(w) && bwMap.getGroundHeight(n) != baseHeight) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isNearAnyChoke(TilePosition tp, List<int[]> chokes, double maxDistTiles) {
        for (int[] c : chokes) {
            if (Math.hypot(tp.getX() + 1.5 - c[0], tp.getY() + 1.0 - c[1]) <= maxDistTiles) {
                return true;
            }
        }
        return false;
    }

    private boolean isTurretTileUnderAirFlock(TilePosition tp) {
        Position bCenter = new Position(tp.getX() * 32 + 32, tp.getY() * 32 + 32);
        int airThreatScore = 0;
        for (UnitInfo e : gameState.unitStorage.getEnemyUnits().values()) {
            if (e == null || e.lastPosition == null || e.unitType == null || !e.lastPositionValid) continue;
            int weight = airFlockThreatWeight(e.unitType);
            if (weight <= 0) continue;
            if (gameState.frameCount - e.lastVisibleFrame > 24 * 12) continue;
            double radius = (e.unitType == UnitType.Protoss_Carrier || e.unitType == UnitType.Zerg_Guardian)
                    ? 352.0 : 256.0;
            if (e.lastPosition.getApproxDistance(bCenter) <= radius) airThreatScore += weight;
        }
        if (airThreatScore < 4) return false;
        int friendlyAA = 0;
        for (UnitInfo a : gameState.unitStorage.getAllyUnits().values()) {
            if (a == null || a.unit == null || !a.unit.exists() || a.unitType == null) continue;
            if (a.unitType.airWeapon() == null || a.unitType.airWeapon() == WeaponType.None) continue;
            if (a.unitType.isBuilding() && !a.unit.isCompleted()) continue;
            if (a.unit.getPosition().getApproxDistance(bCenter) <= 288.0) friendlyAA++;
        }
        return isTileUnderHeavyAirFlock(airThreatScore, friendlyAA);
    }

    /** SCVs that cross the place of a turret on their way to the minerals or the gas do not let the builder start. */
    private static long countWorkerPathsAcross(TilePosition turret, Base base) {
        List<Position> resources = new ArrayList<>();
        base.getMinerals().forEach(m -> resources.add(m.getCenter()));
        // Workers use the whole side of a Refinery
        base.getGeysers().forEach(g -> {
            for (int dx = -64; dx <= 64; dx += 32) resources.add(g.getCenter().add(new Position(dx, 0)));
        });
        Position depot = base.getCenter();
        java.awt.Rectangle place = new java.awt.Rectangle(turret.getX() * 32 - 16, turret.getY() * 32 - 16, 96, 96);
        return resources.stream().filter(r -> place.intersectsLine(r.getX(), r.getY(), depot.getX(), depot.getY())).count();
    }

    private TilePosition findSpacedTurretPosition(
            TilePosition anchor,
            List<TilePosition> existingTurrets,
            double minSpacingTiles,
            int maxRadius) {
        return findSpacedTurretPosition(anchor, existingTurrets, minSpacingTiles, maxRadius, null);
    }

    private TilePosition findSpacedTurretPosition(
            TilePosition anchor,
            List<TilePosition> existingTurrets,
            double minSpacingTiles,
            int maxRadius,
            Base minedBase) {
        if (anchor == null) return null;
        int mapW = gameState.getGame().mapWidth();
        int mapH = gameState.getGame().mapHeight();
        bwem.Area anchorArea = (gameState.bwem != null && gameState.bwem.getMap() != null
                && anchor.isValid(gameState.getGame()))
                ? gameState.bwem.getMap().getArea(anchor) : null;
        TilePosition best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -maxRadius; dx <= maxRadius; dx++) {
            for (int dy = -maxRadius; dy <= maxRadius; dy++) {
                TilePosition cand = new TilePosition(anchor.getX() + dx, anchor.getY() + dy);
                if (cand.getX() < 1 || cand.getY() < 1 || cand.getX() >= mapW - 2 || cand.getY() >= mapH - 2) continue;
                if (anchorArea != null) {
                    bwem.Area candArea = gameState.bwem.getMap().getArea(cand);
                    if (candArea != null && !candArea.equals(anchorArea)) continue;
                }
                if (!isValidTurretTile(cand, existingTurrets, minSpacingTiles)) continue;
                double dist = cand.getDistance(anchor);
                if (minedBase != null) dist += 2 * maxRadius * countWorkerPathsAcross(cand, minedBase);
                if (dist < bestScore) {
                    bestScore = dist;
                    best = cand;
                }
            }
        }
        return best;
    }

    private boolean isBaseUnderGroundAttack(Base base) {
        if (base == null) return false;
        Position center = base.getCenter();
        int enemyGround = 0;
        for (UnitInfo e : gameState.unitStorage.getEnemyUnits().values()) {
            if (e == null || e.lastPosition == null || e.flying || e.unitType == null || !e.lastPositionValid) continue;
            if (e.unitType.isWorker() || !e.unitType.canAttack()) continue;
            if (gameState.frameCount - e.lastVisibleFrame > 24 * 12) continue;
            if (e.lastPosition.getApproxDistance(center) <= 384.0) enemyGround++;
        }
        return enemyGround >= 2;
    }

    private List<TilePosition> collectExposedBaseAndProductionAnchors() {
        List<TilePosition> anchors = new ArrayList<>();
        for (Unit u : gameState.tech.MBs) {
            if (u != null && u.exists() && !(u.getType().isBuilding() && u.isFlying())) {
                anchors.add(u.getTilePosition());
            }
        }
        for (Unit u : gameState.tech.Fs) {
            if (u != null && u.exists() && !(u.getType().isBuilding() && u.isFlying())) {
                anchors.add(u.getTilePosition());
            }
        }
        for (Unit u : gameState.tech.Ps) {
            if (u != null && u.exists() && !(u.getType().isBuilding() && u.isFlying())) {
                anchors.add(u.getTilePosition());
            }
        }
        for (Unit u : gameState.tech.UBs) if (u != null && u.exists()) anchors.add(u.getTilePosition());
        for (Unit u : gameState.SBs) if (u != null && u.exists()) anchors.add(u.getTilePosition());
        for (Unit cc : gameState.CCs.values()) {
            if (cc != null && cc.exists() && cc.isCompleted() && !cc.isFlying()) anchors.add(cc.getTilePosition());
        }
        return anchors;
    }

    private int getTurretsNear(TilePosition pos, double radiusTiles) {
        int count = 0;
        if (pos == null) return 999;
        for (Unit turret : gameState.tech.Ts) {
            if (turret.getTilePosition().getDistance(pos) < radiusTiles) count++;
        }
        for (Unit w : gameState.eco.workerTask.values()) {
            if (w.getType() == UnitType.Terran_Missile_Turret && w.getTilePosition().getDistance(pos) < radiusTiles) count++;
        }
        for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
            if (w.first == UnitType.Terran_Missile_Turret && w.second != null && w.second.getDistance(pos) < radiusTiles) count++;
        }
        return count;
    }
}






