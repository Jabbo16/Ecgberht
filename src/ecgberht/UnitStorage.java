package ecgberht;

import ecgberht.Util.Util;
import bwapi.Game;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static ecgberht.Ecgberht.getGs;

public class UnitStorage {

    /** Mobile/flying enemies whose last tile was seen empty expire from army memory after 5 minutes unseen. */
    public static final int STALE_MISSING_MOBILE_FRAMES = 24 * 60 * 5;

    private Map<Unit, UnitInfo> ally = new TreeMap<>();
    private Map<Unit, UnitInfo> enemy = new TreeMap<>();

    public Map<Unit, UnitInfo> getAllyUnits() {
        return this.ally;
    }

    public Map<Unit, UnitInfo> getEnemyUnits() {
        return this.enemy;
    }

    public UnitInfo getAllyUnit(Unit unit) {
        return unit != null ? this.ally.get(unit) : null;
    }

    public UnitInfo getEnemyUnit(Unit unit) {
        return unit != null ? this.enemy.get(unit) : null;
    }

    public List<UnitInfo> getEnemyUnitsWithValidPosition() {
        List<UnitInfo> result = new ArrayList<>();
        for (UnitInfo ui : this.enemy.values()) {
            if (ui != null && ui.lastPositionValid && ui.lastPosition != null) {
                result.add(ui);
            }
        }
        return result;
    }

    public List<UnitInfo> getVisibleEnemyUnits() {
        List<UnitInfo> result = new ArrayList<>();
        for (UnitInfo ui : this.enemy.values()) {
            if (ui != null && ui.visible) {
                result.add(ui);
            }
        }
        return result;
    }

    public List<UnitInfo> getEnemyUnitsOfType(UnitType type) {
        List<UnitInfo> result = new ArrayList<>();
        if (type == null) return result;
        for (UnitInfo ui : this.enemy.values()) {
            if (ui != null && ui.unitType == type) {
                result.add(ui);
            }
        }
        return result;
    }

    public static boolean isLiftableBuildingType(UnitType type) {
        if (type == null) return false;
        return type.isFlyingBuilding()
                || type == UnitType.Terran_Command_Center
                || type == UnitType.Terran_Barracks
                || type == UnitType.Terran_Factory
                || type == UnitType.Terran_Starport
                || type == UnitType.Terran_Science_Facility
                || type == UnitType.Terran_Engineering_Bay
                || type == UnitType.Zerg_Infested_Command_Center;
    }

    public static boolean isStaticBuilding(boolean isBuilding, boolean isLiftable) {
        return isBuilding && !isLiftable;
    }

    /**
     * Pure helper: distinguishes static buildings (which cannot move, so an empty visible footprint
     * proves destruction) from mobile units and liftable Terran buildings.
     */
    public static boolean isStaticBuildingType(UnitType type) {
        return type != null && isStaticBuilding(type.isBuilding(), isLiftableBuildingType(type));
    }

    /**
     * Pure helper deciding whether an enemy UnitInfo should be purged from memory.
     * - Static buildings whose footprint was confirmed empty are dead and removed immediately.
     * - Mobile units / liftable buildings stay in memory with lastPositionValid=false so macro
     *   army/tech estimates remain accurate, expiring only after STALE_MISSING_MOBILE_FRAMES.
     */
    public static boolean shouldRemoveEnemyFromMemory(
            boolean isStaticBuilding,
            boolean visible,
            boolean lastPositionValid,
            int framesSinceLastSeen) {
        if (visible) return false;
        if (isStaticBuilding && !lastPositionValid) return true;
        return !isStaticBuilding && !lastPositionValid && framesSinceLastSeen >= STALE_MISSING_MOBILE_FRAMES;
    }

    /**
     * Pure helper deciding whether a unit reappearing or morphing should preserve its existing
     * UnitInfo object (stable identity + history) vs be replaced by a fresh UnitInfo.
     */
    public static boolean shouldPreserveWrapperOnShowOrMorph(
            UnitType storedType,
            UnitType newType,
            boolean isSiegeTank) {
        if (storedType == null || storedType == UnitType.None || storedType == UnitType.Unknown) return false;
        if (newType == null || newType == UnitType.None || newType == UnitType.Unknown) return true;
        return storedType == newType || isSiegeTank;
    }

