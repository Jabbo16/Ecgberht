package ecgberht;

import bwapi.Position;
import bwapi.TechType;
import bwapi.TilePosition;
import bwapi.UnitType;
import bwem.Area;
import bwem.Base;
import bwem.ChokePoint;
import ecgberht.Util.TankMicro;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.Util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

/** An army with Tanks that does not win its attack waits outside the enemy natural instead of going home. */
public class Containment {

    static final int MIN_TANKS = 2;
    private static final int CHECK_FRAMES = 24;
    /** Tanks take about 3 s to unsiege and as long to siege again, so a new attack does not start at once. */
    static final int MIN_HOLD_FRAMES = 24 * 20;
    /** Close simulations change their winner, and one of them must not move the army. */
    private static final int LOST_CHECKS_TO_LEAVE = 3;
    /** Time for the rest of the army to reach the first squad. */
    private static final int LOST_LOCAL_CHECKS_TO_STOP = 8;
    /** BWAPI counts supply twice, so these are 190 and 160. */
    private static final int MAXED_SUPPLY = 380;
    private static final int MAXED_END_SUPPLY = 320;
    private static final int REINFORCEMENT_POWER = 6;
    /** Ranges count from the edges of the units, and we measure between centers. */
    private static final int EDGES_PX = 48;
    private static final int PLACE_MARGIN_PX = TankMicro.IDLE_SIEGE_MAX_DIST + EDGES_PX;
    private static final int DEFENDERS_RADIUS_PX = 960;
    private static final int RAID_RADIUS_PX = 640;
    private static final int CHASE_RADIUS_PX = 320;
    /** The army around the place, and the distance that groups units in a squad. */
    private static final int JOIN_RADIUS_PX = TankMicro.IDLE_SIEGE_MAX_DIST + TankMicro.SIEGE_MAX_RANGE;
    static final int ATTACK_START_PX = 480;

    private Position place;
    private Base watched;
    private Base sortie;
    /** Units that left the place to attack. Squads are rebuilt every frame, so they cannot remember it. */
    private Set<UnitInfo> attackers = new TreeSet<>();
    private int since;
    private int lastCheckFrame = -CHECK_FRAMES;
    private int lostChecks;
    private int lostLocalChecks;
    private boolean maxed;
    private Squad.Status order = Squad.Status.CONTAIN;
    /** {x, y, range} of their Cannons, Sunkens, Bunkers and sieged Tanks. */
    private List<int[]> fixedThreats = new ArrayList<>();

    /** All these squads get the same order, because an army that spreads out makes several squads. */
    void update() {
        if (!getGs().getPlayer().hasResearched(TechType.Tank_Siege_Mode)) return;
        fixedThreats = getGs().unitStorage.getEnemyUnitsWithValidPosition().stream()
                .filter(e -> !e.flying && isFixedThreat(e.unitType))
                .map(e -> new int[]{e.lastPosition.getX(), e.lastPosition.getY(),
                        Math.max((int) e.groundRange, ThreatMap.getDefaultGroundRangePx(e.unitType))})
                .collect(Collectors.toList());
        List<Squad> holders = getHolders();
        List<Squad> attacking = getSquads(this::isAttacking);
        attackers = getMembers(attacking);
        if (attacking.isEmpty()) sortie = null;
        if (sortie != null && !getThirdBases().contains(sortie)) {
            order = stopAttack(attacking);
            return;
        }
        if (!attacking.isEmpty()) order = Squad.Status.ATTACK;
        else order = place == null ? Squad.Status.REGROUP : Squad.Status.CONTAIN;
        int frame = getGs().frameCount;
        if (frame - lastCheckFrame < CHECK_FRAMES) return;
        lastCheckFrame = frame;
        maxed = isMaxed(maxed, getGs().getPlayer().supplyUsed());
        updatePlace(holders.isEmpty());
        if (!attacking.isEmpty()) checkAttack(attacking);
        else if (!holders.isEmpty()) checkHold(holders);
    }

