package ecgberht;

import ecgberht.Clustering.Cluster;
import ecgberht.Simulation.SimInfo;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.unit.Bunker;
import org.openbw.bwapi4j.unit.Marine;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static ecgberht.Ecgberht.getGs;

public class SquadManager {

    public Map<Integer, Squad> squads = new TreeMap<>();

    public void createSquads(List<Cluster> friendly) {
        squads.clear();
        int counter = 0;
        for (Cluster c : friendly) {
            Squad s = new Squad(counter, new Position((int) c.modeX, (int) c.modeY), getGs().sim.getSimulation(c));
            squads.put(counter, s);
            counter++;
        }
    }

    void updateSquadOrderAndMicro() {
        if (getGs().getArmySize() > 5) {
            boolean hasVultureScout = ecgberht.Agents.VultureAgent.designatedScout != null
                    && ecgberht.Agents.VultureAgent.designatedScout.unit.exists()
                    && getGs().mil.agents.containsValue(ecgberht.Agents.VultureAgent.designatedScout);
            if (hasVultureScout && getGs().designatedBaseScout != null) {
                org.openbw.bwapi4j.unit.Unit oldScout = getGs().designatedBaseScout.myUnit;
                getGs().mil.agents.remove(oldScout);
                if (oldScout.exists()) {
                    if (oldScout.getType() == org.openbw.bwapi4j.type.UnitType.Terran_Wraith
                            && !getGs().getStrat().name.equals("PlasmaWraithHell")) {
                        getGs().mil.agents.put(oldScout, new ecgberht.Agents.WraithAgent(oldScout, getGs().pickShipName()));
                    } else {
                        UnitInfo oldUI = getGs().unitStorage.getAllyUnits().get(oldScout);
                        if (oldUI != null) getGs().mil.myArmy.add(oldUI);
                    }
                }
                getGs().designatedBaseScout = null;
            }
            if (!hasVultureScout && (getGs().designatedBaseScout == null || !getGs().designatedBaseScout.myUnit.exists())) {
                UnitInfo scoutInfo = null;
                for (Squad s : squads.values()) {
                    for (UnitInfo u : s.members) {
                        if (u.unit.getType() == org.openbw.bwapi4j.type.UnitType.Terran_Marine) {
                            boolean assignedToBunker = getGs().tech.DBs.values().stream().anyMatch(set -> set.contains(u));
                            if (assignedToBunker) continue;
                            scoutInfo = u;
                            break;
                        }
                    }
                    if (scoutInfo != null) {
                        s.members.remove(scoutInfo);
                        break;
                    }
                }
                if (scoutInfo == null) {
                    for (Map.Entry<org.openbw.bwapi4j.unit.Unit, ecgberht.Agents.Agent> entry : getGs().mil.agents.entrySet()) {
                        org.openbw.bwapi4j.unit.Unit u = entry.getKey();
                        if (u.getType() == org.openbw.bwapi4j.type.UnitType.Terran_Wraith) {
                            if (entry.getValue() instanceof ecgberht.Agents.WraithAgent) {
                                getGs().shipNames.add(((ecgberht.Agents.WraithAgent) entry.getValue()).name);
                            }
                            scoutInfo = getGs().unitStorage.getAllyUnits().get(u);
                            break;
                        }
                    }
                }

                if (scoutInfo != null) {
                    getGs().designatedBaseScout = new ecgberht.Agents.BaseScoutAgent(scoutInfo.unit);
                    getGs().mil.agents.put(scoutInfo.unit, getGs().designatedBaseScout);
                    getGs().mil.myArmy.remove(scoutInfo);
                }
            }
        }

        squads.values().stream().filter(u -> !u.members.isEmpty()).forEach(Squad::updateSquad);
        squads.values().stream().filter(u -> !u.members.isEmpty()).forEach(Squad::runSquad);
    }

    void updateBunkers() { // TODO improve
        for (Map.Entry<Bunker, Set<UnitInfo>> bunker : getGs().tech.DBs.entrySet()) {
            UnitInfo bunkerUI = getGs().unitStorage.getAllyUnits().get(bunker.getKey());
            if (bunkerUI == null) continue;
            SimInfo bunkerSim = getGs().sim.getSimulation(bunkerUI, SimInfo.SimType.MIX);
            if (!bunkerSim.enemies.isEmpty()) {
                if (bunker.getValue().size() < 4) {
                    Marine closest = null;
                    double bestDist = Double.MAX_VALUE;
                    for (UnitInfo u : bunkerSim.allies) {
                        if (!(u.unit instanceof Marine)) continue;
                        double dist = u.getDistance(bunker.getKey());
                        if (dist < bestDist) {
                            closest = (Marine) u.unit;
                            bestDist = dist;
                        }
                    }
                    if (closest != null) {
                        UnitInfo closestUI = getGs().unitStorage.getAllyUnits().get(closest);
                        if (closestUI != null) {
                            bunker.getValue().add(closestUI);
                            bunkerSim.allies.remove(closestUI);
                            closest.rightClick(bunker.getKey(), false);
                        }
                    }
                }
            } else {
                bunker.getKey().unloadAll();
                bunkerSim.allies.addAll(bunker.getValue());
                bunker.getValue().clear();
            }
        }
    }
}