    private boolean isPositionDetectedByUs(Position pos) {
        if (pos == null) return false;
        for (UnitInfo a : this.ally.values()) {
            if (a == null || a.unitType == null || a.position == null) continue;
            if (a.unitType == UnitType.Terran_Missile_Turret && a.completed) {
                if (a.position.getApproxDistance(pos) <= 7 * 32) return true;
            } else if (a.unitType == UnitType.Terran_Science_Vessel && a.completed) {
                if (a.position.getApproxDistance(pos) <= 10 * 32) return true;
            } else if (a.unitType == UnitType.Spell_Scanner_Sweep) {
                if (a.position.getApproxDistance(pos) <= 10 * 32) return true;
            }
        }
        return false;
    }

    void onFrame() {
        Iterator<Map.Entry<Unit, UnitInfo>> allyIT = this.ally.entrySet().iterator();
        while (allyIT.hasNext()) {
            Map.Entry<Unit, UnitInfo> ally = allyIT.next();
            if (!ally.getKey().exists() || ally.getValue().unit == null || !ally.getValue().unit.exists()) {
                allyIT.remove();
                continue;
            }
            ally.getValue().update();
        }
        Game bwMap = getGs().getGame();
        int currentFrame = getGs().frameCount;
        List<Unit> morphedToReplace = null;
        Iterator<Map.Entry<Unit, UnitInfo>> enemyIT = this.enemy.entrySet().iterator();
        while (enemyIT.hasNext()) {
            Map.Entry<Unit, UnitInfo> entry = enemyIT.next();
            Unit key = entry.getKey();
            UnitInfo info = entry.getValue();
            boolean keyVisible = key.exists() && key.isVisible();
            if (keyVisible) {
                UnitType rawType = key.getType();
                if (!shouldPreserveWrapperOnShowOrMorph(info.unitType, rawType, Util.isSiegeTank(key.getType()))) {
                    enemyIT.remove();
                    if (morphedToReplace == null) morphedToReplace = new ArrayList<>();
                    // A destroyed enemy refinery turns into a neutral geyser
                    if (!key.getPlayer().isNeutral()) morphedToReplace.add(key);
                    continue;
                }
                info.update(true, false);
            } else {
                TilePosition checkTile = info.lastPosition != null
                        ? info.lastPosition.toTilePosition()
                        : info.lastTileposition;
                boolean fogTileVisible = checkTile != null
                        && checkTile.isValid(bwMap)
                        && bwMap.isVisible(checkTile);
                boolean fogTileDetected = info.burrowed && fogTileVisible && isPositionDetectedByUs(info.lastPosition);
                info.update(fogTileVisible, fogTileDetected);
                if (shouldRemoveEnemyFromMemory(
                        isStaticBuildingType(info.unitType),
                        info.visible,
                        info.lastPositionValid,
                        Math.max(0, currentFrame - info.lastVisibleFrame))) {
                    enemyIT.remove();
                }
            }
        }
        if (morphedToReplace != null) {
            for (Unit morphed : morphedToReplace) {
                UnitInfo fresh = new UnitInfo(morphed);
                fresh.update(true, false);
                this.enemy.put(morphed, fresh);
            }
        }
        updateAttackers();
    }

    void onUnitCreate(Unit unit) {
        if (!unit.getType().isBuilding()) return;
        if (this.ally.containsKey(unit)) return;
        UnitInfo u = new UnitInfo(unit);
        ally.put(unit, u);
    }

    void onUnitComplete(Unit unit) {
        UnitInfo existing = this.ally.get(unit);
        if (existing != null) {
            existing.update(true, false);
            return;
        }
        UnitInfo u = new UnitInfo(unit);
        ally.put(unit, u);
    }

    void onUnitShow(Unit unit) {
        UnitInfo stored = enemy.get(unit);
        UnitType rawType = unit.getType();
        if (stored != null && shouldPreserveWrapperOnShowOrMorph(stored.unitType, rawType, Util.isSiegeTank(unit.getType()))) {
            stored.update(true, false);
            return;
        }
        UnitInfo u = new UnitInfo(unit);
        enemy.put(unit, u);
    }

    void onUnitMorph(Unit unit) {
        UnitInfo stored = enemy.get(unit);
        UnitType rawType = unit.getType();
        if (stored != null && shouldPreserveWrapperOnShowOrMorph(stored.unitType, rawType, Util.isSiegeTank(unit.getType()))) {
            stored.update(true, false);
            return;
        }
        UnitInfo u = new UnitInfo(unit);
        enemy.put(unit, u);
    }

    void onUnitDestroy(Unit unit) {
        if (unit == null) return;
        this.ally.remove(unit);
        this.enemy.remove(unit);
    }

    private void updateAttackers() {
        for (UnitInfo u : this.enemy.values()) {
            if (u.target == null || !u.target.exists()) continue;
            UnitInfo ally = this.ally.get(u.target);
            if (ally != null) ally.attackers.add(u);
        }
    }
}





