package ecgberht;

import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import bwapi.*;

import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import static ecgberht.Ecgberht.getGs;

public class UnitInfo implements Comparable<UnitInfo> {

    private static final int PROTOSSSHIELDREGEN = 7;
    private static final int ZERGREGEN = 4;
    private static final int START_ENERGY = 50;
    private static final int FRAMES_PER_ENERGY = 32;
    public int id = -1;
    public double groundRange = 0.0;
    public double airRange = 0.0;
    public double speed = 0.0;
    public int firstSeenFrame = 0;
    private int drainedFrame = -1;
    public int lastAttackFrame = 0;
    public int lastVisibleFrame = 0;
    public int lastBurrowingFrame = -1;
    public int estimatedCompletionFrame = -1;
    public int shields = 0;
    public int health = 0;
    private int lastSeenShields = 0;
    private int lastSeenHealth = 0;
    public double percentHealth = 0.0;
    public double percentShield = 0.0;
    public int energy = 0;
    public Set<UnitInfo> attackers = new TreeSet<>();
    public boolean burrowed = false;
    public boolean cloaked = false;
    public boolean detected = true;
    public boolean flying = false;
    public boolean visible = false;
    public boolean lastPositionValid = true;
    private boolean lastPositionVisiblePrevFrame = false;
    public boolean completed = false;
    public Player player = null;
    public Unit unit;
    public UnitType unitType = UnitType.None;
    public Position position = null;
    public TilePosition tileposition = null;
    public WalkPosition walkposition = null;
    public Position lastPosition = null;
    public TilePosition lastTileposition = null;
    public WalkPosition lastWalkposition = null;
    public Unit target = null;
    public Order currentOrder;

    public UnitInfo(Unit u) {
        unit = u;
        id = u.getID();
        player = u.getPlayer();
        position = u.getPosition();
        lastPosition = position;
        tileposition = u.getTilePosition();
        lastTileposition = tileposition;
        UnitType rawType = u.getType();
        if (rawType != null && rawType != UnitType.None && rawType != UnitType.Unknown) {
            unitType = rawType;
        }
        visible = u.exists() && u.isVisible();
        lastPositionValid = position != null;
        lastPositionVisiblePrevFrame = visible;
        flying = u.isFlying();
        completed = u.isCompleted();
        cloaked = u.isCloaked();
        detected = u.isDetected();
        if (u.getType().isBurrowable()) burrowed = u.isBurrowed();
        int frame = getGs() != null ? getGs().frameCount : 0;
        firstSeenFrame = frame;
        lastVisibleFrame = frame;
        boolean undetected = isUndetected(cloaked, burrowed, detected);
        if (visible && !undetected) {
            lastSeenHealth = u.getHitPoints();
            lastSeenShields = u.getShields();
        } else if (unitType != null && unitType != UnitType.None) {
            lastSeenHealth = unitType.maxHitPoints();
            lastSeenShields = unitType.maxShields();
        }
        health = lastSeenHealth;
        shields = lastSeenShields;
    }

    /**
     * In BWAPI, visible but undetected cloaked/burrowed enemy units report 0 HP and 0 shields.
     */
    public static boolean isUndetected(boolean cloaked, boolean burrowed, boolean detected) {
        return (cloaked || burrowed) && !detected;
    }

    public boolean isUndetected() {
        return isUndetected(cloaked, burrowed, detected);
    }

    /**
     * Resolves HP/shields for a visible unit: avoids overwriting known health with BWAPI's 0
     * when the unit is cloaked/burrowed and undetected (Stardust / PurpleWave pattern).
     */
    public static int resolveVisibleVital(boolean undetected, int rawValue, int previousValue, int maxValue) {
        if (!undetected) return rawValue;
        return previousValue > 0 ? previousValue : maxValue;
    }

    /**
     * BWAPI does not give the energy of enemies since 4.3.0. An EMP also takes the shields, so units without shields
     * count as drained. shortcut: the spells they cast are not subtracted, count their casts if EMPs get wasted.
     */
    public static int estimateEnemyEnergy(int firstSeenFrame, int drainedFrame, int currentFrame, int maxEnergy) {
        int energy = drainedFrame >= 0
                ? (currentFrame - drainedFrame) / FRAMES_PER_ENERGY
                : START_ENERGY + (currentFrame - firstSeenFrame) / FRAMES_PER_ENERGY;
        return Math.min(maxEnergy, energy);
    }

