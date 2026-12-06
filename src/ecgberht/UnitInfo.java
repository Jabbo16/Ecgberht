package ecgberht;

import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import org.openbw.bwapi4j.Player;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.WalkPosition;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.*;

import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import static ecgberht.Ecgberht.getGs;

public class UnitInfo implements Comparable<UnitInfo> {

    private static final int PROTOSSSHIELDREGEN = 7;
    private static final int ZERGREGEN = 4;
    public double groundRange = 0.0;
    public double airRange = 0.0;
    public double speed = 0.0;
    public int lastAttackFrame = 0;
    public int lastVisibleFrame = 0;
    public int shields = 0;
    public int health = 0;
    private int lastSeenShields = 0;
    private int lastSeenHealth = 0;
    public double percentHealth = 0.0;
    public double percentShield = 0.0;
    public int energy = 0;
    public Set<UnitInfo> attackers = new TreeSet<>();
    public boolean burrowed = false;
    public boolean flying = false;
    public boolean visible = false;
    public boolean completed = false;
    public Player player = null;
    public PlayerUnit unit;
    public UnitType unitType = UnitType.None;
    public Position position = null;
    public TilePosition tileposition = null;
    public WalkPosition walkposition = null;
    public Position lastPosition = null;
    public TilePosition lastTileposition = null;
    public WalkPosition lastWalkposition = null;
    public Unit target = null;
    public Order currentOrder;

    public UnitInfo(PlayerUnit u) {
        unit = u;
        position = u.getPosition();
        lastPosition = position;
        tileposition = u.getTilePosition();
        lastTileposition = tileposition;
        unitType = u.getType();
    }

    // Credits to N00byEdge
    public static int computeExpectedHealth(boolean regeneratesHp, int maxHp, int baseHealth, int elapsedFrames) {
        if (regeneratesHp && elapsedFrames > 0)
            return Math.min(((elapsedFrames * ZERGREGEN) >> 8) + baseHealth, maxHp);
        return baseHealth;
    }

    public static int computeExpectedShields(boolean hasProtossShields, int maxShields, int baseShields, int elapsedFrames) {
        if (hasProtossShields && elapsedFrames > 0)
            return Math.min(((elapsedFrames * PROTOSSSHIELDREGEN) >> 8) + baseShields, maxShields);
        return baseShields;
    }

    private int expectedHealth() {
        return computeExpectedHealth(
                unitType.getRace() == Race.Zerg && unitType.regeneratesHP(),
                unitType.maxHitPoints(),
                lastSeenHealth,
                Math.max(0, getGs().frameCount - lastVisibleFrame));
    }

    private int expectedShields() {
        return computeExpectedShields(
                unitType.getRace() == Race.Protoss,
                unitType.maxShields(),
                lastSeenShields,
                Math.max(0, getGs().frameCount - lastVisibleFrame));
    }

    // TODO completion frames
    void update() {
        player = unit.getPlayer();
        unitType = unit.getType();
        visible = unit.isVisible();
        position = visible ? unit.getPosition() : position;
        currentOrder = visible ? unit.getOrder() : currentOrder;
        completed = !completed && visible ? unit.isCompleted() : completed;
        tileposition = visible ? unit.getTilePosition() : tileposition;
        if (visible) {
            if (!unitType.isBuilding()) walkposition = new Position(unit.getLeft(), unit.getTop()).toWalkPosition();
            else walkposition = tileposition.toWalkPosition();
            lastPosition = position;
            lastTileposition = tileposition;
            lastWalkposition = walkposition;
            lastVisibleFrame = getGs().frameCount;
            if (unit.isStartingAttack()) lastAttackFrame = getGs().frameCount;
            lastSeenHealth = unit.getHitPoints();
            lastSeenShields = unit.getShields();
            health = lastSeenHealth;
            shields = lastSeenShields;
            if (unit instanceof SpellCaster) energy = ((SpellCaster) unit).getEnergy();
            if (unit instanceof Burrowable) burrowed = ((Burrowable) unit).isBurrowed();
            flying = unit.isFlying();
            target = unit instanceof Attacker ? ((Attacker) unit).getTargetUnit() : unit.getOrderTarget();
        } else {
            health = expectedHealth();
            shields = expectedShields();
            target = null;
        }
        if (unit instanceof GroundAttacker)
            groundRange = player.getUnitStatCalculator().weaponMaxRange(unitType.groundWeapon());
        if (unit instanceof AirAttacker)
            airRange = player.getUnitStatCalculator().weaponMaxRange(unitType.airWeapon());
        if (unit instanceof Bunker) {
            airRange = 5 * 32;
            groundRange = 5 * 32;
        }
        percentHealth = unitType.maxHitPoints() > 0 ? (double) health / (double) unitType.maxHitPoints() : 1.0;
        percentShield = unitType.maxShields() > 0 ? (double) shields / (double) unitType.maxShields() : 1.0;
        speed = Util.getSpeed(this);
        attackers.clear();
    }

    public int getDistance(Position pos) {
        if (this.visible) return Util.getDistance(this.unit, pos);
        return this.lastPosition.getDistance(pos);
    }

    public int getDistance(Unit u) {
        if (this.visible) return this.unit.getDistance(u);
        return this.lastPosition.getDistance(u.getPosition());
    }

    public int getDistance(UnitInfo target) {
        if (this.visible)
            return target.visible ? this.unit.getDistance(target.unit) : this.getDistance(target.lastPosition);
        return target.visible ? target.getDistance(this.lastPosition) : target.lastPosition.getDistance(this.lastPosition);
    }

    public double getPredictedDistance(UnitInfo target) {
        Position nextPosition = UtilMicro.predictUnitPosition(target, 1);
        if (nextPosition == null) return this.getDistance(target);
        return this.getDistance(nextPosition);
    }

    public double getPredictedDistance(UnitInfo target, int frames) {
        Position nextPosition = UtilMicro.predictUnitPosition(target, frames);
        if (nextPosition == null) return this.getDistance(target);
        return this.getDistance(nextPosition);
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof UnitInfo)) {
            return false;
        }
        UnitInfo ui2 = (UnitInfo) o;
        return unit.equals(ui2.unit);
    }

    @Override
    public int hashCode() {
        return Objects.hash(unit);
    }

    @Override
    public int compareTo(UnitInfo o) {
        return this.unit.getId() - o.unit.getId();
    }
}