    private void checkHold(List<Squad> holders) {
        lostChecks = losesOutside(holders) ? lostChecks + 1 : 0;
        boolean canHold = place != null && countTanks(holders) >= MIN_TANKS;
        boolean mayAttack = canHold && lostChecks == 0 && getGs().frameCount - since >= MIN_HOLD_FRAMES;
        order = nextStatus(canHold, lostChecks, mayAttack && (findsAttack(holders) || maxed));
        if (order != Squad.Status.ATTACK) return;
        attackers = getMembers(holders);
        lostLocalChecks = 0;
    }

    /** The first squad to arrive loses alone, so its own simulation only counts when nobody comes to help it. */
    private void checkAttack(List<Squad> attacking) {
        lostChecks = getGs().sim.loses(getAllies(attacking), getEnemies(attacking), null) ? lostChecks + 1 : 0;
        List<Squad> fighting = attacking.stream().filter(Squad::hasActiveSimEnemies).collect(Collectors.toList());
        boolean allLose = !fighting.isEmpty() && fighting.stream().allMatch(s -> s.squadSim.lose);
        lostLocalChecks = allLose ? lostLocalChecks + 1 : 0;
        if (stopsAttack(maxed, lostChecks, lostLocalChecks)) order = stopAttack(attacking);
    }

    static Squad.Status nextStatus(boolean canHold, int lostChecks, boolean winsAttack) {
        if (!canHold || lostChecks >= LOST_CHECKS_TO_LEAVE) return Squad.Status.REGROUP;
        return winsAttack ? Squad.Status.ATTACK : Squad.Status.CONTAIN;
    }

    static boolean stopsAttack(boolean maxed, int lostChecks, int lostLocalChecks) {
        return !maxed && (lostChecks >= LOST_CHECKS_TO_LEAVE || lostLocalChecks >= LOST_LOCAL_CHECKS_TO_STOP);
    }

    /** A maxed army cannot grow, so it attacks until it has lost enough to be worth training again. */
    static boolean isMaxed(boolean wasMaxed, int supplyUsed) {
        return supplyUsed >= (wasMaxed ? MAXED_END_SUPPLY : MAXED_SUPPLY);
    }

    private Squad.Status stopAttack(List<Squad> army) {
        sortie = null;
        startHold();
        return canWait(army, army) ? Squad.Status.CONTAIN : Squad.Status.REGROUP;
    }

    /** @return true when a squad that stops its attack stays outside instead of going home */
    boolean starts(Squad squad) {
        if (!attackers.isEmpty()) return false;
        List<Squad> army = getHolders();
        if (army.isEmpty()) startHold();
        army.add(squad);
        return canWait(army, Collections.singletonList(squad));
    }

    private void startHold() {
        since = getGs().frameCount;
        lostChecks = 0;
    }

    private boolean canWait(List<Squad> army, List<Squad> stopping) {
        return place != null && !getGs().mil.defense && countTanks(army) >= MIN_TANKS && !losesOutside(stopping);
    }

    /** @return true when the squad belongs to the army that left its place to attack */
    boolean isAttacking(Squad squad) {
        return (squad.status == Squad.Status.ATTACK || squad.status == Squad.Status.ADVANCE)
                && squad.members.stream().anyMatch(attackers::contains);
    }

    boolean isMaxed() {
        return maxed;
    }

    Squad.Status getOrder() {
        return order;
    }

    /** @return the enemy base in front of the army that waits, or null when none waits */
    Base getHeldBase() {
        return getHolders().isEmpty() ? null : watched;
    }

    Position getPlace() {
        return place;
    }

    /** @return the third base for the squads that left the place, the place for the others while an army waits, or null */
    Position getGoal(Squad squad) {
        if (isAttacking(squad)) return sortie == null ? null : sortie.getCenter();
        return getHolders().isEmpty() ? null : place;
    }

    /** @return true while an army waits at its place or attacks from there */
    boolean isArmyOut() {
        return !attackers.isEmpty() || !getHolders().isEmpty();
    }

    boolean isNearPlace(Position pos) {
        return place != null && pos.getApproxDistance(place) <= JOIN_RADIUS_PX;
    }

    /** Units that leave one by one die on the way to the army. */
    static boolean waitsForGroup(boolean armyIsOut, Squad.Status status, int squadPower) {
        return armyIsOut && status == Squad.Status.IDLE && squadPower < REINFORCEMENT_POWER;
    }

    boolean isUnderFixedThreat(Position pos) {
        return isCovered(pos.getX(), pos.getY(), fixedThreats, EDGES_PX);
    }

