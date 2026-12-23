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
    public int frameSpentMinerals = 0;
    public int frameSpentGas = 0;

    public void resetFrameSpend() {
        frameSpentMinerals = 0;
        frameSpentGas = 0;
    }

    public void recordFrameSpend(int minerals, int gas) {
        if (minerals > 0) frameSpentMinerals += minerals;
        if (gas > 0) frameSpentGas += gas;
    }

    /**
     * Recomputes reserved deltaCash directly from active workerBuild assignments so
     * resource reservations can never drift or leak permanently.
     */
    public void recomputeDeltaCash() {
        int m = 0;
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




