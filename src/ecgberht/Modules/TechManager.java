package ecgberht.Modules;

import ecgberht.UnitInfo;
import bwapi.Order;
import bwapi.Unit;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public class TechManager {
    public Set<Unit> MBs = new TreeSet<>();
    public Set<Unit> Fs = new TreeSet<>();
    public Set<Unit> UBs = new TreeSet<>();
    public Set<Unit> Ps = new TreeSet<>();
    public Set<Unit> CSs = new TreeSet<>();
    public Set<Unit> Ts = new TreeSet<>();
    public Map<Unit, Set<UnitInfo>> DBs = new TreeMap<>();
    
    public Set<Unit> buildingLot = new TreeSet<>();
    public Map<Unit, Integer> buildersLost = new TreeMap<>();
    public Unit chosenBuildingLot = null;
    public Unit chosenBuildingAddon = null;
    public Unit chosenUnitUpgrader = null;
    
    public int builtBuildings;
    public int builtRefinery;

    public int availableScans() {
        return CSs.stream().filter(s -> s.getOrder() != Order.CastScannerSweep).mapToInt(s -> s.getEnergy() / 50).sum();
    }
}
