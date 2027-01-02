package ecgberht.Simulation;

import bwapi.Position;
import ecgberht.Clustering.Cluster;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.ass.Agent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;

public class SimInfo {

    public SimType type = SimType.MIX;
    public Set<UnitInfo> allies = new TreeSet<>();
    public Set<UnitInfo> enemies = new TreeSet<>();
    public Cluster allyCluster;
    MutablePair<Integer, Integer> preSimScore;
    MutablePair<Integer, Integer> postSimScore;
    MutablePair<Collection<Agent>, Collection<Agent>> stateBefore = new MutablePair<>(new ArrayList<>(), new ArrayList<>());
    MutablePair<Collection<Agent>, Collection<Agent>> stateAfter = new MutablePair<>(new ArrayList<>(), new ArrayList<>());
    public boolean lose = false;
    boolean clearWin;
    /** The simulation of the whole group, when this one has the same units. */
    SimInfo repeated;
    /** How far our army moves before the fight, or null when it fights where it stands. */
    Position shift;
    /** Our Tanks siege before the enemy arrives. */
    boolean sieged;

    SimInfo(Cluster friend) {
        this.allyCluster = friend;
    }

    SimInfo() {
    }

    public enum SimType {GROUND, AIR, MIX}
}





