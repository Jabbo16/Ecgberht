package ecgberht.Simulation;

import ecgberht.Clustering.Cluster;
import ecgberht.Clustering.MeanShift;
import ecgberht.ConfigManager;
import ecgberht.IntelligenceAgency;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import org.bk.ass.sim.Agent;
import org.bk.ass.sim.BWAPI4JAgentFactory;
import org.bk.ass.sim.Evaluator;
import org.bk.ass.sim.Simulator;
import org.openbw.bwapi4j.BW;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.*;
import org.openbw.bwapi4j.unit.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class SimulationTheory {

    public long time;
    private List<Cluster> friendly = new ArrayList<>();
    private List<Cluster> enemies = new ArrayList<>();
    private List<SimInfo> simulations = new ArrayList<>();
    private Simulator simulator;
    private BWAPI4JAgentFactory factory;
    private Evaluator evaluator;
    private int radius = UnitType.Terran_Siege_Tank_Siege_Mode.groundWeapon().maxRange();
    private int simFrames = 300;
    private int iterations = 4;

    private int lastSimFrame = -100;
    private static final int SIM_CACHE_INTERVAL_FRAMES = 6;

    public SimulationTheory(BW bw) {
        simulator = new Simulator.Builder().build();
        evaluator = new Evaluator();
        factory = new BWAPI4JAgentFactory(bw.getBWMap());
        if (ConfigManager.getConfig().ecgConfig.sscait) {
            simFrames = 300;
            iterations = 0;
        }
        Race enemyRace = bw.getInteractionHandler().enemy() != null
                ? bw.getInteractionHandler().enemy().getRace()
                : Race.Unknown;
        switch (enemyRace) {
            case Zerg:
                radius = UnitType.Zerg_Sunken_Colony.groundWeapon().maxRange();
                break;
            case Terran:
                radius = UnitType.Terran_Missile_Turret.airWeapon().maxRange();
                break;
            case Protoss:
                radius = UnitType.Protoss_Photon_Cannon.groundWeapon().maxRange();
                break;
            case Unknown:
                radius = UnitType.Terran_Siege_Tank_Siege_Mode.groundWeapon().maxRange();
                break;
        }
    }

    private void updateRadius() {
        if (radius == UnitType.Terran_Siege_Tank_Siege_Mode.groundWeapon().maxRange()) return;
        if (Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode) > 0) {
            if (getGs().getPlayer().hasResearched(TechType.Tank_Siege_Mode)) {
                radius = UnitType.Terran_Siege_Tank_Siege_Mode.groundWeapon().maxRange();
                return;
            }
        }
        switch (getGs().enemyRace) {
            case Zerg:
                if (getGs().getPlayer().hasResearched(TechType.Irradiate)) {
                    radius = WeaponType.Irradiate.maxRange();
                    return;
                }
                break;
            case Terran:
                if (getGs().getStrat() != null && getGs().getStrat().proxy && radius == UnitType.Terran_Missile_Turret.airWeapon().maxRange()) {
                    radius -= 32;
                }
                if (IntelligenceAgency.enemyHasType(UnitType.Terran_Siege_Tank_Tank_Mode)) {
                    radius = UnitType.Terran_Siege_Tank_Siege_Mode.groundWeapon().maxRange();
                    return;
                }
                break;
            case Protoss:
                if (getGs().getPlayer().hasResearched(TechType.EMP_Shockwave)) {
                    radius = WeaponType.EMP_Shockwave.maxRange();
                    return;
                }
                break;
        }
    }

    /**
     * Clears all the info, clusters, SimInfos and the simulator
     */
    private void reset() {
        friendly.clear();
        enemies.clear();
        simulations.clear();
    }

    /**
     * Using allied and enemy units create the clusters with them
     */
    private void createClusters() {
        // Friendly Clusters
        List<UnitInfo> myUnits = new ArrayList<>();
        for (UnitInfo u : getGs().mil.myArmy) {
            if (u != null && isArmyUnit(u.unit)) myUnits.add(u);
        }
        getGs().tech.DBs.keySet().stream()
                .map(b -> getGs().unitStorage.getAllyUnits().get(b))
                .filter(u -> u != null && u.unit.exists())
                .forEach(myUnits::add); // Bunkers
        getGs().mil.agents.values().stream()
                .map(g -> g.unitInfo)
                .filter(u -> u != null && u.unit.exists())
                .forEach(myUnits::add); // mil.agents
        MeanShift clustering = new MeanShift(myUnits, radius);
        friendly = clustering.run(iterations);
        // Enemy Clusters
        List<UnitInfo> enemyUnits = new ArrayList<>();
        for (UnitInfo u : getGs().unitStorage.getEnemyUnits().values()) {
            if (u == null || !u.lastPositionValid || u.lastPosition == null || u.unitType == null) continue;
            if (getGs().getStrat().proxy && u.unitType.isWorker() && (Util.isInOurBases(u) && !u.unit.isAttacking()))
                continue;
            if (u.unitType == UnitType.Zerg_Larva || (u.unitType == UnitType.Zerg_Egg && !u.player.isNeutral()))
                continue;
            if (Util.isStaticDefense(u.unitType) || u.burrowed || u.unitType == UnitType.Terran_Siege_Tank_Siege_Mode
                    || getGs().frameCount - u.lastVisibleFrame <= 24 * 4)
                enemyUnits.add(u);
        }
        clustering = new MeanShift(enemyUnits, radius);
        enemies = clustering.run(iterations);
    }

    private boolean isArmyUnit(Unit u) {
        try {
            if (u == null || !u.exists()) return false;
            if (u instanceof SCV && (getGs().getStrat().name.equals("ProxyBBS") || getGs().getStrat().name.equals("ProxyEightRax")))
                return true;
            if (u instanceof MobileUnit && ((MobileUnit) u).getTransport() != null) return false;
            return u instanceof Marine || u instanceof Medic || u instanceof SiegeTank || u instanceof Firebat
                    || u instanceof Vulture || u instanceof Wraith || u instanceof Goliath || u instanceof Dropship
                    || u instanceof Valkyrie || u instanceof Ghost || u.getType() == UnitType.Terran_Battlecruiser;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    /**
     * Pure memory-safe validity check for cached enemy units inside combat simulations.
     * Prevents wiping fogged enemy units on cached frames (raw BWAPI {@code unit.exists()}
     * returns {@code false} for every fogged enemy), which previously caused 2-frame
     * ATTACK -> ADVANCE and BaseScout Combat <-> Scout flickering.
     */
    public static boolean isCachedEnemyStillValid(
            boolean stillTrackedInMemory,
            boolean lastPositionValid,
            boolean isStaticDefense,
            boolean burrowed,
            boolean isSiegedTank,
            int framesSinceVisible) {
        if (!stillTrackedInMemory || !lastPositionValid) return false;
        return isStaticDefense || burrowed || isSiegedTank || framesSinceVisible <= 24 * 6;
    }

    private boolean isCachedEnemyValid(UnitInfo u, int frame) {
        if (u == null || u.unit == null || u.unitType == null) return false;
        boolean tracked = getGs().unitStorage.getEnemyUnits().containsKey(u.unit);
        return isCachedEnemyStillValid(
                tracked,
                u.lastPositionValid,
                Util.isStaticDefense(u.unitType),
                u.burrowed,
                u.unitType == UnitType.Terran_Siege_Tank_Siege_Mode,
                frame - u.lastVisibleFrame);
    }

    /**
     * Main method that runs every frame
     * If needed creates the clusters and SimInfos and run the simulations on them
     */
    public void onFrameSim() {
        time = System.currentTimeMillis();
        int frame = getGs().frameCount;
        boolean canReuseCache = !friendly.isEmpty()
                && frame - lastSimFrame < SIM_CACHE_INTERVAL_FRAMES
                && frame > 0;
        if (canReuseCache) {
            // Prune destroyed units from cached clusters/simulations using memory abstraction for enemies
            friendly.forEach(c -> c.units.removeIf(u -> u == null || u.unit == null || !u.unit.exists()));
            friendly.removeIf(c -> c.units.isEmpty());
            enemies.forEach(c -> c.units.removeIf(u -> !isCachedEnemyValid(u, frame)));
            enemies.removeIf(c -> c.units.isEmpty());
            simulations.forEach(s -> {
                s.allies.removeIf(u -> u == null || u.unit == null || !u.unit.exists());
                s.enemies.removeIf(u -> !isCachedEnemyValid(u, frame));
            });
            if (!friendly.isEmpty()) {
                getGs().sqManager.createSquads(friendly);
                time = System.currentTimeMillis() - time;
                return;
            }
        }
        lastSimFrame = frame;
        updateRadius();
        reset();
        createClusters();
        if (!friendly.isEmpty()) {
            createSimInfos();
            doSimASS();
            getGs().sqManager.createSquads(friendly);
        } else {
            getGs().sqManager.squads.clear();
        }
        time = System.currentTimeMillis() - time;
    }

    /**
     * Checks if there is no need to do extra work simulating, useful to save cpu power
     *
     * @return True if there is no need for running {@link #onFrameSim()}, else returns false
     */
    private boolean noNeedForSim() {
        int workerThreats = 0;
        if ((friendly.isEmpty() || enemies.isEmpty()) && getGs().mil.agents.isEmpty()) return true;
        for (UnitInfo u : getGs().unitStorage.getVisibleEnemyUnits()) {
            if (u.unitType == null) continue;
            if (u.unitType.isBuilding()) {
                if (u.unitType.canAttack() || u.unitType == UnitType.Terran_Bunker) return false;
                continue;
            }
            if ((u.unitType.canAttack() && !u.unitType.isWorker()) || workerThreats > 1) return false;
            if (u.unitType.isWorker() && u.unit instanceof Worker && ((Worker) u.unit).isAttacking()) workerThreats++;
        }
        return true;
    }

    private boolean closeClusters(Cluster c1, Cluster c2) {
        return Util.broodWarDistance(c1.mode(), c2.mode()) <= radius + Math.max(c1.maxDistFromCenter, c2.maxDistFromCenter) * 1.3;
    }

    /**
     * Using the clusters creates different SimInfos based on distance between them
     */
    private void createSimInfos() {
        for (Cluster friend : friendly) {
            if (friend.units.isEmpty()) continue;
            SimInfo aux = new SimInfo(friend);
            for (Cluster enemy : enemies) {
                if (enemy.units.isEmpty()) continue;
                if (closeClusters(friend, enemy)) aux.enemies.addAll(enemy.units);
            }
            aux.allies.addAll(friend.units);
            simulations.add(aux);
        }
        List<SimInfo> newSims = new ArrayList<>();
        for (SimInfo s : simulations) {
            SimInfo air = new SimInfo();
            SimInfo ground = new SimInfo();
            for (UnitInfo u : s.allies) {
                if (u.flying) air.allies.add(u);
                else ground.allies.add(u);
            }
            boolean emptyAir = air.allies.isEmpty();
            boolean emptyGround = ground.allies.isEmpty();
            if (emptyAir && emptyGround) continue;
            for (UnitInfo u : s.enemies) {
                if (u.unit instanceof AirAttacker || u.unitType == UnitType.Terran_Bunker
                        || u.unitType == UnitType.Protoss_Carrier) {
                    air.enemies.add(u);
                }
                if (u.unit instanceof GroundAttacker || u.unitType == UnitType.Terran_Bunker
                        || u.unitType == UnitType.Zerg_Creep_Colony
                        || u.unitType == UnitType.Protoss_Carrier
                        || u.unitType == UnitType.Protoss_Reaver) {
                    ground.enemies.add(u);
                }
            }
            air.type = SimInfo.SimType.AIR;
            newSims.add(air);
            ground.type = SimInfo.SimType.GROUND;
            newSims.add(ground);
        }
        if (!newSims.isEmpty()) simulations.addAll(newSims);
    }

    private MutablePair<Integer, Integer> scores() {
        ToIntFunction<Agent> score = a -> {
            PlayerUnit unit = (PlayerUnit) a.getUserObject();
            if (unit == null || a.getHealth() <= 0) return 0;
            if (unit.getType().maxHitPoints() == 0) return 0;
            UnitType unitType = unit.getType();
            int result = (unitType.destroyScore() * (a.getHealth() * 3 + a.getShields() + 1)) / (
                    (unitType.maxHitPoints() * 3) + unitType.maxShields());
            if (unitType == UnitType.Terran_Bunker) result += UnitType.Terran_Marine.destroyScore() * 4;
            return result;
        };
        return new MutablePair<>(simulator.getAgentsA().stream().mapToInt(score).sum(),
                simulator.getAgentsB().stream().mapToInt(score).sum());
    }

    /**
     * Updates the SimInfos created with the results of the ASS simulations
     */
    private void doSimASS() {
        int totalScans = getGs().tech.CSs.stream().filter(s -> s.getOrder() != Order.CastScannerSweep).mapToInt(s -> s.getEnergy() / 50).sum();
        for (SimInfo s : simulations) {
            try {
                simulator.reset();
                if (s.enemies.isEmpty()) continue;
                int simScans = totalScans;
                for (UnitInfo u : s.allies) {
                    Agent jU = factory.of(u.unit);
                    simulator.addAgentA(jU);
                    s.stateBefore.first.add(jU);
                }
                boolean hasAllyDetector = s.allies.stream().anyMatch(a -> a.unit instanceof ScienceVessel);
                List<Position> coveredScanCenters = new ArrayList<>();
                for (UnitInfo u : s.enemies) {
                    if (u.unitType.isWorker() && u.visible && !u.unit.isAttacking()) continue;
                    if (u.unitType.isBuilding() && !u.completed) continue;
                    boolean canFight = Util.isStaticDefense(u) || u.unitType.canAttack()
                            || u.unitType == UnitType.Protoss_Carrier || u.unitType == UnitType.Protoss_Reaver;
                    if (u.unitType == UnitType.Zerg_Creep_Colony || !canFight)
                        continue;
                    if (!u.detected && (u.unitType == UnitType.Protoss_Dark_Templar || u.burrowed || u.cloaked)) {
                        if (hasAllyDetector) {
                            // Friendly Science Vessel in cluster provides live detection
                        } else {
                            boolean coveredByExistingScan = false;
                            if (u.lastPosition != null) {
                                for (Position sc : coveredScanCenters) {
                                    if (sc.getDistance(u.lastPosition) <= 300) {
                                        coveredByExistingScan = true;
                                        break;
                                    }
                                }
                            }
                            if (!coveredByExistingScan) {
                                if (simScans >= 1) {
                                    simScans -= 1;
                                    if (u.lastPosition != null) coveredScanCenters.add(u.lastPosition);
                                } else {
                                    s.lose = true;
                                    break;
                                }
                            }
                        }
                    }
                    Agent jU = factory.of(u.unit);
                    simulator.addAgentB(jU);
                    s.stateBefore.second.add(jU);
                }
                if (s.lose) continue;
                s.preSimScore = scores();
                double estimate = evaluator.evaluate(s.stateBefore.first, s.stateBefore.second);
                if (estimate < 0.1) {
                    s.lose = true;
                    continue;
                }
                if (estimate > 0.6) continue;
                simulator.simulate(simFrames);
                s.postSimScore = scores();
                s.stateAfter = new MutablePair<>(simulator.getAgentsA(), simulator.getAgentsB());
                int ourLosses = s.preSimScore.first - s.postSimScore.first;
                int enemyLosses = s.preSimScore.second - s.postSimScore.second;
                if (s.stateAfter.first.isEmpty()) {
                    s.lose = true;
                    continue;
                }
                if (enemyLosses > ourLosses * 1.15) continue;
                simulator.simulate(simFrames);
                s.postSimScore = scores();
                s.stateAfter = new MutablePair<>(simulator.getAgentsA(), simulator.getAgentsB());
                if (s.stateAfter.first.isEmpty()) s.lose = true;
                else if (getGs().getStrat().name.equals("ProxyBBS")) s.lose = !scoreCalcASS(s, 1.05);
                else if (getGs().getStrat().name.equals("ProxyEightRax")) s.lose = !scoreCalcASS(s, 1.15);
                else s.lose = !scoreCalcASS(s, 1.35);
            } catch (Exception e) {
                System.err.println("Simulator ASS exception");
                e.printStackTrace();
            }

        }
    }

    /**
     * Given a SimInfo and a rate deduces if a battle is won by the bot using ASS
     *
     * @param s    SimInfo simulated
     * @param rate Rate or ratio for comparing enemy and ally units score
     * @return True if the battle simulated is advantageous for the bot
     */
    private boolean scoreCalcASS(SimInfo s, double rate) {
        return ((s.preSimScore.second - s.postSimScore.second) >= (s.preSimScore.first - s.postSimScore.first) * rate);
    }

    /**
     * Draws a cluster on the screen
     *
     * @param c    The cluster to be drawn
     * @param ally If true draws the cluster using green lines otherwise red lines
     * @param id   Cluster identifier
     */
    private void drawCluster(Cluster c, boolean ally, int id) {
        Color color = Color.RED;
        if (ally) color = Color.GREEN;
        Position centroid = new Position((int) c.modeX, (int) c.modeY);
        getGs().getGame().getMapDrawer().drawCircleMap(centroid, 4, color, true);
        //getGs().getGame().getMapDrawer().drawTextMap(centroid.add(new Position(0, 5)), ColorUtil.formatText(Integer.toString(id), ColorUtil.White));
        for (UnitInfo u : c.units)
            getGs().getGame().getMapDrawer().drawLineMap(u.lastPosition, centroid, color);
    }

    /**
     * Draws the clusters created on the screen
     */
    public void drawClusters() {
        int cluster = 0;
        for (Cluster c : friendly) {
            drawCluster(c, true, cluster);
            cluster++;
        }
        cluster = 0;
        for (Cluster c : enemies) {
            drawCluster(c, false, cluster);
            cluster++;
        }
    }

    // TODO improve and search for bunkers SimInfos
    public MutablePair<Boolean, Boolean> simulateDefenseBattle(Set<UnitInfo> friends, Set<UnitInfo> enemies, int frames, boolean bunker) {
        // Without an army there is nothing to lose, and the scores below would count that as a win
        if (friends.isEmpty()) return new MutablePair<>(false, false);
        simulator.reset();
        MutablePair<Boolean, Boolean> result = new MutablePair<>(true, false);
        for (UnitInfo u : friends) {
            if (u != null && u.unit != null && u.unit.exists()) simulator.addAgentA(factory.of(u.unit));
        }
        for (UnitInfo u : enemies) {
            if (u != null && u.unit != null && u.visible && u.unit.exists()) simulator.addAgentB(factory.of(u.unit));
        }
        MutablePair<Integer, Integer> presim_scores = scores();
        simulator.simulate(frames);
        MutablePair<Integer, Integer> postsim_scores = scores();
        int my_score_diff = presim_scores.first - postsim_scores.first;
        int enemy_score_diff = presim_scores.second - postsim_scores.second;
        if (enemy_score_diff * 2 < my_score_diff) result.first = false;
        if (bunker) {
            boolean bunkerDead = true;
            for (Agent unit : simulator.getAgentsA()) {
                if (unit == null || unit.getUserObject() == null) continue;
                if (((Unit) unit.getUserObject()).getType() == UnitType.Terran_Bunker) {
                    bunkerDead = false;
                    break;
                }
            }
            if (bunkerDead) result.second = true;
        }
        return result;
    }

    // TODO improve and search for harasser SimInfo
    public boolean simulateHarass(Unit harasser, Set<UnitInfo> enemies, int frames) {
        simulator.reset();
        simulator.addAgentA(factory.of((PlayerUnit) harasser));
        for (UnitInfo u : enemies) simulator.addAgentB(factory.of(u.unit));
        int preSimFriendlyUnitCount = simulator.getAgentsA().size();
        simulator.simulate(frames);
        int postSimFriendlyUnitCount = simulator.getAgentsA().size();
        int myLosses = preSimFriendlyUnitCount - postSimFriendlyUnitCount;
        return myLosses <= 0;
    }

    /**
     * Returns the SimInfo that an allied Unit belongs to
     *
     * @param unit The unit to check
     * @param type Type of simulation to search, ground, air or mix
     * @return SimInfo that contains the unit given by parameter and matches SimType
     */
    public SimInfo getSimulation(UnitInfo unit, SimInfo.SimType type) {
        for (SimInfo s : simulations) {
            if (s.type == type && s.allies.contains(unit)) return s;
        }
        return new SimInfo();
    }

    /**
     * Returns the SimInfo that an allied Unit belongs to
     *
     * @param unit  The unit to check
     * @param enemy Where to look at
     * @return First SimInfo found that contains the unit given by parameter
     */
    public SimInfo getSimulation(UnitInfo unit, boolean enemy) {
        for (SimInfo s : simulations) {
            if (!enemy && s.allies.contains(unit)) return s;
            if (enemy && s.enemies.contains(unit)) return s;
        }
        return new SimInfo();
    }

    /**
     * Returns true if the unit is far from the fight and not getting attacked
     *
     * @param u     The unit to check
     * @param s     The SimInfo the unit should belong
     * @param melee If the UnitInfo u its a melee unit or not
     * @return True if the unit is not getting attacked and far from the fight
     */
    public boolean farFromFight(UnitInfo u, SimInfo s, boolean melee) { // TODO test
        if (u == null || !u.unit.exists()) return true;
        if (s.enemies.isEmpty()) return true;
        for (UnitInfo e : s.enemies) {
            boolean isThreat = Util.canAttack(e, u);
            if (isThreat && u.getDistance(e) <= (!melee ? 32 : 96) + Util.getAttackRange(e, u)) return false;
        }
        return true;
    }

    public SimInfo getSimulation(Cluster c) {
        for (SimInfo s : simulations) {
            if (s.allyCluster != null && s.allyCluster.equals(c)) return s;
        }
        return new SimInfo();
    }
}