    /**
     * Estimates completion frame of an incomplete enemy building from its linear HP growth
     * (buildings start at ~10% HP and grow linearly to 100% over buildTime frames).
     */
    public static int estimateCompletionFrame(
            int currentFrame,
            int buildTimeFrames,
            int maxHp,
            int currentHp,
            int existingEstimate) {
        if (buildTimeFrames <= 0 || maxHp <= 0) return existingEstimate;
        if (currentHp >= maxHp) {
            return existingEstimate > 0 ? Math.min(existingEstimate, currentFrame) : currentFrame;
        }
        int initialHp = Math.max(1, maxHp / 10);
        int denom = Math.max(1, maxHp - initialHp);
        double progress = Math.max(0.0, Math.min(1.0, (double) (currentHp - initialHp) / (double) denom));
        int remaining = (int) Math.round((1.0 - progress) * buildTimeFrames);
        int estimate = currentFrame + remaining;
        // Take the minimum of initial and current estimates in case the building later took damage
        return existingEstimate > 0 ? Math.min(existingEstimate, estimate) : estimate;
    }

    /**
     * Infers completion in fog once the estimated completion frame has passed.
     */
    public static boolean shouldInferCompletedInFog(boolean completed, int estimatedCompletionFrame, int currentFrame) {
        return !completed && estimatedCompletionFrame > 0 && currentFrame >= estimatedCompletionFrame;
    }

    /**
     * Decides whether a fogged unit's last known position should be marked invalid.
     * Requires the tile to be visible for 2 consecutive frames (Stardust pattern) and
     * keeps burrowed units valid while we lack detection over that tile.
     */
    public static boolean shouldInvalidateFogPosition(
            boolean tileVisibleNow,
            boolean tileVisiblePrevFrame,
            int lastVisibleFrame,
            int currentFrame,
            boolean burrowed,
            boolean tileDetectedByUs,
            int health) {
        if (!tileVisibleNow || !tileVisiblePrevFrame || lastVisibleFrame >= currentFrame - 1) {
            return false;
        }
        if (burrowed && !tileDetectedByUs && health > 0) {
            return false;
        }
        return true;
    }

