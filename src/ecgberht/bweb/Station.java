package ecgberht.bweb;

import bwem.Area;
import bwem.Base;
import bwem.ChokePoint;
import ecgberht.Util.Util;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;

import java.util.*;

import static ecgberht.Ecgberht.getGs;

public class Station {
    private Base bwemBase;
    private Position resourceCentroid;
    private Position defenseCentroid;
    private Set<TilePosition> defenses = new LinkedHashSet<>();
    private Set<TilePosition> smallTiles = new HashSet<>();
    private Set<TilePosition> mediumTiles = new HashSet<>();
    private Set<TilePosition> largeTiles = new HashSet<>();
    private ChokePoint choke;
    private ChokePoint secondaryChoke;
    private boolean isMain = false;
    private boolean isNatural = false;

    public Station(Base base, boolean isMain, boolean isNatural) {
        this.bwemBase = base;
        this.isMain = isMain;
        this.isNatural = isNatural;
        this.resourceCentroid = base.getCenter();
        this.defenseCentroid = base.getCenter();
    }

    public void initialize() {
        int cnt = 0;
        int rx = 0, ry = 0;

        for (bwem.Mineral mineral : bwemBase.getMinerals()) {
            rx += mineral.getUnit().getPosition().getX();
            ry += mineral.getUnit().getPosition().getY();
            cnt++;
        }
        for (bwem.Geyser gas : bwemBase.getGeysers()) {
            rx += gas.getUnit().getPosition().getX();
            ry += gas.getUnit().getPosition().getY();
            cnt++;
        }

        if (cnt > 0) {
            resourceCentroid = new Position(rx / cnt, ry / cnt);
            defenseCentroid = resourceCentroid;
        }

        // Reserve CC footprint (4x3) + Comsat addon space (2x2 at x+4, y+1) + 1-tile mining buffer
        TilePosition loc = bwemBase.getLocation();
        BWEB.addReserve(loc, 4, 3);
        BWEB.addReserve(new TilePosition(loc.getX() + 4, loc.getY() + 1), 2, 2);

        // Reserve mineral line strip between CC and resources so blocks do not clog mining
        Position ccCenter = bwemBase.getCenter();
        for (bwem.Mineral m : bwemBase.getMinerals()) {
            reservePathBetween(ccCenter, m.getUnit().getPosition());
        }
        for (bwem.Geyser g : bwemBase.getGeysers()) {
            reservePathBetween(ccCenter, g.getUnit().getPosition());
        }

        findMineralLineDefenses();
    }

