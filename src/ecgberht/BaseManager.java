package ecgberht;

import bwem.Area;
import bwem.BWEM;
import bwem.Base;
import ecgberht.Util.Util;
import bwapi.Player;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.Unit;

import java.util.*;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class BaseManager {

    private Map<Base, Garrison> garrisons = new HashMap<>();

    BaseManager(BWEM bwem) {
        if (bwem != null && bwem.getMap() != null) {
            int totalAreas = bwem.getMap().getAreas().size();
            Area startArea = (getGs().self != null && getGs().self.getStartLocation().isValid(getGs().getGame()))
                    ? bwem.getMap().getArea(getGs().self.getStartLocation()) : null;
            bwem.getMap().getBases().forEach(b -> garrisons.put(b, new Garrison(b, totalAreas, startArea)));
        }
        updateGarrisons();
    }

    void updateGarrisons() {
        for (Garrison g : garrisons.values()) {
            if (getGs().getGame().isVisible(g.tile)) g.lastFrameVisible = getGs().frameCount;
        }
    }

    void onCreate(Unit depot) {
        // It joins its base when it lands there
        if (getGs().self.equals(depot.getPlayer()) && getGs().isHomeCommandCenter(depot)) return;
        Base b = Util.getClosestBaseLocation(depot.getPosition());
        if (b == null) return;
        Garrison g = garrisons.get(b);
        if (g == null) return;
        g.lastFrameVisible = getGs().frameCount;
        g.player = depot.getPlayer();
        g.depot = depot;
    }

    void onDestroy(Unit depot) {
        Base b = Util.getClosestBaseLocation(depot.getPosition());
        if (b == null) return;
        Garrison g = garrisons.get(b);
        if (g == null) return;
        if (getGs().self.equals(g.player) && !depot.equals(g.depot)) return;
        g.lastFrameVisible = getGs().frameCount;
        g.player = null;
        g.depot = null;
    }

    public List<Garrison> getMyBases() {
        return garrisons.values().stream().filter(u -> getGs().self.equals(u.player)).collect(Collectors.toList());
    }

    public List<Garrison> getEnemyBases() {
        Player enemy = getGs().getGame() != null ? getGs().getGame().enemy() : null;
        if (enemy == null) return Collections.emptyList();
        return garrisons.values().stream().filter(u -> enemy.equals(u.player)).collect(Collectors.toList());
    }

    public List<Garrison> getEnemyBasesSorted() {
        Player enemy = getGs().getGame() != null ? getGs().getGame().enemy() : null;
        if (enemy == null) return Collections.emptyList();
        return garrisons.values().stream().filter(u -> enemy.equals(u.player))
                .sorted(Comparator.comparing(Garrison::frameVisibleDiff).reversed()).collect(Collectors.toList());
    }

    public List<Garrison> getScoutingBasesSorted() {
        return garrisons.values().stream().filter(u -> u.player == null)
                .sorted((g1, g2) -> {
                    if (getGs().enemyMainBase == null) {
                        if (g1.starting && !g2.starting) return -1;
                        if (!g1.starting && g2.starting) return 1;
                    }
                    double score1 = g1.frameVisibleDiff();
                    double score2 = g2.frameVisibleDiff();
                    if (getGs().enemyMainBase != null && getGs().enemyMainBase.getLocation() != null) {
                        Position enemyMain = getGs().enemyMainBase.getLocation().toPosition();
                        double dist1 = g1.tile.toPosition().getApproxDistance(enemyMain);
                        double dist2 = g2.tile.toPosition().getApproxDistance(enemyMain);
                        score1 *= 1.0 + 0.5 / (1.0 + dist1 / 1500.0);
                        score2 *= 1.0 + 0.5 / (1.0 + dist2 / 1500.0);
                    }
                    return Double.compare(score2, score1);
                }).collect(Collectors.toList());
    }

    public class Garrison {
        public Base base;
        public TilePosition tile;
        public Set<Unit> minerals = new TreeSet<>();
        public Map<Unit, Boolean> geysers = new TreeMap<>();
        public Area area;
        public Player player;
        public boolean starting;
        public boolean island;
        public int lastFrameVisible = 0;
        public Unit depot = null;

        Garrison(Base bwemBase, int totalAreas, Area startArea) {
            base = bwemBase;
            tile = base.getLocation();
            base.getMinerals().forEach(t -> minerals.add(t.getUnit()));
            base.getGeysers().forEach(t -> geysers.put(t.getUnit(), false));
            area = base.getArea();
            starting = base.isStartingLocation() || getGs().getGame().getStartLocations().contains(tile);
            boolean sameAsStart = area != null && area.equals(startArea);
            int neighbors = area != null ? area.getAccessibleNeighbors().size() : 0;
            island = ecgberht.Util.ScenarioDetector.isIslandArea(totalAreas, neighbors, sameAsStart);
            if (getGs().self != null && getGs().self.getStartLocation().equals(tile)) player = getGs().self;
            lastFrameVisible = getGs().frameCount;
        }

        int frameVisibleDiff() {
            return getGs().frameCount - lastFrameVisible;
        }
    }
}






