package ecgberht.Modules;

import bwapi.Position;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;
import ecgberht.Util.MutablePair;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import static ecgberht.Ecgberht.getGs;

public class EconomyManager {
    public Map<Unit, Integer> refineriesAssigned = new TreeMap<>();
    public Map<Unit, Integer> mineralsAssigned = new TreeMap<>();
    public Map<Position, Unit> blockingMinerals = new LinkedHashMap<>();
    
    public Map<Unit, Unit> repairerTask = new TreeMap<>();
    public Map<Unit, Unit> workerTask = new TreeMap<>();
    public Map<Unit, MutablePair<UnitType, TilePosition>> workerBuild = new HashMap<>();
    public Map<Unit, Unit> workerGas = new TreeMap<>();
    public Map<Unit, Unit> workerMining = new TreeMap<>();
    public Map<Unit, Position> workerDefenders = new TreeMap<>();
    
    public int mining;
    public int workerCountToSustain = 0;
    public MutablePair<Integer, Integer> deltaCash = new MutablePair<>(0, 0);
    public int blockerReserveFrame = -1000;

    /** Price of the building that blocks the enemy natural, while the scout asks for it. */
    public int blockerReserve() {
        return getGs().frameCount - blockerReserveFrame <= 1 ? UnitType.Terran_Engineering_Bay.mineralPrice() : 0;
    }

    /**
     * Recomputes reserved deltaCash directly from active workerBuild assignments so
     * resource reservations can never drift or leak permanently.
     */
    public void recomputeDeltaCash() {
        int m = blockerReserve();
        int g = 0;
        for (MutablePair<UnitType, TilePosition> entry : workerBuild.values()) {
            if (entry != null && entry.first != null && entry.first != UnitType.None) {
                m += entry.first.mineralPrice();
                g += entry.first.gasPrice();
            }
        }
        deltaCash.first = m;
        deltaCash.second = g;
    }
}




