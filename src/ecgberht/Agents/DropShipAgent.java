package ecgberht.Agents;

import ecgberht.Util.ThreatMap;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import bwapi.Bullet;
import bwapi.BulletType;
import bwapi.Game;
import bwapi.Order;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class DropShipAgent extends Agent implements Comparable<Unit> {

    private static final int PATH_RECALC_FRAMES = 18;
    private static final double REPAIR_RADIUS_PX = 450.0; // SCVs repair Dropships only this close to a CC
    private static final int LANDING_SEARCH_TILES = 14;
    private static final double SAFE_LANDING_RADIUS_PX = 640.0;
    private static final int NEAR_WORKERS_LANDING_FRAMES = 24 * 6;
    private static final int MAX_APPROACH_FRAMES = 24 * 20;
    private static final int CREW_DANGER_PX = 640; // Dragoons need about 4 s to have the crew in range

    public enum Role {
        ISLAND_EXPANSION,
        VULTURE_HARASS
    }

    public Unit unit;
    public Role role = Role.ISLAND_EXPANSION;
    Status status = Status.IDLE;
    private Set<Unit> airAttackers = new TreeSet<>();
    private Set<Unit> cargoLoaded = new TreeSet<>();
    private Set<Unit> cargoWanted = new TreeSet<>();
    private Position target;
    private Unit pickingUp;
    private int pickupStartFrame = -1;
    private int dropStartFrame = -1;
    private int lastUnloadOrderFrame = -1000;
    private int unloadAttempts = 0;
    private boolean landedSinceOrder = false;
    private ThreatMap.SafePathResult cachedPath = null;
    private Position cachedGoal = null;
    private int lastPathFrame = -100;
    private List<Position> edgeWaypoints = new ArrayList<>();
    private int edgeWaypointIdx = 0;
    private Position edgeRouteGoal = null;
    private final Deque<int[]> recentHp = new ArrayDeque<>(); // {frame, hp}
    private boolean emergencyUnload = false;
    private Position raidPoint = null; // enemy mineral line of the current Vulture drop
    private Position raidGoal = null; // closest ground to raidPoint outside static defense range
    private final List<Position> triedRaidPoints = new ArrayList<>();
    private final Set<Unit> crew = new TreeSet<>(); // landed Vultures that the ship picks up again
    private int landedFrame = -1;
    private int landedHp = 0;
    private int lastCrewCheckFrame = -1;
    private int approachStartFrame = -1;
    private int lastLandingSearchFrame = -100;

    public DropShipAgent(Unit unit) {
        super(unit);
        this.unit = unit;
    }

    public String statusToString() {
        switch (status) {
            case PICKING:
                return "PICKING";
            case MOVING:
                return "MOVING";
            case DROP:
                return "DROP";
            case GUARD:
                return "GUARD";
            case RETREAT:
                return "RETREAT";
            case IDLE:
                return "IDLE";
        }
        return "None";
    }

    public void setCargo(Set<Unit> cargo) {
        releaseWantedVultures();
        this.role = Role.ISLAND_EXPANSION;
        this.crew.clear();
        this.cargoWanted = new TreeSet<>(cargo);
        this.pickupStartFrame = getGs().frameCount;
        this.pickingUp = null;
        for (Unit u : this.cargoWanted) {
            if (u.getType().isWorker() && (u.isCarryingMinerals() || u.isCarryingGas())) {
                u.returnCargo(false);
                u.rightClick(unit, true);
            } else u.rightClick(unit, false);
        }
    }

    public void assignVultureDrop(Set<VultureAgent> vultures, Position dropTarget) {
        releaseWantedVultures();
        this.role = Role.VULTURE_HARASS;
        this.cargoWanted = new TreeSet<>();
        this.cargoLoaded.clear();
        this.pickingUp = null;
        this.target = dropTarget;
        this.raidPoint = dropTarget;
        this.triedRaidPoints.clear();
        this.crew.clear();
        this.raidGoal = null;
        this.approachStartFrame = -1;
        this.pickupStartFrame = getGs().frameCount;
        this.cachedPath = null;
        this.cachedGoal = null;
        clearEdgeRoute();
        for (VultureAgent va : vultures) {
            if (va == null || va.unit == null || !va.unit.exists()) continue;
            va.assignedDropShip = this;
            this.cargoWanted.add(va.unit);
            va.unit.rightClick(unit, false);
        }
        if (!this.cargoWanted.isEmpty()) {
            this.status = Status.PICKING;
        }
    }

    public void setTarget(Position target) {
        this.target = target;
        this.cachedPath = null;
        this.cachedGoal = null;
        clearEdgeRoute();
    }

    private void clearEdgeRoute() {
        edgeWaypoints.clear();
        edgeWaypointIdx = 0;
        edgeRouteGoal = null;
    }

    /** Damaged Dropships stay home for repairs before any island or Vulture mission. */
    public boolean isReadyForMission() {
        return unit.exists() && status == Status.IDLE && unit.getLoadedUnits().isEmpty()
                && unit.getHitPoints() >= VultureDropTactics.MIN_HEALTHY_LAUNCH_HP;
    }

    public boolean isBusyWithVultureDrop() {
        return role == Role.VULTURE_HARASS
                && (status != Status.IDLE || !cargoWanted.isEmpty() || !cargoLoaded.isEmpty());
    }

    private void releaseWantedVultures() {
        for (Unit u : new HashSet<>(cargoWanted)) {
            releaseVultureControl(u);
        }
        for (Unit u : new HashSet<>(cargoLoaded)) {
            releaseVultureControl(u);
        }
    }

    private void releaseVultureControl(Unit u, boolean droppedAtEnemy) {
        if (u == null) return;
        Agent ag = getGs().mil.agents.get(u);
        if (ag instanceof VultureAgent) {
            VultureAgent va = (VultureAgent) ag;
            if (va.assignedDropShip == this) {
                if (droppedAtEnemy && target != null) {
                    va.onDroppedAtEnemyBase(raidGoal != null ? raidGoal : target, getGs().frameCount);
                } else {
                    va.assignedDropShip = null;
                }
            }
        }
    }

    private void releaseVultureControl(Unit u) {
        releaseVultureControl(u, false);
    }

    private void syncLoadedCargo() {
        // Track any cargo that entered this dropship automatically via rightClick
        Set<Unit> newlyLoaded = new HashSet<>();
        for (Unit u : cargoWanted) {
            if (u == null || !u.exists()) continue;
            Unit transport = u.getTransport();
            if (transport != null && transport.equals(unit)) {
                newlyLoaded.add(u);
            }
        }
        for (Unit u : newlyLoaded) {
            cargoLoaded.add(u);
            cargoWanted.remove(u);
            if (u.equals(pickingUp)) pickingUp = null;
        }
    }

    private void checkLoaded() {
        syncLoadedCargo();
        if (pickingUp == null) return;
        if (!pickingUp.exists()) {
            cargoWanted.remove(pickingUp);
            pickingUp = null;
            return;
        }
        Unit transport = pickingUp.getTransport();
        if (transport != null && transport.equals(unit)) {
            cargoLoaded.add(pickingUp);
            cargoWanted.remove(pickingUp);
            pickingUp = null;
        }
    }

    private void checkUnloaded(boolean droppedAtEnemy) {
        Set<Unit> unloaded = new HashSet<>();
        for (Unit u : cargoLoaded) {
            if (u == null || !u.exists() || u.getTransport() == null) {
                unloaded.add(u);
            }
        }
        if (!unloaded.isEmpty()) {
            landedSinceOrder = true;
            dropStartFrame = actualFrame; // units leave one by one, so the time limit is for each of them
        }
        for (Unit u : unloaded) {
            cargoLoaded.remove(u);
            releaseVultureControl(u, droppedAtEnemy);
            if (droppedAtEnemy && u != null) crew.add(u);
        }
    }

    private void checkUnloaded() {
        checkUnloaded(false);
    }

    @Override
    public boolean runAgent() {
        try {
            if (!unit.exists() || unitInfo == null) {
                releaseWantedVultures();
                return true;
            }
            cargoWanted.removeIf(u -> u == null || !u.exists());
            cargoLoaded.removeIf(u -> u == null || !u.exists());
            if (pickingUp != null && !pickingUp.exists()) pickingUp = null;
            crew.removeIf(u -> !u.exists());
            actualFrame = getGs().frameCount;
            frameLastOrder = unit.getLastCommandFrame();
            if (actualFrame == frameLastOrder) return false;
            airAttackers.clear();
            if (status == Status.PICKING) {
                syncLoadedCargo();
            } else if (status == Status.DROP) {
                checkUnloaded(role == Role.VULTURE_HARASS);
            } else if (status == Status.MOVING && role == Role.VULTURE_HARASS) {
                checkUnloaded(false); // the last unload can finish after a redirect to another base
            }

            // Mid-flight / drop survival abort for Vulture drops under heavy predictive AA or Psionic Storm (+16f)
            ThreatMap threatMap = getGs().threatMap;
            Position myPos = unit.getPosition();
            if (handleEmergencyUnload(myPos)) return false;
            if (getGs().getGame() != null && myPos != null) {
                for (Bullet b : getGs().bullets) {
                    if (b == null || !b.exists()
                            || b.getType() != BulletType.Psionic_Storm) {
                        continue;
                    }
                    Position bp = b.getPosition();
                    if (bp != null && ThreatMap.isPredictiveStormHazard(
                            myPos.getX(), myPos.getY(), unit.getVelocityX(), unit.getVelocityY(),
                            bp.getX(), bp.getY(), 108.0)) {
                        Position home = getGs().getNearestCC(myPos, false);
                        if (home == null) home = getGs().getPlayer().getStartLocation().toPosition();
                        int[] esc = ThreatMap.computeCornerSafeRetreatPos(
                                myPos.getX(), myPos.getY(), bp.getX(), bp.getY(),
                                home.getX(), home.getY(),
                                getGs().getGame().mapWidth() * 32,
                                getGs().getGame().mapHeight() * 32,
                                144.0);
                        UtilMicro.move(unit, Util.cropPosition(new Position(esc[0], esc[1])));
                        return false;
                    }
                }
            }
            if (role == Role.VULTURE_HARASS && (status == Status.MOVING || status == Status.DROP)) {
                double airThreat = threatMap != null
                        ? threatMap.getPredictiveAirThreat(myPos, unit.getVelocityX(), unit.getVelocityY(), false)
                        : 0.0;
                boolean hovering = status == Status.MOVING && approachStartFrame >= 0
                        && actualFrame - approachStartFrame > MAX_APPROACH_FRAMES;
                if (VultureDropTactics.shouldAbortDrop(unit.getHitPoints(), airThreat, !cargoLoaded.isEmpty())
                        || (hovering && !redirectToNextEnemyBase())) {
                    // Release any unboarded cargo and immediately redirect home so we never unload into AA fire
                    for (Unit u : new HashSet<>(cargoWanted)) releaseVultureControl(u);
                    cargoWanted.clear();
                    Position home = getGs().getNearestCC(myUnit.getPosition(), false);
                    Position homeAnchor = home != null ? home : getGs().getPlayer().getStartLocation().toPosition();
                    target = findWalkableUnloadPosition(homeAnchor, 0);
                    cachedPath = null;
                    cachedGoal = null;
                    clearEdgeRoute();
                    dropStartFrame = -1;
                    unloadAttempts = 0;
                    status = Status.RETREAT;
                }
            }

            status = getNewStatus();
            switch (status) {
                case PICKING:
                    picking();
                    break;
                case MOVING:
                    moving(threatMap);
                    break;
                case DROP:
                    drop();
                    break;
                case GUARD:
                    guard(threatMap);
                    break;
                case RETREAT:
                    retreat(threatMap);
                    break;
                case IDLE:
                    idle();
                    break;
            }
            return false;
        } catch (Exception e) {
            System.err.println("Exception DropShipAgent");
            e.printStackTrace();
        }
        return false;
    }

    private void drop() {
        if (target == null) return;
        checkUnloaded(role == Role.VULTURE_HARASS);
        if (!hasAnyLoadedCargo()) return;
        issueSafeUnload(target);
    }

    /** Stays close to the landed Vultures, so the pickup is short, but out of the range of anti-air. */
    private void guard(ThreatMap threatMap) {
        if (threatMap == null) return;
        Position goal = crewCenter();
        if (threatMap.getAirThreatAtPos(goal) > 0.0) goal = target;
        if (threatMap.getAirThreatAtPos(goal) > 0.0) goal = homeAnchor();
        navigateSafelyWithThreatMap(threatMap, goal);
    }

    private Position crewCenter() {
        return new Position((int) crew.stream().mapToInt(u -> u.getPosition().getX()).average().orElse(0),
                (int) crew.stream().mapToInt(u -> u.getPosition().getY()).average().orElse(0));
    }

    private boolean shouldPickUpCrew() {
        Set<ecgberht.UnitInfo> landed = crew.stream().map(u -> getGs().unitStorage.getAllyUnits().get(u))
                .filter(Objects::nonNull).collect(Collectors.toCollection(TreeSet::new));
        Set<ecgberht.UnitInfo> defenders = getGs().unitStorage.getEnemyUnitsWithValidPosition().stream()
                .filter(e -> Util.isGroundAttacker(e.unitType) && !e.unitType.isWorker() && !e.unitType.isBuilding())
                .filter(e -> crew.stream().anyMatch(u -> u.getPosition().getApproxDistance(e.lastPosition) <= CREW_DANGER_PX))
                .collect(Collectors.toCollection(TreeSet::new));
        boolean losesFight = !defenders.isEmpty() && getGs().sim.loses(landed, defenders, null);
        int workers = getGs().countKnownEnemyWorkersNear(crewCenter(), VultureDropTactics.BASE_RAID_POINT_RADIUS_PX);
        return VultureDropTactics.shouldPickUpCrew(losesFight, crewHp(), landedHp, workers, actualFrame - landedFrame);
    }

    private int crewHp() {
        return crew.stream().mapToInt(Unit::getHitPoints).sum();
    }

    /** Takes the crew to the next weak base, or home when there is none or few of them are left. */
    private void pickUpCrew() {
        triedRaidPoints.clear();
        boolean mayGoOn = crew.size() >= 2 && unit.getHitPoints() >= VultureDropTactics.MIN_HEALTHY_LAUNCH_HP;
        for (Unit u : crew) {
            Agent ag = getGs().mil.agents.get(u);
            if (ag instanceof VultureAgent) ((VultureAgent) ag).boardAgain(this);
        }
        cargoWanted = new TreeSet<>(crew);
        crew.clear();
        pickingUp = null;
        pickupStartFrame = actualFrame;
        if (!mayGoOn || !redirectToNextEnemyBase()) setTarget(null);
    }

    private boolean hasAnyLoadedCargo() {
        return !cargoLoaded.isEmpty() || !unit.getLoadedUnits().isEmpty();
    }

    private void issueSafeUnload(Position anchor) {
        if (anchor == null) anchor = unit.getPosition();
        boolean unloading = unit.getOrder() == Order.MoveUnload || unit.getOrder() == Order.Unload;
        if (!VultureDropTactics.shouldIssueUnloadCommand(
                hasAnyLoadedCargo(), unloading, actualFrame, lastUnloadOrderFrame, unit.getLastCommandFrame())) {
            return;
        }
        bwem.Area requiredArea = (role == Role.ISLAND_EXPANSION && status == Status.DROP && getGs().chosenIsland != null)
                ? getGs().chosenIsland.getArea()
                : null;
        if (landedSinceOrder && unloadAttempts > 0) unloadAttempts--; // the last place works
        Position unloadPos = findWalkableUnloadPosition(anchor, unloadAttempts, requiredArea);
        unloadAttempts++;
        landedSinceOrder = false;
        lastUnloadOrderFrame = actualFrame;
        if (unloadPos != null) {
            unit.unloadAll(unloadPos);
        } else {
            unit.unloadAll(unit.getPosition());
        }
    }

    /**
     * Finds a walkable tile around {@code anchor} that is not covered by any building or resource,
     * rotating rings/angles by {@code attempt} so retries shift to open ground instead of looping
     * MoveUnload on top of a Command Center or crowded mineral patch.
     */
    public Position findWalkableUnloadPosition(Position anchor, int attempt) {
        return findWalkableUnloadPosition(anchor, attempt, null);
    }

    public Position findWalkableUnloadPosition(Position anchor, int attempt, bwem.Area requiredArea) {
        return findWalkablePosition(anchor, attempt, requiredArea, role == Role.VULTURE_HARASS);
    }

    static Position findWalkablePosition(Position anchor, int attempt, bwem.Area requiredArea, boolean avoidGroundThreat) {
        if (anchor == null) return null;
        Game bwMap = getGs().getGame();
        bwem.BWEM bwem = getGs().bwem;
        TilePosition baseTile = anchor.toTilePosition();
        if (attempt == 0 && isClearUnloadPosition(bwMap, anchor)
                && matchesRequiredArea(bwMap, bwem, baseTile, requiredArea)) {
            return anchor;
        }
        int[] radii = {2, 3, 4, 5, 6};
        int[][] dirs = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        int startDir = Math.abs(attempt) % dirs.length;
        int startRadiusIdx = (Math.abs(attempt) / dirs.length) % radii.length;
        Position walkableFallback = null;
        for (int rStep = 0; rStep < radii.length; rStep++) {
            int r = radii[(startRadiusIdx + rStep) % radii.length];
            for (int dStep = 0; dStep < dirs.length; dStep++) {
                int[] d = dirs[(startDir + dStep) % dirs.length];
                TilePosition tp = new TilePosition(baseTile.getX() + d[0] * r, baseTile.getY() + d[1] * r);
                Position center = new Position(tp.getX() * 32 + 16, tp.getY() * 32 + 16);
                if (!matchesRequiredArea(bwMap, bwem, tp, requiredArea)) continue;
                if (avoidGroundThreat && getGs().threatMap != null
                        && getGs().threatMap.getStaticGroundThreatAtPos(center) > 0.0) continue;
                if (!isClearUnloadPosition(bwMap, center)) continue;
                if (bwMap.isBuildable(tp, true)) {
                    return center;
                }
                if (walkableFallback == null) {
                    walkableFallback = center;
                }
            }
        }
        return walkableFallback != null ? walkableFallback : anchor;
    }

    private static boolean matchesRequiredArea(
            Game bwMap,
            bwem.BWEM bwem,
            TilePosition tp,
            bwem.Area requiredArea) {
        if (requiredArea == null) return true;
        if (bwMap == null || bwem == null || bwem.getMap() == null || tp == null || !tp.isValid(bwMap)) {
            return false;
        }
        return requiredArea.equals(bwem.getMap().getArea(tp));
    }

    /** Lands the cargo on the nearest clear ground when the Dropship is about to die, whatever its mission. */
    private boolean handleEmergencyUnload(Position myPos) {
        int hp = unit.getHitPoints();
        recentHp.addLast(new int[]{actualFrame, hp});
        while (recentHp.peekFirst()[0] < actualFrame - VultureDropTactics.DAMAGE_WINDOW_FRAMES) recentHp.removeFirst();
        if (emergencyUnload) {
            checkUnloaded(role == Role.VULTURE_HARASS && raidPoint != null
                    && myPos.getApproxDistance(raidPoint) <= SAFE_LANDING_RADIUS_PX);
        }
        if (!hasAnyLoadedCargo()) {
            if (emergencyUnload) {
                emergencyUnload = false;
                setTarget(null);
                status = Status.RETREAT;
            }
            return false;
        }
        boolean unloading = unit.getOrder() == Order.MoveUnload || unit.getOrder() == Order.Unload;
        if (emergencyUnload) {
            if (!VultureDropTactics.shouldIssueUnloadCommand(
                    true, unloading, actualFrame, lastUnloadOrderFrame, unit.getLastCommandFrame())) return true;
        } else if (!VultureDropTactics.shouldEmergencyUnload(
                hp, recentHp.peekFirst()[1] - hp, unit.getLoadedUnits().size())) {
            return false;
        }
        Position spot = findLandingZone(myPos);
        if (spot == null) return emergencyUnload = false;
        for (Unit u : new HashSet<>(cargoWanted)) releaseVultureControl(u);
        cargoWanted.clear();
        pickingUp = null;
        emergencyUnload = true;
        status = Status.DROP;
        setTarget(spot);
        lastUnloadOrderFrame = actualFrame;
        unit.unloadAll(spot);
        return true;
    }

    /** Tries another enemy base before going home, if the ship is healthy and a base with low threat is left. */
    private boolean redirectToNextEnemyBase() {
        if (raidPoint == null || unit.getHitPoints() < VultureDropTactics.MIN_HEALTHY_LAUNCH_HP) return false;
        triedRaidPoints.add(raidPoint);
        Position next = getGs().chooseBestVultureDropTarget(unit.getPosition(), triedRaidPoints);
        if (next == null) return false;
        redirectTo(next);
        return true;
    }

    private void redirectTo(Position next) {
        crew.clear(); // Vultures that landed at the old base raid it on their own
        raidPoint = next;
        raidGoal = null;
        approachStartFrame = -1;
        dropStartFrame = -1;
        unloadAttempts = 0;
        setTarget(next);
    }

    /** The enemy army moved since the pickup, so another base may now be the last one to get help. */
    private Status leaveForWeakestBase() {
        Position weakest = getGs().chooseBestVultureDropTarget(unit.getPosition(), triedRaidPoints);
        if (weakest != null && weakest.getApproxDistance(raidPoint) > VultureDropTactics.BASE_RAID_POINT_RADIUS_PX) {
            redirectTo(weakest);
        }
        return Status.MOVING;
    }

    private Position homeAnchor() {
        Position home = getGs().getNearestCC(unit.getPosition(), false);
        return home != null ? home : getGs().getPlayer().getStartLocation().toPosition();
    }

    /** Picks ground in the enemy base outside static defense range, so the ship never hovers around Cannons. */
    private void updateSafeLanding(ThreatMap threatMap) {
        if (raidPoint == null || threatMap == null) return;
        Position myPos = unit.getPosition();
        if (myPos.getApproxDistance(raidPoint) > SAFE_LANDING_RADIUS_PX) return;
        if (approachStartFrame < 0) approachStartFrame = actualFrame;
        if (actualFrame - lastLandingSearchFrame < 24) return;
        lastLandingSearchFrame = actualFrame;
        bwem.Area raidArea = getGs().bwem.getMap().getArea(raidPoint.toTilePosition());
        raidGoal = findLandingZone(raidPoint, raidPoint, raidArea, threatMap);
        if (raidGoal == null) {
            // No safe ground here: end the approach now, so the next frame picks another base or goes home
            approachStartFrame = actualFrame - MAX_APPROACH_FRAMES - 1;
            return;
        }
        // The ground nearest to the workers may be behind the Cannons, so after a while any safe ground will do
        boolean stuck = actualFrame - approachStartFrame > NEAR_WORKERS_LANDING_FRAMES;
        Position landing = stuck ? findLandingZone(raidPoint, myPos, raidArea, threatMap) : raidGoal;
        if (!landing.equals(target)) setTarget(landing);
    }

    private Position findLandingZone(Position anchor) {
        return findLandingZone(anchor, anchor, null, null);
    }

    /**
     * Clear ground around {@code center} that is closest to {@code from}, or null. With a {@code threatMap} it must be
     * outside static defense range, and ground under anti-air fire counts as farther away.
     */
    private Position findLandingZone(Position center, Position from, bwem.Area area, ThreatMap threatMap) {
        Game bwMap = getGs().getGame();
        TilePosition anchorTile = center.toTilePosition();
        List<Position> spots = new ArrayList<>();
        for (int dx = -LANDING_SEARCH_TILES; dx <= LANDING_SEARCH_TILES; dx++) {
            for (int dy = -LANDING_SEARCH_TILES; dy <= LANDING_SEARCH_TILES; dy++) {
                Position spot = new Position((anchorTile.getX() + dx) * 32 + 16, (anchorTile.getY() + dy) * 32 + 16);
                if (!spot.isValid(bwMap)) continue;
                if (threatMap != null && threatMap.getStaticGroundThreatAtPos(spot) > 0.0) continue;
                if (matchesRequiredArea(bwMap, getGs().bwem, spot.toTilePosition(), area)) spots.add(spot);
            }
        }
        spots.sort(Comparator.comparingDouble(spot -> from.getApproxDistance(spot)
                + (threatMap != null ? threatMap.getAirThreatAtPos(spot) * 16.0 : 0.0)));
        for (Position spot : spots) {
            if (isClearUnloadPosition(bwMap, spot)) return spot;
        }
        return null;
    }

    private static boolean isClearUnloadPosition(Game bwMap, Position pos) {
        if (pos == null || !pos.isValid(bwMap) || !bwMap.isWalkable(pos.toWalkPosition())) {
            return false;
        }
        int[][] corners = {{12, 12}, {-12, 12}, {12, -12}, {-12, -12}};
        for (int[] c : corners) {
            Position p = new Position(pos.getX() + c[0], pos.getY() + c[1]);
            if (!p.isValid(bwMap) || !bwMap.isWalkable(p.toWalkPosition())) {
                return false;
            }
        }
        for (ecgberht.UnitInfo u : getGs().unitStorage.getAllyUnits().values()) {
            if (u == null || u.unit == null || !u.unit.exists() || u.flying) continue;
            if (!u.unitType.isBuilding()) continue;
            if (overlapsBuilding(pos, u.position, u.unitType)) return false;
        }
        for (ecgberht.UnitInfo u : getGs().unitStorage.getEnemyUnits().values()) {
            if (u == null || u.lastPosition == null || !u.lastPositionValid || u.flying) continue;
            if (!u.unitType.isBuilding()) continue;
            if (overlapsBuilding(pos, u.lastPosition, u.unitType)) return false;
        }
        return true;
    }

    private static boolean overlapsBuilding(Position pos, Position bPos, UnitType bType) {
        if (pos == null || bPos == null || bType == null) return false;
        int halfW = (bType.tileWidth() * 32) / 2 + 16;
        int halfH = (bType.tileHeight() * 32) / 2 + 16;
        return Math.abs(pos.getX() - bPos.getX()) <= halfW && Math.abs(pos.getY() - bPos.getY()) <= halfH;
    }

    private void moving(ThreatMap threatMap) {
        if (target == null) return;
        if (role == Role.VULTURE_HARASS) updateSafeLanding(threatMap);
        if (threatMap != null) {
            navigateSafelyWithThreatMap(threatMap, target);
            return;
        }
        if (unit.getPosition().getApproxDistance(target) <= 180) {
            UtilMicro.moveExact(unit, target);
        } else {
            UtilMicro.move(unit, target);
        }
    }

    public static boolean shouldUsePerimeterRouteForDropship(Role role, double directAirThreat) {
        if (role == Role.VULTURE_HARASS) return true;
        return directAirThreat > 0.0;
    }

    private void navigateSafelyWithThreatMap(ThreatMap threatMap, Position goal) {
        Position myPos = unit.getPosition();
        if (myPos.getApproxDistance(goal) <= 180) {
            UtilMicro.moveExact(unit, goal);
            return;
        }
        double directAirThreat = threatMap.sampleRouteAirThreat(
                myPos, Collections.singletonList(new int[]{goal.getX(), goal.getY()}), false);
        Position legGoal;
        if (shouldUsePerimeterRouteForDropship(role, directAirThreat)) {
            if (edgeRouteGoal == null || edgeRouteGoal.getApproxDistance(goal) > 160 || edgeWaypoints.isEmpty()) {
                Game bwMap = getGs().getGame() != null ? getGs().getGame() : null;
                int mapWidthPx = bwMap != null ? bwMap.mapWidth() * 32 : threatMap.width * 32;
                int mapHeightPx = bwMap != null ? bwMap.mapHeight() * 32 : threatMap.height * 32;
                List<int[]> cwRoute = VultureDropTactics.computePerimeterRoute(
                        myPos.getX(), myPos.getY(), goal.getX(), goal.getY(), mapWidthPx, mapHeightPx, true);
                List<int[]> ccwRoute = VultureDropTactics.computePerimeterRoute(
                        myPos.getX(), myPos.getY(), goal.getX(), goal.getY(), mapWidthPx, mapHeightPx, false);
                double cwThreat = threatMap.sampleRouteAirThreat(myPos, cwRoute, false);
                double ccwThreat = threatMap.sampleRouteAirThreat(myPos, ccwRoute, false);
                List<int[]> chosen = VultureDropTactics.chooseSaferPerimeterRoute(
                        myPos.getX(), myPos.getY(), cwRoute, cwThreat, ccwRoute, ccwThreat);
                edgeWaypoints.clear();
                for (int[] wp : chosen) {
                    if (wp == null || wp.length < 2) continue;
                    Position pos = new Position(wp[0], wp[1]);
                    edgeWaypoints.add(bwMap != null ? Util.cropPosition(pos) : pos);
                }
                if (edgeWaypoints.isEmpty()) {
                    edgeWaypoints.add(goal);
                }
                edgeWaypointIdx = 0;
                edgeRouteGoal = goal;
                cachedPath = null;
                cachedGoal = null;
            }
            while (edgeWaypointIdx < edgeWaypoints.size() - 1
                    && myPos.getApproxDistance(edgeWaypoints.get(edgeWaypointIdx)) <= VultureDropTactics.PERIMETER_WP_REACHED_PX) {
                edgeWaypointIdx++;
            }
            legGoal = edgeWaypoints.get(edgeWaypointIdx);
        } else {
            clearEdgeRoute();
            legGoal = goal;
        }
        boolean goalChanged = cachedGoal == null || cachedGoal.getApproxDistance(legGoal) > 120;
        if (cachedPath == null || goalChanged || actualFrame - lastPathFrame >= PATH_RECALC_FRAMES) {
            TilePosition s = threatMap.toTile(myPos);
            TilePosition g = threatMap.toTile(legGoal);
            ThreatMap.SafePathResult path = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), true, false, 8.0, true);
            if (ThreatMap.shouldReplacePath(path, goalChanged, actualFrame - lastPathFrame)) {
                cachedPath = path;
                cachedGoal = legGoal;
                lastPathFrame = actualFrame;
            }
        }
        if (cachedPath != null && cachedPath.reachable) {
            Position wp = cachedPath.getLookaheadWaypoint(myPos, 7);
            if (wp != null && wp.getApproxDistance(myPos) > 48) {
                UtilMicro.move(unit, wp);
                return;
            }
        }
        Position steer = threatMap.computeSafeSteering(myPos, legGoal, true, false, 0.35, 160);
        UtilMicro.move(unit, steer != null ? steer : legGoal);
    }

    private void picking() {
        if (cargoWanted.isEmpty()) return;
        // Keep assigned Vultures moving to board the Dropship
        for (Unit u : cargoWanted) {
            if (u.exists()) {
                if (u.getTransport() == null && actualFrame - u.getLastCommandFrame() >= 8
                        && u.getOrder() != Order.EnterTransport) {
                    u.rightClick(unit, false);
                }
            }
        }
        if (pickingUp == null) {
            double distB = Double.MAX_VALUE;
            for (Unit u : cargoWanted) {
                if (!u.exists()) continue;
                double distA = Util.broodWarDistance(unit.getPosition(), u.getPosition());
                if (pickingUp == null || distA < distB) {
                    pickingUp = u;
                    distB = distA;
                }
            }
            if (pickingUp != null) {
                if (unit.getSpaceRemaining() < pickingUp.getType().spaceRequired()) {
                    releaseVultureControl(pickingUp);
                    cargoWanted.remove(pickingUp);
                    pickingUp = null;
                    return;
                }
                if (actualFrame - unit.getLastCommandFrame() >= 8) {
                    unit.load(pickingUp);
                }
            }
        } else {
            if (!pickingUp.exists()) {
                cargoWanted.remove(pickingUp);
                pickingUp = null;
                return;
            }
            if (unit.getOrderTarget() != null && unit.getOrderTarget().equals(pickingUp)) return;
            checkLoaded();
            if (pickingUp != null && cargoWanted.contains(pickingUp)
                    && unit.getOrder() != Order.PickupTransport
                    && actualFrame - unit.getLastCommandFrame() >= 8) {
                unit.load(pickingUp);
            }
        }
    }

    private void idle() {
        if (hasAnyLoadedCargo()) {
            checkUnloaded(false);
            if (!hasAnyLoadedCargo()) {
                unloadAttempts = 0;
                return;
            }
            Position home = getGs().getNearestCC(myUnit.getPosition(), false);
            Position anchor = home != null ? home : unit.getPosition();
            issueSafeUnload(anchor);
        } else {
            unloadAttempts = 0;
        }
    }

    protected void retreat(ThreatMap threatMap) {
        Position home = getGs().getNearestCC(myUnit.getPosition(), false);
        Position homeAnchor = home != null ? home : getGs().getPlayer().getStartLocation().toPosition();
        if (target == null || target.getApproxDistance(homeAnchor) > 320) {
            // Beside the CC, not on top of it: SCVs cannot reach a Dropship hovering over a building
            target = findWalkableUnloadPosition(homeAnchor, 0);
            clearEdgeRoute();
        }
        // Once close to home with cargo, unload cleanly instead of overwriting MoveUnload with Move!
        if (hasAnyLoadedCargo() && Util.broodWarDistance(unit.getPosition(), target) <= 160) {
            checkUnloaded(false);
            if (hasAnyLoadedCargo()) {
                issueSafeUnload(homeAnchor);
            }
            return;
        }
        if (threatMap != null) {
            navigateSafelyWithThreatMap(threatMap, target);
        } else if (unit.getPosition().getApproxDistance(target) <= 180) {
            UtilMicro.moveExact(unit, target);
        } else {
            UtilMicro.move(unit, target);
        }
    }

    private Status getNewStatus() {
        if (status == Status.IDLE) {
            if (!cargoWanted.isEmpty() && unit.getSpaceRemaining() > 0) return Status.PICKING;
            if (!cargoLoaded.isEmpty() && target != null) return Status.MOVING;
            Position home = getGs().getNearestCC(unit.getPosition(), false);
            if (home != null && !hasAnyLoadedCargo()
                    && unit.getHitPoints() < VultureDropTactics.MIN_HEALTHY_LAUNCH_HP
                    && unit.getPosition().getApproxDistance(home) > REPAIR_RADIUS_PX) {
                setTarget(null);
                return Status.RETREAT;
            }
        }
        if (status == Status.PICKING) {
            int elapsed = pickupStartFrame >= 0 ? (actualFrame - pickupStartFrame) : 0;
            if (role == Role.VULTURE_HARASS) {
                if (VultureDropTactics.shouldLaunchDrop(cargoLoaded.size(), cargoWanted.size(), elapsed) && target != null) {
                    for (Unit u : new HashSet<>(cargoWanted)) releaseVultureControl(u);
                    cargoWanted.clear();
                    pickingUp = null;
                    return leaveForWeakestBase();
                }
                if (elapsed > 24 * 16 || cargoWanted.isEmpty()
                        || unit.getHitPoints() <= VultureDropTactics.ABORT_LOW_HP_THRESHOLD) {
                    // The pickup stalled, too few are left for another raid, or the ship would die -> release all cleanly
                    releaseWantedVultures();
                    cargoWanted.clear();
                    pickingUp = null;
                    setTarget(null);
                    return Status.RETREAT;
                }
            } else if (role == Role.ISLAND_EXPANSION && elapsed > 24 * 25 && !hasAnyLoadedCargo()) {
                // Prevent permanent islandExpand deadlock if SCV cannot reach Dropship
                cargoWanted.clear();
                pickingUp = null;
                target = null;
                clearEdgeRoute();
                return Status.IDLE;
            }
            if (!cargoWanted.isEmpty() && unit.getSpaceRemaining() > 0) return Status.PICKING;
            else if (hasAnyLoadedCargo() && target != null) {
                return role == Role.VULTURE_HARASS ? leaveForWeakestBase() : Status.MOVING;
            }
        }
        if (status == Status.MOVING) {
            if (target == null) return Status.IDLE;
            if (role == Role.VULTURE_HARASS && !hasAnyLoadedCargo()) {
                setTarget(null);
                return Status.RETREAT;
            }
            int dropDist = role == Role.VULTURE_HARASS ? 144 : 200;
            if (Util.broodWarDistance(unit.getPosition(), target) < dropDist) {
                dropStartFrame = actualFrame;
                unloadAttempts = 0;
                return Status.DROP;
            }
            return Status.MOVING;
        }
        if (status == Status.DROP) {
            if (!hasAnyLoadedCargo()) {
                dropStartFrame = -1;
                unloadAttempts = 0;
                if (!crew.isEmpty()) {
                    landedFrame = actualFrame;
                    landedHp = crewHp();
                    return Status.GUARD;
                }
                setTarget(null);
                return Status.RETREAT;
            }
            int maxDropFrames = role == Role.ISLAND_EXPANSION ? 24 * 12 : 24 * 6;
            if (dropStartFrame >= 0 && actualFrame - dropStartFrame > maxDropFrames) {
                if (role == Role.VULTURE_HARASS && redirectToNextEnemyBase()) return Status.MOVING;
                // Drop timed out (e.g., over un-droppable terrain) -> abort safely home
                dropStartFrame = -1;
                unloadAttempts = 0;
                Position home = getGs().getNearestCC(myUnit.getPosition(), false);
                Position homeAnchor = home != null ? home : getGs().getPlayer().getStartLocation().toPosition();
                target = findWalkableUnloadPosition(homeAnchor, 0);
                cachedPath = null;
                cachedGoal = null;
                clearEdgeRoute();
                return Status.RETREAT;
            }
            return Status.DROP;
        }
        if (status == Status.GUARD) {
            if (crew.isEmpty() || unit.getHitPoints() <= VultureDropTactics.ABORT_LOW_HP_THRESHOLD) {
                crew.clear();
                setTarget(null);
                return Status.RETREAT;
            }
            if (actualFrame - lastCrewCheckFrame < 8) return Status.GUARD;
            lastCrewCheckFrame = actualFrame;
            if (!shouldPickUpCrew()) return Status.GUARD;
            pickUpCrew();
            return Status.PICKING;
        }
        if (status == Status.RETREAT) {
            if (target != null && Util.broodWarDistance(unit.getPosition(), target) <= 160) {
                checkUnloaded(false);
                if (hasAnyLoadedCargo()) {
                    return Status.RETREAT;
                }
                target = null;
                cachedPath = null;
                cachedGoal = null;
                clearEdgeRoute();
                unloadAttempts = 0;
                return Status.IDLE;
            }
            else return Status.RETREAT;
        }
        return Status.IDLE;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this.unit) return true;
        if (!(o instanceof DropShipAgent)) return false;
        DropShipAgent dropship = (DropShipAgent) o;
        return unit.equals(dropship.unit);
    }

    @Override
    public int hashCode() {
        return Objects.hash(unit.getID());
    }

    @Override
    public int compareTo(Unit v1) {
        return this.unit.getID() - v1.getID();
    }

    enum Status {PICKING, MOVING, DROP, GUARD, RETREAT, IDLE}
}
