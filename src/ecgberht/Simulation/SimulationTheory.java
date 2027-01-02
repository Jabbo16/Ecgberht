package ecgberht.Simulation;

import ecgberht.Clustering.Cluster;
import ecgberht.Clustering.MeanShift;
import ecgberht.ConfigManager;
import ecgberht.IntelligenceAgency;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.ScanLogic;
import ecgberht.Util.Util;
import ecgberht.ass.Agent;
import ecgberht.ass.JBWAPIAgentFactory;
import ecgberht.ass.Simulator;
import bwapi.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class SimulationTheory {

    public long time;
    private List<Cluster> friendly = new ArrayList<>();
    private List<Cluster> enemies = new ArrayList<>();
    private List<SimInfo> simulations = new ArrayList<>();
    private Simulator simulator;
    private JBWAPIAgentFactory factory;
    private int radius = UnitType.Terran_Siege_Tank_Siege_Mode.groundWeapon().maxRange();
    private static final int SIM_FRAMES = 600;
    private int iterations = 4;

    private int lastSimFrame = -100;
    private static final int SIM_CACHE_INTERVAL_FRAMES = 6;
    private static final int WIN_PERCENT = 110;
    private static final int CLEAR_WIN_PERCENT = 150;

    public SimulationTheory(Game bw) {
        // Steps of 4 frames guess as many fights right as steps of 1, in a quarter of the time
        simulator = new Simulator.Builder().withFrameSkip(4).build();
        factory = new JBWAPIAgentFactory(bw);
        if (ConfigManager.getConfig().ecgConfig.sscait) {
            iterations = 0;
        }
        Race enemyRace = bw.enemy() != null
                ? bw.enemy().getRace()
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
        boolean spareVessel = getGs().countMyUnits(UnitType.Terran_Science_Vessel, true) > 1;
        for (UnitInfo u : getGs().unitStorage.getEnemyUnits().values()) {
            if (u == null || !u.lastPositionValid || u.lastPosition == null || u.unitType == null) continue;
            if (getGs().getStrat().proxy && u.unitType.isWorker() && (Util.isInOurBases(u) && !u.unit.isAttacking()))
                continue;
            if (u.unitType == UnitType.Zerg_Larva || (u.unitType == UnitType.Zerg_Egg && !u.player.isNeutral()))
                continue;
            // A squad would stay beside hidden Drones forever, unless a Vessel comes to reveal them
            if (u.unitType.isWorker() && u.isUndetected() && !spareVessel) continue;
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
            if (u.getType() == UnitType.Terran_SCV && (getGs().getStrat().name.equals("ProxyBBS") || getGs().getStrat().name.equals("ProxyEightRax")))
                return true;
            if (u.getTransport() != null) return false;
            return u.getType() == UnitType.Terran_Marine || u.getType() == UnitType.Terran_Medic || Util.isSiegeTank(u.getType()) || u.getType() == UnitType.Terran_Firebat
                    || u.getType() == UnitType.Terran_Vulture || u.getType() == UnitType.Terran_Wraith || u.getType() == UnitType.Terran_Goliath || u.getType() == UnitType.Terran_Dropship
                    || u.getType() == UnitType.Terran_Valkyrie || u.getType() == UnitType.Terran_Ghost || u.getType() == UnitType.Terran_Battlecruiser;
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
            doSimASS(simulations);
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
            if (u.unitType.isWorker() && u.unitType.isWorker() && u.unit.isAttacking()) workerThreats++;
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
                if (Util.isAirAttacker(u.unitType) || u.unitType == UnitType.Terran_Bunker
                        || u.unitType == UnitType.Protoss_Carrier) {
                    air.enemies.add(u);
                }
                if (Util.isGroundAttacker(u.unitType) || u.unitType == UnitType.Terran_Bunker
                        || u.unitType == UnitType.Zerg_Creep_Colony
                        || u.unitType == UnitType.Protoss_Carrier
                        || u.unitType == UnitType.Protoss_Reaver) {
                    ground.enemies.add(u);
                }
            }
            if (air.allies.equals(s.allies) && air.enemies.equals(s.enemies)) air.repeated = s;
            if (ground.allies.equals(s.allies) && ground.enemies.equals(s.enemies)) ground.repeated = s;
            air.type = SimInfo.SimType.AIR;
            newSims.add(air);
            ground.type = SimInfo.SimType.GROUND;
            newSims.add(ground);
        }
        if (!newSims.isEmpty()) simulations.addAll(newSims);
    }

    private static int scoreOf(Agent agent) {
        UnitInfo unit = (UnitInfo) agent.getUserObject();
        if (unit == null || agent.getHealth() <= 0) return 0;
        UnitType unitType = unit.unitType;
        if (unitType.maxHitPoints() == 0) return 0;
        int result = (unitType.destroyScore() * (agent.getHealth() * 3 + agent.getShields() + 1))
                / (unitType.maxHitPoints() * 3 + unitType.maxShields());
        if (unitType == UnitType.Terran_Bunker) result += UnitType.Terran_Marine.destroyScore() * 4;
        return result;
    }

    private MutablePair<Integer, Integer> scores() {
        return new MutablePair<>(simulator.getAgentsA().stream().mapToInt(SimulationTheory::scoreOf).sum(),
                simulator.getAgentsB().stream().mapToInt(SimulationTheory::scoreOf).sum());
    }

    /** Units that take no part in the fight, such as a Science Vessel or a floating building. */
    static boolean isBystander(UnitType type) {
        return !type.canAttack() && type != UnitType.Terran_Bunker && type != UnitType.Terran_Medic;
    }

    private Agent agentOf(UnitInfo u) {
        return agentOf(u, u.unitType);
    }

    /** Sieged Tanks that reach nobody lose nothing and count as a win, so an army that moves takes them unsieged. */
    private Agent movedAgentOf(UnitInfo u, Position shift) {
        Position moved = Util.cropPosition(u.lastPosition.add(shift));
        return agentOf(u, Util.isSiegeTank(u.unitType) ? UnitType.Terran_Siege_Tank_Tank_Mode : u.unitType)
                .setX(moved.getX()).setY(moved.getY());
    }

    private Agent agentOf(UnitInfo u, UnitType type) {
        Agent agent = u.visible && type == u.unitType ? factory.of(u.unit) : hiddenAgentOf(u, type);
        // The factory ignores armor upgrades, and BWAPI does not give the energy of enemies
        if (u.unitType.isSpellcaster()) agent.setEnergy(u.energy);
        // BWAPI gives 0 hit points for undetected units, so take what UnitInfo remembers
        return agent.setHealth(u.health).setShields(u.shields).setArmor(u.player.armor(u.unitType)).setUserObject(u);
    }

    /** BWAPI gives no data of hidden units, so their agents use what UnitInfo remembers. */
    private Agent hiddenAgentOf(UnitInfo u, UnitType type) {
        boolean bunker = type == UnitType.Terran_Bunker;
        WeaponType ground = bunker ? WeaponType.Gauss_Rifle : type.groundWeapon();
        WeaponType air = bunker ? WeaponType.Gauss_Rifle : type.airWeapon();
        Agent agent = factory.of(type, u.player.getUpgradeLevel(ground.upgradeType()), u.player.getUpgradeLevel(air.upgradeType()),
                u.player.weaponMaxRange(ground) - ground.maxRange(), u.player.weaponMaxRange(air) - air.maxRange(),
                u.player.topSpeed(type) > type.topSpeed(), u.player.maxEnergy(type) > type.maxEnergy(), u.player.weaponDamageCooldown(type) < type.groundWeapon().damageCooldown());
        if (type == UnitType.Terran_Marine || type == UnitType.Terran_Firebat) {
            agent.setCanStim(u.player.hasResearched(TechType.Stim_Packs));
        }
        if (!u.flying) agent.setElevationLevel(getGs().getGame().getGroundHeight(u.lastTileposition));
        return agent.setX(u.lastPosition.getX()).setY(u.lastPosition.getY())
                .setBurrowed(u.burrowed).setDetected(u.detected);
    }

    /** @param shift how far the allies move before the fight, or null when they fight where they stand */
    public boolean loses(Set<UnitInfo> allies, Set<UnitInfo> enemies, Position shift) {
        SimInfo s = new SimInfo();
        s.allies = allies;
        s.enemies = enemies;
        s.shift = shift;
        doSimASS(Collections.singletonList(s));
        return s.lose;
    }

    /** @return true when the fight is worth leaving a good position for it */
    public boolean winsClearly(Set<UnitInfo> allies, Set<UnitInfo> enemies, Position shift) {
        SimInfo s = new SimInfo();
        s.allies = allies;
        s.enemies = enemies;
        s.shift = shift;
        doSimASS(Collections.singletonList(s));
        return s.clearWin;
    }

    /** @return true when our army loses even if it waits for the enemy with its Tanks sieged */
    public boolean losesWaiting(Set<UnitInfo> allies, Set<UnitInfo> enemies) {
        SimInfo s = new SimInfo();
        s.allies = allies;
        s.enemies = enemies;
        s.sieged = true;
        doSimASS(Collections.singletonList(s));
        return s.lose;
    }

    /**
     * Updates the SimInfos created with the results of the ASS simulations
     */
    private void doSimASS(List<SimInfo> sims) {
        int totalScans = getGs().tech.availableScans();
        for (SimInfo s : sims) {
            try {
                simulator.reset();
                if (s.enemies.isEmpty()) continue;
                if (s.repeated != null) {
                    s.lose = s.repeated.lose;
                    continue;
                }
                int simScans = totalScans;
                for (UnitInfo u : s.allies) {
                    UnitType type = s.sieged && Util.isSiegeTank(u.unitType) ? UnitType.Terran_Siege_Tank_Siege_Mode : u.unitType;
                    Agent jU = s.shift == null ? agentOf(u, type) : movedAgentOf(u, s.shift);
                    simulator.addAgentA(jU);
                    s.stateBefore.first.add(jU);
                }
                boolean hasAllyDetector = s.allies.stream().anyMatch(a -> a.unitType == UnitType.Terran_Science_Vessel);
                List<Position> coveredScanCenters = new ArrayList<>();
                for (UnitInfo u : s.enemies) {
                    if (u.unitType.isWorker() && (u.visible || u.burrowed) && !u.unit.isAttacking()) continue;
                    if (u.unitType.isBuilding() && !u.completed) continue;
                    boolean canFight = Util.isStaticDefense(u) || u.unitType.canAttack()
                            || u.unitType == UnitType.Protoss_Carrier || u.unitType == UnitType.Protoss_Reaver;
                    if (u.unitType == UnitType.Zerg_Creep_Colony || !canFight)
                        continue;
                    if (!u.detected && (u.visible || ScanLogic.isHighThreatCloakedType(u.unitType))
                            && (u.unitType == UnitType.Protoss_Dark_Templar || u.burrowed || u.cloaked)) {
                        if (hasAllyDetector) {
                            // Friendly Science Vessel in cluster provides live detection
                        } else {
                            boolean coveredByExistingScan = false;
                            if (u.lastPosition != null) {
                                for (Position sc : coveredScanCenters) {
                                    if (sc.getApproxDistance(u.lastPosition) <= 300) {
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
                    // The checks above leave only units that we can see, or reveal with a scan or a Vessel
                    Agent jU = agentOf(u).setDetected(true);
                    simulator.addAgentB(jU);
                    s.stateBefore.second.add(jU);
                }
                if (s.lose) continue;
                s.preSimScore = scores();
                int bystanders = simulator.getAgentsA().stream()
                        .filter(a -> isBystander(((UnitInfo) a.getUserObject()).unitType))
                        .mapToInt(SimulationTheory::scoreOf).sum();
                simulator.simulate(SIM_FRAMES);
                s.postSimScore = scores();
                s.stateAfter = new MutablePair<>(simulator.getAgentsA(), simulator.getAgentsB());
                s.lose = s.stateAfter.first.isEmpty() || losesBiggerShare(s.preSimScore, s.postSimScore, bystanders);
                s.clearWin = !s.lose && !losesBiggerShare(s.preSimScore, s.postSimScore, bystanders, CLEAR_WIN_PERCENT);
            } catch (Exception e) {
                System.err.println("Simulator ASS exception");
                e.printStackTrace();
            }

        }
    }

    /**
     * Win only when the enemy loses a share of its score 10% bigger than ours: closer guesses are wrong too often.
     * The {@code bystanders} count when they die, but do not make our army look bigger.
     */
    static boolean losesBiggerShare(
            MutablePair<Integer, Integer> before, MutablePair<Integer, Integer> after, int bystanders) {
        return losesBiggerShare(before, after, bystanders, WIN_PERCENT);
    }

    static boolean losesBiggerShare(
            MutablePair<Integer, Integer> before, MutablePair<Integer, Integer> after, int bystanders, int percent) {
        long ourLoss = (long) (before.first - after.first) * before.second;
        long enemyLoss = (long) (before.second - after.second) * (before.first - bystanders);
        return ourLoss * percent > enemyLoss * 100;
    }

    /**
     * Draws a cluster on the screen
     *
     * @param c    The cluster to be drawn
     * @param ally If true draws the cluster using green lines otherwise red lines
     * @param id   Cluster identifier
     */
    private void drawCluster(Cluster c, boolean ally, int id) {
        Color color = Color.Red;
        if (ally) color = Color.Green;
        Position centroid = new Position((int) c.modeX, (int) c.modeY);
        getGs().getGame().drawCircleMap(centroid, 4, color, true);
        //getGs().getGame().getMapDrawer().drawTextMap(centroid.add(new Position(0, 5)), ColorUtil.formatText(Integer.toString(id), ColorUtil.White));
        for (UnitInfo u : c.units)
            getGs().getGame().drawLineMap(u.lastPosition, centroid, color);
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
            if (u != null && u.unit != null && u.unit.exists()) simulator.addAgentA(agentOf(u));
        }
        for (UnitInfo u : enemies) {
            if (u != null && u.unit != null && u.visible && u.unit.exists()) simulator.addAgentB(agentOf(u));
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
                if (((UnitInfo) unit.getUserObject()).unitType == UnitType.Terran_Bunker) {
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
        simulator.addAgentA(factory.of(harasser));
        for (UnitInfo u : enemies) simulator.addAgentB(agentOf(u));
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