    /** The enemies that we can fight next to our Tanks without entering the range of their static defences. */
    Set<UnitInfo> getReachable(Set<UnitInfo> enemies, Position place) {
        return enemies.stream()
                .filter(e -> e.lastPosition != null && !isFixedThreat(e.unitType)
                        && e.lastPosition.getApproxDistance(place) <= TankMicro.SIEGE_MAX_RANGE
                        && !isCovered(e.lastPosition.getX(), e.lastPosition.getY(), fixedThreats, EDGES_PX))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    static boolean isFixedThreat(UnitType type) {
        return type == UnitType.Terran_Siege_Tank_Siege_Mode
                || Util.isStaticDefense(type) && ThreatMap.getGroundThreatWeight(type) > 0;
    }

    static boolean isCovered(int x, int y, List<int[]> threats, int margin) {
        return threats.stream().anyMatch(t -> Math.hypot(t[0] - x, t[1] - y) <= t[2] + margin);
    }

    /**
     * @param path tiles from the enemy to us
     * @return the tile closest to the enemy that we reach without crossing its ground, or null
     */
    static int[] choosePlace(List<int[]> path, Predicate<int[]> enemyGround, Predicate<int[]> hasRoom) {
        int[] chosen = null;
        for (int i = path.size() - 1; i >= 0; i--) {
            if (enemyGround.test(path.get(i))) break;
            if (hasRoom.test(path.get(i))) chosen = path.get(i);
        }
        return chosen;
    }

    private void updatePlace(boolean replace) {
        Base base = getGs().enemyNaturalBase != null ? getGs().enemyNaturalBase : getGs().enemyMainBase;
        ThreatMap threatMap = getGs().threatMap;
        if (base == null || threatMap == null) {
            place = null;
            return;
        }
        if (!replace && place != null && base.equals(watched) && !isUnderFixedThreat(place)) return;
        TilePosition from = threatMap.toTile(base.getCenter());
        TilePosition to = getGs().getPlayer().getStartLocation();
        ThreatMap.SafePathResult path = threatMap.findSafePath(from.getX(), from.getY(), to.getX(), to.getY(), false, false, 0.0);
        // Without searches left in this frame, the old place stays until the next check
        if (path == null) return;
        watched = base;
        int[] tile = !path.reachable ? null : choosePlace(path.tiles,
                t -> base.getArea().equals(getArea(t))
                        || isCovered(t[0] * 32 + 16, t[1] * 32 + 16, fixedThreats, PLACE_MARGIN_PX),
                this::hasRoom);
        place = tile == null ? null : new Position(tile[0] * 32 + 16, tile[1] * 32 + 16);
    }

    private static Area getArea(int[] tile) {
        return getGs().bwem.getMap().getArea(new TilePosition(tile[0], tile[1]));
    }

    /** Sieged Tanks would close a narrow choke to the rest of our army. */
    private boolean hasRoom(int[] tile) {
        Area area = getArea(tile);
        if (area == null || area.equals(getGs().naturalArea)) return false;
        if (getGs().CCs.keySet().stream().anyMatch(b -> area.equals(b.getArea()))) return false;
        Position pos = new Position(tile[0] * 32 + 16, tile[1] * 32 + 16);
        for (ChokePoint choke : area.getChokePoints()) {
            if (Util.getChokeWidth(choke) < 2 * TankMicro.IDLE_STOP_HOLD_DIST
                    && choke.getCenter().toPosition().getApproxDistance(pos) < TankMicro.IDLE_STOP_HOLD_DIST) return false;
        }
        return true;
    }

    private static List<Squad> getSquads(Predicate<Squad> filter) {
        return getGs().sqManager.squads.values().stream().filter(filter).collect(Collectors.toCollection(ArrayList::new));
    }

    private static List<Squad> getHolders() {
        return getSquads(s -> s.status == Squad.Status.CONTAIN && !s.isCornered());
    }

    private static Set<UnitInfo> getMembers(List<Squad> squads) {
        return squads.stream().flatMap(s -> s.members.stream()).collect(Collectors.toCollection(TreeSet::new));
    }

    private static long countTanks(List<Squad> squads) {
        return getMembers(squads).stream().filter(u -> Util.isSiegeTank(u.unitType)).count();
    }

    private static Set<UnitInfo> getAllies(List<Squad> squads) {
        return squads.stream().flatMap(s -> s.squadSim.allies.stream()).collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<UnitInfo> getEnemies(List<Squad> squads) {
        return squads.stream().flatMap(s -> s.squadSim.enemies.stream()).collect(Collectors.toCollection(TreeSet::new));
    }

    private static boolean losesOutside(List<Squad> squads) {
        Set<UnitInfo> enemies = getEnemies(squads);
        enemies.removeIf(e -> isFixedThreat(e.unitType));
        return getGs().sim.losesWaiting(getAllies(squads), enemies);
    }

    private List<Base> getThirdBases() {
        List<Base> bases = getGs().getConfirmedEnemyBases(true);
        bases.remove(getGs().enemyMainBase);
        bases.remove(getGs().enemyNaturalBase);
        return bases;
    }

    private boolean findsAttack(List<Squad> holders) {
        Set<UnitInfo> army = getAllies(holders);
        Base third = getThirdBases().stream().filter(b -> hasFreeWay(b.getCenter()))
                .min(Comparator.comparingInt(b -> Util.getGroundDistance(place, b.getCenter()))).orElse(null);
        if (third != null && winsAt(army, third.getCenter(), getDefenders(third.getCenter()))) {
            sortie = third;
            return true;
        }
        Set<UnitInfo> defenders = getEnemies(holders);
        defenders.addAll(getDefenders(watched.getCenter()));
        Position target = Util.chooseAttackPosition(place, false, holders.stream().anyMatch(Squad::canShootUp), false, null);
        if (target != null) defenders.addAll(getDefenders(target));
        return winsAt(army, watched.getCenter(), defenders);
    }

    /** The way to the third base may pass in front of the natural. */
    private boolean hasFreeWay(Position goal) {
        List<int[]> threatsOnTheWay = fixedThreats.stream()
                .filter(t -> goal.getApproxDistance(new Position(t[0], t[1])) > DEFENDERS_RADIUS_PX)
                .collect(Collectors.toList());
        for (ChokePoint choke : getGs().bwem.getMap().getPath(place, goal)) {
            Position center = choke.getCenter().toPosition();
            if (isCovered(center.getX(), center.getY(), threatsOnTheWay, EDGES_PX)) return false;
        }
        return true;
    }

    /** @return true when the enemy is with a drop away from the goal, and would have to come back to defend it */
    static boolean isBusy(Position enemy, Position goal, List<Position> raiders) {
        return raiders.stream().anyMatch(r -> r.getApproxDistance(goal) > RAID_RADIUS_PX
                && enemy.getApproxDistance(r) <= CHASE_RADIUS_PX);
    }

    static Set<UnitInfo> getDefenders(Position goal) {
        List<Position> raiders = getGs().getDropRaiders(0);
        return getGs().unitStorage.getEnemyUnitsWithValidPosition().stream()
                .filter(e -> !e.unitType.isWorker() && e.lastPosition.getApproxDistance(goal) <= DEFENDERS_RADIUS_PX)
                .filter(e -> isFixedThreat(e.unitType) || !isBusy(e.lastPosition, goal, raiders))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static boolean winsAt(Set<UnitInfo> army, Position goal, Set<UnitInfo> defenders) {
        return !getGs().sim.loses(army, defenders, getShift(army, goal));
    }

    static Position getShift(Set<UnitInfo> army, Position goal) {
        double x = army.stream().mapToInt(u -> u.lastPosition.getX()).average().orElse(goal.getX());
        double y = army.stream().mapToInt(u -> u.lastPosition.getY()).average().orElse(goal.getY());
        int[] shift = shiftNextTo(x, y, goal.getX(), goal.getY());
        return new Position(shift[0], shift[1]);
    }

    /** The simulation lasts 25 s, so an army that still has to cross the map would not fight in it. */
    static int[] shiftNextTo(double x, double y, double goalX, double goalY) {
        double dx = goalX - x;
        double dy = goalY - y;
        double share = Math.max(0, 1 - ATTACK_START_PX / Math.max(1, Math.hypot(dx, dy)));
        return new int[]{(int) (dx * share), (int) (dy * share)};
    }
}
