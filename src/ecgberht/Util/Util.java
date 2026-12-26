package ecgberht.Util;

import bwem.Area;
import bwem.Base;
import bwem.ChokePoint;
import ecgberht.BaseManager;
import ecgberht.ConfigManager;
import ecgberht.UnitInfo;
import bwapi.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class Util {

    /** Takes the seed of the game, so that a repeated game makes the same choices. */
    public static final Random RANDOM = new Random();

    private static double areaOfTriangle(Position p1, Position p2, Position pos) {
        double side1 = Math.sqrt(Math.pow(Math.abs(p1.getY() - p2.getY()), 2) + Math.pow(Math.abs(p1.getX() - p2.getX()), 2));
        double side2 = Math.sqrt(Math.pow(Math.abs(p1.getY() - pos.getY()), 2) + Math.pow(Math.abs(p1.getX() - pos.getX()), 2));
        double side3 = Math.sqrt(Math.pow(Math.abs(p2.getY() - pos.getY()), 2) + Math.pow(Math.abs(p2.getX() - pos.getX()), 2));
        double semi_perimeter = (side1 + side2 + side3) / 2;
        return Math.sqrt(semi_perimeter * (semi_perimeter - side1) * (semi_perimeter - side2) * (semi_perimeter - side3));
    }


    private static double areaOfRect(Position p1, Position p2, Position p3) {
        double side1 = Math.sqrt(Math.pow(Math.abs(p1.getY() - p2.getY()), 2) + Math.pow(Math.abs(p1.getX() - p2.getX()), 2));
        double side2 = Math.sqrt(Math.pow(Math.abs(p2.getY() - p3.getY()), 2) + Math.pow(Math.abs(p2.getX() - p3.getX()), 2));
        return side1 * side2;
    }

    private static boolean check(Position p1, Position p2, Position p3, Position p4, Position pos) {
        double triangle1Area = areaOfTriangle(p1, p2, pos);
        double triangle2Area = areaOfTriangle(p2, p3, pos);
        double triangle3Area = areaOfTriangle(p3, p4, pos);
        double triangle4Area = areaOfTriangle(p4, p1, pos);
        double rectArea = areaOfRect(p1, p2, p3);
        double triangleAreaSum = (triangle1Area + triangle2Area + triangle3Area + triangle4Area);
        if (triangleAreaSum % (Math.pow(10, 14)) >= 0.999999999999999) triangleAreaSum = Math.ceil(triangleAreaSum);
        return Double.compare(triangleAreaSum, rectArea) == 0;
    }

    public static List<Unit> getUnitsInRectangle(Position topLeft, Position bottomRight) { //TODO test
        List<Unit> units = new ArrayList<>();
        if (!getGs().getGame().isVisible(topLeft.toTilePosition()) || !getGs().getGame().isVisible(bottomRight.toTilePosition()))
            return units;
        for (Unit u : getGs().bw.getAllUnits()) {
            if (!u.exists() || !u.isVisible()) continue;
            Position pos = u.getPosition();
            Position p2 = new Position(bottomRight.getX(), topLeft.getY());
            Position p3 = new Position(topLeft.getX(), bottomRight.getY());
            if (check(topLeft, p2, p3, bottomRight, pos)) units.add(u);
        }
        return units;
    }

    public static List<Unit> getUnitsOnTile(TilePosition tile) { //TODO test
        List<Unit> units = new ArrayList<>();
        if (!getGs().getGame().isVisible(tile)) return units;
        for (Unit u : getGs().bw.getAllUnits()) {
            if (!u.exists()) continue;
            if (u.getTilePosition().equals(tile)) units.add(u);
        }
        return units;
    }

    public static int countUnitTypeSelf(UnitType type) {
        boolean onlyCompleted = !type.isBuilding() && type != UnitType.Terran_Science_Vessel && type != UnitType.Terran_Valkyrie;
        int count = getGs().countMyUnits(type, onlyCompleted);
        if (type == UnitType.Terran_Siege_Tank_Tank_Mode) {
            count += getGs().countMyUnits(UnitType.Terran_Siege_Tank_Siege_Mode, onlyCompleted);
        }
        return count;
    }

    public static Position sumPosition(Position... positions) {
        Position sum = new Position(0, 0);
        for (Position p : positions) sum = new Position(sum.getX() + p.getX(), sum.getY() + p.getY());
        return sum;
    }

    public static TilePosition sumTilePosition(TilePosition... tilepositions) {
        TilePosition sum = new TilePosition(0, 0);
        for (TilePosition p : tilepositions) sum = new TilePosition(sum.getX() + p.getX(), sum.getY() + p.getY());
        return sum;
    }

    public static MutablePair<Double, Double> sumPosition(List<MutablePair<Double, Double>> vectors) {
        MutablePair<Double, Double> sum = new MutablePair<>(0.0, 0.0);
        for (MutablePair<Double, Double> p : vectors) {
            sum.first += p.first;
            sum.second += p.second;
        }
        return sum;
    }

    public static boolean isEnemy(Player player) {
        if (player == null) return true;
        if (!getGs().players.containsKey(player)) return true;
        return getGs().players.get(player) == -1;
    }

    public static ChokePoint getClosestChokepoint(Position pos) {
        ChokePoint closestChoke = null;
        double dist = Double.MAX_VALUE;
        for (ChokePoint choke : getGs().bwem.getMap().getChokePoints()) {
            double cDist = broodWarDistance(pos, choke.getCenter().toPosition());
            if (closestChoke == null || cDist < dist) {
                closestChoke = choke;
                dist = cDist;
            }
        }
        return closestChoke;
    }

    public static ChokePoint getGroundDistanceClosestChoke(Position pos) {
        ChokePoint closestChoke = null;
        double dist = Double.MAX_VALUE;
        for (ChokePoint choke : getGs().bwem.getMap().getChokePoints()) {
            double cDist = getGroundDistance(pos, choke.getCenter().toPosition());
            if (cDist == Integer.MAX_VALUE) continue;
            if (closestChoke == null || cDist < dist) {
                closestChoke = choke;
                dist = cDist;
            }
        }
        return closestChoke;
    }

    public static Base getClosestBaseLocation(Position pos) {
        Base closestBase = null;
        double dist = Double.MAX_VALUE;
        for (Base base : getGs().bwem.getMap().getBases()) {
            double cDist = broodWarDistance(pos, base.getLocation().toPosition());
            if (closestBase == null || cDist < dist) {
                closestBase = base;
                dist = cDist;
            }
        }
        return closestBase;
    }

    public static Base getGroundDistanceClosestBase(Position pos) {
        Base closestBase = null;
        double dist = Double.MAX_VALUE;
        for (Base base : getGs().bwem.getMap().getBases()) {
            double cDist = getGroundDistance(pos, base.getLocation().toPosition());
            if (cDist == Integer.MAX_VALUE) continue;
            if (closestBase == null || cDist < dist) {
                closestBase = base;
                dist = cDist;
            }
        }
        return closestBase;
    }

    public static WeaponType getWeapon(UnitInfo attacker, UnitInfo target) {
        UnitType attackerType = attacker.unitType;
        UnitType targetType = target.unitType;
        if (attackerType == UnitType.Terran_Bunker) return getWeapon(UnitType.Terran_Marine, targetType);
        if (attackerType == UnitType.Protoss_Carrier) return getWeapon(UnitType.Protoss_Interceptor, targetType);
        if (attackerType == UnitType.Protoss_Reaver) return getWeapon(UnitType.Protoss_Scarab, targetType);
        return target.flying ? attackerType.airWeapon() : attackerType.groundWeapon();
    }

    private static WeaponType getWeapon(UnitType attacker, UnitType target) {
        if (attacker == UnitType.Terran_Bunker) return getWeapon(UnitType.Terran_Marine, target);
        if (attacker == UnitType.Protoss_Carrier) return getWeapon(UnitType.Protoss_Interceptor, target);
        if (attacker == UnitType.Protoss_Reaver) return getWeapon(UnitType.Protoss_Scarab, target);
        return target.isFlyer() ? attacker.airWeapon() : attacker.groundWeapon();
    }

    public static WeaponType getWeapon(UnitType attacker) {
        if (attacker == UnitType.Terran_Bunker) return UnitType.Terran_Marine.groundWeapon();
        if (attacker == UnitType.Protoss_Carrier) return UnitType.Protoss_Interceptor.airWeapon();
        if (attacker == UnitType.Protoss_Reaver) return UnitType.Protoss_Scarab.groundWeapon();
        return attacker.groundWeapon() != WeaponType.None ? attacker.groundWeapon() : attacker.airWeapon();
    }

    public static boolean canAttack(UnitInfo attacker, UnitInfo target) {
        if (attacker == null || target == null || attacker.unit.isLockedDown()) return false;
        boolean specialAttacker = attacker.unitType == UnitType.Terran_Bunker
                || attacker.unitType == UnitType.Protoss_Carrier
                || attacker.unitType == UnitType.Protoss_Reaver;
        if (!isAttacker(attacker.unitType) && !specialAttacker) return false;
        WeaponType weapon = getWeapon(attacker, target);
        return weapon != null && weapon != WeaponType.None;
    }

    public static String raceToString(Race race) {
        switch (race) {
            case Zerg:
                return "Zerg";
            case Terran:
                return "Terran";
            case Protoss:
                return "Protoss";
            case Random:
                return "Random";
            case Unknown:
                return "Random";
        }
        return "Unknown";
    }

    public static void sendText(String text) {
        if (!ConfigManager.getConfig().ecgConfig.humanMode) getGs().getGame().sendText(text);
    }

    public static int getGroundDistance(Position start, Position end) {
        try {
            int length = getGs().bwem.getMap().getPathLength(start, end);
            if (length < 0) return Integer.MAX_VALUE;
            return length;
        } catch (Exception e) {
            return Integer.MAX_VALUE;
        }
    }

    public static boolean isConnected(TilePosition start, TilePosition end) {
        if (start == null || end == null) return false;
        if (getGs() == null || getGs().bwem == null || getGs().bwem.getMap() == null) return true;
        Area a1 = getGs().bwem.getMap().getArea(start);
        Area a2 = getGs().bwem.getMap().getArea(end);
        return isConnected(a1, a2);
    }

    // Not BWMap.getPath, which takes the area of the corner of the tile and finds no path if that is the other area
    public static boolean isConnected(Area a1, Area a2) {
        return a1 == null || a2 == null || a1.isAccessibleFrom(a2);
    }

    //Credits to @PurpleWaveJadien / Dan
    public static double broodWarDistance(Position a, Position b) {
        return broodWarDistance(a.getX(), a.getY(), b.getX(), b.getY());
    }

    //Credits to @PurpleWaveJadien / Dan
    public static double broodWarDistance(int x00, int y00, int x01, int y01) {
        double dx = Math.abs(x00 - x01);
        double dy = Math.abs(y00 - y01);
        double d = Math.min(dx, dy);
        double D = Math.max(dx, dy);
        if (d < D / 4) return D;
        return D - D / 16 + d * 3 / 8 - D / 64 + d * 3 / 256;
    }

    //Credits to @PurpleWaveJadien / Dan
    public static double broodWarDistance(double[] a, double[] b) {
        double dx = Math.abs(a[0] - b[0]);
        double dy = Math.abs(a[1] - b[1]);
        double d = Math.min(dx, dy);
        double D = Math.max(dx, dy);
        if (d < D / 4) return D;
        return D - D / 16 + d * 3 / 8 - D / 64 + d * 3 / 256;
    }

    //Credits to @PurpleWaveJadien / Dan
    public static double broodWarDistance(Unit u, double[] b) {
        Position pos = u.getPosition();
        return broodWarDistance(pos.getX(), pos.getY(), (int) b[0], (int) b[1]);
    }

    /**
     * Pure attack-target scorer: prioritizes vulnerable/unprotected enemy bases (ResourceDepots)
     * and penalizes slamming straight into heavily fortified static defense + army clusters.
     * When preferSoftTargets is true (multi-prong raids), weakly defended expansions get a major bonus.
     */
    public static double scoreAttackTarget(
            double buildingInfluence,
            double distPx,
            int nearbyEnemyStaticDefenses,
            int nearbyEnemyCombatUnits,
            boolean isResourceDepot,
            boolean preferSoftTargets) {
        double effectiveInfluence = buildingInfluence;
        if (isResourceDepot && nearbyEnemyStaticDefenses == 0 && nearbyEnemyCombatUnits <= 2) {
            effectiveInfluence *= preferSoftTargets ? 2.6 : 1.75;
        } else if (isResourceDepot && nearbyEnemyStaticDefenses <= 1 && nearbyEnemyCombatUnits <= 4) {
            effectiveInfluence *= preferSoftTargets ? 1.6 : 1.25;
        }
        double defensePenalty = 1.0
                + nearbyEnemyStaticDefenses * (preferSoftTargets ? 1.8 : 0.75)
                + nearbyEnemyCombatUnits * (preferSoftTargets ? 0.65 : 0.22);
        return (effectiveInfluence * 1000.0) / (Math.max(128.0, distPx) * defensePenalty);
    }

    public static Position chooseAttackPosition(Position p, boolean flying) {
        return chooseAttackPosition(p, flying, flying, false, null);
    }

    /** Ground squads leave floating buildings for last, and never follow them when they cannot shoot up. */
    public static double scoreFloatingBuilding(double score, boolean flyingSquad, boolean canShootUp) {
        if (flyingSquad) return score;
        return canShootUp ? score * 1e-6 : 0.0;
    }

    private static final class CachedAttackPos {
        final int frame;
        final Position pos;

        CachedAttackPos(int frame, Position pos) {
            this.frame = frame;
            this.pos = pos;
        }
    }

    private static final java.util.Map<Long, CachedAttackPos> attackPosCache = new java.util.HashMap<>();
    private static int attackPosCacheLastFrame = -1;
    private static final int ATTACK_POS_CACHE_FRAMES = 24;

    public static Position chooseAttackPosition(Position p, boolean flying, boolean canShootUp, boolean preferSoftTargets, Position avoidTargetPos) {
        if (p == null) return null;
        int nowFrame = getGs().frameCount;
        if (nowFrame < attackPosCacheLastFrame || attackPosCache.size() > 64) {
            attackPosCache.clear();
        }
        attackPosCacheLastFrame = nowFrame;
        int ax = avoidTargetPos != null ? (avoidTargetPos.getX() / 128) : 0x3FF;
        int ay = avoidTargetPos != null ? (avoidTargetPos.getY() / 128) : 0x3FF;
        long key = (((long) (p.getX() / 128) & 0x3FFL) << 32)
                | (((long) (p.getY() / 128) & 0x3FFL) << 22)
                | ((long) ax << 12)
                | ((long) ay << 2)
                | (canShootUp ? 1L << 42 : 0L)
                | (flying ? 2L : 0L)
                | (preferSoftTargets ? 1L : 0L);
        CachedAttackPos cached = attackPosCache.get(key);
        if (cached != null && nowFrame - cached.frame >= 0 && nowFrame - cached.frame < ATTACK_POS_CACHE_FRAMES) {
            return cached.pos;
        }

        Position chosen = null;
        double maxScore = 0;
        java.util.Collection<UnitInfo> allEnemyUnits = getGs().unitStorage.getEnemyUnits().values();
        List<UnitInfo> enemyBuildings = new ArrayList<>();
        List<UnitInfo> relevantEnemies = new ArrayList<>();
        for (UnitInfo u : allEnemyUnits) {
            if (u == null || u.unitType == null || u.lastPosition == null) continue;
            if (u.unitType.isBuilding()) {
                // Lifted off while we did not see it, so it is no longer there
                if (!u.lastPositionValid) continue;
                enemyBuildings.add(u);
                if (isStaticDefense(u.unitType)) {
                    relevantEnemies.add(u);
                }
            } else if (u.lastPositionValid
                    && !u.unitType.isWorker()
                    && (u.unitType.canAttack() || u.unitType.isSpellcaster())
                    && nowFrame - u.lastVisibleFrame <= 24 * 35) {
                relevantEnemies.add(u);
            }
        }
        for (UnitInfo b : enemyBuildings) {
            if (avoidTargetPos != null && b.lastPosition.getApproxDistance(avoidTargetPos) <= 512.0) continue;
            double dist = flying ? b.lastPosition.getApproxDistance(p) : Util.getGroundDistance(p, b.lastPosition);
            if (!flying && dist == Integer.MAX_VALUE) continue;
            int nearbyStaticDef = 0;
            int nearbyCombat = 0;
            for (UnitInfo e : relevantEnemies) {
                if (e.lastPosition.getApproxDistance(b.lastPosition) > 384.0) continue;
                if (isStaticDefense(e.unitType)) {
                    nearbyStaticDef++;
                } else {
                    nearbyCombat++;
                }
            }
            double influence = getScoreAttackPosition(b);
            boolean isDepot = b.unitType.isResourceDepot();
            double score = scoreAttackTarget(influence, dist, nearbyStaticDef, nearbyCombat, isDepot, preferSoftTargets);
            if (b.flying) score = scoreFloatingBuilding(score, flying, canShootUp && avoidTargetPos == null);
            if (score > maxScore) {
                chosen = b.lastPosition;
                maxScore = score;
            }
        }
        // If avoidTargetPos filtered out all buildings, fall back without the exclusion
        if (chosen == null && avoidTargetPos != null) {
            Position fallback = chooseAttackPosition(p, flying, canShootUp, preferSoftTargets, null);
            attackPosCache.put(key, new CachedAttackPos(nowFrame, fallback));
            return fallback;
        }
        if (chosen == null && getGs().baseManager != null) {
            for (BaseManager.Garrison g : getGs().baseManager.getScoutingBasesSorted()) {
                if (!flying && g.island) continue;
                Position scoutPos = g.tile.toPosition();
                attackPosCache.put(key, new CachedAttackPos(nowFrame, scoutPos));
                return scoutPos;
            }
        }
        // Fallback for small custom/micro scenarios with no enemy buildings and no BWEM bases:
        // engage the closest known/visible enemy combat unit (or any enemy unit) directly
        if (chosen == null) {
            double bestCombatDist = Double.MAX_VALUE;
            double bestAnyDist = Double.MAX_VALUE;
            Position bestCombat = null;
            Position bestAny = null;
            for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                if (e == null || e.lastPosition == null || !e.lastPositionValid) continue;
                if (e.unitType == UnitType.Zerg_Larva || e.unitType == UnitType.Zerg_Egg) continue;
                double dist = flying ? e.lastPosition.getApproxDistance(p) : Util.getGroundDistance(p, e.lastPosition);
                if (!flying && dist == Integer.MAX_VALUE) dist = e.lastPosition.getApproxDistance(p);
                boolean isCombat = e.unitType.canAttack() || e.unitType.isSpellcaster() || isStaticDefense(e.unitType);
                if (isCombat && dist < bestCombatDist) {
                    bestCombatDist = dist;
                    bestCombat = e.lastPosition;
                }
                if (dist < bestAnyDist) {
                    bestAnyDist = dist;
                    bestAny = e.lastPosition;
                }
            }
            Position fallback = bestCombat != null ? bestCombat : bestAny;
            attackPosCache.put(key, new CachedAttackPos(nowFrame, fallback));
            return fallback;
        }
        attackPosCache.put(key, new CachedAttackPos(nowFrame, chosen));
        return chosen;
    }

    private static double getScoreAttackPosition(UnitInfo info) {
        UnitType type = info.unitType;
        if (type.isResourceDepot()) return 8;
        if (type.canProduce() || !type.researchesWhat().isEmpty() || !type.upgradesWhat().isEmpty()) return 4;
        if (type.canAttack() || type == UnitType.Terran_Bunker) return 6;
        return 3;
    }

    public static UnitInfo getClosestUnit(UnitInfo unit, Set<UnitInfo> enemies, boolean ignoreAir) {
        UnitInfo chosen = null;
        double minDist = Double.MAX_VALUE;
        for (UnitInfo u : enemies) {
            if (!u.unit.exists() || (ignoreAir && u.flying)) continue;
            double dist = unit.getDistance(u);
            if (chosen == null || dist < minDist) {
                minDist = dist;
                chosen = u;
            }
        }
        return chosen;
    }

    public static MutablePair<Double, Double> cropPosition(MutablePair<Double, Double> unitV) {
        MutablePair<Double, Double> cropped = new MutablePair<>(unitV.first, unitV.second);
        double sizeX = getGs().getGame().mapWidth() * 32.0;
        double sizeY = getGs().getGame().mapHeight() * 32.0;
        if (cropped.first < 0.0) cropped.first = 0.0;
        else if (cropped.first >= sizeX) cropped.first = sizeX - 1;
        if (cropped.second < 0.0) cropped.second = 0.0;
        else if (cropped.second >= sizeY) cropped.second = sizeY - 1;
        return cropped;
    }

    public static Position cropPosition(Position pos) {
        MutablePair<Integer, Integer> cropped = new MutablePair<>(pos.getX(), pos.getY());
        int sizeX = getGs().getGame().mapWidth() * 32;
        int sizeY = getGs().getGame().mapHeight() * 32;
        if (cropped.first < 0.0) cropped.first = 0;
        else if (cropped.first >= sizeX) cropped.first = sizeX - 1;
        if (cropped.second < 0.0) cropped.second = 0;
        else if (cropped.second >= sizeY) cropped.second = sizeY - 1;
        return new Position(cropped.first, cropped.second);
    }

    public static Position choosePatrolPositionVulture(Unit myUnit, UnitInfo attackUnit) {
        try {
            Position myUnitPos = myUnit.getPosition();
            Position attackUnitPos = attackUnit.lastPosition;
            if (myUnitPos == null || attackUnitPos == null) return null;
            int[] pt = ecgberht.Agents.VultureTactics.computePatrolPosition30Deg(
                    myUnitPos.getX(), myUnitPos.getY(),
                    attackUnitPos.getX(), attackUnitPos.getY(),
                    myUnit.getVelocityX(), myUnit.getVelocityY(),
                    myUnit.getPlayer().weaponMaxRange(myUnit.getType().groundWeapon()));
            return cropPosition(new Position(pt[0], pt[1]));
        } catch (Exception e) {
            System.err.println("choosePatrolPositionVulture Exception");
            e.printStackTrace();
            return null;
        }
    }

    private static MutablePair<Double, Double> normalize(MutablePair<Double, Double> pos) {
        double norm = Math.sqrt(pos.first * pos.first + pos.second * pos.second);
        if (norm < 1e-6) return null;
        return new MutablePair<>(pos.first / norm, pos.second / norm);
    }

    public static double getSpeed(UnitInfo unit) {
        if (unit.unitType.isBuilding() && !unit.flying) return 0.0;
        if (unit.burrowed) return 0.0;
        return unit.player.topSpeed(unit.unitType);
    }

    private static MutablePair<Double, Double> rotatePosition(MutablePair<Double, Double> pos, double angle) {
        final double cosAngle = Math.cos(angle);
        final double sinAngle = Math.sin(angle);
        return new MutablePair<>(pos.first * cosAngle - pos.second * sinAngle, pos.first * sinAngle + pos.second * cosAngle);
    }

    public static boolean isPositionMapEdge(Position pos) {
        return pos.getX() <= 0 || pos.getY() <= 0 || pos.getX() >= getGs().getGame().mapWidth() * 32
                || pos.getY() >= getGs().getGame().mapHeight() * 32;
    }

    public static Position improveMapEdgePosition(Position unitPos, Position pos) {
        //double angle = Math.atan2(unitPos.getY(), unitPos.getX()) - Math.atan2(pos.getY(), pos.getX());
        MutablePair<Integer, Integer> improved = new MutablePair<>(pos.getX(), pos.getY());
        int mapHeight = getGs().getGame().mapHeight() * 32;
        int mapWidth = getGs().getGame().mapWidth() * 32;
        if (improved.first <= 0 && improved.second <= 0) {
            if (RANDOM.nextDouble() < 0.5) improved.first = 5 * 32;
            else improved.second = 5 * 32;
            return new Position(improved.first, improved.second);
        }
        if (improved.first >= mapWidth && improved.second >= mapHeight) {
            if (RANDOM.nextDouble() < 0.5) improved.first = mapWidth - 3 * 32;
            else improved.second = mapHeight - 3 * 32;
            return new Position(improved.first, improved.second);
        }
        if (improved.first <= 0) {
            improved.first = 5 * 32;
            return new Position(improved.first, improved.second);
        }
        if (improved.second <= 0) {
            improved.second = 5 * 32;
            return new Position(improved.first, improved.second);
        }
        if (improved.first >= mapWidth) {
            improved.first = mapWidth - 2 * 32;
            return new Position(improved.first, improved.second);
        }
        if (improved.second >= mapHeight) {
            improved.second = mapHeight - 2 * 32;
            return new Position(improved.first, improved.second);
        }
        return null;
    }

    public static boolean shouldIStop(Position pos) {
        for (Base b : getGs().BLs) {
            if (getSquareTiles(b.getLocation(), UnitType.Terran_Command_Center).contains(pos.toTilePosition()))
                return false;
        }
        return getGs().mainChoke == null || getGs().mainChoke.getCenter().toPosition().getApproxDistance(pos) > 32 * 2;
    }

    private static Set<TilePosition> getSquareTiles(TilePosition pos, UnitType type) {
        Set<TilePosition> tiles = new HashSet<>();
        int height = type.tileHeight();
        int width = type.tileWidth();
        for (int dx = 0; dx < width; dx++) {
            for (int dy = 0; dy < height; dy++) {
                tiles.add(pos.add(new TilePosition(dx, dy)));
            }
        }
        return tiles;
    }

    public static Position getUnitCenterPosition(Position leftTop, UnitType type) {
        Position rightBottom = new Position(leftTop.getX() + type.tileWidth() * TilePosition.SIZE_IN_PIXELS, leftTop.getY() + type.tileHeight() * TilePosition.SIZE_IN_PIXELS);
        return new Position((leftTop.getX() + rightBottom.getX()) / 2, (leftTop.getY() + rightBottom.getY()) / 2);
    }

    public static double getChokeWidth(ChokePoint choke) {
        List<WalkPosition> walks = choke.getGeometry();
        return walks.get(0).toPosition().getApproxDistance(walks.get(walks.size() - 1).toPosition());
    }

    public static boolean isStaticDefense(UnitInfo u) {
        return isStaticDefense(u.unitType);
    }

    public static boolean isStaticDefense(UnitType u) {
        return u.isBuilding() && (u.canAttack() || u == UnitType.Terran_Bunker || u == UnitType.Zerg_Creep_Colony);
    }

    /** Larvae, eggs and mines always stand still, so that says nothing about them. */
    public static boolean isMobile(UnitType u) {
        return !u.isBuilding() && u != UnitType.Zerg_Larva && u != UnitType.Zerg_Egg && u != UnitType.Zerg_Lurker_Egg
                && u != UnitType.Zerg_Cocoon && u != UnitType.Terran_Vulture_Spider_Mine;
    }

    public static boolean isSiegeTank(UnitType u) {
        return u == UnitType.Terran_Siege_Tank_Tank_Mode || u == UnitType.Terran_Siege_Tank_Siege_Mode;
    }

    /** Spider Mines and Scarabs have a weapon, but the bot handles them as projectiles. */
    private static boolean isProjectile(UnitType u) {
        return u == UnitType.Terran_Vulture_Spider_Mine || u == UnitType.Protoss_Scarab;
    }

    public static boolean isGroundAttacker(UnitType u) {
        return u.groundWeapon() != WeaponType.None && !isProjectile(u);
    }

    public static boolean isAirAttacker(UnitType u) {
        return u.airWeapon() != WeaponType.None;
    }

    public static boolean isAttacker(UnitType u) {
        return isGroundAttacker(u) || isAirAttacker(u);
    }

    public static boolean isBuildingAddon(Unit building) {
        Unit addon = building.getAddon();
        return addon != null && !addon.isCompleted();
    }

    public static boolean isGroundStaticDefense(Unit u) {
        return u.getType() == UnitType.Terran_Bunker || u.getType() == UnitType.Zerg_Sunken_Colony || u.getType() == UnitType.Protoss_Photon_Cannon;
    }

    public static boolean isAirStaticDefense(Unit u) {
        return u.getType() == UnitType.Terran_Bunker || u.getType() == UnitType.Terran_Missile_Turret || u.getType() == UnitType.Zerg_Spore_Colony || u.getType() == UnitType.Protoss_Photon_Cannon;
    }

    public static int countBuildingAll(UnitType type) {
        int count = 0;
        for (MutablePair<UnitType, TilePosition> w : getGs().eco.workerBuild.values()) {
            if (w.first == type) count++;
        }
        count += countUnitTypeSelf(type);
        return count;
    }

    public static boolean hasFreePatches(Base base) {
        List<Unit> minerals = base.getMinerals().stream().map(u -> u.getUnit()).collect(Collectors.toList());
        int count = 0;
        for (Unit m : minerals) {
            if (getGs().eco.mineralsAssigned.containsKey(m)) count += getGs().eco.mineralsAssigned.get(m);
        }
        return count < 2 * minerals.size();
    }

    public static int getNumberCCs() {
        return getGs().CCs.size() + getGs().islandCCs.size();
    }

    public static boolean checkSiege() {
        boolean machineShop = false;
        if (getGs().tech.Fs.isEmpty()) return false;
        int mS = (int) getGs().tech.UBs.stream().filter(u -> u.getType() == UnitType.Terran_Machine_Shop).count();
        if (mS == 0) {
            for (Unit f : getGs().tech.Fs) {
                if (f.getAddon() != null) {
                    machineShop = true;
                    break;
                }
            }
            return !machineShop;
        }
        return mS >= 1;
    }

    public static UnitInfo getTankTarget(UnitInfo t, Set<UnitInfo> tankTargets) {
        UnitInfo chosenTarget = null;
        int highPriority = 0;
        int closestDist = Integer.MAX_VALUE;
        for (UnitInfo target : tankTargets) {
            if (!target.visible || target.isUndetected()) continue;
            int distance = t.getDistance(target);
            int priority = getRangedAttackPriority(t, target);
            if (isStaticDefense(target)) priority *= 1.2;
            if (chosenTarget == null || (priority > highPriority) || (priority == highPriority && distance < closestDist)) {
                closestDist = distance;
                highPriority = priority;
                chosenTarget = target;
            }
        }
        return chosenTarget;
    }

    // Credits to SH
    public static UnitInfo getRangedTarget(UnitInfo rangedUnit, Set<UnitInfo> enemies, Position pos) {
        int bestScore = Integer.MIN_VALUE;
        UnitInfo bestTarget = null;
        if (rangedUnit == null || enemies.isEmpty()) return null;
        if (pos == null) return getRangedTarget(rangedUnit, enemies);
        int currentFrame = getGs() != null ? getGs().frameCount : -1;
        for (UnitInfo enemy : enemies) {
            if (enemy.unit == null || enemy.isUndetected())
                continue;
            if (enemy.flying && !isAirAttacker(rangedUnit.unitType)) continue;
            if (!enemy.flying && !isGroundAttacker(rangedUnit.unitType)) continue;
            boolean underSwarm = enemy.visible && !enemy.unitType.isBuilding() && enemy.unit.isUnderDarkSwarm();
            if (isIneffectiveUnderDarkSwarm(rangedUnit.unitType, enemy.flying, underSwarm)) continue;
            int priority = getRangedAttackPriority(rangedUnit, enemy);
            int distance = rangedUnit.getDistance(enemy);
            double closerToGoal = rangedUnit.getDistance(pos) - enemy.getDistance(pos);
            if (distance >= 13 * 32) continue;
            int score = 5 * 32 * priority - distance;
            if (closerToGoal > 0) score += 2 * 32;
            boolean isThreat = canAttack(enemy, rangedUnit);
            boolean canShootBack = isThreat && distance <= 32 + getAttackRange(enemy, rangedUnit);
            if (isThreat) {
                if (canShootBack) score += 7 * 32;
                else {
                    double weaponDist = enemy.player.weaponMaxRange(getWeapon(enemy, rangedUnit));
                    if (distance < weaponDist) score += 6 * 32;
                    else score += 5 * 32;
                }
            } else if (enemy.visible && isMobile(enemy.unitType) && !enemy.unit.isMoving()) {
                if (enemy.unitType == UnitType.Terran_Siege_Tank_Siege_Mode || enemy.currentOrder == Order.Sieging ||
                        enemy.currentOrder == Order.Unsieging ||
                        (enemy.burrowed)) {
                    score += 48;
                } else score += 24;
            } else if (isMobile(enemy.unitType) && enemy.unit.isBraking()) score += 16;
            else if (enemy.speed >= rangedUnit.speed) {
                score -= 4 * 32;
            }
            if (enemy.unitType.getRace() == Race.Protoss && enemy.shields <= 5) score += 32;
            if (enemy.health < enemy.unitType.maxHitPoints()) score += 24;
            DamageType damage = getWeapon(rangedUnit, enemy).damageType();
            if (damage == DamageType.Explosive) {
                if (enemy.unitType.size() == UnitSizeType.Large) score += 32;

            } else if (damage == DamageType.Concussive) {
                if (enemy.unitType.size() == UnitSizeType.Small) score += 32;
                else if (enemy.unitType.size() == UnitSizeType.Large) score -= 32;
            }
            if (score <= 0) continue;
            if (currentFrame >= 0) {
                int reserved = FocusFire.getReservedDamage(enemy.id, currentFrame);
                if (reserved > 0) {
                    int shotDmg = FocusFire.estimateShotDamage(rangedUnit.unitType, enemy.unitType, enemy.flying);
                    score = FocusFire.adjustRangedScoreForFocusFire(score, enemy.health, enemy.shields, reserved, shotDmg);
                }
            }
            score += currentTargetBonus(rangedUnit, enemy, distance);
            if (score > bestScore) {
                bestScore = score;
                bestTarget = enemy;
            }
        }
        return bestTarget;
    }

    /** Keeps a unit on the enemy it is already shooting instead of switching on per-frame score noise. */
    private static int currentTargetBonus(UnitInfo rangedUnit, UnitInfo enemy, int distance) {
        double range = enemy.flying ? rangedUnit.airRange : rangedUnit.groundRange;
        return enemy.unit.equals(rangedUnit.target) && distance <= range ? FocusFire.CURRENT_TARGET_BONUS : 0;
    }

    /**
     * Direct-fire ranged units deal 0 damage to ground units standing under Dark Swarm;
     * only Firebats and Siege Tank splash damage can hurt enemies inside Dark Swarm.
     */
    public static boolean isIneffectiveUnderDarkSwarm(
            UnitType attackerType, boolean targetFlying, boolean targetUnderDarkSwarm) {
        if (!targetUnderDarkSwarm || targetFlying || attackerType == null) return false;
        return attackerType != UnitType.Terran_Firebat
                && attackerType != UnitType.Terran_Siege_Tank_Siege_Mode;
    }

    // Credits to SH
    public static UnitInfo getRangedTarget(UnitInfo rangedUnit, Set<UnitInfo> enemies) {
        int bestScore = Integer.MIN_VALUE;
        UnitInfo bestTarget = null;
        if (rangedUnit == null || enemies.isEmpty()) return null;
        int currentFrame = getGs() != null ? getGs().frameCount : -1;
        for (UnitInfo enemy : enemies) {
            if (enemy.unit == null || enemy.isUndetected())
                continue;
            if (enemy.flying && !isAirAttacker(rangedUnit.unitType)) continue;
            if (!enemy.flying && !isGroundAttacker(rangedUnit.unitType)) continue;
            boolean underSwarm = enemy.visible && !enemy.unitType.isBuilding() && enemy.unit.isUnderDarkSwarm();
            if (isIneffectiveUnderDarkSwarm(rangedUnit.unitType, enemy.flying, underSwarm)) continue;
            int priority = getRangedAttackPriority(rangedUnit, enemy);
            int distance = rangedUnit.getDistance(enemy);
            if (distance >= 13 * 32) continue;
            int score = 5 * 32 * priority - distance;
            boolean isThreat = canAttack(enemy, rangedUnit);
            boolean canShootBack = isThreat && distance <= 32 + getAttackRange(enemy, rangedUnit);
            if (isThreat) {
                if (canShootBack) score += 7 * 32;
                else {
                    double weaponDist = enemy.player.weaponMaxRange(getWeapon(enemy, rangedUnit));
                    if (distance < weaponDist) score += 6 * 32;
                    else score += 5 * 32;
                }
            } else if (enemy.visible && isMobile(enemy.unitType) && !enemy.unit.isMoving()) {
                if (enemy.unitType == UnitType.Terran_Siege_Tank_Siege_Mode || enemy.currentOrder == Order.Sieging ||
                        enemy.currentOrder == Order.Unsieging || enemy.burrowed) {
                    score += 48;
                } else score += 24;
            } else if (isMobile(enemy.unitType) && enemy.unit.isBraking()) score += 16;
            else if (enemy.speed >= rangedUnit.speed) {
                score -= 4 * 32;
            }
            if (enemy.unitType.getRace() == Race.Protoss && enemy.shields <= 5) score += 32;
            if (enemy.health < enemy.unitType.maxHitPoints()) score += 24;
            DamageType damage = getWeapon(rangedUnit, enemy).damageType();
            if (damage == DamageType.Explosive) {
                if (enemy.unitType.size() == UnitSizeType.Large) score += 32;

            } else if (damage == DamageType.Concussive) {
                if (enemy.unitType.size() == UnitSizeType.Small) score += 32;
                else if (enemy.unitType.size() == UnitSizeType.Large) score -= 32;
            }
            if (score <= 0) continue;
            if (currentFrame >= 0) {
                int reserved = FocusFire.getReservedDamage(enemy.id, currentFrame);
                if (reserved > 0) {
                    int shotDmg = FocusFire.estimateShotDamage(rangedUnit.unitType, enemy.unitType, enemy.flying);
                    score = FocusFire.adjustRangedScoreForFocusFire(score, enemy.health, enemy.shields, reserved, shotDmg);
                }
            }
            score += currentTargetBonus(rangedUnit, enemy, distance);
            if (score > bestScore) {
                bestScore = score;
                bestTarget = enemy;
            }
        }
        return bestTarget;
    }

    // Credits to SH
    private static int getRangedAttackPriority(UnitInfo rangedUnit, UnitInfo target) {
        int base = getBaseRangedAttackPriority(rangedUnit, target);
        boolean workerBuildingOrRepairing = target.unitType.isWorker()
                && (target.currentOrder == Order.ConstructingBuilding
                || target.currentOrder == Order.PlaceBuilding
                || target.currentOrder == Order.Repair
                || (target.visible && target.unitType == UnitType.Terran_SCV
                && (target.unit.isConstructing() || target.unit.isRepairing())));
        return base + FocusFire.getPriorityBoost(target.unitType, workerBuildingOrRepairing, !target.isUndetected());
    }

    private static int getBaseRangedAttackPriority(UnitInfo rangedUnit, UnitInfo target) {
        UnitType rangedType = rangedUnit.unitType;
        UnitType targetType = target.unitType;
        if (targetType == UnitType.Terran_Ghost && target.currentOrder == Order.NukePaint || target.currentOrder == Order.NukeTrack) {
            return 15;
        }
        if (rangedType.isFlyer()) {
            if (targetType == UnitType.Zerg_Scourge) return 12;
        } else if (targetType == UnitType.Terran_Vulture_Spider_Mine && !target.burrowed ||
                targetType == UnitType.Zerg_Infested_Terran) {
            return 12;
        } else if (targetType == UnitType.Terran_Vulture_Spider_Mine && !target.isUndetected()
                && rangedUnit.groundRange >= ecgberht.Agents.VultureTactics.SAFE_MINE_CLEAR_MIN_DIST_PX) {
            return 11;
        }
        if (targetType == UnitType.Protoss_Carrier) {
            return 13;
        }
        if (targetType == UnitType.Protoss_Interceptor) {
            return 6;
        }
        if (rangedType == UnitType.Terran_Wraith) {
            if (target.flying) return targetType.isFlyingBuilding() ? 5 : 11;
        } else if (rangedType == UnitType.Terran_Goliath && target.flying)
            return targetType.isFlyingBuilding() ? 8 : 10;
        if (rangedType.isFlyer() && Util.isSiegeTank(target.unitType)) return 10;
        if (targetType == UnitType.Zerg_Lurker && target.detected) return 13;
        if (targetType == UnitType.Protoss_High_Templar || targetType == UnitType.Zerg_Defiler) return 12;
        if (targetType == UnitType.Protoss_Reaver || targetType == UnitType.Protoss_Arbiter) return 11;
        if (isStaticDefense(target)) {
            if (canAttack(target, rangedUnit)) {
                if (target.completed) return 9;
                return 10;
            } else if (target.completed) return 8;
            return 7;
        }
        if (canAttack(target, rangedUnit) && !targetType.isWorker()) {
            if (rangedUnit.getDistance(target) > 48 + getAttackRange(target, rangedUnit)) return 8;
            return 10;
        }
        if (targetType == UnitType.Terran_Dropship || targetType == UnitType.Protoss_Shuttle) return 10;
        if (targetType == UnitType.Terran_Science_Vessel || targetType == UnitType.Zerg_Scourge || targetType == UnitType.Protoss_Observer) {
            return 10;
        }
        if (targetType.isWorker()) {
            if (rangedType == UnitType.Terran_Vulture) return 11;
            if (target.unitType == UnitType.Terran_SCV) {
                if (target.unit.isRepairing()) return 11;
                if (target.unit.isConstructing()) {
                    if (getGs().getStrat().proxy) {
                        Unit build = target.unit.getBuildUnit();
                        if (build != null && (build.getType() == UnitType.Terran_Bunker || build.getType() == UnitType.Terran_Factory)) return 15;
                        return 13;
                    }
                    return 10;
                }
            }
            return 9;
        }
        if (targetType == UnitType.Protoss_Carrier || targetType == UnitType.Terran_Siege_Tank_Tank_Mode ||
                targetType == UnitType.Terran_Siege_Tank_Siege_Mode) {
            return 8;
        }
        if (targetType.isSpellcaster() || targetType.groundWeapon() != WeaponType.None || targetType.airWeapon() != WeaponType.None) {
            return 7;
        }
        if (targetType == UnitType.Protoss_Templar_Archives) return 7;
        if (targetType == UnitType.Zerg_Spawning_Pool) return 7;
        if (targetType.isResourceDepot()) {
            if (getGs().getStrat().proxy) return 3;
            else return 6;
        }
        if (targetType == UnitType.Protoss_Pylon) return 5;
        if (targetType == UnitType.Terran_Factory || targetType == UnitType.Terran_Armory) return 5;
        if (targetType.isBuilding() && (!target.completed || (target.visible && !target.unit.isPowered())) && !(targetType.isResourceDepot()
                || targetType.groundWeapon() != WeaponType.None || targetType.airWeapon() != WeaponType.None)) {
            return 2;
        }
        if (targetType.gasPrice() > 0) return 4;
        if (targetType.mineralPrice() > 0) return 3;
        return 1;
    }

    // Credits to SH
    public static int getAttackRange(UnitInfo attacker, UnitInfo target) {
        UnitType attackerType = attacker.unitType;
        if (attackerType == UnitType.Protoss_Reaver && !target.flying) return 8 * 32;
        if (attackerType == UnitType.Protoss_Carrier) return 8 * 32;
        if (attackerType == UnitType.Terran_Bunker) {
            return attacker.player.weaponMaxRange(WeaponType.Gauss_Rifle) + 32;
        }
        WeaponType weapon = getWeapon(attacker, target);
        if (weapon == WeaponType.None) return 0;
        return attacker.player.weaponMaxRange(weapon);
    }

    public static boolean isInOurBases(UnitInfo u) {
        if (u == null || u.lastTileposition == null || getGs().bwem == null || getGs().bwem.getMap() == null) return false;
        Area uArea = getGs().bwem.getMap().getArea(u.lastTileposition);
        if (uArea == null) return false;
        if (uArea.equals(getGs().enemyMainArea) || uArea.equals(getGs().enemyNaturalArea)) return false;
        for (Base b : getGs().CCs.keySet()) {
            if (b != null && b.getArea() != null && b.getArea().equals(uArea)) return true;
        }
        return getGs().naturalArea != null && uArea.equals(getGs().naturalArea);
    }

    public static boolean isResearched(TechType tech) {
        return getGs().getPlayer().hasResearched(tech);
    }


    public static int getDistance(Unit unit, Position target) {
        if (!unit.exists() || target == null) return Integer.MAX_VALUE;
        int xDist = unit.getLeft() - target.getX();
        if (xDist < 0) {
            xDist = target.getX() - (unit.getRight() + 1);
            if (xDist < 0) xDist = 0;
        }
        int yDist = unit.getTop() - target.getY();
        if (yDist < 0) {
            yDist = target.getY() - (unit.getBottom() + 1);
            if (yDist < 0) yDist = 0;
        }
        return new Position(0, 0).getApproxDistance(new Position(xDist, yDist));
    }
}