    /**
     * Detects units observed actively burrowing right before disappearing on a visible tile.
     */
    public static boolean shouldInferBurrowedInFog(
            int lastBurrowingFrame,
            int currentFrame,
            boolean alreadyBurrowed,
            boolean tileVisibleNow) {
        return !alreadyBurrowed && tileVisibleNow && lastBurrowingFrame >= 0 && currentFrame - lastBurrowingFrame <= 2;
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

    void update() {
        update(false, false);
    }

    /**
     * Updates cached state from BWAPI ONLY when the unit is visible (never overwriting cached
     * type/player/position with BWAPI Unknown/None in fog). When in fog, updates estimated
     * regen, inferred building completion, burrowing inference, and lastPositionValid.
     */
    void update(boolean fogTileVisibleNow, boolean fogTileDetectedByUs) {
        int currentFrame = getGs().frameCount;
        visible = unit != null && unit.exists() && unit.isVisible();
        if (visible) {
            Player rawPlayer = unit.getPlayer();
            if (rawPlayer != null) player = rawPlayer;
            UnitType rawType = unit.getType();
            if (rawType != null && rawType != UnitType.None && rawType != UnitType.Unknown) {
                if (rawType != unitType) {
                    estimatedCompletionFrame = -1;
                }
                unitType = rawType;
            }
            position = unit.getPosition();
            tileposition = unit.getTilePosition();
            currentOrder = unit.getOrder();
            completed = unit.isCompleted();
            if (!unitType.isBuilding()) walkposition = new Position(unit.getLeft(), unit.getTop()).toWalkPosition();
            else walkposition = tileposition.toWalkPosition();
            lastPosition = position;
            lastTileposition = tileposition;
            lastWalkposition = walkposition;
            lastPositionValid = true;
            lastPositionVisiblePrevFrame = true;
            lastVisibleFrame = currentFrame;
            if (unit.isStartingAttack()) lastAttackFrame = currentFrame;
            cloaked = unit.isCloaked();
            detected = unit.isDetected();
            if (unit.getType().isBurrowable()) burrowed = unit.isBurrowed();
            if (currentOrder == Order.Burrowing) lastBurrowingFrame = currentFrame;
            boolean undetected = isUndetected(cloaked, burrowed, detected);
            lastSeenHealth = resolveVisibleVital(undetected, unit.getHitPoints(), lastSeenHealth, unitType.maxHitPoints());
            lastSeenShields = resolveVisibleVital(undetected, unit.getShields(), lastSeenShields, unitType.maxShields());
            health = lastSeenHealth;
            shields = lastSeenShields;
            if (unitType.isSpellcaster()) {
                if (unitType.maxShields() > 0 && shields <= 1) drainedFrame = currentFrame;
                energy = getGs().getPlayer().isEnemy(player)
                        ? estimateEnemyEnergy(firstSeenFrame, drainedFrame, currentFrame, unitType.maxEnergy())
                        : unit.getEnergy();
            }
            flying = unit.isFlying();
            target = Util.isAttacker(unitType) ? unit.getTarget() : unit.getOrderTarget();
            if (completed) {
                estimatedCompletionFrame = -1;
            } else if (unitType.isBuilding() && !undetected) {
                estimatedCompletionFrame = estimateCompletionFrame(
                        currentFrame, unitType.buildTime(), unitType.maxHitPoints(), lastSeenHealth, estimatedCompletionFrame);
            }
            if (player != null) {
                if (Util.isGroundAttacker(unitType))
                    groundRange = player.weaponMaxRange(unitType.groundWeapon());
                if (Util.isAirAttacker(unitType))
                    airRange = player.weaponMaxRange(unitType.airWeapon());
                if (unitType == UnitType.Terran_Bunker) {
                    airRange = 5 * 32;
                    groundRange = 5 * 32;
                }
            }
        } else {
            health = expectedHealth();
            shields = expectedShields();
            target = null;
            if (shouldInferCompletedInFog(completed, estimatedCompletionFrame, currentFrame)) {
                completed = true;
                estimatedCompletionFrame = -1;
            }
            if (shouldInferBurrowedInFog(lastBurrowingFrame, currentFrame, burrowed, fogTileVisibleNow)) {
                burrowed = true;
            }
            if (burrowed) detected = false; // BWAPI only hides a burrowed unit when nothing detects it
            if (lastPositionValid && shouldInvalidateFogPosition(
                    fogTileVisibleNow,
                    lastPositionVisiblePrevFrame,
                    lastVisibleFrame,
                    currentFrame,
                    burrowed,
                    fogTileDetectedByUs,
                    health)) {
                lastPositionValid = false;
            }
            lastPositionVisiblePrevFrame = fogTileVisibleNow;
        }
        percentHealth = unitType.maxHitPoints() > 0 ? (double) health / (double) unitType.maxHitPoints() : 1.0;
        percentShield = unitType.maxShields() > 0 ? (double) shields / (double) unitType.maxShields() : 1.0;
        speed = Util.getSpeed(this);
        attackers.clear();
    }

    public boolean isFloatingBuilding() {
        return flying && unitType.isBuilding();
    }

    public int getDistance(Position pos) {
        if (this.visible) return Util.getDistance(this.unit, pos);
        return this.lastPosition.getApproxDistance(pos);
    }

    public int getDistance(Unit u) {
        if (this.visible) return this.unit.getDistance(u);
        return this.lastPosition.getApproxDistance(u.getPosition());
    }

    public int getDistance(UnitInfo target) {
        if (this.visible)
            return target.visible ? this.unit.getDistance(target.unit) : this.getDistance(target.lastPosition);
        return target.visible ? target.getDistance(this.lastPosition) : target.lastPosition.getApproxDistance(this.lastPosition);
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
        return Integer.compare(this.id, o.id);
    }
}




