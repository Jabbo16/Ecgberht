package ecgberht;

import bwapi.Position;
import bwapi.TechType;
import bwapi.UnitType;
import ecgberht.Util.TankMicro;
import ecgberht.Util.Util;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

/** While sieged Tanks close our bases in, ours stay sieged out of their range until the whole army wins. */
class SiegeLine {

    private static final int MIN_BLOCKERS = 2;
    private static final int BLOCK_RADIUS_PX = 1100;
    private static final int CHECK_FRAMES = 24;
    /** Close simulations change their winner, and one of them must not move the army. */
    static final int CHECKS_TO_CHANGE = 3;
    /** Their Tanks unsiege to come closer. */
    private static final int MEMORY_FRAMES = 24 * 20;

    private final Containment containment;
    private List<UnitInfo> blockers = Collections.emptyList();
    private int lastBlockedFrame = -MEMORY_FRAMES;
    private int lastCheckFrame = -CHECK_FRAMES;
    private int changeChecks;
    private boolean attacking;

    SiegeLine(Containment containment) {
        this.containment = containment;
    }

    void update() {
        if (!getGs().getPlayer().hasResearched(TechType.Tank_Siege_Mode)) return;
        int frame = getGs().frameCount;
        List<UnitInfo> tanks = getGs().unitStorage.getEnemyUnitsWithValidPosition().stream()
                .filter(e -> Util.isSiegeTank(e.unitType) && isNearBase(e.lastPosition)).collect(Collectors.toList());
        List<UnitInfo> sieged = tanks.stream()
                .filter(e -> e.unitType == UnitType.Terran_Siege_Tank_Siege_Mode).collect(Collectors.toList());
        if (sieged.size() >= MIN_BLOCKERS) lastBlockedFrame = frame;
        if (frame - lastBlockedFrame >= MEMORY_FRAMES) {
            blockers = Collections.emptyList();
            attacking = false;
            changeChecks = 0;
            return;
        }
        blockers = sieged.isEmpty() ? tanks : sieged;
        if (!blockers.isEmpty() && frame - lastCheckFrame >= CHECK_FRAMES) {
            lastCheckFrame = frame;
            check(containment.isMaxed() || winsAttack());
        }
    }

    void check(boolean wins) {
        changeChecks = wins == attacking ? 0 : changeChecks + 1;
        if (changeChecks < CHECKS_TO_CHANGE) return;
        attacking = wins;
        changeChecks = 0;
    }

    boolean isAttacking() {
        return attacking;
    }

    private boolean winsAttack() {
        Set<UnitInfo> army = getGs().sqManager.squads.values().stream().filter(this::isClosedIn).flatMap(s -> s.members.stream())
                .filter(u -> !u.flying).collect(Collectors.toCollection(TreeSet::new));
        if (army.isEmpty()) return false;
        Position middle = getMiddle();
        Set<UnitInfo> defenders = Containment.getDefenders(middle);
        defenders.addAll(blockers);
        Position shift = Containment.getShift(army, middle);
        // To turn back costs Tanks too, so a started attack goes on with a small advantage
        return attacking ? !getGs().sim.loses(army, defenders, shift) : getGs().sim.winsClearly(army, defenders, shift);
    }

    private boolean isClosedIn(Squad squad) {
        Position center = squad.getSquadCenter();
        if (blockers.isEmpty() || center == null) return false;
        // An attack leaves our bases behind
        return isNearBase(center) || attacking && blockers.stream().anyMatch(b -> b.lastPosition.getDistance(center) <= BLOCK_RADIUS_PX);
    }

    /** @return true when the squad waits behind our Tanks */
    boolean isHeldBy(Squad squad) {
        return !attacking && isClosedIn(squad);
    }

    /** @return where the squad attacks together with all the others, or null */
    Position getTarget(Squad squad) {
        return attacking && isClosedIn(squad) ? getMiddle() : null;
    }

    /** @return the distance to the closest Tank that closes us in, or -1 when this Tank has another task */
    int getDistance(UnitInfo tank, Squad squad) {
        if (!isHeldBy(squad) || squad.status == Squad.Status.CONTAIN || containment.isAttacking(squad)) return -1;
        boolean defendsElsewhere = squad.status == Squad.Status.DEFENSE && !tank.unit.isSieged()
                && squad.attack != null && !containment.isUnderFixedThreat(squad.attack);
        return defendsElsewhere ? -1 : tank.getDistance(getClosest(tank));
    }

    /** @return the closest Tank of the enemy, or home for the Tanks that it reaches */
    Position getGoal(UnitInfo tank, int distance) {
        if (distance > TankMicro.LINE_MIN_DIST) return getClosest(tank).lastPosition;
        Position home = getGs().getNearestCC(tank.position, false);
        return home == null || containment.isUnderFixedThreat(home) ? getGs().getPlayer().getStartLocation().toPosition() : home;
    }

    private UnitInfo getClosest(UnitInfo tank) {
        return Collections.min(blockers, Comparator.comparingInt(tank::getDistance));
    }

    private static boolean isNearBase(Position pos) {
        return getGs().CCs.values().stream().anyMatch(cc -> cc.getDistance(pos) <= BLOCK_RADIUS_PX);
    }

    /** @return the Tank closest to the middle, because the middle of 2 groups may be our own base */
    private Position getMiddle() {
        double x = blockers.stream().mapToInt(u -> u.lastPosition.getX()).average().orElse(0);
        double y = blockers.stream().mapToInt(u -> u.lastPosition.getY()).average().orElse(0);
        return Collections.min(blockers, Comparator.comparingDouble(
                u -> Math.hypot(u.lastPosition.getX() - x, u.lastPosition.getY() - y))).lastPosition;
    }
}
