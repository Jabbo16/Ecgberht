package ecgberht.Agents;

import bwem.Base;
import ecgberht.BaseManager;
import ecgberht.IntelligenceAgency;
import ecgberht.Simulation.SimInfo;
import ecgberht.Squad;
import ecgberht.UnitInfo;
import ecgberht.Util.FocusFire;
import ecgberht.Util.MutablePair;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import bwapi.Game;
import bwapi.Order;
import bwapi.Position;
import bwapi.TechType;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;
import bwapi.UpgradeType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class VultureAgent extends Agent implements Comparable<Unit> {

    private static final int GOAL_RECALC_FRAMES = 36;

    public Unit unit;
    public static VultureAgent designatedScout = null;
    public static VultureAgent secondaryScout = null;
    private static Base watchedNatural = null;
    private static Position exitWatchPost = null;
    public DropShipAgent assignedDropShip = null;

    private int mines = 3;
    private UnitType type = UnitType.Terran_Vulture;
    private int lastPatrolFrame = -1000;
    private boolean layingLastMine = false;
    private int lastMineCancelFrame = -100;
    private int lastMineOrderFrame = -1000;
    private Position lastMineTargetPos = null;
    private int evadeHoldUntilFrame = -1000;
    private int lastSteerMoveFrame = -1000;
    static final int DROP_RAID_FRAMES = 24 * 25;
    private int dropRaidUntilFrame = -1000;
    private Position dropRaidCenter = null;
    private boolean retreatingForRepair = false;
    private int retreatRepairStartFrame = -1;
    private int atHomeRepairWaitStartFrame = -1;
    private int lastRepairCheckHp = -1;
    private int repairRetryBlockUntilFrame = -1000;
    private int stuckAttempts = 0;
    private boolean atRallyAnchor = false;
    private boolean atWatchPost = false;
    private ThreatMap.SafePathResult cachedPath = null;
    private Position cachedGoal = null;
    private double cachedPathPeakStatic = 0.0;
    private int lastPathFrame = -100;
    private int lastGoalEvalFrame = -100;
    private ThreatMap.SafePathResult cachedHomePath = null;
    private Position cachedHomeGoal = null;
    private int lastHomePathFrame = -100;
    private Position lastProgressPos = null;
    private int lastProgressFrame = -1;
    private int unstickUntilFrame = -1000;
    private Position unstickTarget = null;
    private Position cachedProactiveMinePos = null;
    private int cachedProactiveMineFrame = -1000;
    private int nextMineSearchFrame = 0;
    private int mineSearchOffset = 0;
    private static final double EXPANSION_MINE_SPACING_PX = 240;
    private static final double CHOKE_MINE_SPACING_PX = 112;
    private static final double MAX_MINE_SPOT_GROUND_THREAT = 28.0; // about 2 Dragoons in range
    private static final int[][] CHOKE_MINE_OFFSETS = {{0, 0}, {128, 0}, {-128, 0}, {0, 128}, {0, -128}};
    private boolean rallyingForRaidPack = true;
    private SimInfo mySim;

    public static void resetStaticState() {
        designatedScout = null;
        secondaryScout = null;
        watchedNatural = null;
    }

    public VultureAgent(Unit unit) {
        super(unit);
        this.unit = unit;
    }

    public static void clearDestroyedUnit(Unit u) {
        if (u == null) return;
        VultureTactics.releaseMineReservationsByVulture(u.getID());
        if (designatedScout != null && u.equals(designatedScout.unit)) {
            designatedScout = null;
        }
        if (secondaryScout != null && u.equals(secondaryScout.unit)) {
            secondaryScout = null;
        }
    }

    private boolean issueSpiderMine(Position target) {
        if (target == null || unit.getSpiderMineCount() <= 0) return false;
        if (unit.useTech(TechType.Spider_Mines, target)) {
            lastMineOrderFrame = actualFrame;
            lastMineTargetPos = target;
            layingLastMine = false;
            VultureTactics.reserveMinePosition(target.getX(), target.getY(), unit.getID(), actualFrame);
            return true;
        }
        return false;
    }

    private boolean placeMineAtChoke() {
        if (actualFrame - lastMineCancelFrame < 24 * 6) return false;
        if (unit.getSpiderMineCount() > 0 && getGs().getPlayer().hasResearched(TechType.Spider_Mines)) {
            Position chokeCenter = null;
            double enemyMinDist = 1500.0;
            for (bwem.ChokePoint choke : getGs().enemyChokes) {
                Position cp = choke.getCenter().toPosition();
                int dist = Util.getGroundDistance(unit.getPosition(), cp);
                if (dist != Integer.MAX_VALUE && dist < enemyMinDist) {
                    enemyMinDist = dist;
                    chokeCenter = cp;
                }
            }
            if (chokeCenter != null) {
                ThreatMap tm = getGs().threatMap;
                for (int i = 0; i < 5; i++) {
                    Position target = new Position(
                            chokeCenter.getX() + (int) (Util.RANDOM.nextDouble() * 256 - 128),
                            chokeCenter.getY() + (int) (Util.RANDOM.nextDouble() * 256 - 128));
                    if (target.isValid(getGs().getGame())
                            && getGs().getGame().isWalkable(target.toWalkPosition())
                            && getGs().getGame().isBuildable(target.toTilePosition(), true)
                            && (tm == null || tm.getStaticGroundThreatAtPos(target) < 12.0)) {
                        if (!hasFriendlyMineNear(target, 160)) {
                            if (unit.getPosition().getApproxDistance(target) <= 320.0) {
                                return issueSpiderMine(target);
                            }
                            moveWithSafeScoutPath(tm, target);
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private boolean hasNearbyTankOrBunkerSupport(Position pos, double radius) {
        for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
            if (ally == null || ally.unit == null || !ally.unit.exists()) continue;
            if (ally.unitType == UnitType.Terran_Siege_Tank_Siege_Mode
                    || ally.unitType == UnitType.Terran_Siege_Tank_Tank_Mode
                    || ally.unitType == UnitType.Terran_Bunker) {
                if (ally.getDistance(pos) <= radius) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isNearOwnTank(Position pos, double radius) {
        for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
            if (ally == null || ally.unit == null || !ally.unit.exists()) continue;
            if (ally.unitType == UnitType.Terran_Siege_Tank_Siege_Mode
                    || ally.unitType == UnitType.Terran_Siege_Tank_Tank_Mode) {
                if (ally.getDistance(pos) < radius) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean placeMineCombat(boolean underLethalFire, int nearbyAlliedVultures) {
        if (mySim == null || mySim.enemies.isEmpty()) return false;
        int pursuingEnemies = 0;
        boolean hasHighValueThreat = false;
        UnitInfo closestPursuer = null;
        int closestPursuerDist = Integer.MAX_VALUE;
        for (UnitInfo e : mySim.enemies) {
            if (e == null || e.flying || e.unitType.isBuilding() || e.unitType.isWorker()) continue;
            if (VultureTactics.isMineTargetReservedByOther(e.id, unit.getID(), actualFrame)) continue;
            int d = unitInfo.getDistance(e);
            if (d >= 72 && d < 340) {
                pursuingEnemies++;
                if (d < closestPursuerDist) {
                    closestPursuerDist = d;
                    closestPursuer = e;
                }
                if (VultureTactics.isHighValueMineTarget(e.unitType)) {
                    hasHighValueThreat = true;
                }
            }
        }
        boolean hasSupport = hasNearbyTankOrBunkerSupport(unit.getPosition(), 320.0);
        boolean soloInsideDragoonRange = closestPursuer != null
                && VultureTactics.isSoloDragoonMineBlocked(
                        closestPursuer.unitType, closestPursuerDist, nearbyAlliedVultures, hasSupport);
        boolean hasMineNearby = hasFriendlyMineNear(unit.getPosition(), 160);
        if (VultureTactics.shouldLayCombatMine(
                unit.getSpiderMineCount(),
                getGs().getPlayer().hasResearched(TechType.Spider_Mines),
                underLethalFire,
                actualFrame - lastMineCancelFrame,
                pursuingEnemies,
                hasHighValueThreat,
                mySim.lose,
                hasMineNearby,
                soloInsideDragoonRange)) {
            Position myPos = unit.getPosition();
            Position dropPos = myPos;
            if (closestPursuer != null && closestPursuer.lastPosition != null) {
                int[] offset = VultureTactics.computeCombatMineDropPos(
                        myPos.getX(), myPos.getY(),
                        closestPursuer.lastPosition.getX(), closestPursuer.lastPosition.getY());
                Position cand = Util.cropPosition(new Position(offset[0], offset[1]));
                if (cand.isValid(getGs().getGame())
                        && getGs().getGame().isWalkable(cand.toWalkPosition())
                        && getGs().getGame().isBuildable(cand.toTilePosition(), true)) {
                    dropPos = cand;
                }
            }
            if (getGs().getGame().isBuildable(dropPos.toTilePosition(), true)) {
                if (issueSpiderMine(dropPos)) {
                    if (closestPursuer != null) {
                        VultureTactics.reserveMineTarget(closestPursuer.id, unit.getID(), actualFrame);
                    }
                    return true;
                }
            }
        }
        return false;
    }

    private Position findProactiveMinePosition(ThreatMap threatMap, boolean scoutOnly) {
        if (unit.getSpiderMineCount() <= 0 || !getGs().getPlayer().hasResearched(TechType.Spider_Mines)) {
            cachedProactiveMinePos = null;
            return null;
        }
        if (actualFrame - lastMineCancelFrame < 24 * 5) return null;
        Position myPos = unit.getPosition();

        // Keep our committed mine goal for up to 14s unless already mined, threatened, or invalidated
        // (prevents 10-frame Voronoi flip-flopping between two equidistant expansions/chokes!)
        if (cachedProactiveMinePos != null && actualFrame - cachedProactiveMineFrame < 24 * 14) {
            if (isMineSpotOpen(cachedProactiveMinePos, threatMap, CHOKE_MINE_SPACING_PX)) {
                return cachedProactiveMinePos;
            }
            cachedProactiveMinePos = null;
        }
        if (actualFrame < nextMineSearchFrame) return null;

        List<Position> candidates = new ArrayList<>();
        Position ourMainPos = (getGs().mainCC != null && getGs().mainCC.first != null)
                ? getGs().mainCC.first.getCenter()
                : getGs().getPlayer().getStartLocation().toPosition();
        Position enemyMainPos = getGs().enemyMainBase != null ? getGs().enemyMainBase.getCenter() : null;

        // Priority 1: Unmined neutral expansion CC sites NOT on our own expansion side (never mine our own natural/3rd CC!)
        if (getGs().baseManager != null) {
            for (BaseManager.Garrison g : getGs().baseManager.getScoutingBasesSorted()) {
                if (g == null || g.island || g.base.equals(getGs().enemyMainBase)) continue;
                Position expPos = g.base.getCenter();
                int distToUs = ourMainPos != null ? Util.getGroundDistance(ourMainPos, expPos) : Integer.MAX_VALUE;
                int distToEnemy = enemyMainPos != null ? Util.getGroundDistance(enemyMainPos, expPos) : Integer.MAX_VALUE;
                double airDistToUs = ourMainPos != null ? ourMainPos.getApproxDistance(expPos) : Double.MAX_VALUE;
                double airDistToEnemy = enemyMainPos != null ? enemyMainPos.getApproxDistance(expPos) : Double.MAX_VALUE;
                if (VultureTactics.shouldSkipMiningOwnExpansion(
                        distToUs, distToEnemy, isOwnNaturalOrPendingExpansion(g), airDistToUs, airDistToEnemy)) continue;
                if (isMineSpotOpen(expPos, threatMap, EXPANSION_MINE_SPACING_PX)) candidates.add(expPos);
            }
        }

        // Also priority 1: exits of the enemy main and natural, with several mines around each choke
        if ((!scoutOnly || candidates.isEmpty()) && getGs().enemyChokes != null) {
            for (bwem.ChokePoint cp : getGs().enemyChokes) {
                if (cp == null || cp.getCenter() == null) continue;
                Position center = cp.getCenter().toPosition();
                for (int[] off : CHOKE_MINE_OFFSETS) {
                    Position spot = new Position(center.getX() + off[0], center.getY() + off[1]);
                    if (isMineSpotOpen(spot, threatMap, CHOKE_MINE_SPACING_PX)) candidates.add(spot);
                }
            }
        }
        boolean enemySideOpen = enemyMainPos != null && !candidates.isEmpty();

        // Priority 2 (for non-scouts or when expansions are mined): key chokes & mid-map attack lanes
        if (!enemySideOpen && (!scoutOnly || candidates.isEmpty())) {
            List<bwem.ChokePoint> chokes = new ArrayList<>();
            if (getGs().bwem != null && getGs().bwem.getMap() != null) {
                for (bwem.ChokePoint cp : getGs().bwem.getMap().getChokePoints()) {
                    if (cp == null || cp.isBlocked() || cp.equals(getGs().mainChoke) || cp.equals(getGs().naturalChoke)) continue;
                    if (!chokes.contains(cp)) chokes.add(cp);
                }
            }
            for (bwem.ChokePoint cp : chokes) {
                if (cp == null || cp.getCenter() == null) continue;
                Position pos = cp.getCenter().toPosition();
                int gd = Util.getGroundDistance(myPos, pos);
                if (gd == Integer.MAX_VALUE || gd > 2200) continue;
                if (isMineSpotOpen(pos, threatMap, 160)) candidates.add(pos);
            }
        }
        if (candidates.isEmpty()) {
            nextMineSearchFrame = actualFrame + 12;
            return null;
        }
        Position sortFrom = enemySideOpen ? enemyMainPos : myPos;
        candidates.sort(java.util.Comparator.comparingDouble(p -> p.getApproxDistance(sortFrom)));
        // Spread Vultures across top candidates and commit to the selected target
        int spread = Math.min(candidates.size(), 4);
        // Path searches per frame are limited for the whole bot, so the rest of the list waits for the next search
        int first = Math.abs(unit.getID()) % spread + mineSearchOffset;
        int checks = Math.min(candidates.size(), 3);
        for (int i = 0; i < checks; i++) {
            Position spot = candidates.get((first + i) % candidates.size());
            if (!hasSafeSoloPath(threatMap, spot)) continue;
            mineSearchOffset = 0;
            cachedProactiveMinePos = spot;
            cachedProactiveMineFrame = actualFrame;
            return spot;
        }
        mineSearchOffset = (mineSearchOffset + checks) % candidates.size();
        nextMineSearchFrame = actualFrame + 12;
        return null;
    }

    private boolean hasSafeSoloPath(ThreatMap threatMap, Position goal) {
        if (threatMap == null) return true;
        TilePosition s = threatMap.toTile(unit.getPosition());
        TilePosition g = threatMap.toTile(goal);
        ThreatMap.SafePathResult path = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), false, false, 5.0);
        return path != null && VultureTactics.isRaidPathViable(path.reachable, path.totalThreat,
                computePathPeakStaticThreat(threatMap, path), 1,
                getGs().getPlayer().getUpgradeLevel(UpgradeType.Ion_Thrusters) > 0);
    }

    private boolean isMineSpotOpen(Position pos, ThreatMap threatMap, double spacing) {
        Game bwMap = getGs().getGame();
        return pos.isValid(bwMap) && bwMap.isWalkable(pos.toWalkPosition())
                && bwMap.isBuildable(pos.toTilePosition(), true)
                && !isNearOurOwnBase(pos, 480)
                && (threatMap == null || threatMap.getStaticGroundThreatAtPos(pos) < 12.0
                && threatMap.getGroundThreatAtPos(pos) < MAX_MINE_SPOT_GROUND_THREAT)
                && !hasFriendlyMineNear(pos, spacing)
                && Util.getGroundDistance(unit.getPosition(), pos) != Integer.MAX_VALUE;
    }

    private Position findNearbyBuildableMineTile(Position center) {
        if (center == null) return null;
        Game bwMap = getGs().getGame();
        if (center.isValid(bwMap) && bwMap.isBuildable(center.toTilePosition(), true)) {
            return center;
        }
        int[][] offsets = {{32, 0}, {-32, 0}, {0, 32}, {0, -32}, {48, 48}, {-48, 48}, {48, -48}, {-48, -48}};
        for (int[] off : offsets) {
            Position cand = Util.cropPosition(new Position(center.getX() + off[0], center.getY() + off[1]));
            if (cand.isValid(bwMap) && bwMap.isWalkable(cand.toWalkPosition())
                    && bwMap.isBuildable(cand.toTilePosition(), true)
                    && !hasFriendlyMineNear(cand, 128)) {
                return cand;
            }
        }
        return null;
    }

    private boolean isOwnNaturalOrPendingExpansion(BaseManager.Garrison g) {
        if (g == null) return false;
        if (getGs().naturalArea != null && g.base != null && getGs().naturalArea.equals(g.base.getArea())) {
            return true;
        }
        if (getGs().BLs.size() > 1 && g.tile != null && g.tile.equals(getGs().BLs.get(1).getLocation())) {
            return true;
        }
        if (g.tile != null) {
            for (ecgberht.Util.MutablePair<UnitType, TilePosition> planned : getGs().eco.workerBuild.values()) {
                if (planned != null && planned.first == UnitType.Terran_Command_Center && g.tile.equals(planned.second)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isNearOurOwnBase(Position pos, double radius) {
        for (Unit cc : getGs().CCs.values()) {
            if (cc != null && cc.exists() && cc.getPosition().getApproxDistance(pos) <= radius) return true;
        }
        if (getGs().BLs.size() > 1) {
            Position natPos = getGs().BLs.get(1).getCenter();
            if (natPos != null && natPos.getApproxDistance(pos) <= Math.min(radius, 240.0)) return true;
        }
        return false;
    }

    private static int priceAround(Position target, Collection<UnitInfo> units) {
        return units.stream().filter(u -> !u.flying && !u.unitType.isBuilding() && u.unitType != UnitType.Terran_Vulture_Spider_Mine
                && u.getDistance(target) <= VultureTactics.SPIDER_MINE_SPLASH_PX)
                .mapToInt(u -> u.unitType.mineralPrice() + u.unitType.gasPrice()).sum();
    }

    /** A Vulture that cannot escape alive leaves a mine instead of losing it too. */
    private boolean layLastMine(Position myPos, Set<UnitInfo> enemies) {
        if (unit.getHitPoints() > VultureTactics.LAST_MINE_HP || unit.getSpiderMineCount() == 0
                || !getGs().getPlayer().hasResearched(TechType.Spider_Mines)) return false;
        // To turn back to the current position takes longer than the Vulture lives
        Position spot = Util.cropPosition(new Position(myPos.getX() + (int) (unit.getVelocityX() * 6),
                myPos.getY() + (int) (unit.getVelocityY() * 6)));
        if (!getGs().getGame().isBuildable(spot.toTilePosition(), true) || isFriendlyMineOn(spot) || endangersSlowerAllies(spot, enemies)) return false;
        double speed = getGs().getPlayer().topSpeed(unitInfo.unitType);
        int damage = 0;
        for (UnitInfo e : enemies) {
            if (!e.visible || !unit.equals(e.unit.getOrderTarget()) || !Util.canAttack(e, unitInfo)) continue;
            double dist = unitInfo.getDistance(e);
            if (e.unitType == UnitType.Terran_Siege_Tank_Siege_Mode && dist < VultureTactics.SIEGED_TANK_MIN_RANGE_PX) continue;
            // shortcut: Bunkers and Reavers count no damage, add their inner units if Vultures die to them
            damage += getGs().getGame().getDamageFrom(e.unitType, unitInfo.unitType, e.player, getGs().getPlayer())
                    * VultureTactics.shotsWithin(VultureTactics.framesInReach(e.groundRange, dist, speed, e.burrowed ? 0 : e.player.topSpeed(e.unitType)),
                    e.unit.getGroundWeaponCooldown(), Util.getWeapon(e, unitInfo).damageCooldown());
        }
        return damage >= unit.getHitPoints() && issueSpiderMine(spot);
    }

    private boolean endangersSlowerAllies(Position spot, Set<UnitInfo> enemies) {
        List<UnitInfo> slower = getGs().unitStorage.getAllyUnits().values().stream()
                .filter(u -> u.unitType != UnitType.Terran_Vulture).collect(Collectors.toList());
        return priceAround(spot, slower) > priceAround(spot, enemies);
    }

    private boolean isFriendlyMineOn(Position pos) {
        return getGs().unitStorage.getAllyUnits().values().stream()
                .anyMatch(u -> u.unitType == UnitType.Terran_Vulture_Spider_Mine && u.getDistance(pos) < 32);
    }

    private boolean hasFriendlyMineNear(Position pos, double radius) {
        if (pos != null && VultureTactics.isMinePositionReservedByOther(
                pos.getX(), pos.getY(), unit.getID(), actualFrame, radius)) {
            return true;
        }
        for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
            if (ally.unitType == UnitType.Terran_Vulture_Spider_Mine && ally.getDistance(pos) < radius) {
                return true;
            }
        }
        return false;
    }

    /**
     * Pulls this Vulture away if an unburrowed friendly Spider Mine is actively chasing an enemy
     * within 6 tiles, avoiding friendly 125-dmg splash suicide.
     */
    private boolean dodgeFriendlySpiderMine(Position myPos) {
        if (myPos == null) return false;
        Position nearestHazard = null;
        double nearestDist = Double.MAX_VALUE;
        for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
            if (ally == null || ally.unit == null || !ally.unit.exists()
                    || ally.unitType != UnitType.Terran_Vulture_Spider_Mine) {
                continue;
            }
            if (ally.burrowed) continue;
            Position hazardPos = null;
            boolean hasTarget = ally.target != null && ally.target.exists();
            if (hasTarget) {
                UnitInfo targetInfo = getGs().unitStorage.getEnemyUnits().get(ally.target);
                hazardPos = (targetInfo != null && targetInfo.lastPosition != null)
                        ? targetInfo.lastPosition : ally.position;
            }
            double closestEnemyDist = Double.MAX_VALUE;
            if (!hasTarget && ally.position != null) {
                for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                    if (e == null || e.flying || !e.visible || e.lastPosition == null) continue;
                    double d = ally.position.getApproxDistance(e.lastPosition);
                    if (d < closestEnemyDist) {
                        closestEnemyDist = d;
                        hazardPos = e.lastPosition;
                    }
                }
            }
            boolean moving = Math.hypot(ally.unit.getVelocityX(), ally.unit.getVelocityY()) > 0.1;
            if (VultureTactics.isFriendlyMineActivelyChasing(true, ally.burrowed, hasTarget, moving, closestEnemyDist)) {
                Position hPos = hazardPos != null ? hazardPos : ally.position;
                if (hPos != null) {
                    double d = myPos.getApproxDistance(hPos);
                    if (VultureTactics.shouldFleeFriendlyMineSplash(false, false, d) && d < nearestDist) {
                        nearestDist = d;
                        nearestHazard = hPos;
                    }
                }
            }
        }
        if (nearestHazard == null) return false;
        Position flee = UtilMicro.kiteAwayAlt(myPos, nearestHazard);
        if (flee != null) {
            UtilMicro.move(unit, flee);
            status = Status.RETREAT;
            return true;
        }
        return false;
    }

    /**
     * Scatters this Vulture away from an incoming enemy Reaver Scarab (dragging away from allies if targeted).
     */
    private boolean dodgeIncomingScarab(Position myPos) {
        if (myPos == null) return false;
        int ux = myPos.getX();
        int uy = myPos.getY();
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e == null || !e.visible || e.unitType != UnitType.Protoss_Scarab || e.lastPosition == null) continue;
            int sx = e.lastPosition.getX();
            int sy = e.lastPosition.getY();
            int ix = sx;
            int iy = sy;
            boolean amTarget = e.target != null && e.target.exists() && e.target.getID() == unit.getID();
            if (e.target != null && e.target.exists() && e.target.getPosition() != null) {
                ix = e.target.getPosition().getX();
                iy = e.target.getPosition().getY();
            }
            double distToScarab = Math.hypot(ux - sx, uy - sy);
            double distToImpact = Math.hypot(ux - ix, uy - iy);
            if (!ecgberht.Util.RangedMicro.shouldScatterFromScarab(false, false, distToImpact, distToScarab)) {
                continue;
            }
            int allyCx = ux, allyCy = uy;
            if (amTarget) {
                long asx = 0, asy = 0;
                int cnt = 0;
                for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
                    if (ally == null || ally.unit == null || !ally.unit.exists() || ally.flying
                            || ally.id == unit.getID() || ally.position == null) continue;
                    if (myPos.getApproxDistance(ally.position) <= 160.0) {
                        asx += ally.position.getX();
                        asy += ally.position.getY();
                        cnt++;
                    }
                }
                if (cnt > 0) {
                    allyCx = (int) (asx / cnt);
                    allyCy = (int) (asy / cnt);
                }
            }
            int[] scatter = ecgberht.Util.RangedMicro.computeScarabScatterPos(
                    ux, uy, ix, iy, sx, sy, amTarget, allyCx, allyCy,
                    unit.getID(), ecgberht.Util.RangedMicro.SCARAB_STEP_DIST_PX);
            Position dest = Util.cropPosition(new Position(scatter[0], scatter[1]));
            if (dest.isValid(getGs().getGame())
                    && getGs().getGame().isWalkable(dest.toWalkPosition())) {
                UtilMicro.move(unit, dest);
                status = Status.RETREAT;
                return true;
            }
        }
        return false;
    }

    public void placeMine(Position pos) {
        if (mines > 0) issueSpiderMine(pos);
    }

    public void onDroppedAtEnemyBase(Position dropPos, int frame) {
        this.assignedDropShip = null;
        this.retreatingForRepair = false;
        this.dropRaidCenter = dropPos;
        this.dropRaidUntilFrame = frame + DROP_RAID_FRAMES;
    }

    void boardAgain(DropShipAgent ship) {
        this.assignedDropShip = ship;
        this.dropRaidCenter = null;
    }

    /** @return true while it raids the base where it was dropped, at least these frames after the landing */
    public boolean isRaidingFromDrop(int minFrames) {
        int frame = getGs().frameCount;
        return dropRaidCenter != null && frame <= dropRaidUntilFrame
                && frame >= dropRaidUntilFrame - DROP_RAID_FRAMES + minFrames;
    }

    @Override
    public boolean runAgent() {
        try {
            if (!unit.exists() || unitInfo == null) {
                if (designatedScout == this) designatedScout = null;
                if (secondaryScout == this) secondaryScout = null;
                assignedDropShip = null;
                VultureTactics.releaseMineReservationsByVulture(unit.getID());
                return true;
            }
            // If currently embarked in a Dropship or boarding an active Vulture drop, defer control to DropShipAgent
            if (unit.getTransport() != null) {
                return false;
            }
            if (assignedDropShip != null) {
                if (!assignedDropShip.unit.exists() || !assignedDropShip.isBusyWithVultureDrop()) {
                    assignedDropShip = null;
                } else {
                    if (getGs().frameCount - unit.getLastCommandFrame() >= 8 && unit.getOrder() != Order.EnterTransport) {
                        unit.rightClick(assignedDropShip.unit, false);
                    }
                    return false;
                }
            }
            int totalActiveVultures = countTotalActiveVultures();
            int scoutBases = getGs().baseManager != null ? getGs().baseManager.getScoutingBasesSorted().size() : 0;
            boolean skipBaseScout = ecgberht.Util.ScenarioDetector.shouldSkipBaseScouting(
                    getGs().testScenarioMode, scoutBases, getGs().scoutSLs.size());
            boolean vultureRush = getGs().getStrat().name.equals("VultureRush");
            if (!skipBaseScout && (!vultureRush || getGs().getArmySize() > 5) && !isScouting(designatedScout)) {
                designatedScout = this;
            }
            // Looking for a third base is only worth it when the enemy has a second one
            boolean needsSecondScout = totalActiveVultures >= 4 || (totalActiveVultures >= 2
                    && IntelligenceAgency.getNumEnemyBases(getGs().getGame().enemy()) >= 2);
            if (!skipBaseScout && needsSecondScout && this != designatedScout
                    && (!isScouting(secondaryScout) || secondaryScout == designatedScout)) {
                secondaryScout = this;
            } else if (!needsSecondScout && secondaryScout == this) {
                secondaryScout = null;
            }
            int raiders = totalActiveVultures - (isScouting(designatedScout) ? 1 : 0) - (isScouting(secondaryScout) ? 1 : 0);

            actualFrame = getGs().frameCount;
            frameLastOrder = unit.getLastCommandFrame();
            if (frameLastOrder == actualFrame) return false;

            mySim = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.GROUND);
            ThreatMap threatMap = getGs().threatMap;
            Position myPos = unit.getPosition();

            // Dodge active Psionic Storm immediately
            if (unit.isUnderStorm()) {
                Position retreatHome = getGs().getNearestCC(myPos, true);
                if (retreatHome == null) retreatHome = getGs().getPlayer().getStartLocation().toPosition();
                UtilMicro.move(unit, retreatHome);
                status = Status.RETREAT;
                return false;
            }

            // Pull back immediately if an unburrowed friendly Spider Mine is chasing an enemy within 6 tiles
            if (dodgeFriendlySpiderMine(myPos)) {
                return false;
            }

            // Scatter immediately from incoming enemy Reaver Scarabs
            if (dodgeIncomingScarab(myPos)) {
                return false;
            }

            // Protect active or recently-issued PlaceMine orders across BWAPI latency frames;
            // only abort if critically low HP under lethal fire or enemy melee blocks a distant target.
            boolean isPlacingMine = unit.getOrder() == Order.PlaceMine;
            int sinceMineOrder = actualFrame - lastMineOrderFrame;
            if (isPlacingMine || (sinceMineOrder >= 0 && sinceMineOrder <= VultureTactics.MINE_ORDER_LATENCY_PROTECT_FRAMES)) {
                Position mineTarget = unit.getOrderTargetPosition() != null ? unit.getOrderTargetPosition() : lastMineTargetPos;
                double distToMineTarget = mineTarget != null ? myPos.getApproxDistance(mineTarget) : 0.0;
                double curStaticThreat = threatMap != null ? threatMap.getStaticGroundThreatAtPos(myPos) : 0.0;
                boolean underImmediateLethal = !layingLastMine && unit.isUnderAttack() && (unit.getHitPoints() <= 35 || curStaticThreat >= 12.0);
                boolean enemyMeleeTouching = false;
                if (mySim != null && mySim.enemies != null) {
                    for (UnitInfo e : mySim.enemies) {
                        if (e != null && !e.flying && !e.unitType.isBuilding() && Util.canAttack(e, unitInfo)
                                && e.groundRange <= 32 && unitInfo.getDistance(e) <= 56) {
                            enemyMeleeTouching = true;
                            break;
                        }
                    }
                }
                if (VultureTactics.shouldKeepActiveMineOrder(
                        isPlacingMine, sinceMineOrder, distToMineTarget,
                        unit.getHitPoints(), underImmediateLethal, enemyMeleeTouching)) {
                    return false;
                }
                if (isPlacingMine) {
                    unit.stop(false);
                    lastMineCancelFrame = actualFrame;
                    lastMineOrderFrame = -1000;
                    VultureTactics.releaseMineReservationsByVulture(unit.getID());
                    return false;
                }
            }

            // Finish short 4-frame patrol micro burst then resume kiting on cooldown
            if (status == Status.PATROL && actualFrame - lastPatrolFrame < VultureTactics.PATROL_BURST_FRAMES
                    && unit.getOrder() == Order.Patrol) {
                return false;
            }

            boolean speedResearched = getGs().getPlayer().getUpgradeLevel(UpgradeType.Ion_Thrusters) > 0;
            int nearbyAlliedVultures = countNearbyAlliedVultures(myPos, 320, false);

            // Gather nearby ground enemies (distance-filtered SimInfo + visible unitStorage within 380px)
            Set<UnitInfo> nearbyEnemies = new HashSet<>();
            if (mySim != null && mySim.enemies != null) {
                for (UnitInfo e : mySim.enemies) {
                    if (e != null && e.lastPosition != null
                            && VultureTactics.isSimEnemyRelevantForVulture(e.lastPositionValid, myPos.getApproxDistance(e.lastPosition))) {
                        nearbyEnemies.add(e);
                    }
                }
            }
            for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                if (e != null && !e.flying && e.visible && e.lastPosition != null && myPos.getApproxDistance(e.lastPosition) <= 380) {
                    nearbyEnemies.add(e);
                }
            }

            layingLastMine = layLastMine(myPos, nearbyEnemies);
            if (layingLastMine) return false;

            // Evaluate threat profile around this Vulture (using UnitInfo memory, ignoring harmless & fleeing enemies)
            boolean onlyKiteableMelees = true;
            boolean hasStaticDefenseThreat = false;
            boolean hasActiveThreatNearby = false;
            double closestThreatDist = Double.MAX_VALUE;
            for (UnitInfo e : nearbyEnemies) {
                if (e == null || e.flying || !e.lastPositionValid || e.unitType == null) continue;
                boolean canHitMe = Util.canAttack(e, unitInfo);
                if (!canHitMe) continue;
                boolean enemyFleeing = e.visible && e.position != null && !e.unitType.isBuilding()
                        && !e.unit.isAttacking() && !e.unit.isStartingAttack()
                        && ecgberht.Util.RangedMicro.isTargetFleeing(
                                myPos.getX(), myPos.getY(),
                                e.position.getX(), e.position.getY(),
                                e.unit.getVelocityX(), e.unit.getVelocityY());
                int dist = unitInfo.getDistance(e);
                if (!enemyFleeing) {
                    hasActiveThreatNearby = true;
                    if (dist < closestThreatDist) closestThreatDist = dist;
                }
                boolean isBunker = e.unitType == UnitType.Terran_Bunker || e.unitType == UnitType.Terran_Bunker;
                double eRange = e.groundRange > 0 ? e.groundRange : ThreatMap.getDefaultGroundRangePx(e.unitType);
                if (!enemyFleeing && VultureTactics.isRangedThreatInDangerRange(eRange, isBunker, dist)) {
                    onlyKiteableMelees = false;
                }
                if (Util.isStaticDefense(e.unitType) && e.completed && dist <= eRange + VultureTactics.RANGED_DANGER_BUFFER_PX) {
                    hasStaticDefenseThreat = true;
                    hasActiveThreatNearby = true;
                    onlyKiteableMelees = false;
                }
            }

            boolean inDropRaidMode = actualFrame <= dropRaidUntilFrame
                    && dropRaidCenter != null;
            if (actualFrame > dropRaidUntilFrame) {
                dropRaidCenter = null;
            }

            boolean simLose = mySim != null && mySim.lose;
            boolean hasFriendlyArmySupport = hasFriendlyArmySupportNearby(myPos, 420.0);
            boolean canOverwhelmStaticDefense = VultureTactics.canEngageStaticDefense(
                    simLose, nearbyAlliedVultures, hasFriendlyArmySupport);

            // Select best Concussive target (during drop raids, laser-focus workers in mineral line!)
            UnitInfo bestTarget = chooseBestConcussiveTarget(
                    nearbyEnemies, threatMap, inDropRaidMode, simLose, nearbyAlliedVultures, hasFriendlyArmySupport);

            // Select best enemy mineral line & plan safe flanking A* route on a cadence (reusing winning A* path!)
            Position raidGoal;
            if (inDropRaidMode) {
                raidGoal = dropRaidCenter;
                if (threatMap != null && raidGoal != null) {
                    boolean goalChanged = cachedGoal == null || cachedGoal.getApproxDistance(raidGoal) > 160;
                    if (cachedPath == null || goalChanged || actualFrame - lastPathFrame >= PATH_RECALC_FRAMES) {
                        TilePosition s = threatMap.toTile(myPos);
                        TilePosition g = threatMap.toTile(raidGoal);
                        ThreatMap.SafePathResult path = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), false, false, 5.0);
                        if (ThreatMap.shouldReplacePath(path, goalChanged, actualFrame - lastPathFrame)) {
                            cachedPath = path;
                            cachedGoal = raidGoal;
                            cachedPathPeakStatic = computePathPeakStaticThreat(threatMap, path);
                            lastPathFrame = actualFrame;
                        }
                    }
                }
            } else {
                int staggerOffset = Math.abs(unit.getID()) % GOAL_RECALC_FRAMES;
                if (cachedGoal == null || (actualFrame - lastGoalEvalFrame >= GOAL_RECALC_FRAMES
                        && (actualFrame % GOAL_RECALC_FRAMES == staggerOffset || actualFrame - lastGoalEvalFrame >= GOAL_RECALC_FRAMES * 2))) {
                    refreshBestRaidGoalAndPath(threatMap, nearbyAlliedVultures, speedResearched);
                    lastGoalEvalFrame = actualFrame;
                } else if (threatMap != null && cachedGoal != null
                        && (cachedPath == null || actualFrame - lastPathFrame >= PATH_RECALC_FRAMES)) {
                    TilePosition s = threatMap.toTile(myPos);
                    TilePosition g = threatMap.toTile(cachedGoal);
                    ThreatMap.SafePathResult path = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), false, false, 5.0);
                    if (ThreatMap.shouldReplacePath(path, false, actualFrame - lastPathFrame)) {
                        cachedPath = path;
                        cachedPathPeakStatic = computePathPeakStaticThreat(threatMap, path);
                        lastPathFrame = actualFrame;
                    }
                }
                raidGoal = cachedGoal;
            }
            boolean hasViableRaidPath = false;
            boolean hasPackViableRaidPath = false;
            double pathTotalThreat = Double.MAX_VALUE;
            double pathPeakStatic = Double.MAX_VALUE;
            if (threatMap != null && raidGoal != null && cachedPath != null) {
                pathTotalThreat = cachedPath.totalThreat;
                pathPeakStatic = cachedPathPeakStatic;
                hasViableRaidPath = VultureTactics.isRaidPathViable(
                        cachedPath.reachable, pathTotalThreat, pathPeakStatic, nearbyAlliedVultures, speedResearched);
                hasPackViableRaidPath = VultureTactics.isRaidPathViable(
                        cachedPath.reachable, pathTotalThreat, pathPeakStatic,
                        Math.max(3, raiders), speedResearched);
            }
            Position proactiveMinePos = (nearbyEnemies.isEmpty() && !inDropRaidMode)
                    ? findProactiveMinePosition(threatMap, this == secondaryScout)
                    : null;
            // The watcher mines only what it can see from its post
            if (proactiveMinePos != null && this == designatedScout) {
                Position post = getWatchPost(threatMap);
                if (post != null && post.getApproxDistance(proactiveMinePos) > type.sightRange()) proactiveMinePos = null;
            }
            double distToRaidGoal = raidGoal != null ? myPos.getApproxDistance(raidGoal) : Double.MAX_VALUE;
            int nearbyWideAlliedVultures = countNearbyAlliedVultures(myPos, 512.0, true);
            boolean shouldGroupForRaid = !inDropRaidMode && this != designatedScout && this != secondaryScout
                    && VultureTactics.shouldRallyBeforeRaidWithHysteresis(
                            raiders, countNearbyAlliedVultures(myPos, 320, true), nearbyWideAlliedVultures,
                            hasPackViableRaidPath, distToRaidGoal, rallyingForRaidPack);
            rallyingForRaidPack = shouldGroupForRaid;

            // Build pure decision context
            int cd = unit.getGroundWeaponCooldown();
            double myRange = unitInfo.groundRange > 0 ? unitInfo.groundRange : 160.0;
            // Clear detected enemy Spider Mines safely from outside their 3-tile trigger radius
            if (cd == 0 && (canOverwhelmStaticDefense || threatMap == null || threatMap.getStaticGroundThreatAtPos(myPos) < 16.0)) {
                UnitInfo safeEnemyMine = null;
                double safeMineDist = Double.MAX_VALUE;
                for (UnitInfo e : nearbyEnemies) {
                    if (e == null || e.unitType != UnitType.Terran_Vulture_Spider_Mine) continue;
                    double d = unitInfo.getDistance(e);
                    if (VultureTactics.shouldClearEnemyMineNow(
                            e.unitType, e.visible, e.isUndetected(), e.burrowed, myRange, d)
                            && d < safeMineDist) {
                        safeMineDist = d;
                        safeEnemyMine = e;
                    }
                }
                if (safeEnemyMine != null) {
                    UtilMicro.attack(unitInfo, safeEnemyMine);
                    attackUnit = safeEnemyMine;
                    status = Status.COMBAT;
                    return false;
                }
            }

            boolean nearOwnTank = isNearOwnTank(myPos, VultureTactics.PATROL_DISABLE_NEAR_TANK_PX);
            UnitInfo closestVisibleGroundEnemy = findClosestGroundTargetInRange(nearbyEnemies, Double.MAX_VALUE);
            boolean closestMatchesTargetType = bestTarget != null && closestVisibleGroundEnemy != null
                    && closestVisibleGroundEnemy.unitType == bestTarget.unitType;
            boolean canPatrolShot = false;
            if (bestTarget != null) {
                double dist = unitInfo.getDistance(bestTarget);
                double spd = unitInfo.speed > 0.001 ? unitInfo.speed : type.topSpeed();
                canPatrolShot = VultureTactics.canUsePatrolMicro(
                        nearOwnTank, closestMatchesTargetType, onlyKiteableMelees, dist, myRange, cd, spd);
            }

            // Detect cornered/stuck state early (even during KITE/EVADE) so trapped Vultures fight back instead of freezing!
            boolean trappedOrStuck = lastProgressPos != null
                    && actualFrame - lastProgressFrame >= 18
                    && myPos.getApproxDistance(lastProgressPos) < 16.0;
            UnitInfo fallbackInRangeTarget = findClosestGroundTargetInRange(nearbyEnemies, myRange + 16);

            Squad supportSquad = (this != designatedScout && this != secondaryScout)
                    ? findActiveCombatSquadToSupport()
                    : null;

            VultureTactics.VultureDecisionContext ctx = new VultureTactics.VultureDecisionContext();
            boolean canRepairAtHome = !ecgberht.Util.ScenarioDetector.shouldDisableRepairRetreat(
                    Util.countUnitTypeSelf(UnitType.Terran_SCV));
            ctx.hp = unit.getHitPoints();
            ctx.retreatingForRepair = retreatingForRepair;
            ctx.allowRepairRetreat = canRepairAtHome && actualFrame >= repairRetryBlockUntilFrame;
            boolean neededAtHome = getGs().mil.defense && Util.isInOurBases(unitInfo);
            ctx.isDesignatedScout = this == designatedScout && !neededAtHome;
            ctx.isSecondaryScout = this == secondaryScout && !neededAtHome;
            ctx.speedResearched = speedResearched;
            ctx.nearbyAlliedVultures = nearbyAlliedVultures;
            ctx.totalActiveVultures = raiders;
            ctx.waitsForPack = !skipBaseScout && raiders < 3 && !inDropRaidMode && !vultureRush;
            ctx.shouldGroupForRaid = shouldGroupForRaid;
            ctx.hasProactiveMineTarget = proactiveMinePos != null;
            ctx.inOurBases = Util.isInOurBases(unitInfo);
            ctx.hasEnemiesNearby = !nearbyEnemies.isEmpty();
            ctx.hasActiveThreatNearby = hasActiveThreatNearby;
            ctx.onlyKiteableMelees = onlyKiteableMelees;
            ctx.simLose = simLose;
            ctx.hasStaticDefenseThreat = hasStaticDefenseThreat;
            ctx.hasFriendlyArmySupport = hasFriendlyArmySupport;
            ctx.canOverwhelmStaticDefense = canOverwhelmStaticDefense;
            ctx.hasActiveSquadToSupport = (supportSquad != null && !ctx.isDesignatedScout && !ctx.isSecondaryScout);
            ctx.currentTileGroundThreat = threatMap != null ? threatMap.getGroundThreatAtPos(myPos) : 0.0;
            ctx.currentTileStaticThreat = threatMap != null ? threatMap.getStaticGroundThreatAtPos(myPos) : 0.0;
            ctx.weaponCooldown = cd;
            ctx.closestThreatDist = closestThreatDist;
            ctx.myGroundRange = myRange;
            ctx.hasGoodTarget = bestTarget != null;
            ctx.hasWorkerTarget = bestTarget != null && bestTarget.unitType.isWorker();
            ctx.targetCanAttackMe = bestTarget != null && Util.canAttack(bestTarget, unitInfo);
            ctx.targetMovingAway = bestTarget != null && bestTarget.visible && bestTarget.position != null
                    && !bestTarget.unitType.isBuilding()
                    && !bestTarget.unit.isAttacking() && !bestTarget.unit.isStartingAttack()
                    && ecgberht.Util.RangedMicro.isTargetFleeing(
                            myPos.getX(), myPos.getY(),
                            bestTarget.position.getX(), bestTarget.position.getY(),
                            bestTarget.unit.getVelocityX(), bestTarget.unit.getVelocityY());
            ctx.inDropRaidMode = inDropRaidMode;
            ctx.targetInRange = bestTarget != null && unitInfo.getDistance(bestTarget) <= myRange + 16;
            ctx.canPatrolShot = canPatrolShot;
            ctx.nearOwnTank = nearOwnTank;
            ctx.hasViableRaidPath = hasViableRaidPath;
            ctx.raidPathTotalThreat = pathTotalThreat;
            ctx.raidPathPeakStaticThreat = pathPeakStatic;
            ctx.corneredOrStuck = trappedOrStuck;
            ctx.anyGroundTargetInRange = ctx.targetInRange || fallbackInRangeTarget != null;

            VultureTactics.VultureAction action = VultureTactics.decideAction(ctx);
            if (!ctx.allowRepairRetreat) retreatingForRepair = false;

            // Short hysteresis when evading threat so Vultures never ping-pong EVADE <-> RAID every 6 frames
            if (action == VultureTactics.VultureAction.EVADE_THREAT) {
                evadeHoldUntilFrame = actualFrame + 18;
            } else if ((action == VultureTactics.VultureAction.RAID_SAFE_PATH
                    || action == VultureTactics.VultureAction.MAP_CONTROL_SCOUT
                    || action == VultureTactics.VultureAction.WATCH_POST
                    || action == VultureTactics.VultureAction.RALLY_RAID_PACK
                    || action == VultureTactics.VultureAction.SUPPORT_SQUAD
                    || action == VultureTactics.VultureAction.LAY_MAP_MINE)
                    && actualFrame < evadeHoldUntilFrame) {
                action = VultureTactics.VultureAction.EVADE_THREAT;
            }

            // Opportunistic Spider Mine laying when safe & useful
            boolean underLethalFire = ctx.currentTileStaticThreat >= 16.0 || (!onlyKiteableMelees && ctx.closestThreatDist < 220);
            if ((action == VultureTactics.VultureAction.KITE_SAFE
                    || action == VultureTactics.VultureAction.EVADE_THREAT
                    || action == VultureTactics.VultureAction.PATROL_SHOT)
                    && placeMineCombat(underLethalFire, nearbyAlliedVultures)) {
                return false;
            }
            if ((action == VultureTactics.VultureAction.RAID_SAFE_PATH
                    || action == VultureTactics.VultureAction.MAP_CONTROL_SCOUT
                    || action == VultureTactics.VultureAction.RALLY_RAID_PACK)
                    && nearbyEnemies.isEmpty() && placeMineAtChoke()) {
                return false;
            }

            if (action != VultureTactics.VultureAction.RETREAT_REPAIR) {
                retreatRepairStartFrame = -1;
            }
            if (action != VultureTactics.VultureAction.RALLY_RAID_PACK) {
                atRallyAnchor = false;
            }
            // Track movement progress and unstick Vultures wedged against terrain/buildings
            boolean attemptingMove = (action == VultureTactics.VultureAction.RAID_SAFE_PATH
                    || (action == VultureTactics.VultureAction.RALLY_RAID_PACK && !atRallyAnchor)
                    || (action == VultureTactics.VultureAction.WATCH_POST && !atWatchPost)
                    || action == VultureTactics.VultureAction.SUPPORT_SQUAD
                    || action == VultureTactics.VultureAction.LAY_MAP_MINE
                    || action == VultureTactics.VultureAction.MAP_CONTROL_SCOUT
                    || action == VultureTactics.VultureAction.RETREAT_REPAIR
                    || action == VultureTactics.VultureAction.EVADE_THREAT
                    || action == VultureTactics.VultureAction.KITE_SAFE)
                    && atHomeRepairWaitStartFrame < 0;
            if (attemptingMove && actualFrame < unstickUntilFrame && unstickTarget != null) {
                // Commit to the full unstick window before checking progress so 24px nudges don't abort recovery
                if (cd == 0 && (bestTarget != null && ctx.targetInRange || fallbackInRangeTarget != null)) {
                    UnitInfo shotTarget = (bestTarget != null && ctx.targetInRange) ? bestTarget : fallbackInRangeTarget;
                    UtilMicro.attack(unitInfo, shotTarget);
                    attackUnit = shotTarget;
                    return false;
                }
                UtilMicro.moveExact(unit, unstickTarget);
                return false;
            }
            if (lastProgressPos == null || !attemptingMove || myPos.getApproxDistance(lastProgressPos) >= 24.0) {
                lastProgressPos = myPos;
                lastProgressFrame = actualFrame;
            } else if (VultureTactics.isStuck(
                    myPos.getX(), myPos.getY(),
                    lastProgressPos.getX(), lastProgressPos.getY(),
                    actualFrame - lastProgressFrame,
                    true)) {
                cachedPath = null;
                cachedHomePath = null;
                cachedScoutPath = null;
                // If trapped with weapon ready and a ground enemy in range, shoot first instead of freezing!
                if (cd == 0 && (bestTarget != null && ctx.targetInRange || fallbackInRangeTarget != null)) {
                    UnitInfo shotTarget = (bestTarget != null && ctx.targetInRange) ? bestTarget : fallbackInRangeTarget;
                    UtilMicro.attack(unitInfo, shotTarget);
                    attackUnit = shotTarget;
                    return false;
                }
                // If wedged next to a destructible neutral blocker with no enemy in range, clear it
                Position navGoal = raidGoal != null ? raidGoal : getHomeRepairPosition();
                if (navGoal != null && nearbyEnemies.isEmpty()) {
                    boolean noUnblockedPath = Util.getGroundDistance(myPos, navGoal) == Integer.MAX_VALUE;
                    Unit blocker = UtilMicro.findDestructibleNeutralBlocker(
                            myPos, navGoal, myRange, true, noUnblockedPath, false);
                    if (blocker != null && UtilMicro.attackNeutral(unitInfo, blocker)) {
                        lastProgressPos = myPos;
                        lastProgressFrame = actualFrame;
                        return false;
                    }
                }
                Position escape = findClearUnstickPosition(myPos);
                stuckAttempts++;
                lastProgressPos = myPos;
                lastProgressFrame = actualFrame;
                if (escape != null) {
                    unstickTarget = escape;
                    unstickUntilFrame = actualFrame + 18;
                    UtilMicro.moveExact(unit, escape);
                } else {
                    unit.stop(false);
                }
                return false;
            }

            switch (action) {
                case RETREAT_REPAIR:
                    retreatingForRepair = true;
                    status = Status.RETREAT;
                    attackUnit = null;
                    navigateSafelyToHome(threatMap);
                    break;

                case EVADE_THREAT:
                    status = Status.RETREAT;
                    attackUnit = null;
                    if (actualFrame - lastSteerMoveFrame >= 10) {
                        evadeMultiThreat(threatMap, raidGoal);
                        lastSteerMoveFrame = actualFrame;
                    }
                    break;

                case ATTACK_TARGET:
                    retreatingForRepair = false;
                    status = Status.COMBAT;
                    UnitInfo fireTarget = bestTarget != null ? bestTarget : fallbackInRangeTarget;
                    if (fireTarget != null) {
                        UtilMicro.attack(unitInfo, fireTarget);
                        attackUnit = fireTarget;
                        if (cd <= 2) {
                            int dmg = FocusFire.estimateShotDamage(UnitType.Terran_Vulture, fireTarget.unitType, false);
                            FocusFire.reserveDamage(fireTarget.id, dmg, actualFrame);
                        }
                    }
                    break;

                case CHASE_TARGET:
                    retreatingForRepair = false;
                    status = Status.COMBAT;
                    if (bestTarget != null) {
                        attackUnit = bestTarget;
                        Position predicted = UtilMicro.predictUnitPosition(bestTarget, 4);
                        Position chasePos = (predicted != null && predicted.isValid(getGs().getGame())
                                && getGs().getGame().isWalkable(predicted.toWalkPosition()))
                                ? predicted : bestTarget.lastPosition;
                        if (chasePos != null && unitInfo.getDistance(bestTarget) > 48) {
                            UtilMicro.move(unit, chasePos);
                        } else {
                            UtilMicro.attack(unitInfo, bestTarget);
                        }
                    }
                    break;

                case KITE_SAFE:
                    retreatingForRepair = false;
                    status = Status.KITE;
                    attackUnit = null;
                    kiteSafe(threatMap, nearbyEnemies);
                    break;

                case PATROL_SHOT:
                    retreatingForRepair = false;
                    status = Status.PATROL;
                    attackUnit = null;
                    if (unit.getOrder() == Order.Patrol && shouldHoldActivePatrolShot(
                            true, actualFrame - lastPatrolFrame, unit.getGroundWeaponCooldown())) {
                        return false;
                    }
                    if (bestTarget != null && unit.getOrder() != Order.Patrol) {
                        if (actualFrame - lastPatrolFrame < 6) {
                            return false;
                        }
                        Position patrolPos = Util.choosePatrolPositionVulture(unit, bestTarget);
                        if (patrolPos != null && patrolPos.isValid(getGs().getGame())
                                && (threatMap == null || threatMap.getStaticGroundThreatAtPos(patrolPos) < 14.0)) {
                            unit.patrol(patrolPos);
                            lastPatrolFrame = actualFrame;
                            return false;
                        }
                    }
                    kiteSafe(threatMap, nearbyEnemies);
                    break;

                case RAID_SAFE_PATH:
                    retreatingForRepair = false;
                    status = Status.ATTACK;
                    attackUnit = null;
                    if (cachedPath != null && cachedPath.reachable) {
                        Position wp = cachedPath.getLookaheadWaypoint(myPos, 6);
                        if (wp != null && wp.getApproxDistance(myPos) > 48) {
                            UtilMicro.move(unit, wp);
                            return false;
                        }
                    }
                    if (raidGoal != null) {
                        if (raidGoal.getApproxDistance(myPos) > 160) {
                            Position wp = UtilMicro.resolveGroundWaypoint(myPos, raidGoal);
                            UtilMicro.move(unit, wp != null ? wp : raidGoal);
                        } else {
                            UtilMicro.attack(unit, raidGoal);
                        }
                    }
                    break;

                case RALLY_RAID_PACK:
                    retreatingForRepair = false;
                    status = Status.ATTACK;
                    attackUnit = null;
                    rallyForRaidPack(threatMap, raidGoal, raiders >= 3);
                    break;

                case SUPPORT_SQUAD:
                    retreatingForRepair = false;
                    status = Status.ATTACK;
                    attackUnit = null;
                    if (supportSquad != null) {
                        Position goal = supportSquad.getSquadCenter() != null
                                ? supportSquad.getSquadCenter()
                                : supportSquad.attack;
                        if (goal != null) {
                            if (myPos.getApproxDistance(goal) <= 320) {
                                UtilMicro.attack(unit, goal);
                            } else {
                                moveWithSafeScoutPath(threatMap, goal);
                            }
                        }
                    }
                    break;

                case LAY_MAP_MINE:
                    retreatingForRepair = false;
                    status = Status.SCOUT;
                    attackUnit = null;
                    if (proactiveMinePos != null) {
                        if (unit.getDistance(proactiveMinePos) <= 144) {
                            Position buildableSpot = findNearbyBuildableMineTile(proactiveMinePos);
                            if (buildableSpot != null && issueSpiderMine(buildableSpot)) {
                                cachedProactiveMinePos = null;
                                return false;
                            }
                            // Spot is blocked by units/terrain -> drop it so we don't oscillate around it
                            cachedProactiveMinePos = null;
                            lastMineCancelFrame = actualFrame;
                            scoutAndMineBases(threatMap);
                            return false;
                        }
                        moveWithSafeScoutPath(threatMap, proactiveMinePos);
                    } else {
                        scoutAndMineBases(threatMap);
                    }
                    break;

                case WATCH_POST:
                    retreatingForRepair = false;
                    status = Status.SCOUT;
                    attackUnit = null;
                    Position post = getWatchPost(threatMap);
                    atWatchPost = post != null && myPos.getApproxDistance(post) <= 64;
                    if (post == null) scoutAndMineBases(threatMap);
                    else if (!atWatchPost) moveWithSafeScoutPath(threatMap, post);
                    break;

                case MAP_CONTROL_SCOUT:
                    retreatingForRepair = false;
                    status = Status.SCOUT;
                    attackUnit = null;
                    scoutAndMineBases(threatMap);
                    break;
            }
            return false;
        } catch (Exception e) {
            System.err.println("Exception VultureAgent");
            e.printStackTrace();
        }
        return false;
    }

    private int countNearbyAlliedVultures(Position pos, double radius, boolean raidersOnly) {
        int count = 0;
        for (Agent ag : getGs().mil.agents.values()) {
            if (raidersOnly && (ag == designatedScout || ag == secondaryScout)) continue;
            if (ag instanceof VultureAgent && ag.myUnit != null && ag.myUnit.exists()) {
                if (ag.myUnit.getPosition().getApproxDistance(pos) <= radius) {
                    count++;
                }
            }
        }
        return Math.max(1, count);
    }

    private double computePathPeakStaticThreat(ThreatMap tm, ThreatMap.SafePathResult path) {
        if (tm == null || path == null || !path.reachable) return Double.MAX_VALUE;
        double peak = 0.0;
        for (int i = 1; i < path.tiles.size(); i++) {
            int[] t = path.tiles.get(i);
            double st = tm.getStaticGroundThreat(t[0], t[1]);
            if (st > peak) peak = st;
        }
        return peak;
    }

    private void refreshBestRaidGoalAndPath(ThreatMap threatMap, int nearbyVultures, boolean speedResearched) {
        List<Base> candidateBases = getGs().getConfirmedEnemyBases(true);

        if (!candidateBases.isEmpty() && threatMap != null) {
            Position myPos = unit.getPosition();
            TilePosition startTile = threatMap.toTile(myPos);
            Position bestGoal = null;
            ThreatMap.SafePathResult bestPath = null;
            double bestPeak = Double.MAX_VALUE;
            double bestScore = -Double.MAX_VALUE;
            boolean searchesSpent = false;

            for (Base b : candidateBases) {
                Position raidPt = threatMap.getMineralLineRaidPoint(b);
                if (raidPt == null) continue;
                if (Util.getGroundDistance(myPos, raidPt) == Integer.MAX_VALUE) continue;

                TilePosition goalTile = threatMap.toTile(raidPt);
                ThreatMap.SafePathResult path = threatMap.findSafePath(
                        startTile.getX(), startTile.getY(),
                        goalTile.getX(), goalTile.getY(),
                        false, false, 5.0);
                if (path == null) {
                    searchesSpent = true;
                    break;
                }
                if (!path.reachable) continue;

                double peakStatic = computePathPeakStaticThreat(threatMap, path);
                int workersNear = countKnownEnemyWorkersNear(b.getCenter(), 320);
                double mineralThreat = threatMap.getGroundThreatAtPos(raidPt);
                double score = VultureTactics.scoreRaidBase(
                        workersNear, mineralThreat, path.totalThreat, peakStatic, myPos.getApproxDistance(raidPt));

                // Strongly prefer viable bases over heavily walled bases
                if (!VultureTactics.isRaidPathViable(true, path.totalThreat, peakStatic, nearbyVultures, speedResearched)) {
                    score -= 1000.0;
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestGoal = raidPt;
                    bestPath = path;
                    bestPeak = peakStatic;
                }
            }
            if (bestGoal != null) {
                cachedGoal = bestGoal;
                cachedPath = bestPath;
                cachedPathPeakStatic = bestPeak;
                lastPathFrame = actualFrame;
                return;
            }
            if (searchesSpent && cachedGoal != null) return;
        }
        Position goal = Util.chooseAttackPosition(unit.getPosition(), false);
        boolean goalChanged = goal == null || cachedGoal == null || cachedGoal.getApproxDistance(goal) > 160;
        cachedGoal = goal;
        if (goalChanged) {
            cachedPath = null;
            cachedPathPeakStatic = 0.0;
        }
        if (cachedGoal != null && threatMap != null) {
            TilePosition s = threatMap.toTile(unit.getPosition());
            TilePosition g = threatMap.toTile(cachedGoal);
            ThreatMap.SafePathResult path = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), false, false, 4.0);
            if (ThreatMap.shouldReplacePath(path, goalChanged, actualFrame - lastPathFrame)) {
                cachedPath = path;
                cachedPathPeakStatic = computePathPeakStaticThreat(threatMap, path);
                lastPathFrame = actualFrame;
            }
        }
    }

    private UnitInfo findClosestGroundTargetInRange(Set<UnitInfo> enemies, double maxRangePx) {
        UnitInfo best = null;
        double bestDist = maxRangePx;
        for (UnitInfo e : enemies) {
            if (e == null || e.flying || !e.visible || !e.unit.exists() || e.isUndetected()) continue;
            if (e.unitType == UnitType.Zerg_Larva || e.unitType == UnitType.Zerg_Egg) continue;
            double d = unitInfo.getDistance(e);
            if (d <= bestDist) {
                bestDist = d;
                best = e;
            }
        }
        return best;
    }

    private int countKnownEnemyWorkersNear(Position center, double radius) {
        int count = 0;
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e == null || e.lastPosition == null || !e.lastPositionValid || !e.unitType.isWorker()) continue;
            if (e.lastPosition.getApproxDistance(center) <= radius) count++;
        }
        return count;
    }

    private boolean hasFriendlyArmySupportNearby(Position myPos, double radius) {
        if (myPos == null) return false;
        int friendlyArmyNearby = 0;
        for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
            if (ally == null || ally.unit == null || !ally.unit.exists() || ally.id == unit.getID()) continue;
            if (!ally.completed || ally.position == null) continue;
            UnitType at = ally.unitType;
            if (at == UnitType.Terran_Marine
                    || at == UnitType.Terran_Firebat
                    || at == UnitType.Terran_Siege_Tank_Tank_Mode
                    || at == UnitType.Terran_Siege_Tank_Siege_Mode
                    || at == UnitType.Terran_Goliath
                    || at == UnitType.Terran_Wraith
                    || at == UnitType.Terran_Bunker) {
                if (ally.getDistance(myPos) <= radius) {
                    friendlyArmyNearby++;
                    if (friendlyArmyNearby >= 2) return true;
                }
            }
        }
        return false;
    }

    private Squad findActiveCombatSquadToSupport() {
        if (getGs().sqManager == null || getGs().sqManager.squads == null) return null;
        Squad best = null;
        int bestStrength = 0;
        for (Squad s : getGs().sqManager.squads.values()) {
            if (s == null || s.members == null || s.members.isEmpty()) continue;
            boolean activeStatus = s.status == Squad.Status.ATTACK
                    || s.status == Squad.Status.DEFENSE
                    || s.status == Squad.Status.CONTAIN
                    || (s.status == Squad.Status.ADVANCE && (s.hasActiveSimEnemies() || s.attack != null));
            if (!activeStatus) continue;
            if (s.getSquadCenter() == null && s.attack == null) continue;
            int combatUnits = 0;
            int strength = 0;
            for (UnitInfo m : s.members) {
                if (m == null || m.unit == null || !m.unit.exists()) continue;
                if (m.unitType != UnitType.Terran_Medic) {
                    combatUnits++;
                }
                strength++;
                if (m.unitType == UnitType.Terran_Siege_Tank_Tank_Mode
                        || m.unitType == UnitType.Terran_Siege_Tank_Siege_Mode
                        || m.unitType == UnitType.Terran_Goliath
                        || m.unitType == UnitType.Terran_Vulture
                        || m.unitType == UnitType.Terran_Wraith
                        || m.unitType == UnitType.Terran_Valkyrie) {
                    strength++;
                }
            }
            if (combatUnits <= 0) continue;
            if (strength > bestStrength) {
                bestStrength = strength;
                best = s;
            }
        }
        return best;
    }

    private UnitInfo chooseBestConcussiveTarget(
            Set<UnitInfo> enemies,
            ThreatMap threatMap,
            boolean inDropRaidMode,
            boolean simLose,
            int nearbyAlliedVultures,
            boolean hasFriendlyArmySupport) {
        UnitInfo chosen = null;
        double bestScore = 0.0; // reject negative-value targets (Dragoons, Tanks, Cannons, Bunkers) unless supported/pack
        for (UnitInfo e : enemies) {
            if (e == null || e.flying || !e.visible || !e.lastPositionValid || e.lastPosition == null || !e.unit.exists()) continue;
            if (e.isUndetected()) continue;
            if (e.unitType == UnitType.Zerg_Larva || e.unitType == UnitType.Zerg_Egg) continue;

            double dist = unitInfo.getDistance(e);
            double staticThreat = threatMap != null ? threatMap.getStaticGroundThreatAtPos(e.lastPosition) : 0.0;
            double groundThreat = threatMap != null ? threatMap.getGroundThreatAtPos(e.lastPosition) : 0.0;
            double score = VultureTactics.scoreVultureTarget(
                    e.unitType, e.health, e.unitType.maxHitPoints(),
                    dist, staticThreat, groundThreat, inDropRaidMode,
                    simLose, nearbyAlliedVultures, hasFriendlyArmySupport);
            int reserved = FocusFire.getReservedDamage(e.id, actualFrame);
            if (reserved > 0) {
                int shotDmg = FocusFire.estimateShotDamage(UnitType.Terran_Vulture, e.unitType, false);
                score = FocusFire.adjustVultureScoreForFocusFire(score, e.health, e.shields, reserved, shotDmg);
            }
            if (score > bestScore) {
                bestScore = score;
                chosen = e;
            }
        }
        if (chosen == null && getGs().testScenarioMode && getGs().CCs.isEmpty()) {
            // In pure micro test arenas with no economy, engage the closest visible ground target even if Large
            double closestDist = Double.MAX_VALUE;
            for (UnitInfo e : enemies) {
                if (e == null || e.flying || !e.visible || !e.unit.exists()) continue;
                if (e.isUndetected()) continue;
                if (e.unitType == UnitType.Zerg_Larva || e.unitType == UnitType.Zerg_Egg) continue;
                double d = unitInfo.getDistance(e);
                if (d < closestDist) {
                    closestDist = d;
                    chosen = e;
                }
            }
        }
        return chosen;
    }

    private void navigateSafelyToHome(ThreatMap threatMap) {
        Position home = getHomeRepairPosition();
        if (home == null) return;
        if (retreatRepairStartFrame < 0) {
            retreatRepairStartFrame = actualFrame;
        }
        if (unit.getPosition().getApproxDistance(home) <= VultureTactics.RETREAT_REPAIR_ARRIVAL_RADIUS_PX) {
            int hp = unit.getHitPoints();
            if (hp >= VultureTactics.REPAIRED_RESUME_THRESHOLD) {
                retreatingForRepair = false;
                retreatRepairStartFrame = -1;
                atHomeRepairWaitStartFrame = -1;
                lastRepairCheckHp = -1;
                return;
            }
            if (atHomeRepairWaitStartFrame < 0 || hp > lastRepairCheckHp) {
                atHomeRepairWaitStartFrame = actualFrame;
                lastRepairCheckHp = hp;
            } else if (actualFrame - atHomeRepairWaitStartFrame >= 24 * 10) {
                // Failsafe: if no SCV/minerals could repair us for 10s, resume map control instead of softlocking
                retreatingForRepair = false;
                retreatRepairStartFrame = -1;
                atHomeRepairWaitStartFrame = -1;
                lastRepairCheckHp = -1;
                repairRetryBlockUntilFrame = actualFrame + VultureTactics.RETREAT_REPAIR_RETRY_BLOCK_FRAMES;
            }
            return;
        }
        if (VultureTactics.isRetreatRepairEnRouteTimedOut(retreatRepairStartFrame, actualFrame)) {
            retreatingForRepair = false;
            retreatRepairStartFrame = -1;
            atHomeRepairWaitStartFrame = -1;
            lastRepairCheckHp = -1;
            repairRetryBlockUntilFrame = actualFrame + VultureTactics.RETREAT_REPAIR_RETRY_BLOCK_FRAMES;
            return;
        }
        atHomeRepairWaitStartFrame = -1;
        lastRepairCheckHp = -1;
        if (threatMap != null) {
            if (cachedHomePath == null || actualFrame - lastHomePathFrame >= PATH_RECALC_FRAMES) {
                TilePosition s = threatMap.toTile(unit.getPosition());
                TilePosition g = threatMap.toTile(home);
                ThreatMap.SafePathResult path = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), false, false, 6.0);
                boolean homeChanged = cachedHomeGoal == null || cachedHomeGoal.getApproxDistance(home) > 160;
                if (ThreatMap.shouldReplacePath(path, homeChanged, actualFrame - lastHomePathFrame)) {
                    cachedHomePath = path;
                    cachedHomeGoal = home;
                    lastHomePathFrame = actualFrame;
                }
            }
            Position wp = cachedHomePath != null ? cachedHomePath.getLookaheadWaypoint(unit.getPosition(), 6) : null;
            if (wp != null) {
                UtilMicro.move(unit, wp);
                return;
            }
        }
        Position homeWp = UtilMicro.resolveGroundWaypoint(unit.getPosition(), home);
        UtilMicro.move(unit, homeWp != null ? homeWp : home);
    }

    private Position findClearUnstickPosition(Position myPos) {
        Game bwMap = getGs().getGame();
        ThreatMap tm = getGs().threatMap;
        TilePosition curTile = myPos.toTilePosition();
        int[][] dirs = {{2, 0}, {-2, 0}, {0, 2}, {0, -2}, {2, 2}, {2, -2}, {-2, 2}, {-2, -2},
                {3, 0}, {-3, 0}, {0, 3}, {0, -3}};
        Position bestPos = null;
        int bestClearance = -1;
        int startIdx = Math.abs(unit.getID() + stuckAttempts) % dirs.length;
        for (int k = 0; k < dirs.length; k++) {
            int[] d = dirs[(startIdx + k) % dirs.length];
            TilePosition tp = new TilePosition(curTile.getX() + d[0], curTile.getY() + d[1]);
            Position center = new Position(tp.getX() * 32 + 16, tp.getY() * 32 + 16);
            if (!center.isValid(bwMap) || !bwMap.isWalkable(center.toWalkPosition())) continue;
            if (tm != null && (!tm.isWalkable(tp.getX(), tp.getY()) || tm.getGroundThreatAtPos(center) >= 10.0)) continue;
            // Count walkable surrounding walk-tiles (3x3 tile clearance proxy) to step away from choke corners
            int clearance = 0;
            for (int ox = -24; ox <= 24; ox += 16) {
                for (int oy = -24; oy <= 24; oy += 16) {
                    Position probe = new Position(center.getX() + ox, center.getY() + oy);
                    if (probe.isValid(bwMap) && bwMap.isWalkable(probe.toWalkPosition())
                            && (tm == null || tm.isWalkable(probe.getX() / 32, probe.getY() / 32))) {
                        clearance++;
                    }
                }
            }
            if (clearance > bestClearance) {
                bestClearance = clearance;
                bestPos = center;
            }
        }
        return bestPos;
    }

    private Position getHomeRepairPosition() {
        Position bestCCWithSCVs = null;
        double bestDist = Double.MAX_VALUE;
        Position myPos = unit.getPosition();
        for (Unit cc : getGs().CCs.values()) {
            if (cc == null || !cc.exists()) continue;
            Position ccPos = cc.getPosition();
            if (Util.getGroundDistance(myPos, ccPos) == Integer.MAX_VALUE) continue;
            boolean hasNearbySCV = getGs().eco.workerMining.keySet().stream()
                    .anyMatch(w -> w != null && w.exists() && w.getPosition().getApproxDistance(ccPos) <= 400)
                    || getGs().workerIdle.stream()
                    .anyMatch(w -> w != null && w.exists() && w.getPosition().getApproxDistance(ccPos) <= 400);
            if (hasNearbySCV) {
                double d = myPos.getApproxDistance(ccPos);
                if (d < bestDist) {
                    bestDist = d;
                    bestCCWithSCVs = ccPos;
                }
            }
        }
        if (bestCCWithSCVs != null) return bestCCWithSCVs;
        MutablePair<Base, Unit> cc = getGs().mainCC;
        if (cc != null && cc.second != null && cc.second.exists()) {
            return cc.second.getPosition();
        }
        Position nearest = getGs().getNearestCC(unit.getPosition(), true);
        return nearest != null ? nearest : getGs().getPlayer().getStartLocation().toPosition();
    }

    private double[] computeNearbyVultureDivergence(Position myPos) {
        double sumX = 0.0, sumY = 0.0;
        int count = 0;
        for (Agent ag : getGs().mil.agents.values()) {
            if (!(ag instanceof VultureAgent) || ag == this || ag.myUnit == null || !ag.myUnit.exists()) continue;
            Position p = ag.myUnit.getPosition();
            if (p != null && myPos.getApproxDistance(p) <= 128.0) {
                sumX += (myPos.getX() - p.getX());
                sumY += (myPos.getY() - p.getY());
                count++;
            }
        }
        return count > 0 ? new double[]{sumX / count, sumY / count} : new double[]{0.0, 0.0};
    }

    private Position findClosestEnemyThreatPos(Position myPos, Set<UnitInfo> enemies) {
        Position best = null;
        double bestDist = Double.MAX_VALUE;
        if (enemies != null) {
            for (UnitInfo e : enemies) {
                if (e == null || e.flying || e.lastPosition == null) continue;
                double d = myPos.getApproxDistance(e.lastPosition);
                if (d < bestDist) {
                    bestDist = d;
                    best = e.lastPosition;
                }
            }
        }
        return best;
    }

    private void evadeMultiThreat(ThreatMap threatMap, Position raidGoal) {
        Position myPos = unit.getPosition();
        Position home = getHomeRepairPosition();
        Position threatPos = findClosestEnemyThreatPos(myPos, mySim != null ? mySim.enemies : null);
        if (threatMap != null) {
            double[] div = computeNearbyVultureDivergence(myPos);
            Position esc = threatMap.compute360EscapePosition(
                    myPos, threatPos, home, false, false, div[0], div[1], getGs().getGame(), 144);
            if (esc != null) {
                UtilMicro.move(unit, esc);
                return;
            }
        }
        if (threatPos != null && home != null) {
            int[] blend = ThreatMap.computeCornerSafeRetreatPos(
                    myPos.getX(), myPos.getY(),
                    threatPos.getX(), threatPos.getY(),
                    home.getX(), home.getY(),
                    getGs().getGame().mapWidth() * 32,
                    getGs().getGame().mapHeight() * 32,
                    144.0);
            Position cand = Util.cropPosition(new Position(blend[0], blend[1]));
            if (cand.isValid(getGs().getGame())
                    && getGs().getGame().isWalkable(cand.toWalkPosition())) {
                UtilMicro.move(unit, cand);
                return;
            }
        }
        if (home != null) UtilMicro.move(unit, home);
    }

    private void kiteSafe(ThreatMap threatMap, Set<UnitInfo> nearbyEnemies) {
        Position myPos = unit.getPosition();
        Position home = getHomeRepairPosition();
        Position threatPos = findClosestEnemyThreatPos(myPos, nearbyEnemies);
        if (threatMap != null) {
            double[] div = computeNearbyVultureDivergence(myPos);
            Position safeStep = threatMap.compute360EscapePosition(
                    myPos, threatPos, home, false, false, div[0], div[1], getGs().getGame(), 144);
            if (safeStep != null) {
                UtilMicro.move(unit, safeStep);
                return;
            }
        }
        Position fallback = UtilMicro.kiteAway(unit, nearbyEnemies);
        if (fallback != null && fallback.isValid(getGs().getGame())) {
            UtilMicro.move(unit, fallback);
        } else if (home != null) {
            UtilMicro.move(unit, home);
        }
    }

    private int countTotalActiveVultures() {
        int count = 0;
        for (Agent ag : getGs().mil.agents.values()) {
            if (ag instanceof VultureAgent && ag.myUnit != null && ag.myUnit.exists()
                    && ((VultureAgent) ag).unit.getTransport() == null
                    && ((VultureAgent) ag).assignedDropShip == null) {
                count++;
            }
        }
        return Math.max(1, count);
    }

    private static boolean isScouting(VultureAgent scout) {
        return scout != null && scout.unit.exists() && scout.assignedDropShip == null && scout.unit.getTransport() == null
                && getGs().mil.agents.containsValue(scout);
    }

    /** The enemy natural while it is free, and then the road that leaves it. */
    private static Position getWatchPost(ThreatMap threatMap) {
        Base natural = getGs().enemyNaturalBase;
        if (natural == null || threatMap == null) return null;
        if (IntelligenceAgency.getNumEnemyBases(getGs().getGame().enemy()) < 2) {
            return isRallyPointSafe(threatMap, natural.getCenter()) ? natural.getCenter() : null;
        }
        if (!natural.equals(watchedNatural)) {
            TilePosition from = threatMap.toTile(natural.getCenter());
            TilePosition to = getGs().getPlayer().getStartLocation();
            ThreatMap.SafePathResult path = threatMap.findSafePath(from.getX(), from.getY(), to.getX(), to.getY(), false, false, 0.0);
            if (path == null) return null;
            watchedNatural = natural;
            exitWatchPost = null;
            if (!path.reachable || path.tiles.isEmpty()) return null;
            int[] tile = path.tiles.get(VultureTactics.watchTileIndex(path.tiles,
                    t -> natural.getArea().equals(getGs().bwem.getMap().getArea(new TilePosition(t[0], t[1])))));
            exitWatchPost = new TilePosition(tile[0], tile[1]).toPosition();
        }
        return isRallyPointSafe(threatMap, exitWatchPost) ? exitWatchPost : null;
    }

    private static boolean isRallyPointSafe(ThreatMap threatMap, Position pos) {
        return pos != null && (threatMap == null || VultureTactics.isRallyPointSafe(
                threatMap.getGroundThreatAtPos(pos), threatMap.getStaticGroundThreatAtPos(pos)));
    }

    /** In front of the enemy, who has to pay for an army before it can leave. */
    private Position getFrontStage(ThreatMap threatMap) {
        Position post = getWatchPost(threatMap);
        if (post != null) return post;
        return isRallyPointSafe(threatMap, getGs().mapCenter) ? getGs().mapCenter : getHomeRepairPosition();
    }

    private void rallyForRaidPack(ThreatMap threatMap, Position raidGoal, boolean packComplete) {
        Position myPos = unit.getPosition();
        // Pick the non-scout Vulture closest to the raid goal (or map center) as the pack rally anchor
        Position anchorGoal = raidGoal != null ? raidGoal : getGs().mapCenter;
        VultureAgent packLeader = null;
        double bestLeaderDist = Double.MAX_VALUE;
        for (Agent ag : getGs().mil.agents.values()) {
            if (!(ag instanceof VultureAgent)) continue;
            VultureAgent va = (VultureAgent) ag;
            if (va == designatedScout || va == secondaryScout || va.assignedDropShip != null) continue;
            if (va.unit == null || !va.unit.exists() || va.unit.getTransport() != null) continue;
            if (va.retreatingForRepair) continue;
            double d = anchorGoal != null ? va.unit.getPosition().getApproxDistance(anchorGoal) : 0.0;
            if (d < bestLeaderDist) {
                bestLeaderDist = d;
                packLeader = va;
            }
        }
        Position rallyPos = null;
        if (packLeader != null && packLeader != this) {
            rallyPos = packLeader.unit.getPosition();
        } else {
            rallyPos = packComplete ? getFrontStage(threatMap) : getHomeRepairPosition();
        }
        if (rallyPos != null && myPos.getApproxDistance(rallyPos) > 220) {
            atRallyAnchor = false;
            moveWithSafeScoutPath(threatMap, rallyPos);
        } else {
            atRallyAnchor = true;
        }
    }

    private void scoutAndMineBases(ThreatMap threatMap) {
        boolean scoutHasMines = unit.getSpiderMineCount() > 0 && getGs().getPlayer().hasResearched(TechType.Spider_Mines);
        List<BaseManager.Garrison> bases = getGs().baseManager == null
                ? java.util.Collections.emptyList()
                : getGs().baseManager.getScoutingBasesSorted()
                .stream()
                .filter(g -> !g.island
                        && Util.getGroundDistance(unit.getPosition(), g.tile.toPosition()) != Integer.MAX_VALUE
                        && (threatMap == null || threatMap.getStaticGroundThreatAtPos(g.tile.toPosition()) < 16.0)
                        && VultureTactics.isExpansionStaleForScout(
                                actualFrame - g.lastFrameVisible,
                                hasFriendlyMineNear(g.base.getCenter(), 250),
                                scoutHasMines))
                .collect(Collectors.toList());
        if (bases.isEmpty()) {
            // All expansions are freshly scouted or mined -> watch the enemy with the others until one is due
            Position stage = getFrontStage(threatMap);
            if (stage != null && unit.getDistance(stage) > 220) {
                moveWithSafeScoutPath(threatMap, stage);
            }
            return;
        }

        BaseManager.Garrison targetGarrison = bases.get(0);
        // Mine the middle of the depot site, so the enemy can only build farther from the minerals
        Position targetPos = targetGarrison.base.getCenter();

        boolean wantsMineHere = false;
        if (scoutHasMines) {
            Position ourMainPos = (getGs().mainCC != null && getGs().mainCC.first != null)
                    ? getGs().mainCC.first.getCenter()
                    : getGs().getPlayer().getStartLocation().toPosition();
            Position enemyMainPos = getGs().enemyMainBase != null ? getGs().enemyMainBase.getCenter() : null;
            int distToUs = ourMainPos != null ? Util.getGroundDistance(ourMainPos, targetPos) : Integer.MAX_VALUE;
            int distToEnemy = enemyMainPos != null ? Util.getGroundDistance(enemyMainPos, targetPos) : Integer.MAX_VALUE;
            double airDistToUs = ourMainPos != null ? ourMainPos.getApproxDistance(targetPos) : Double.MAX_VALUE;
            double airDistToEnemy = enemyMainPos != null ? enemyMainPos.getApproxDistance(targetPos) : Double.MAX_VALUE;
            boolean ownSideExpansion = isNearOurOwnBase(targetPos, 480)
                    || VultureTactics.shouldSkipMiningOwnExpansion(
                            distToUs, distToEnemy, isOwnNaturalOrPendingExpansion(targetGarrison), airDistToUs, airDistToEnemy);
            if (!ownSideExpansion && !hasFriendlyMineNear(targetPos, 250)) {
                Position buildableSpot = findNearbyBuildableMineTile(targetPos);
                if (buildableSpot != null) {
                    wantsMineHere = true;
                    if (unit.getDistance(targetPos) < 150) {
                        if (issueSpiderMine(buildableSpot)) {
                            targetGarrison.lastFrameVisible = getGs().frameCount;
                            return;
                        }
                        // Avoid infinite retry if mine placement fails on this tile
                        targetGarrison.lastFrameVisible = actualFrame;
                        wantsMineHere = false;
                    }
                }
            }
        }
        if (!wantsMineHere && getGs().getGame().isVisible(targetGarrison.tile)) {
            targetGarrison.lastFrameVisible = getGs().frameCount;
            if (bases.size() > 1) {
                targetGarrison = bases.get(1);
                targetPos = targetGarrison.tile.toPosition();
            } else {
                return;
            }
        }

        moveWithSafeScoutPath(threatMap, targetPos);
    }

    /**
     * Pure helper: holds an active Order.Patrol burst long enough (up to 8 frames while weapon
     * is ready/nearly ready) for the Vulture to turn and fire its patrol-shot instead of cancelling
     * into kiteSafe on frame+1.
     */
    public static boolean shouldHoldActivePatrolShot(
            boolean isPatrolOrder, int framesSincePatrol, int groundWeaponCooldown) {
        return isPatrolOrder && framesSincePatrol >= 0 && framesSincePatrol < 8 && groundWeaponCooldown <= 4;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof VultureAgent)) return false;
        VultureAgent vulture = (VultureAgent) o;
        return unit.equals(vulture.unit);
    }

    @Override
    public int hashCode() {
        return Objects.hash(unit.getID());
    }

    @Override
    public int compareTo(Unit v1) {
        return this.unit.getID() - v1.getID();
    }
}