    private void reservePathBetween(Position from, Position to) {
        double dist = from.getDistance(to);
        int steps = Math.max(1, (int) (dist / 24.0));
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            int px = (int) (from.getX() + (to.getX() - from.getX()) * t);
            int py = (int) (from.getY() + (to.getY() - from.getY()) * t);
            TilePosition tp = new TilePosition(px / 32, py / 32);
            BWEB.addReserve(tp, 1, 1);
        }
    }

    /**
     * Pure mineral-line turret candidate scorer: favors interior tiles that cover both
     * minerals and CC within Missile Turret range (224px), while penalizing map-edge corners,
     * back-of-mineral traps, and tiles directly clogging the CC-to-mineral SCV strip.
     */
    public static double scoreMineralTurretCandidate(
            double distToResCenter,
            double distToCCCenter,
            double resToCCDist,
            boolean nearMapBorder) {
        double score = distToResCenter + 0.55 * Math.abs(distToCCCenter - 155.0);
        if (distToCCCenter < 112.0) score += 220.0;
        if (distToResCenter > 210.0) score += 250.0;
        if (distToCCCenter > resToCCDist + 48.0) score += 260.0;
        if (nearMapBorder) score += 180.0;
        return score;
    }

    private void findMineralLineDefenses() {
        if (resourceCentroid == null) return;
        TilePosition resTile = resourceCentroid.toTilePosition();
        TilePosition ccTile = bwemBase.getLocation();
        Area baseArea = bwemBase.getArea();
        int mapW = getGs().getGame().getBWMap().mapWidth();
        int mapH = getGs().getGame().getBWMap().mapHeight();
        double resToCCDist = resourceCentroid.getDistance(bwemBase.getCenter());

        List<TilePosition> candidates = new ArrayList<>();
        for (int dx = -6; dx <= 6; dx++) {
            for (int dy = -6; dy <= 6; dy++) {
                TilePosition t = new TilePosition(resTile.getX() + dx, resTile.getY() + dy);
                if (!BWEB.isPlaceable(UnitType.Terran_Missile_Turret, t, true)) continue;
                // Avoid overlapping CC (4x3) + Comsat addon (2x2 at +4, +1)
                if (overlapsRect(t.getX(), t.getY(), 2, 2, ccTile.getX(), ccTile.getY(), 4, 3)) continue;
                if (overlapsRect(t.getX(), t.getY(), 2, 2, ccTile.getX() + 4, ccTile.getY() + 1, 2, 2)) continue;
                Area tileArea = BWEB.mapBWEM.getMap().getArea(t);
                if (baseArea != null && tileArea != null && !tileArea.equals(baseArea)) continue;
                candidates.add(t);
            }
        }

        // Prefer interior turret spots covering minerals + geyser + CC without trapping behind minerals/map edges
        candidates.sort(Comparator.comparingDouble(t -> {
            Position center = new Position(t.getX() * 32 + 32, t.getY() * 32 + 32);
            double distRes = center.getDistance(resourceCentroid);
            double distCC = center.getDistance(bwemBase.getCenter());
            boolean nearBorder = t.getX() <= 1 || t.getY() <= 1 || t.getX() >= mapW - 3 || t.getY() >= mapH - 3;
            return scoreMineralTurretCandidate(distRes, distCC, resToCCDist, nearBorder);
        }));

        for (TilePosition cand : candidates) {
            if (defenses.size() >= 2) break;
            boolean tooClose = false;
            for (TilePosition existing : defenses) {
                if (existing.getDistance(cand) < 5.0) {
                    tooClose = true;
                    break;
                }
            }
            if (!tooClose) {
                defenses.add(cand);
                BWEB.addReserve(cand, 2, 2);
            }
        }
    }

    private static boolean overlapsRect(int x1, int y1, int w1, int h1, int x2, int y2, int w2, int h2) {
        return x1 < x2 + w2 && x1 + w1 > x2 && y1 < y2 + h2 && y1 + h1 > y2;
    }

    public Base getBase() { return bwemBase; }
    public Position getResourceCentroid() { return resourceCentroid; }
    public Position getDefenseCentroid() { return defenseCentroid; }
    public Set<TilePosition> getDefenses() { return defenses; }
    public Set<TilePosition> getSmallTiles() { return smallTiles; }
    public Set<TilePosition> getMediumTiles() { return mediumTiles; }
    public Set<TilePosition> getLargeTiles() { return largeTiles; }
    public ChokePoint getChoke() { return choke; }
    public ChokePoint getSecondaryChoke() { return secondaryChoke; }
    public boolean isMain() { return isMain; }
    public boolean isNatural() { return isNatural; }

    public void setResourceCentroid(Position p) { this.resourceCentroid = p; }
    public void setChoke(ChokePoint c) { this.choke = c; }
    public void setSecondaryChoke(ChokePoint c) { this.secondaryChoke = c; }
    public void setMain(boolean m) { this.isMain = m; }
    public void setNatural(boolean n) { this.isNatural = n; }

    public static class Stations {
        private static Station startMainStation = null;
        private static Station startNatStation = null;
        private static List<Station> stations = new ArrayList<>();
        private static List<Base> mainBases = new ArrayList<>();
        private static List<Base> natBases = new ArrayList<>();
        private static Map<Base, Station> baseToStation = new HashMap<>();

        public static void findStations() {
            stations.clear();
            mainBases.clear();
            natBases.clear();
            baseToStation.clear();
            startMainStation = null;
            startNatStation = null;

            for (Area area : BWEB.mapBWEM.getMap().getAreas()) {
                for (Base base : area.getBases()) {
                    if (base.isStartingLocation() || getGs().getGame().getBWMap().getStartPositions().contains(base.getLocation())) {
                        mainBases.add(base);
                    }
                }
            }

            Map<Base, Base> mainToNat = new HashMap<>();
            for (Base main : mainBases) {
                Base baseBest = null;
                double distBest = Double.MAX_VALUE;

                for (Area area : BWEB.mapBWEM.getMap().getAreas()) {
                    for (Base base : area.getBases()) {
                        if (mainBases.contains(base) || base.getGeysers().isEmpty() || base.getMinerals().size() < 5)
                            continue;

                        double dist = Util.getGroundDistance(base.getCenter(), main.getCenter());
                        if (dist != Integer.MAX_VALUE && dist < distBest && dist < 1600.0) {
                            distBest = dist;
                            baseBest = base;
                        }
                    }
                }
                if (baseBest != null) {
                    natBases.add(baseBest);
                    mainToNat.put(main, baseBest);
                }
            }

            Base ourStartBase = Util.getClosestBaseLocation(getGs().getPlayer().getStartLocation().toPosition());

            for (Base main : mainBases) {
                Station newStation = new Station(main, true, false);
                newStation.initialize();
                if (main.equals(ourStartBase)) {
                    newStation.setChoke(getGs().mainChoke);
                    startMainStation = newStation;
                } else {
                    Base nat = mainToNat.get(main);
                    newStation.setChoke(findChokeForMain(main, nat));
                }
                stations.add(newStation);
                baseToStation.put(main, newStation);
            }

            for (Base nat : natBases) {
                Station newStation = new Station(nat, false, true);
                newStation.initialize();
                if (getGs().naturalArea != null && nat.getArea().equals(getGs().naturalArea)) {
                    newStation.setChoke(getGs().naturalChoke);
                    startNatStation = newStation;
                } else {
                    newStation.setChoke(findChokeForNatural(nat, mainToNat));
                }
                stations.add(newStation);
                baseToStation.put(nat, newStation);
            }

            for (Area area : BWEB.mapBWEM.getMap().getAreas()) {
                for (Base base : area.getBases()) {
                    if (natBases.contains(base) || mainBases.contains(base)) continue;
                    Station newStation = new Station(base, false, false);
                    newStation.initialize();
                    stations.add(newStation);
                    baseToStation.put(base, newStation);
                }
            }

            if (startMainStation == null) {
                startMainStation = getClosestMainStation(getGs().getPlayer().getStartLocation().toPosition());
                if (startMainStation != null) startMainStation.setChoke(getGs().mainChoke);
            }
            if (startNatStation == null && startMainStation != null) {
                Base nat = mainToNat.get(startMainStation.getBase());
                if (nat != null) {
                    startNatStation = baseToStation.get(nat);
                    if (startNatStation != null && getGs().naturalChoke != null) {
                        startNatStation.setChoke(getGs().naturalChoke);
                    }
                }
            }
        }

        private static ChokePoint findChokeForMain(Base main, Base nat) {
            if (main == null || main.getArea() == null) return null;
            List<ChokePoint> chokes = main.getArea().getChokePoints();
            if (chokes.isEmpty()) return null;
            if (nat == null) return chokes.get(0);
            ChokePoint best = null;
            double bestDist = Double.MAX_VALUE;
            for (ChokePoint cp : chokes) {
                double d = Util.getGroundDistance(cp.getCenter().toPosition(), nat.getCenter());
                if (d < bestDist) {
                    bestDist = d;
                    best = cp;
                }
            }
            return best != null ? best : chokes.get(0);
        }

        private static ChokePoint findChokeForNatural(Base nat, Map<Base, Base> mainToNat) {
            if (nat == null || nat.getArea() == null) return null;
            Base ownerMain = null;
            for (Map.Entry<Base, Base> entry : mainToNat.entrySet()) {
                if (nat.equals(entry.getValue())) {
                    ownerMain = entry.getKey();
                    break;
                }
            }
            ChokePoint best = null;
            double farthestFromMain = -1.0;
            for (ChokePoint cp : nat.getArea().getChokePoints()) {
                if (cp.isBlocked()) continue;
                if (ownerMain != null && ownerMain.getArea() != null
                        && (cp.getAreas().getFirst().equals(ownerMain.getArea()) || cp.getAreas().getSecond().equals(ownerMain.getArea()))) {
                    continue;
                }
                double d = ownerMain != null ? cp.getCenter().toPosition().getDistance(ownerMain.getCenter()) : 0.0;
                if (d > farthestFromMain) {
                    farthestFromMain = d;
                    best = cp;
                }
            }
            return best;
        }

        public static Station getStation(Base base) {
            return baseToStation.get(base);
        }

        public static Station getClosestMainStation(Position pos) {
            Station best = null;
            double distBest = Double.MAX_VALUE;
            for (Station s : stations) {
                if (s.isMain()) {
                    double dist = s.getBase().getCenter().getDistance(pos);
                    if (dist < distBest) {
                        distBest = dist;
                        best = s;
                    }
                }
            }
            return best;
        }

        public static Station getClosestNaturalStation(TilePosition pos) {
            Station best = null;
            double distBest = Double.MAX_VALUE;
            for (Station s : stations) {
                if (s.isNatural()) {
                    double dist = s.getBase().getCenter().toTilePosition().getDistance(pos);
                    if (dist < distBest) {
                        distBest = dist;
                        best = s;
                    }
                }
            }
            return best;
        }

        public static List<Station> getStations() { return stations; }
        public static Station getStartingMain() { return startMainStation; }
        public static Station getStartingNatural() { return startNatStation; }
    }
}
