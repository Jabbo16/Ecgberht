package ecgberht;

import bwem.Area;
import bwem.BWEM;
import bwem.Base;
import ecgberht.Util.Util;
import org.openbw.bwapi4j.Player;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.unit.MineralPatch;
import org.openbw.bwapi4j.unit.ResourceDepot;
import org.openbw.bwapi4j.unit.Unit;

import java.util.*;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class BaseManager {

    private Map<Base, Garrison> garrisons = new HashMap<>();

    BaseManager(BWEM bwem) {
        if (bwem != null && bwem.getMap() != null) {
            int totalAreas = bwem.getMap().getAreas().size();
            Area startArea = (getGs().self != null && getGs().getGame().getBWMap().isValidPosition(getGs().self.getStartLocation()))
                    ? bwem.getMap().getArea(getGs().self.getStartLocation()) : null;
            bwem.getMap().getBases().forEach(b -> garrisons.put(b, new Garrison(b, totalAreas, startArea)));
        }
        updateGarrisons();
    }

    void updateGarrisons() {
        for (Garrison g : garrisons.values()) {
            if (getGs().getGame().getBWMap().isVisible(g.tile)) g.lastFrameVisible = getGs().frameCount;
        }
    }

    void onCreate(ResourceDepot depot) {
        Base b = Util.getClosestBaseLocation(depot.getPosition());
        if (b == null) return;
        Garrison g = garrisons.get(b);
        if (g == null) return;
        g.lastFrameVisible = getGs().frameCount;
        g.player = depot.getPlayer();
        g.depot = depot;
    }

    void onDestroy(ResourceDepot depot) {
        Base b = Util.getClosestBaseLocation(depot.getPosition());
        if (b == null) return;
        Garrison g = garrisons.get(b);
        if (g == null) return;
        g.lastFrameVisible = getGs().frameCount;
        g.player = null;
        g.depot = null;
    }

    public List<Garrison> getMyBases() {
        return garrisons.values().stream().filter(u -> getGs().self.equals(u.player)).collect(Collectors.toList());
    }

    public List<Garrison> getEnemyBases() {
        Player enemy = getGs().getIH() != null ? getGs().getIH().enemy() : null;
        if (enemy == null) return Collections.emptyList();
        return garrisons.values().stream().filter(u -> enemy.equals(u.player)).collect(Collectors.toList());
    }

    public List<Garrison> getEnemyBasesSorted() {
        Player enemy = getGs().getIH() != null ? getGs().getIH().enemy() : null;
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
                        org.openbw.bwapi4j.Position enemyMain = getGs().enemyMainBase.getLocation().toPosition();
                        double dist1 = g1.tile.toPosition().getDistance(enemyMain);
                        double dist2 = g2.tile.toPosition().getDistance(enemyMain);
                        score1 *= 1.0 + 0.5 / (1.0 + dist1 / 1500.0);
                        score2 *= 1.0 + 0.5 / (1.0 + dist2 / 1500.0);
                    }
                    return Double.compare(score2, score1);
                }).collect(Collectors.toList());
    }

    public class Garrison {
        public Base base;
        public TilePosition tile;
        public Set<MineralPatch> minerals = new TreeSet<>();
        public Map<Unit, Boolean> geysers = new TreeMap<>();
        public Area area;
        public Player player;
        public boolean starting;
        public boolean island;
        public int lastFrameVisible = 0;
        public ResourceDepot depot = null;

        Garrison(Base bwemBase, int totalAreas, Area startArea) {
            base = bwemBase;
            tile = base.getLocation();
            base.getMinerals().forEach(t -> minerals.add((MineralPatch) t.getUnit()));
            base.getGeysers().forEach(t -> geysers.put(t.getUnit(), false));
            area = base.getArea();
            starting = base.isStartingLocation() || getGs().getGame().getBWMap().getStartPositions().contains(tile);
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






