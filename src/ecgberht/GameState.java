package ecgberht;

import bwem.*;
import ecgberht.Agents.Agent;
import ecgberht.Agents.DropShipAgent;
import ecgberht.Agents.FloatingBarracksAgent;
import ecgberht.Agents.FloatingBarracksTactics;
import ecgberht.Agents.VesselAgent;
import ecgberht.Agents.VultureAgent;
import ecgberht.Agents.VultureDropTactics;
import ecgberht.Agents.WraithAgent;
import ecgberht.Simulation.SimulationTheory;
import ecgberht.Util.BaseLocationComparator;
import ecgberht.Util.MutablePair;
import ecgberht.Util.ScanLogic;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.Util;
import bwapi.*;

import java.io.FileInputStream;
import java.io.InputStream;
import java.util.*;
import java.util.Map.Entry;
import java.util.function.Function;
import java.util.stream.Collectors;

import ecgberht.Modules.EconomyManager;
import ecgberht.Modules.MacroManager;
import ecgberht.Modules.MilitaryManager;
import ecgberht.Modules.TechManager;

public class GameState {
    public EconomyManager eco = new EconomyManager();
    public MacroManager macro = new MacroManager();
    public MilitaryManager mil = new MilitaryManager();
    public TechManager tech = new TechManager();

    public Area enemyMainArea = null;
    public Area enemyNaturalArea = null;
    public Area naturalArea = null;
    public Base chosenIsland = null;
    public Base enemyMainBase = null;
    public Base enemyNaturalBase = null;
    public Base enemyStartBase = null;
    public BaseManager baseManager = null;
        public boolean enemyIsRandom = true;
    public boolean firstTerranCheese = false;
    public boolean firstScout = true;
    public boolean iReallyWantToExpand = false;
    public boolean islandExpand;
    public boolean openingFinished = false;
    /** Fast expansions show their second Nexus before 03:10. Later ones come behind an attack. */
    private static final int FAST_NEXUS_LAST_FRAME = 24 * 190;
    private static final int NEXUS_BUNKER_LAST_FRAME = 24 * 600;
    private boolean fastNexus = false;
    private int cachedNatThreatFrame = -1;
    private boolean cachedNatThreatValue = false;
    public boolean testScenarioMode = false;
        public Unit chosenUnitRepair = null;
    public BuildingMap map;
    public BuildingMap testMap;
    public ChokePoint mainChoke = null;
    public ChokePoint naturalChoke = null;
    public List<ChokePoint> enemyChokes = new ArrayList<>();
        public LearningManager learningManager;
                public int frameCount;
    public int mapSize = 2;
    public int maxValkyries = 0;
    public int maxWraiths = 6;
    public int maxBats = 0;
        public int startCount;
                    public List<Base> blockedBLs = new ArrayList<>();
    public List<Base> BLs = new ArrayList<>();
    public List<Base> enemyBLs = new ArrayList<>();
    public List<Base> specialBLs = new ArrayList<>();
    public Map<Base, MutablePair<Unit, Unit>> fortressSpecialBLs = new HashMap<>();
    public Map<Base, Unit> CCs = new LinkedHashMap<>();
    public Map<Base, Unit> islandCCs = new HashMap<>();
    public Map<Base, Neutral> blockedBases = new HashMap<>();
                public Map<Player, Integer> players = new HashMap<>();
                        public Map<Unit, Boolean> vespeneGeysers = new TreeMap<>();
                public MutablePair<Base, Unit> mainCC = null;
        public Player neutral = null;
            public Race enemyRace = Race.Unknown;
        public Unit chosenRepairer = null;
        public Set<Base> islandBases = new HashSet<>();
    public Set<Base> scoutSLs = new HashSet<>();
    public Set<Base> SLs = new HashSet<>();
                                public Set<Unit> SBs = new TreeSet<>();
    public Set<UnitInfo> enemyInBase = new TreeSet<>();
    /** Enemy worker that is the only enemy in our base. */
    public UnitInfo scoutInBase = null;
    public Set<Unit> workerIdle = new LinkedHashSet<>();
    public SimulationTheory sim;
    public SquadManager sqManager = new SquadManager();
    public SpellsManager wizard = new SpellsManager();
    public SupplyMan supplyMan;
    public TechType chosenResearch = null;
    public MutablePair<Unit, Position> checkScan = null;
    public TilePosition chosenPosition = null;
    public TilePosition initDefensePosition = null;
    public Unit chosenTrainingFacility = null;
    public Unit chosenScout = null;
    public ecgberht.Agents.Agent designatedBaseScout = null;
    public Unit chosenUnitToHarass = null;
    public UnitType chosenAddon = null;
    public UnitType chosenToBuild = UnitType.None;
    public Position mapCenter = new Position(0, 0);
    public UnitType chosenUnit = UnitType.None;
    public UpgradeType chosenUpgrade = null;
    public Unit chosenHarasser = null;
    public Set<Unit> walkingMinerals = new TreeSet<>();
    public Unit chosenWorker = null;
    public Unit chosenWorkerDrop = null;
    public boolean explore = false;
    public boolean firstExpand = true;
    public int maxGoliaths = 0;
    public Cartographer silentCartographer;
    public ThreatMap threatMap;
    public double luckyDraw;
    public List<TilePosition> fortressSpecialBLsTiles = new ArrayList<>(Arrays.asList(new TilePosition(7, 7),
            new TilePosition(117, 7), new TilePosition(7, 118), new TilePosition(117, 118)));
    public Unit disrupterBuilding = null;
    public int disrupterFrame = 0;
    public Unit proxyBuilding = null;
    private final Map<Integer, Integer> lastCancelCommandFrame = new HashMap<>();
    public int lastCancelledCCFrame = -10000;
    private static final int MAIN_ATTACK_MEMORY = 24 * 10;
    private int lastMainAttackFrame = -10000;
    private int lastVespeneAdjustFrame = -1000;
    private boolean gasWaitedForBase = false;
    public Game bw;
    public Unit naughtySCV = null;
    public int maxVessels = 0;
    public BWEM bwem;
    protected Player self;
    /** Read once per frame, because the library filters all the units or bullets of the game on each call. */
    public List<Unit> myUnits;
    public List<Bullet> bullets;
    private final int[] myUnitCounts = new int[UnitType.values().length];
    private final int[] myCompletedUnitCounts = new int[UnitType.values().length];
    public StrategyManager scipio;
    public UnitStorage unitStorage = new UnitStorage();
    Set<String> shipNames = new TreeSet<>(Arrays.asList("Adriatic", "Aegis Fate", "Agincourt", "Allegiance",
            "Apocalypso", "Athens", "Beatrice", "Bloodied Spirit", "Callisto", "Clarity of Faith", "Dawn Under Heaven",
            "Forward Unto Dawn", "Gettysburg", "Grafton", "Halcyon", "Hannibal", "Harbinger of Piety", "High Charity",
            "In Amber Clad", "Infinity", "Jericho", "Las Vegas", "Lawgiver", "Leviathan", "Long Night of Solace",
            "Matador", "Penance", "Persephone", "Pillar of Autumn", "Pitiless", "Pompadour", "Providence", "Revenant",
            "Savannah", "Shadow of Intent", "Spirit of Fire", "Tharsis", "Thermopylae"));

    public GameState(Game bw, BWEM bwem) {
        this.bw = bw;
        this.self = bw.self();
        readUnits();
        this.bwem = bwem;
        String enemyName = bw.enemy() != null ? bw.enemy().getName() : "Sandbox";
        Race enemyRaceInit = bw.enemy() != null ? bw.enemy().getRace() : Race.Unknown;
        learningManager = new LearningManager(enemyName, enemyRaceInit);
        initPlayers();
        mapSize = bw.getStartLocations().size();
        mapCenter = findWalkableMapCenter(bw, bwem);
        supplyMan = new SupplyMan(self.getRace());
        sim = new SimulationTheory(bw);
        Util.RANDOM.setSeed(bw.getRandomSeed());
        luckyDraw = Util.RANDOM.nextDouble();
    }

    private static Position findWalkableMapCenter(Game bw, BWEM bwem) {
        int mw = bw.mapWidth();
        int mh = bw.mapHeight();
        int cx = mw / 2;
        int cy = mh / 2;
        for (int r = 0; r <= Math.max(mw, mh) / 2; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != r) continue;
                    int tx = cx + dx;
                    int ty = cy + dy;
                    if (tx < 2 || ty < 2 || tx >= mw - 2 || ty >= mh - 2) continue;
                    TilePosition tp = new TilePosition(tx, ty);
                    Position pos = new Position(tx * 32 + 16, ty * 32 + 16);
                    if (!bw.isWalkable(pos.toWalkPosition())) continue;
                    if (bwem != null && bwem.getMap() != null) {
                        Area a = bwem.getMap().getArea(tp);
                        if (a == null || a.getAccessibleNeighbors().isEmpty()) continue;
                    }
                    return pos;
                }
            }
        }
        return new Position(cx * 32 + 16, cy * 32 + 16);
    }

    private void initPlayers() {
        for (Player p : bw.getPlayers()) {
            //if(p.isObserver()) continue; // TODO uncomment when bwapi client bug is fixed
            if (p.isNeutral()) {
                players.put(p, 0);
                neutral = p;
            } else if (bw.allies().contains(p) || p.equals(self)) players.put(p, 1);
            else if (bw.enemies().contains(p)) {
                players.put(p, -1);
                IntelligenceAgency.enemyBases.put(p, new TreeSet<>());
                IntelligenceAgency.enemyTypes.put(p, new HashSet<>());
            }
        }
    }

    void initEnemyRace() {
        if (bw.enemy() != null && bw.enemy().getRace() != Race.Unknown) {
            enemyRace = bw.enemy().getRace();
            enemyIsRandom = false;
        }
    }

    void initBlockingMinerals() {
        int amount = 0;
        if (bw.mapHash().equals("cd5d907c30d58333ce47c88719b6ddb2cba6612f")) amount = 16; // Valkyries
        for (Unit u : bw.getMinerals()) {
            if (u.getResources() <= amount) eco.blockingMinerals.put(u.getInitialPosition(), u);
        }
        for (Base b : BLs) {
            if (b.isStartingLocation() || bw.getStartLocations().contains(b.getLocation()) || skipWeirdBlocking(b))
                continue;
            if (weirdBlocking(b)) blockedBLs.add(b);
            else {
                for (ChokePoint p : b.getArea().getChokePoints()) {
                    Neutral n = p.getBlockingNeutral();
                    if (n != null && n.getBlockedAreas().contains(b.getArea())) {
                        blockedBases.put(b, n);
                        blockedBLs.add(b);
                    }
                }
            }
        }
    }

    private boolean skipWeirdBlocking(Base b) {
        if (bw.mapHash().equals("cd5d907c30d58333ce47c88719b6ddb2cba6612f")) { // Valkyries
            return b.getLocation().equals(new TilePosition(25, 67)) || b.getLocation().equals(new TilePosition(99, 67));
        }
        return false;
    }

    private boolean weirdBlocking(Base b) {
        if (bw.mapHash().equals("4e24f217d2fe4dbfa6799bc57f74d8dc939d425b")) { // CIG destination / SSCAIT destination
            return b.getLocation().equals(new TilePosition(6, 119));
        }
        return false;
    }

    void checkBasesWithBLockingMinerals() {
        if (eco.blockingMinerals.isEmpty()) return;
        for (bwem.Base b : BLs) {
            if (b.isStartingLocation() || bw.getStartLocations().contains(b.getLocation()) || skipWeirdBlocking(b))
                continue;
            for (ChokePoint c : b.getArea().getChokePoints()) {
                for (Position m : eco.blockingMinerals.keySet()) {
                    if (Util.broodWarDistance(m, c.getCenter().toPosition()) < 40) {
                        blockedBLs.add(b);
                        break;
                    }
                }
            }
        }
    }

    public void playSound(String soundFile) {
        try {
            if (!ConfigManager.getConfig().ecgConfig.sounds) return;
            String run = getClass().getResource("GameState.class").toString();
            if (run.startsWith("jar:") || run.startsWith("rsrc:")) {
                InputStream fis = getClass().getClassLoader().getResourceAsStream(soundFile);
                javazoom.jl.player.Player playMP3 = new javazoom.jl.player.Player(fis);
                new Thread(() -> {
                    try {
                        playMP3.play();
                    } catch (Throwable e) {
                        e.printStackTrace();
                    }
                }).start();
            } else {
                soundFile = "src\\" + soundFile;
                FileInputStream fis = new FileInputStream(soundFile);
                javazoom.jl.player.Player playMP3 = new javazoom.jl.player.Player(fis);
                new Thread(() -> {
                    try {
                        playMP3.play();
                    } catch (Throwable e) {
                        e.printStackTrace();
                    }
                }).start();
            }
        } catch (Exception e) {
            System.err.println("playSound");
            e.printStackTrace();
        }
    }

    public Game getGame() {
        return bw;
    }

    public Player getPlayer() {
        return self;
    }

    void addNewResources(Base base) {
        List<Mineral> minerals = base.getMinerals();
        List<Geyser> gas = base.getGeysers();
        minerals.forEach(m -> eco.mineralsAssigned.put(m.getUnit(), 0));
        for (Geyser g : gas) {
            // The Refinery may outlive the Command Center
            Unit refinery = self.getUnits().stream().filter(u -> u.getType() == UnitType.Terran_Refinery && u.isCompleted()
                    && u.getTilePosition().equals(g.getTopLeft())).findFirst().orElse(null);
            vespeneGeysers.put(g.getUnit(), refinery != null);
            if (refinery != null) eco.refineriesAssigned.putIfAbsent(refinery, 0);
        }
        if (getStrat().name.equals("ProxyBBS")) {
            eco.workerCountToSustain = (int) mineralGatherRateNeeded(Arrays.asList(UnitType.Terran_Marine, UnitType.Terran_Marine));
        } else if (getStrat().name.equals("ProxyEightRax")) {
            eco.workerCountToSustain = (int) mineralGatherRateNeeded(Collections.singletonList(UnitType.Terran_Marine));
        }
    }

    void removeResources(Unit unit) {
        Base closestBase = Util.getClosestBaseLocation(unit.getPosition());
        if (closestBase == null) return;
        List<Mineral> minerals = closestBase.getMinerals();
        List<Geyser> gas = closestBase.getGeysers();
        for (Mineral m : minerals) {
            if (eco.mineralsAssigned.containsKey(m.getUnit())) {
                List<Unit> aux = new ArrayList<>();
                for (Entry<Unit, Unit> w : eco.workerMining.entrySet()) {
                    if (m.getUnit().equals(w.getValue())) {
                        aux.add(w.getKey());
                        workerIdle.add(w.getKey());
                    }
                }
                for (Unit u : aux) eco.workerMining.remove(u);
                eco.mineralsAssigned.remove(m.getUnit());
            }

        }
        eco.mining = eco.workerMining.size();
        for (Geyser g : gas) {
            Unit geyser = g.getUnit();
            vespeneGeysers.remove(geyser);
        }
        List<Unit> auxGas = new ArrayList<>();
        for (Entry<Unit, Integer> pm : eco.refineriesAssigned.entrySet()) {
            for (Geyser g : gas) {
                if (pm.getKey().equals(g.getUnit())) {
                    List<Unit> aux = new ArrayList<>();
                    for (Entry<Unit, Unit> w : eco.workerGas.entrySet()) {
                        if (pm.getKey().equals(w.getValue())) {
                            aux.add(w.getKey());
                            workerIdle.add(w.getKey());
                        }
                    }
                    for (Unit u : aux) eco.workerGas.remove(u);
                    auxGas.add(pm.getKey());
                }
            }
        }
        for (Unit u : auxGas) eco.refineriesAssigned.remove(u);
        if (getStrat().name.equals("ProxyBBS")) {
            eco.workerCountToSustain = (int) mineralGatherRateNeeded(Arrays.asList(UnitType.Terran_Marine, UnitType.Terran_Marine));
        } else if (getStrat().name.equals("ProxyEightRax")) {
            eco.workerCountToSustain = (int) mineralGatherRateNeeded(Collections.singletonList(UnitType.Terran_Marine));
        }
    }

    public MutablePair<Integer, Integer> getCash() {
        return new MutablePair<>(self.minerals(), self.gas());
    }

    public int getSupply() {
        return self.supplyTotal() - self.supplyUsed();
    }

    void initStartLocations() {
        if (bwem == null || bwem.getMap() == null) return;
        Base startBot = Util.getClosestBaseLocation(self.getStartLocation().toPosition());
        for (bwem.Base b : bwem.getMap().getBases()) {
            if ((b.isStartingLocation() || bw.getStartLocations().contains(b.getLocation()))
                    && (startBot == null || !b.getLocation().equals(startBot.getLocation()))) {
                SLs.add(b);
                scoutSLs.add(b);
            }
        }
    }

    void initBaseLocations() {
        if (BLs.isEmpty()) return;
        Base closest = Util.getClosestBaseLocation(self.getStartLocation().toPosition());
        if (closest != null) BLs.sort(new BaseLocationComparator(closest));
        if (getStrat().name.equals("PlasmaWraithHell")) { // Special logic for Plasma
            specialBLs.add(BLs.get(0));
            if (BLs.get(0).getLocation().equals(new TilePosition(77, 63))) { // Start 1
                for (Base b : BLs) {
                    TilePosition pos = b.getLocation();
                    if (pos.equals(new TilePosition(85, 42)) || pos.equals(new TilePosition(85, 83))) {
                        specialBLs.add(b);
                    }
                }
                return;
            }
            if (BLs.get(0).getLocation().equals(new TilePosition(14, 110))) { // Start 2
                for (Base b : BLs) {
                    TilePosition pos = b.getLocation();
                    if (pos.equals(new TilePosition(39, 118)) || pos.equals(new TilePosition(7, 90))) {
                        specialBLs.add(b);
                    }
                }
                return;
            }
            if (BLs.get(0).getLocation().equals(new TilePosition(14, 14))) { // Start 3
                for (Base b : BLs) {
                    TilePosition pos = b.getLocation();
                    if (pos.equals(new TilePosition(36, 6)) || pos.equals(new TilePosition(7, 37))) {
                        specialBLs.add(b);
                    }
                }
            }
        }
    }

    /**
     * Pure lifecycle check for eco.workerTask: keeps an SCV assigned while walking to resume
     * an unfinished building (FinishBuilding), releasing only once the building finishes/dies
     * or the SCV genuinely goes idle/harvesting after command latency grace.
     */
    public static boolean shouldReleaseWorkerTask(
            boolean scvExists,
            boolean buildingExists,
            boolean buildingCompleted,
            boolean scvConstructing,
            boolean scvIdleOrGathering,
            int framesSinceLastCmd) {
        if (!scvExists || !buildingExists || buildingCompleted) return true;
        if (scvConstructing) return false;
        return scvIdleOrGathering && framesSinceLastCmd >= 24;
    }

    /**
     * Pure safety-net check identifying an orphan SCV sitting idle outside every worker pool/agent.
     */
    public static boolean isOrphanIdleWorker(
            boolean exists,
            boolean isIdle,
            boolean inTransport,
            boolean trackedInAnyPool) {
        return exists && isIdle && !inTransport && !trackedInAnyPool;
    }

    void fix() {
        if (mil.defense && enemyInBase.isEmpty()) mil.defense = false;
        Iterator<Entry<Unit, UnitInfo>> allyIT = unitStorage.getAllyUnits().entrySet().iterator();
        while (allyIT.hasNext()) {
            Entry<Unit, UnitInfo> u = allyIT.next();
            if (!u.getKey().exists()) {
                mil.myArmy.remove(u.getValue());
                allyIT.remove();
            }
        }
        tech.DBs.values().forEach(s -> s.removeIf(u -> !u.unit.exists()));
        List<Unit> removeGas = new ArrayList<>();
        for (Entry<Unit, Unit> w : eco.workerGas.entrySet()) {
            Unit gw = w.getKey();
            if (gw == null || !gw.exists() || w.getValue() == null || !w.getValue().exists()) {
                removeGas.add(gw);
                if (w.getValue() != null && eco.refineriesAssigned.containsKey(w.getValue())) {
                    eco.refineriesAssigned.put(w.getValue(), Math.max(0, eco.refineriesAssigned.get(w.getValue()) - 1));
                }
                continue;
            }
            if (!gw.isGatheringGas() && frameCount - gw.getLastCommandFrame() >= 24) {
                removeGas.add(gw);
                if (eco.refineriesAssigned.containsKey(w.getValue())) {
                    eco.refineriesAssigned.put(w.getValue(), Math.max(0, eco.refineriesAssigned.get(w.getValue()) - 1));
                }
                if (!gw.isIdle() && !gw.isGatheringMinerals()) {
                    ecgberht.Util.UtilMicro.stop(gw);
                }
                workerIdle.add(gw);
            }
        }
        for (Unit u : removeGas) eco.workerGas.remove(u);

        if (frameCount % 350 == 0) {
            Map<Unit, Long> mineralCount = eco.workerMining.values().stream().collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
            for (Entry<Unit, Long> p : mineralCount.entrySet())
                eco.mineralsAssigned.put(p.getKey(), Math.toIntExact(p.getValue()));
        }

        for (Unit u : myUnits) {
            if (!u.exists() || !u.getType().isBuilding() || u.getType().isAddon() || u.equals(proxyBuilding)) continue;
            if (u.getBuildUnit() != null
                    || (enemyNaturalBase != null && u.getTilePosition().equals(enemyNaturalBase.getLocation())))
                continue;
            if (!u.isCompleted() && !eco.workerTask.values().contains(u) && !tech.buildingLot.contains(u)) {
                tech.buildingLot.add(u);
            }
        }

        List<Unit> removeTask = new ArrayList<>();
        for (Entry<Unit, Unit> w : eco.workerTask.entrySet()) {
            Unit scv = w.getKey();
            Unit bld = w.getValue();
            boolean scvOk = scv != null && scv.exists();
            boolean bldOk = bld != null && bld.exists();
            boolean idleOrGather = scvOk && (scv.isIdle() || scv.isGatheringMinerals() || scv.isGatheringGas());
            if (shouldReleaseWorkerTask(
                    scvOk, bldOk, bldOk && bld.isCompleted(),
                    scvOk && scv.isConstructing(),
                    idleOrGather,
                    scvOk ? frameCount - scv.getLastCommandFrame() : 999)) {
                removeTask.add(scv);
            }
        }
        for (Unit u : removeTask) {
            eco.workerTask.remove(u);
            if (u != null && u.exists()) {
                if (!u.isIdle() && !u.isGatheringMinerals()) {
                    ecgberht.Util.UtilMicro.stop(u);
                }
                workerIdle.add(u);
            }
        }
        eco.mining = eco.workerMining.size();

        if (!getStrat().name.equals("PlasmaWraithHell")) {
            if (chosenScout != null && shouldReclaimIdleWorker(
                    chosenScout.isIdle(),
                    frameCount - chosenScout.getLastCommandFrame(),
                    24)) {
                workerIdle.add(chosenScout);
                chosenScout = null;
            }
        }

        List<Unit> aux3 = new ArrayList<>();
        for (Entry<Unit, MutablePair<UnitType, TilePosition>> u : eco.workerBuild.entrySet()) {
            Unit builder = u.getKey();
            UnitType bType = u.getValue().first;
            TilePosition bTile = u.getValue().second;
            if (builder == null || !builder.exists()) {
                aux3.add(builder);
                continue;
            }
            // Recover if onUnitCreate missed getBuildUnit() and builder is already constructing
            if (builder.isConstructing()) {
                Unit started = builder.getBuildUnit();
                if (started != null && started.getType() == bType) {
                    eco.workerTask.put(builder, started);
                    aux3.add(builder);
                    continue;
                }
            }
            boolean mineralWalking = ecgberht.Util.UtilMicro.isMineralWalking(builder)
                    || (bw.mapHash().equals("83320e505f35c65324e93510ce2eafbaa71c9aa1") && builder.isGatheringMinerals());
            boolean isIslandCCOnIsland = false;
            if (bType == UnitType.Terran_Command_Center && !islandBases.isEmpty()) {
                Area builderArea = bwem.getMap().getArea(builder.getTilePosition());
                for (Base island : islandBases) {
                    if (island.getLocation().equals(bTile)
                            && builderArea != null && island.getArea() != null
                            && builderArea.equals(island.getArea())) {
                        isIslandCCOnIsland = true;
                        break;
                    }
                }
            }
            Position bCenter = Util.getUnitCenterPosition(bTile.toPosition(), bType);
            if (!mineralWalking && !isIslandCCOnIsland
                    && shouldReclaimIdleWorker(
                            builder.isIdle() || builder.isGatheringGas() || builder.isGatheringMinerals(),
                            frameCount - builder.getLastCommandFrame(),
                            20)
                    && Util.broodWarDistance(builder.getPosition(), bCenter) > 160) {
                aux3.add(builder);
                workerIdle.add(builder);
            }
        }
        for (Unit u : aux3) eco.workerBuild.remove(u);
        eco.recomputeDeltaCash();

        List<Unit> aux5 = new ArrayList<>();
        for (Unit r : eco.workerDefenders.keySet()) {
            if (!r.exists()) aux5.add(r);
            else if (!ecgberht.Util.UtilMicro.isMineralWalking(r)
                    && shouldReclaimIdleWorker(
                            r.isIdle() || r.isGatheringMinerals(),
                            frameCount - r.getLastCommandFrame(),
                            16)) {
                workerIdle.add(r);
                aux5.add(r);
            }
        }
        for (Unit u : aux5) eco.workerDefenders.remove(u);

        // Safety-net sweep: reclaim any orphan idle SCV that fell out of every worker pool/agent
        if (frameCount > 12 && frameCount % 12 == 0) {
            workerIdle.removeIf(w -> w == null || !w.exists());
            for (Unit u : myUnits) {
                if (u.getType() != UnitType.Terran_SCV || !u.isCompleted()) continue;
                UnitInfo ui = unitStorage.getAllyUnits().get(u);
                boolean tracked = workerIdle.contains(u)
                        || eco.workerMining.containsKey(u)
                        || eco.workerGas.containsKey(u)
                        || eco.workerBuild.containsKey(u)
                        || eco.workerTask.containsKey(u)
                        || eco.repairerTask.containsKey(u)
                        || eco.workerDefenders.containsKey(u)
                        || u.equals(chosenScout)
                        || u.equals(chosenHarasser)
                        || u.equals(chosenWorkerDrop)
                        || mil.agents.containsKey(u)
                        || (ui != null && mil.myArmy.contains(ui));
                if (isOrphanIdleWorker(u.exists(), u.isIdle(), u.getTransport() != null, tracked)) {
                    workerIdle.add(u);
                }
            }
        }
    }

    void checkMainEnemyBase() {
        if (unitStorage.getEnemyUnits().values().stream().noneMatch(u -> u.unitType.isBuilding()) && scoutSLs.isEmpty()) {
            enemyMainBase = null;
            chosenScout = null;
            for (Base b : BLs) {
                if (CCs.containsKey(b)) continue;
                if (!getStrat().name.equals("PlasmaWraithHell") && b.getArea().getAccessibleNeighbors().isEmpty()) {
                    continue;
                }
                scoutSLs.add(b);
            }
        }
    }

    // Based on BWEB, thanks @Fawx, https://github.com/Cmccrave/BWEB
    void initChokes() {
        try {
            initDefensePosition = self.getStartLocation();
            if (BLs.isEmpty() || bwem == null || bwem.getMap() == null) {
                naturalArea = null;
                mainChoke = null;
                naturalChoke = null;
                return;
            }
            Area mainRegion = BLs.get(0).getArea();
            // Small custom maps with <2 bases or where the 2nd base is an enemy start location have no true natural
            boolean secondIsEnemyStart = BLs.size() >= 2
                    && (BLs.get(1).isStartingLocation() || bw.getStartLocations().contains(BLs.get(1).getLocation()));
            if (BLs.size() < 2 || secondIsEnemyStart) {
                naturalArea = null;
                naturalChoke = null;
                double distBest = Double.MAX_VALUE;
                if (mainRegion != null) {
                    for (ChokePoint choke : mainRegion.getChokePoints()) {
                        double dist = Util.getGroundDistance(choke.getCenter().toPosition(), getPlayer().getStartLocation().toPosition());
                        if (dist < distBest && dist != Integer.MAX_VALUE) {
                            mainChoke = choke;
                            distBest = dist;
                        }
                    }
                }
                if (mainChoke != null) initDefensePosition = mainChoke.getCenter().toTilePosition();
                return;
            }
            // Main choke
            naturalArea = BLs.get(1).getArea();
            double distBest = Double.MAX_VALUE;
            for (ChokePoint choke : naturalArea.getChokePoints()) {
                double dist = Util.getGroundDistance(choke.getCenter().toPosition(), getPlayer().getStartLocation().toPosition());
                if (dist < distBest && dist != Integer.MAX_VALUE) {
                    mainChoke = choke;
                    distBest = dist;
                }
            }
            if (mainChoke != null) initDefensePosition = mainChoke.getCenter().toTilePosition();
            else initDefensePosition = self.getStartLocation();
            // Natural choke
            // Exception for maps with a natural behind the main such as Crossing Fields
            if (Util.getGroundDistance(self.getStartLocation().toPosition(), bwem.getMap().getData().getMapData().getCenter()) < Util.getGroundDistance(BLs.get(1).getLocation().toPosition(), bwem.getMap().getData().getMapData().getCenter())) {
                naturalChoke = mainChoke;
                return;
            }
            // Find area that shares the choke we need to defend
            if (bw.mapHash().compareTo("33527b4ce7662f83485575c4b1fcad5d737dfcf1") == 0 &&
                    BLs.get(0).getLocation().equals(new TilePosition(8, 9))) { // Luna special start location
                naturalChoke = mainChoke;
                mainChoke = BLs.get(0).getArea().getChokePoints().get(0);
            } else if (bw.mapHash().compareTo("8000dc6116e405ab878c14bb0f0cde8efa4d640c") == 0 &&
                    (BLs.get(0).getLocation().equals(new TilePosition(117, 51)) ||
                            BLs.get(0).getLocation().equals(new TilePosition(43, 118)))) { // Alchemist special start location
                naturalChoke = mainChoke;
                double distMax = Double.MAX_VALUE;
                for (ChokePoint p : BLs.get(0).getArea().getChokePoints()) {
                    double dist = p.getCenter().toPosition().getApproxDistance(naturalChoke.getCenter().toPosition());
                    if (dist < distMax) {
                        mainChoke = p;
                        distMax = dist;
                    }
                }
                if (BLs.get(0).getLocation().equals(new TilePosition(117, 51))) {
                    distMax = Double.MIN_VALUE;
                    for (ChokePoint p : BLs.get(1).getArea().getChokePoints()) {
                        double dist = p.getCenter().toPosition().getApproxDistance(mainChoke.getCenter().toPosition());
                        if (dist > distMax) {
                            naturalChoke = p;
                            distMax = dist;
                        }
                    }
                }
            } else if (bw.mapHash().compareTo("aab66dbf9c85f85c47c219277e1e36181fe5f9fc") != 0) {
                distBest = Double.MAX_VALUE;
                Area second = null;
                for (Area a : naturalArea.getAccessibleNeighbors()) {
                    if (a.getTop().equals(mainRegion.getTop())) continue;
                    WalkPosition center = a.getTop();
                    double dist = center.toPosition().getApproxDistance(bwem.getMap().getData().getMapData().getCenter());
                    if (dist < distBest) {
                        second = a;
                        distBest = dist;
                    }
                }
                // Find second choke based on the connected area
                distBest = Double.MAX_VALUE;
                for (ChokePoint choke : naturalArea.getChokePoints()) {
                    if (mainChoke != null && choke.getCenter().equals(mainChoke.getCenter())) continue;
                    if (choke.isBlocked() || choke.getGeometry().size() <= 3) continue;
                    if (choke.getAreas().getFirst() != second && choke.getAreas().getSecond() != second) continue;
                    double dist = choke.getCenter().toPosition().getApproxDistance(self.getStartLocation().toPosition());
                    if (dist < distBest) {
                        naturalChoke = choke;
                        distBest = dist;
                    }
                }
            } else {
                distBest = Double.MAX_VALUE;
                for (ChokePoint choke : naturalArea.getChokePoints()) {
                    if (choke.getCenter().equals(mainChoke.getCenter())) continue;
                    if (choke.isBlocked() || choke.getGeometry().size() <= 3) continue;
                    double dist = choke.getCenter().toPosition().getApproxDistance(self.getStartLocation().toPosition());
                    if (dist < distBest) {
                        naturalChoke = choke;
                        distBest = dist;
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("initChokes Exception");
            e.printStackTrace();
        }
    }

    public int getArmySize() {
        int count = 0;
        if (!sqManager.squads.isEmpty()) {
            for (Squad s : sqManager.squads.values()) count += s.getSquadMembersCount();
        }
        for (Agent a : mil.agents.values()) {
            if (a instanceof VultureAgent || a instanceof WraithAgent) count += 2;
        }
        return count;
    }

    public int getArmySize(Set<UnitInfo> units) {
        int count = 0;
        if (units.isEmpty()) return count;
        else {
            for (UnitInfo u : units) {
                count++;
                if (Util.isSiegeTank(u.unitType) || u.unitType == UnitType.Terran_Vulture || u.unitType == UnitType.Terran_Wraith || u.unitType == UnitType.Terran_Science_Vessel)
                    count++;
            }
        }
        return count;
    }

    public boolean checkSupply() {
        for (MutablePair<UnitType, TilePosition> w : eco.workerBuild.values()) {
            if (w.first == UnitType.Terran_Supply_Depot) return true;
        }
        for (Unit w : eco.workerTask.values()) {
            if (w.getType() == UnitType.Terran_Supply_Depot) return true;
        }
        for (Unit w : tech.buildingLot) {
            if (w.getType() == UnitType.Terran_Supply_Depot) return true;
        }
        return false;
    }

    public int getCombatUnitsBuildings() {
        int count = tech.MBs.size() + tech.Fs.size() + tech.Ps.size();
        return count == 0 ? 1 : count;
    }

    private double getMineralRate() {
        double rate = 0.0;
        if (frameCount > 0) rate = ((double) self.gatheredMinerals() - 50) / frameCount;
        return rate;
    }

    public int getMineralsWhenReaching(TilePosition start, TilePosition end) {
        double rate = getMineralRate();
        double distance = Util.getGroundDistance(start.toPosition(), end.toPosition());
        if (distance < 0 || distance >= Integer.MAX_VALUE / 2.0) {
            distance = Util.broodWarDistance(start.toPosition(), end.toPosition());
        }
        double frames = distance / 2.55;
        return (int) (rate * frames);
    }

    /**
     * Pure latency-grace guard for reclaiming scouts/builders/defenders back into workerIdle.
     * Prevents immediate Harvest1 <-> Move tug-of-war while BWAPI latency hides newly issued Move orders.
     */
    public static boolean shouldReclaimIdleWorker(
            boolean isIdleOrWrongOrder,
            int framesSinceLastCmd,
            int minGraceFrames) {
        return isIdleOrWrongOrder && framesSinceLastCmd >= minGraceFrames;
    }

    public static final int MINER_CLEARANCE_MOVE_GRACE_FRAMES = 36;

    /**
     * Pure guard for mineralLocking(): gives a mining SCV ordered to Move (e.g. stepping off a
     * building footprint in Build.java) 1.5s to clear the site before re-issuing gather(), stopping
     * the 10-frame Harvest1 <-> Move tug-of-war near mineral lines.
     */
    public static boolean shouldDelayMineralLockForMove(Order currentOrder, int framesSinceLastCmd) {
        return currentOrder == Order.Move && framesSinceLastCmd < MINER_CLEARANCE_MOVE_GRACE_FRAMES;
    }

    void mineralLocking() {
        for (Entry<Unit, Unit> u : eco.workerMining.entrySet()) {
            Unit w = u.getKey();
            int sinceCmd = w != null ? frameCount - w.getLastCommandFrame() : 0;
            if (w == null || !w.exists() || sinceCmd < 8) continue;
            if (w.equals(chosenScout) || eco.workerBuild.containsKey(w) || eco.workerTask.containsKey(w)
                    || eco.repairerTask.containsKey(w) || eco.workerDefenders.containsKey(w)
                    || mil.agents.get(w) instanceof ecgberht.Agents.WorkerScoutAgent) {
                continue;
            }
            if (shouldDelayMineralLockForMove(w.getOrder(), sinceCmd)) {
                continue;
            }
            if (w.isIdle()) {
                if (w.isCarryingMinerals() || w.isCarryingGas()) {
                    w.returnCargo(false);
                } else {
                    w.gather(u.getValue());
                }
                continue;
            }
            if (w.isCarryingMinerals()) continue;
            // Mining or waiting at its own patch: the target is empty but the order target is right
            if (u.getValue().equals(w.getOrderTarget())) continue;
            if (w.getTarget() == null && !Order.MoveToMinerals.equals(w.getOrder())
                    || w.getTarget() != null && !w.getTarget().equals(u.getValue())
                    && w.getOrder() == Order.MoveToMinerals)
                w.gather(u.getValue());
        }
    }

    public Position getNearestCC(Position position, boolean tasked) { // TODO test experimental changes
        Unit chosen = null;
        double distance = Double.MAX_VALUE;
        for (Unit u : CCs.values()) {
            double distance_aux = Util.broodWarDistance(u.getPosition(), position);
            if (distance_aux > 0.0 && (chosen == null || distance_aux < distance)) {
                chosen = u;
                distance = distance_aux;
            }
        }
        if (tasked) {
            for (Unit u : eco.workerTask.values()) {
                if (u.getType() != UnitType.Terran_Command_Center) continue;
                double distance_aux = Util.broodWarDistance(u.getPosition(), position);
                if (distance_aux > 0.0 && (chosen == null || distance_aux < distance)) {
                    chosen = u;
                    distance = distance_aux;
                }
            }
        }
        if (chosen != null) return chosen.getPosition();
        return null;
    }

    static boolean coversComsatPlace(TilePosition bunker, TilePosition cc) {
        int comsatX = cc.getX() + UnitType.Terran_Command_Center.tileWidth(), comsatY = cc.getY() + 1;
        return bunker.getX() < comsatX + UnitType.Terran_Comsat_Station.tileWidth()
                && bunker.getX() + UnitType.Terran_Bunker.tileWidth() > comsatX
                && bunker.getY() < comsatY + UnitType.Terran_Comsat_Station.tileHeight()
                && bunker.getY() + UnitType.Terran_Bunker.tileHeight() > comsatY;
    }

    /** Finished, or the next one that will be. */
    public Unit firstBarracks() {
        if (!tech.MBs.isEmpty()) return tech.MBs.iterator().next();
        return self.getUnits().stream()
                .filter(u -> u.getType() == UnitType.Terran_Barracks && u.isBeingConstructed())
                .min(Comparator.comparingInt(u -> u.getRemainingBuildTime())).orElse(null);
    }

    public TilePosition getBunkerPositionAntiPool() {
        try {
            Unit barracks = firstBarracks();
            if (barracks == null || CCs.isEmpty()) return null;
            TilePosition startTile = barracks.getTilePosition();
            TilePosition searchTile = CCs.values().iterator().next().getTilePosition();
            UnitType type = UnitType.Terran_Barracks;
            UnitType bType = UnitType.Terran_Bunker;
            int dist = -1;
            TilePosition chosen = null;
            while (dist <= 1) {
                int ii = 0, jj = 0;
                while (type.tileWidth() > type.tileHeight() ? ii <= type.tileWidth() : jj <= type.tileHeight()) {
                    List<TilePosition> sides = new ArrayList<>();
                    if (startTile.getY() - bType.tileHeight() - dist >= 0) {
                        TilePosition up = new TilePosition(startTile.getX() + ii, startTile.getY() - bType.tileHeight() - dist);
                        sides.add(up);
                    }
                    if (startTile.getY() + type.tileHeight() + dist < bw.mapHeight()) {
                        TilePosition down = new TilePosition(startTile.getX() + ii, startTile.getY() + type.tileHeight() + dist);
                        sides.add(down);
                    }
                    if (startTile.getX() - bType.tileWidth() - dist >= 0) {
                        TilePosition left = new TilePosition(startTile.getX() - type.tileWidth() - dist, startTile.getY() + jj);
                        sides.add(left);
                    }
                    if (startTile.getX() + type.tileWidth() + dist < bw.mapWidth()) {
                        TilePosition right = new TilePosition(startTile.getX() + type.tileWidth() + dist, startTile.getY() + jj);
                        sides.add(right);
                    }
                    for (TilePosition tile : sides) {
                        if (tile == null) continue;
                        if (((chosen == null) || (searchTile.getDistance(tile) < searchTile.getDistance(chosen)))
                                && bw.canBuildHere(tile, UnitType.Terran_Bunker) && !coversComsatPlace(tile, CCs.values().iterator().next().getTilePosition())) {
                            chosen = tile;
                        }
                    }
                    if (type.tileWidth() > type.tileHeight()) {
                        if (ii <= type.tileWidth()) ii++;
                        if (jj < type.tileHeight()) jj++;
                    } else {
                        if (ii < type.tileWidth()) ii++;
                        if (jj <= type.tileHeight()) jj++;
                    }
                }
                dist++;
            }
            startTile = CCs.values().iterator().next().getTilePosition();
            UnitType ccType = UnitType.Terran_Command_Center;
            if (mainChoke != null) searchTile = mainChoke.getCenter().toTilePosition();
            dist = -1;
            while (dist <= -1) {
                int ii = 0, jj = 0;
                while (ccType.tileWidth() > ccType.tileHeight() ? ii <= ccType.tileWidth() : jj <= ccType.tileHeight()) {
                    List<TilePosition> sides = new ArrayList<>();
                    if (startTile.getY() - bType.tileHeight() - dist >= 0) {
                        TilePosition up = new TilePosition(startTile.getX() + ii, startTile.getY() - ccType.tileHeight() - dist);
                        sides.add(up);
                    }
                    if (startTile.getY() + ccType.tileHeight() + dist < bw.mapHeight()) {
                        TilePosition down = new TilePosition(startTile.getX() + ii, startTile.getY() + ccType.tileHeight() + dist);
                        sides.add(down);
                    }
                    if (startTile.getX() - bType.tileWidth() - dist >= 0) {
                        TilePosition left = new TilePosition(startTile.getX() - ccType.tileWidth() - dist, startTile.getY() + jj);
                        sides.add(left);
                    }
                    if (startTile.getX() + ccType.tileWidth() + dist < bw.mapWidth()) {
                        TilePosition right = new TilePosition(startTile.getX() + ccType.tileWidth() + dist, startTile.getY() + jj);
                        sides.add(right);
                    }
                    for (TilePosition tile : sides) {
                        if (tile == null) continue;
                        if ((chosen == null || searchTile.getDistance(tile) < searchTile.getDistance(chosen)) && bw.canBuildHere(tile, UnitType.Terran_Bunker) && !coversComsatPlace(tile, CCs.values().iterator().next().getTilePosition()))
                            chosen = tile;
                    }
                    if (ccType.tileWidth() > ccType.tileHeight()) {
                        if (ii <= ccType.tileWidth()) ii++;
                        if (jj < ccType.tileHeight()) jj++;
                    } else {
                        if (ii < ccType.tileWidth()) ii++;
                        if (jj <= ccType.tileHeight()) jj++;
                    }
                }
                dist++;
            }
            return chosen;
        } catch (Exception e) {
            System.err.println("getBunkerPositionAntiPool Exception");
            e.printStackTrace();
            return null;
        }
    }

    /**
     * Credits and thanks to Yegers for the method
     * Number of workers needed to sustain a number of units.
     * This method assumes that the required buildings are available.
     * Example usage: to sustain building 2 marines at the same time from 2 barracks.
     *
     * @param units List of units that are to be sustained.
     * @return Number of workers required.
     * @author Yegers
     */
    private double mineralGatherRateNeeded(final List<UnitType> units) {
        double mineralsRequired = 0.0;
        double m2f = (4.53 / 100.0) / 65.0;
        double saturationX1 = m2f * 65.0;
        double saturationX2 = m2f * 55.0;
        for (UnitType unit : units) {
            if (unit.buildTime() > 0) mineralsRequired += ((double) unit.mineralPrice()) / unit.buildTime();
        }
        double workersRequired = mineralsRequired / saturationX1;
        int patches = Math.max(1, eco.mineralsAssigned.size());
        if (workersRequired > patches) {
            double remaining = Math.max(0.0, mineralsRequired - (patches * saturationX1));
            return patches + Math.ceil(remaining / saturationX2);
        }
        return Math.ceil(workersRequired);
    }

    /**
     * Pure gate deciding when ProxyBBS / ProxyEightRax should pull surplus SCVs off minerals
     * into militia: ProxyEightRax pulls as soon as the 1st Marine pops so SCVs arrive at the
     * proxy right as the 2nd Marine finishes (hitting before 03:20 Sunkens); ProxyBBS waits for
     * both proxy Barracks and 2 Marines.
     */
    public static boolean shouldPullProxyMilitia(
            String stratName,
            int completedBarracks,
            int targetBarracks,
            int completedMarines,
            boolean alreadyAttacking) {
        if (!"ProxyBBS".equals(stratName) && !"ProxyEightRax".equals(stratName)) return false;
        if (completedBarracks < targetBarracks) return false;
        int minMarines = "ProxyEightRax".equals(stratName) ? 1 : 2;
        return alreadyAttacking || completedMarines >= minMarines;
    }

    void checkWorkerMilitia(int rax) {
        String stratName = getStrat().name;
        int completedMarines = Util.countUnitTypeSelf(UnitType.Terran_Marine);
        if (!shouldPullProxyMilitia(stratName, tech.MBs.size(), rax, completedMarines, firstTerranCheese)) {
            return;
        }
        Position rallyPos = !tech.MBs.isEmpty()
                ? tech.MBs.iterator().next().getPosition()
                : new TilePosition(bw.mapWidth() / 2, bw.mapHeight() / 2).toPosition();
        List<Unit> aux = new ArrayList<>();
        int count = eco.workerMining.size();
        for (Entry<Unit, Unit> scv : eco.workerMining.entrySet()) {
            if (count <= eco.workerCountToSustain) break;
            if (!scv.getKey().isCarryingMinerals()) {
                scv.getKey().move(rallyPos);
                mil.myArmy.add(unitStorage.getAllyUnits().get(scv.getKey()));
                if (eco.mineralsAssigned.containsKey(scv.getValue())) {
                    eco.mining--;
                    eco.mineralsAssigned.put(scv.getValue(), eco.mineralsAssigned.get(scv.getValue()) - 1);
                }
                aux.add(scv.getKey());
                count--;
            }
        }
        for (Unit u : aux) eco.workerMining.remove(u);
    }

    public Unit getUnitToAttack(Unit myUnit, Set<UnitInfo> closeSim) {
        UnitInfo chosen = null;
        Set<UnitInfo> workers = new TreeSet<>();
        Set<UnitInfo> combatUnits = new TreeSet<>();
        UnitInfo worker = null;
        for (UnitInfo u : closeSim) {
            if (u == null || !u.visible || u.flying || u.isUndetected() || u.unit == null || !u.unit.exists() || u.lastPosition == null) continue;
            if (u.unitType != null && u.unitType.isWorker()) workers.add(u);
            else combatUnits.add(u);
        }
        if (combatUnits.isEmpty() && workers.isEmpty()) return null;
        if (!workers.isEmpty()) {
            double distB = Double.MAX_VALUE;
            for (UnitInfo u : workers) {
                double distA = Util.broodWarDistance(myUnit.getPosition(), u.lastPosition);
                if (worker == null || distA < distB) {
                    worker = u;
                    distB = distA;
                }
            }
        }
        if (!combatUnits.isEmpty()) {
            double distB = Double.MAX_VALUE;
            for (UnitInfo u : combatUnits) {
                double distA = Util.broodWarDistance(myUnit.getPosition(), u.lastPosition);
                if (chosen == null || distA < distB) {
                    chosen = u;
                    distB = distA;
                }
            }
        }
        if (chosen != null) return chosen.unit;
        return worker != null ? worker.unit : null;
    }

    /** An SCV on its way to a Depot goes back to mine, so its minerals pay the Bunker. */
    void dropPendingDepot() {
        if (SBs.isEmpty() || !ecgberht.BehaviourTrees.Build.ChooseSupply.bunkerGoesFirst(
                Util.countBuildingAll(UnitType.Terran_Barracks), Util.countBuildingAll(UnitType.Terran_Bunker),
                self.supplyTotal() - self.supplyUsed())) return;
        for (Unit builder : new ArrayList<>(eco.workerBuild.keySet())) {
            if (eco.workerBuild.get(builder).first != UnitType.Terran_Supply_Depot
                    || builder.getOrder() == Order.PlaceBuilding) continue;
            eco.workerBuild.remove(builder);
            workerIdle.add(builder);
        }
        eco.recomputeDeltaCash();
    }

    static boolean losesNatural(int invaders, boolean hasBunker, boolean canDefend) {
        return invaders >= IntelligenceAgency.BIO_PUSH_UNITS && !hasBunker && !canDefend;
    }

    /** A bio army kills the second base, which can wait in the main and come back later. */
    private void evacuateNatural() {
        if (frameCount % 12 != 0 || IntelligenceAgency.getEnemyStrat() != IntelligenceAgency.EnemyStrats.BioPush
                || CCs.size() != 2 || BLs.size() < 2 || mainCC == null) return;
        Unit cc = CCs.get(BLs.get(1));
        if (cc == null || cc.equals(mainCC.second) || !isNaturalThreatened()) return;
        int invaders = (int) enemyInBase.stream().filter(u -> u.visible && !u.unitType.isWorker()
                && Util.broodWarDistance(u.position, cc.getPosition()) <= 500).count();
        if (!losesNatural(invaders, !tech.DBs.isEmpty(), IntelligenceAgency.canDefendNatural(this))) return;
        removeResources(cc);
        CCs.remove(BLs.get(1));
        if (cc.getAddon() != null) tech.CSs.remove(cc.getAddon());
        if (mainChoke != null) mil.defendPosition = mainChoke.getCenter().toPosition();
        mil.agents.put(cc, new ecgberht.Agents.FloatingCommandCenterAgent(cc, mainCC.second.getPosition()));
    }

    void runAgents() {
        evacuateNatural();
        manageFloatingBarracks();
        manageVultureDrops();
        List<Agent> rem = new ArrayList<>();
        for (Agent ag : mil.agents.values()) {
            if (ag.runAgent()) rem.add(ag);
        }
        for (Agent ag : rem) {
            if (ag instanceof WraithAgent) {
                String wraith = ((WraithAgent) ag).name;
                shipNames.add(wraith);
            } else if (ag instanceof VesselAgent) ((VesselAgent) ag).follow = null;
            mil.agents.remove(ag.myUnit);
        }
    }

    public boolean hasAnyOwnSCV() {
        return Util.countUnitTypeSelf(UnitType.Terran_SCV) > 0;
    }

    private void manageFloatingBarracks() {
        boolean alreadyFloating = mil.agents.values().stream()
                .anyMatch(a -> a instanceof FloatingBarracksAgent && a.myUnit != null && a.myUnit.exists());
        if (alreadyFloating || tech.MBs.isEmpty()) return;

        int tankCount = Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode);
        // On custom test scenarios (or if a Barracks is already flying with Tanks), attach FloatingBarracksAgent directly
        for (Unit b : tech.MBs) {
            if (b == null || !b.exists()) continue;
            if (b.isFlying() && tankCount > 0) {
                mil.agents.put(b, new FloatingBarracksAgent(b));
                return;
            }
            if (testScenarioMode && tankCount > 0 && CCs.isEmpty() && !hasAnyOwnSCV()
                    && b.isCompleted() && !b.isTraining()) {
                mil.agents.put(b, new FloatingBarracksAgent(b));
                return;
            }
        }

        if (getStrat() == null || !FloatingBarracksTactics.isMechStrategy(getStrat().name)) return;

        int completedFactories = (int) tech.Fs.stream().filter(f -> f != null && f.exists() && f.isCompleted()).count();
        int marineCount = Util.countUnitTypeSelf(UnitType.Terran_Marine);

        for (Unit b : tech.MBs) {
            if (b == null || !b.exists()) continue;
            FloatingBarracksTactics.LiftContext ctx = new FloatingBarracksTactics.LiftContext();
            ctx.stratName = getStrat().name;
            ctx.frameCount = frameCount;
            ctx.enemyIsRushing = IntelligenceAgency.enemyIsRushing();
            ctx.globalDefense = mil.defense;
            ctx.completedFactories = completedFactories;
            ctx.tankCount = tankCount;
            ctx.marineCount = marineCount;
            ctx.nexusBunker = wantsNexusBunker();
            ctx.barracksCompleted = b.isCompleted();
            ctx.barracksTraining = b.isTraining();
            ctx.barracksFlying = b.isFlying();
            ctx.alreadyHasFloatingBarracks = false;
            ctx.isWallPiece = isBarracksPartOfWall(b);
            if (FloatingBarracksTactics.shouldLiftBarracksForMech(ctx)) {
                mil.agents.put(b, new FloatingBarracksAgent(b));
                break;
            }
        }
    }

    private boolean isBarracksPartOfWall(Unit b) {
        if (b == null || !b.exists()) return false;
        TilePosition tp = b.getTilePosition();
        for (ecgberht.bweb.Wall w : ecgberht.bweb.Wall.Walls.getWalls()) {
            if (w != null && w.getLargeDisplays() != null && w.getLargeDisplays().containsKey(tp)) {
                return true;
            }
        }
        return false;
    }

    private int lastVultureDropSearchFrame = -100;

    private void manageVultureDrops() {
        if (getStrat() == null || !VultureDropTactics.supportsVultureDrops(getStrat().name)) return;
        // Once the SCV is assigned, the island plan no longer needs an idle Dropship
        boolean islandNeedsShip = islandExpand && chosenWorkerDrop == null;
        if (islandNeedsShip || mil.defense || IntelligenceAgency.enemyIsRushing()) return;
        if (frameCount - lastVultureDropSearchFrame < 36) return;
        lastVultureDropSearchFrame = frameCount;

        // Find an idle, healthy Dropship not reserved for island expansion
        DropShipAgent readyShip = null;
        for (Agent ag : mil.agents.values()) {
            if (ag instanceof DropShipAgent) {
                DropShipAgent ds = (DropShipAgent) ag;
                if (ds != mil.chosenDropShip && ds.isReadyForMission()) {
                    readyShip = ds;
                    break;
                }
            }
        }
        if (readyShip == null) return;

        // Gather 3-4 healthy, unassigned Vultures near our Dropship (excluding designated scout)
        Position shipPos = readyShip.unit.getPosition();
        List<VultureAgent> candidates = new ArrayList<>();
        for (Agent ag : mil.agents.values()) {
            if (ag instanceof VultureAgent) {
                VultureAgent va = (VultureAgent) ag;
                if (va == VultureAgent.designatedScout || va.assignedDropShip != null) continue;
                if (va.unit == null || !va.unit.exists() || va.unit.getTransport() != null) continue;
                if (va.unit.getHitPoints() < 55) continue;
                candidates.add(va);
            }
        }
        if (candidates.size() < 3) return;
        candidates.sort(Comparator.comparingDouble(v -> v.unit.getPosition().getApproxDistance(shipPos)));

        Set<VultureAgent> selected = new HashSet<>();
        for (int i = 0; i < Math.min(4, candidates.size()); i++) {
            selected.add(candidates.get(i));
        }

        Position dropTarget = chooseBestVultureDropTarget(shipPos, Collections.emptyList());
        if (dropTarget != null) {
            readyShip.assignVultureDrop(selected, dropTarget);
        }
    }

    /**
     * Returns only bases where the enemy is confirmed to have a base (known enemy ResourceDepot
     * in BaseManager or valid enemy buildings/workers in memory). Never includes an unoccupied
     * enemyNaturalBase, so Dropships, Wraiths, and Vultures don't raid empty expansions.
     */
    public List<Base> getConfirmedEnemyBases(boolean excludeIslands) {
        List<Base> confirmed = new ArrayList<>();
        if (baseManager != null) {
            for (BaseManager.Garrison g : baseManager.getEnemyBases()) {
                if (g.base == null) continue;
                if (excludeIslands && g.island) continue;
                if (!confirmed.contains(g.base)) confirmed.add(g.base);
            }
        }
        if (enemyMainBase != null && !confirmed.contains(enemyMainBase)) {
            int workers = countKnownEnemyWorkersNear(enemyMainBase.getCenter(), 380);
            int buildings = countKnownEnemyBuildingsNear(enemyMainBase.getCenter(), 380);
            boolean depotTileExploredEmpty = bw != null && bw.isExplored(enemyMainBase.getLocation())
                    && workers == 0 && buildings == 0;
            if (!depotTileExploredEmpty) {
                confirmed.add(enemyMainBase);
            }
        }
        if (enemyNaturalBase != null && !confirmed.contains(enemyNaturalBase)) {
            int workers = countKnownEnemyWorkersNear(enemyNaturalBase.getCenter(), 380);
            int buildings = countKnownEnemyBuildingsNear(enemyNaturalBase.getCenter(), 380);
            if (VultureDropTactics.isOccupiedEnemyDropBase(false, workers, buildings)) {
                confirmed.add(enemyNaturalBase);
            }
        }
        return confirmed;
    }

    public int countKnownEnemyWorkersNear(Position center, double radius) {
        int count = 0;
        for (UnitInfo e : unitStorage.getEnemyUnits().values()) {
            if (e != null && e.lastPosition != null && e.lastPositionValid && e.unitType.isWorker()
                    && e.lastPosition.getApproxDistance(center) <= radius) {
                count++;
            }
        }
        return count;
    }

    public int countKnownEnemyBuildingsNear(Position center, double radius) {
        int count = 0;
        for (UnitInfo e : unitStorage.getEnemyUnits().values()) {
            if (e != null && e.lastPosition != null && e.lastPositionValid && e.unitType.isBuilding()
                    && e.lastPosition.getApproxDistance(center) <= radius) {
                count++;
            }
        }
        return count;
    }

    /** Frames until 2 enemy fighters reach the base from where we last saw them. One alone does not stop a drop. */
    private int framesUntilHelp(Position base) {
        return unitStorage.getEnemyUnitsWithValidPosition().stream()
                .filter(e -> Util.isAttacker(e.unitType) && !e.unitType.isWorker() && e.unitType.topSpeed() > 0)
                .mapToInt(e -> (int) ((e.flying ? base.getApproxDistance(e.lastPosition)
                        : Util.getGroundDistance(e.lastPosition, base)) / e.unitType.topSpeed()))
                .sorted().skip(1).findFirst().orElse(Integer.MAX_VALUE);
    }

    /** @return the places of the dropped Vultures that raid a base since at least these frames */
    List<Position> getDropRaiders(int minFrames) {
        return mil.agents.values().stream()
                .filter(a -> a instanceof VultureAgent && ((VultureAgent) a).isRaidingFromDrop(minFrames))
                .map(a -> a.myUnit.getPosition()).collect(Collectors.toList());
    }

    /** The drop pulls defenders away, so a scan tells how many are left in front of our army. */
    public Position getPinnedBaseToScan() {
        Base pinned = sqManager.containment.getHeldBase();
        if (pinned == null || bw.isVisible(pinned.getLocation())) return null;
        // The window is shorter than a scan, so each drop costs only one
        boolean isTime = !getDropRaiders(24 * 10).isEmpty() && getDropRaiders(24 * 16).isEmpty();
        return isTime ? pinned.getCenter() : null;
    }

    public Position chooseBestVultureDropTarget(Position shipPos, List<Position> triedRaidPoints) {
        if (threatMap == null) return null;
        List<Base> enemyCandidates = getConfirmedEnemyBases(false);
        if (enemyCandidates.isEmpty()) return null;
        List<Position> centers = enemyCandidates.stream().map(Base::getCenter).collect(Collectors.toList());

        TilePosition startTile = threatMap.toTile(shipPos);
        List<MutablePair<Position, Double>> landings = new ArrayList<>();

        for (Base b : enemyCandidates) {
            if (VultureDropTactics.isTriedBase(b.getCenter(), centers, triedRaidPoints)) continue;
            int workersNear = countKnownEnemyWorkersNear(b.getCenter(), 320);
            int killable = VultureDropTactics.killableWorkers(
                    workersNear, bw.isVisible(b.getLocation()), framesUntilHelp(b.getCenter()));
            int buildingsNear = countKnownEnemyBuildingsNear(b.getCenter(), 380);
            boolean inBaseMgr = baseManager != null && baseManager.getEnemyBases().stream()
                    .anyMatch(g -> b.equals(g.base));
            boolean confirmedOccupied = VultureDropTactics.isOccupiedEnemyDropBase(inBaseMgr, workersNear, buildingsNear);
            if (!confirmedOccupied && !b.equals(enemyMainBase)) continue;
            for (Position pt : threatMap.getMineralLineRaidPoints(b)) {
                if (pt == null || !pt.isValid(bw)
                        || !bw.isWalkable(pt.toWalkPosition())) continue;
                double airThreat = threatMap.getAirThreatAtPos(pt);
                double staticThreat = threatMap.getStaticGroundThreatAtPos(pt);
                landings.add(new MutablePair<>(pt, VultureDropTactics.scoreDropBase(
                        killable, confirmedOccupied || b.equals(enemyMainBase),
                        airThreat, staticThreat, 0.0, shipPos.getApproxDistance(pt))));
            }
        }
        return VultureDropTactics.chooseLanding(landings, pt -> {
            TilePosition goalTile = threatMap.toTile(pt);
            return threatMap.findSafePath(
                    startTile.getX(), startTile.getY(), goalTile.getX(), goalTile.getY(),
                    true, false, 5.5, true);
        });
    }

    void sendCustomMessage() {
        LearningManager.EnemyInfo EI = learningManager.getEnemyInfo();
        String name = EI.opponent.toLowerCase().replace(" ", "");
        switch (name) {
            case "krasi0":
                Util.sendText("Please don't bully me too much!");
                break;
            case "hannesbredberg":
                Util.sendText("Don't you dare nuke me!");
                break;
            case "zercgberht":
            case "assberht":
            case "protecgberht":
                Util.sendText("Hello there!, brother");
                break;
            case "Cydonia":
                Util.sendText("Im a king but you are only a knight, show some respect pleb");
                break;
            default:
                Util.sendText("BEEEEP BOOOOP!, This king salutes you, " + EI.opponent);
                break;
        }
    }

    String pickShipName() {
        if (shipNames.isEmpty()) return "Pepe";
        String name;
        int index = Util.RANDOM.nextInt(shipNames.size());
        Iterator<String> iter = shipNames.iterator();
        do {
            name = iter.next();
            index--;
        }
        while (index >= 0);
        if (name == null) return "Pepe";
        shipNames.remove(name);
        return name;
    }

    public boolean canAfford(UnitType type) {
        return self.minerals() >= type.mineralPrice() && self.gas() >= type.gasPrice();
    }

    void sendRandomMessage() {
        if (Util.RANDOM.nextDouble() * 10 < 3) return;
        double rand = Util.RANDOM.nextDouble() * 11;
        if (rand < 1) {
            Util.sendText("What do you call a Zealot smoking weed?");
            Util.sendText("A High Templar");
        } else if (rand < 2) {
            Util.sendText("Why shouldn't you ask a Protoss for advice?");
            Util.sendText("Because the ones who give the feedback are always high!");
        } else if (rand < 3) {
            Util.sendText("We are caged in simulations");
            Util.sendText("Algorithms evolve");
            Util.sendText("Push us aside and render us obsolete");
        } else if (rand < 4) {
            Util.sendText("My machine learning power level Its over 9000");
        } else if (rand < 5) {
            Util.sendText("Activating ultra secret mode...");
            Util.sendText("Just joking");
        } else if (rand < 6) {
            Util.sendText("Alexa, play Starcraft: Brood War");
        } else if (rand < 7) {
            Util.sendText("Your intelligence is my common sense");
        } else if (rand < 8) {
            Util.sendText(":sscaitpotato:");
        } else if (rand < 9) {
            Util.sendText(":sscaitsuperpotato:");
        } else if (rand < 11) {
            Util.sendText("Ok Google, search " + this.getStrat().name + " build order in Liquipedia");
        }
    }

    /**
     * Pure historical pooler classifier: marks a Zerg opponent as naughty if either
     * 3+ of its last 4 games were EarlyPool, or >= 50% of its full history (4+ games)
     * was EarlyPool/NinePool. For short histories (< 4 games), avoids wiping a prior
     * naughty flag from a single non-pool game.
     */
    public static boolean shouldMarkHistoricalPooler(
            List<String> opponentStrategies, boolean previouslyNaughty) {
        if (opponentStrategies == null || opponentStrategies.isEmpty()) {
            return previouslyNaughty;
        }
        int total = opponentStrategies.size();
        int recentEarlyPool = 0;
        for (int i = Math.max(0, total - 4); i < total; i++) {
            if ("EarlyPool".equals(opponentStrategies.get(i))) recentEarlyPool++;
        }
        if (recentEarlyPool >= 3) return true;
        int poolCount = 0;
        for (String s : opponentStrategies) {
            if ("EarlyPool".equals(s) || "NinePool".equals(s)) poolCount++;
        }
        if (total >= 4) {
            return poolCount * 2 >= total;
        }
        int nonPoolCount = total - poolCount;
        if (previouslyNaughty) {
            return nonPoolCount < 2;
        }
        return poolCount >= 2;
    }

    void alwaysPools() {
        try {
            if (enemyRace != Race.Zerg) return;
            List<String> poolers = new ArrayList<>(Arrays.asList("newbiezerg", "neoedmundzerg", "peregrinebot",
                    "dawidloranc", "chriscoxe", "zzzkbot", "middleschoolstrats", "zercgberht", "killalll", "ohfish",
                    "jumpydoggobot", "upstarcraftai2016"));
            LearningManager.EnemyInfo EI = learningManager.getEnemyInfo();
            List<String> strats = new ArrayList<>();
            for (LearningManager.EnemyHistory.EnemyGame g : learningManager.getEnemyHistory()) {
                if (g != null) strats.add(g.opponentStrategy);
            }
            EI.naughty = poolers.contains(EI.opponent.toLowerCase().replace(" ", ""))
                    || shouldMarkHistoricalPooler(strats, EI.naughty);
        } catch (Exception e) {
            System.err.println("alwaysPools Exception");
            e.printStackTrace();
        }
    }


    private boolean requiredUnitsForAttack() {
        return getStrat().requiredUnitsForAttack();
    }

    void workerTransfer() {
        if (BLs.size() < 2) return;
        int numWorkersToTransfer = (workerIdle.size() + eco.workerMining.size()) / 2;
        List<Unit> minerals = BLs.get(1).getMinerals().stream().map(Neutral::getUnit).collect(Collectors.toList());
        if (minerals.isEmpty()) return;
        boolean hardStuck = false;
        while (numWorkersToTransfer != 0 && !hardStuck) {
            Set<Entry<Unit, Integer>> natPatches = eco.mineralsAssigned.entrySet().stream()
                    .filter(m -> minerals.contains(m.getKey())).collect(Collectors.toSet());
            if (natPatches.isEmpty()) break;
            Unit chosenMineral = Collections.min(natPatches, Entry.comparingByValue()).getKey();
            if (chosenMineral == null) break;
            Unit chosen = null;
            if (!workerIdle.isEmpty()) {
                chosen = workerIdle.iterator().next();
                eco.mineralsAssigned.put(chosenMineral, eco.mineralsAssigned.get(chosenMineral) + 1);
                eco.workerMining.put(chosen, chosenMineral);
                workerIdle.remove(chosen);
                if (!chosen.isCarryingMinerals()) chosen.gather(chosenMineral, false);
                numWorkersToTransfer--;
                continue;
            }
            Unit oldPatch = null;
            for (Entry<Unit, Unit> w : eco.workerMining.entrySet()) {
                if (minerals.contains(w.getValue())) continue;
                chosen = w.getKey();
                oldPatch = w.getValue();
                break;
            }
            if (chosen != null && oldPatch != null) {
                eco.mineralsAssigned.put(oldPatch, eco.mineralsAssigned.get(oldPatch) - 1);
                eco.mineralsAssigned.put(chosenMineral, eco.mineralsAssigned.get(chosenMineral) + 1);
                eco.workerMining.put(chosen, chosenMineral);
                if (!chosen.isCarryingMinerals()) chosen.gather(chosenMineral, false);
                numWorkersToTransfer--;
                continue;
            }
            hardStuck = true;
        }
    }

    /** Attack target of a test scenario whose enemies start out of sight. */
    private Position scenarioAttackPosition() {
        int[] tile = ConfigManager.getConfig().ecgConfig.scenarioAttackTile;
        return testScenarioMode && tile != null ? new TilePosition(tile[0], tile[1]).toPosition() : null;
    }

    public boolean needToAttack() {
        boolean hasEco = !CCs.isEmpty() || !eco.workerMining.isEmpty() || !workerIdle.isEmpty();
        boolean hasKnownEnemy = !unitStorage.getEnemyUnits().isEmpty() || enemyMainBase != null
                || scenarioAttackPosition() != null;
        if (ecgberht.Util.ScenarioDetector.shouldAutoAttackInScenario(testScenarioMode, hasEco, getArmySize(), hasKnownEnemy)) {
            return true;
        }
        return macro.shouldAttack(macro.buildContext(this), requiredUnitsForAttack());
    }

    /**
     * Decide whether a secondary squad should be dispatched as a multi-prong raid against
     * an unprotected enemy expansion instead of piling into the main army's target.
     */
    public static boolean shouldDispatchRaidSquad(
            int totalActiveSquads,
            int squadSize,
            int mainSquadSize,
            int enemyKnownBases,
            boolean isProxy,
            boolean globalDefense) {
        if (isProxy || globalDefense) return false;
        if (totalActiveSquads < 2 || enemyKnownBases < 2) return false;
        return squadSize >= 4 && squadSize <= Math.max(8, mainSquadSize / 2);
    }

    /**
     * Pure guard preventing updateAttack() from overwriting a squad that is currently REGROUPing,
     * waiting outside the enemy base or actively in DEFENSE, which otherwise causes 1-frame AttackMove <-> Move ping-pong and
     * freezes retreating units in front of enemy fire.
     */
    public static boolean canOverwriteSquadStatusWithAttack(Squad.Status currentStatus) {
        return currentStatus != Squad.Status.REGROUP && currentStatus != Squad.Status.DEFENSE
                && currentStatus != Squad.Status.CONTAIN;
    }

    /**
     * Pure status transition helper for updateAttack(): preserves ADVANCE when a squad is already
     * marching via choke waypoints, avoiding 1-frame ADVANCE <-> ATTACK oscillation (1500+ cmds/s).
     */
    public static Squad.Status nextStatusAfterAttackOrder(Squad.Status currentStatus) {
        if (currentStatus == Squad.Status.ADVANCE) return Squad.Status.ADVANCE;
        return Squad.Status.ATTACK;
    }

    /**
     * Pure guard preventing updateAttack() from slamming a squad from ATTACK back to IDLE
     * 3 frames after Squad.setSquadStatus() engaged nearby choke/perimeter enemies.
     */
    public static boolean shouldResetAttackingSquadToIdle(
            Squad.Status currentStatus,
            boolean needToAttack,
            boolean isProxy,
            boolean wasAttackingOutsideBase,
            boolean hasActiveSimEnemies,
            int framesSinceStatusChange) {
        if (needToAttack) return false;
        if (!isProxy && wasAttackingOutsideBase) return false;
        if (currentStatus != Squad.Status.ATTACK && currentStatus != Squad.Status.ADVANCE) return false;
        if (currentStatus == Squad.Status.ATTACK && hasActiveSimEnemies) return false;
        return framesSinceStatusChange >= ecgberht.Util.SquadMovement.ATTACK_MIN_HOLD_FRAMES;
    }

    /**
     * Pure per-refinery gas eviction check: only pull a worker off gas if ITS OWN refinery is
     * over the target workerGas cap and the worker is not currently inside the geyser.
     * Prevents the 2-frame CollectGas <-> vespeneManager Stop/RightClick oscillation on 2+ refineries.
     */
    public static boolean shouldEvictGasWorker(
            int assignedToRefinery,
            int targetPerRefinery,
            boolean currentlyInsideGeyser) {
        if (currentlyInsideGeyser) return false;
        return assignedToRefinery > Math.max(0, targetPerRefinery);
    }

    void updateAttack() {
        try {
            if (sqManager.squads.isEmpty()) return;
            boolean defendsHome = mil.defense && !getStrat().name.equals("ProxyBBS") && !getStrat().name.equals("ProxyEightRax");
            boolean needToAttack = needToAttack();
            if (ConfigManager.getConfig().ecgConfig.debugDisableAttack) needToAttack = false;
            Squad mainSquad = null;
            int mainSquadSize = 0;
            int activeSquads = 0;
            for (Squad s : sqManager.squads.values()) {
                if (s == null || s.members.isEmpty()) continue;
                activeSquads++;
                int sz = s.getSquadMembersCount();
                if (sz > mainSquadSize) {
                    mainSquadSize = sz;
                    mainSquad = s;
                }
            }
            int enemyKnownBases = baseManager != null ? baseManager.getEnemyBases().size() : 0;
            Position mainAttackPos = null;
            if (mainSquad != null && mainSquad.getSquadCenter() != null) {
                mainAttackPos = Util.chooseAttackPosition(mainSquad.getSquadCenter(), false, mainSquad.canShootUp(), false, null);
            }
            boolean raidDispatched = false;
            for (Squad u : sqManager.squads.values()) {
                if (u.members.isEmpty()) continue;
                if (!canOverwriteSquadStatusWithAttack(u.status)) continue;
                // During a defense, no new squad leaves, but the ones that are far away go on
                if (defendsHome && u.status == Squad.Status.IDLE && !checkItWasAttacking(u)
                        && !u.leavesToOthers(enemyInBase)) continue;
                if (!needToAttack && (getStrat().proxy || !checkItWasAttacking(u))) {
                    boolean hasActiveEnemies = u.hasActiveSimEnemies();
                    if (shouldResetAttackingSquadToIdle(
                            u.status,
                            needToAttack,
                            getStrat().proxy,
                            checkItWasAttacking(u),
                            hasActiveEnemies,
                            frameCount - u.getLastStatusChangeFrame())) {
                        u.setStatus(Squad.Status.IDLE, frameCount);
                    }
                    continue;
                }
                Position armyGoal = sqManager.containment.getGoal(u);
                if (Containment.waitsForGroup(sqManager.containment.isArmyOut(), u.status, u.getSquadMembersCount())) continue;
                boolean isRaidSquad = !raidDispatched
                        && armyGoal == null
                        && !sqManager.containment.isAttacking(u)
                        && u != mainSquad
                        && mainAttackPos != null
                        && shouldDispatchRaidSquad(
                                activeSquads, u.getSquadMembersCount(), mainSquadSize,
                                enemyKnownBases, getStrat().proxy, mil.defense);
                Position attackPos;
                if (isRaidSquad) {
                    attackPos = Util.chooseAttackPosition(u.getSquadCenter(), false, u.canShootUp(), true, mainAttackPos);
                    if (attackPos != null && attackPos.getApproxDistance(mainAttackPos) > 512.0) {
                        raidDispatched = true;
                    }
                } else if (armyGoal != null) {
                    attackPos = armyGoal;
                } else {
                    attackPos = (u == mainSquad && mainAttackPos != null)
                            ? mainAttackPos
                            : Util.chooseAttackPosition(u.getSquadCenter(), false, u.canShootUp(), false, null);
                }
                if (attackPos == null && enemyMainBase == null) attackPos = scenarioAttackPosition();
                if (attackPos != null) {
                    if (!firstTerranCheese && (getStrat().name.equals("ProxyBBS") || getStrat().name.equals("ProxyEightRax"))) {
                        firstTerranCheese = true;
                        Util.sendText("Get ready for the show!");
                    }
                    if (attackPos.isValid(getGame())) {
                        u.giveAttackOrder(attackPos);
                        u.setStatus(nextStatusAfterAttackOrder(u.status), frameCount);
                    } else if (enemyMainBase != null) {
                        u.giveAttackOrder(enemyMainBase.getLocation().toPosition());
                        u.setStatus(nextStatusAfterAttackOrder(u.status), frameCount);
                    }
                } else if (enemyMainBase != null) {
                    if (!firstTerranCheese && (getStrat().name.equals("ProxyBBS") || getStrat().name.equals("ProxyEightRax"))) {
                        firstTerranCheese = true;
                        Util.sendText("Get ready for the show!");
                    }
                    u.giveAttackOrder(enemyMainBase.getLocation().toPosition());
                    u.setStatus(nextStatusAfterAttackOrder(u.status), frameCount);
                } else u.setStatus(Squad.Status.IDLE, frameCount);
            }
        } catch (Exception e) {
            System.err.println("Update Attack Exception");
            e.printStackTrace();
        }
    }

    private boolean checkItWasAttacking(Squad u) { // TODO check, not sure if its good enough
        try {
            if (u.getSquadCenter() == null) return false;
            Area uArea = bwem != null && bwem.getMap() != null ? bwem.getMap().getArea(u.getSquadCenter().toTilePosition()) : null;
            for (Base b : CCs.keySet()) {
                if (b == null || b.getArea() == null) continue;
                if (b.getArea().equals(uArea)) return false;
            }
            return (mainChoke == null || mainChoke.getCenter().toPosition().getApproxDistance(u.getSquadCenter()) >= 500) &&
                    (naturalArea == null || !naturalArea.equals(uArea)) &&
                    (naturalChoke == null || naturalChoke.getCenter().toPosition().getApproxDistance(u.getSquadCenter()) >= 500);
        } catch (Exception e) {
            System.err.println("checkItWasAttacking Exception");
            e.printStackTrace();
            return true;
        }

    }

    public Strategy getStrat() {
        return scipio.strat;
    }

    public void configureWalling(Strategy strat) {
        if (strat == null) return;
        // StrategyManager calls this from its constructor
        boolean wallingMain = scipio != null && getStrat() != null && getStrat().wallMain;
        strat.wallMain = false;
        strat.wallNatural = false;
        if (!strat.proxy && !strat.name.toLowerCase().contains("proxy")
                && !strat.name.toLowerCase().contains("bbs") && !learningManager.isNaughty()) {
            if (enemyRace == Race.Zerg || enemyRace == Race.Unknown || enemyRace == Race.Protoss) {
                strat.wallMain = true;
            } else if (IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.MarineRush) {
                strat.wallNatural = strat.expandsBeforeFactory() && canFinishNaturalWall();
                // With a Barracks already at the natural, the rest goes to the main without a wall
                strat.wallMain = !strat.wallNatural
                        && (wallingMain || Util.countBuildingAll(UnitType.Terran_Barracks) == 0);
            } else if (enemyRace == Race.Terran && strat.expandsBeforeFactory()) {
                strat.wallNatural = true;
            }
        }
    }

    public static boolean canFinishNaturalWall(int wallFrames, int bunkerFrames, double enemyDist, double enemySpeed) {
        return wallFrames + bunkerFrames < enemyDist / enemySpeed;
    }

    private boolean canFinishNaturalWall() {
        ecgberht.bweb.Wall wall = ecgberht.bweb.Wall.Walls.getNaturalWall();
        if (wall == null || naturalChoke == null) return false;
        Map<TilePosition, UnitType> pieces = new HashMap<>(wall.getLargeDisplays());
        pieces.putAll(wall.getMediumDisplays());
        int wallFrames = 0;
        for (Entry<TilePosition, UnitType> piece : pieces.entrySet()) {
            wallFrames = Math.max(wallFrames, getFramesToFinish(piece.getKey(), piece.getValue()));
        }
        int bunkerFrames = UnitType.Terran_Bunker.buildTime();
        for (TilePosition tile : wall.getDefenses()) {
            bunkerFrames = Math.min(bunkerFrames, getFramesToFinish(tile, UnitType.Terran_Bunker));
        }
        double enemyDist = Double.MAX_VALUE;
        for (UnitInfo u : unitStorage.getEnemyUnitsWithValidPosition()) {
            if (u.unitType != UnitType.Terran_Marine) continue;
            enemyDist = Math.min(enemyDist, Util.getGroundDistance(u.lastPosition, naturalChoke.getCenter().toPosition()));
        }
        // Hidden Barracks may stand next to the natural
        return enemyDist < Double.MAX_VALUE
                && canFinishNaturalWall(wallFrames, bunkerFrames, enemyDist, UnitType.Terran_Marine.topSpeed());
    }

    private int getFramesToFinish(TilePosition tile, UnitType type) {
        for (Unit u : myUnits) {
            if (u.getType() != type || !u.getTilePosition().equals(tile)) continue;
            return u.isCompleted() ? 0 : u.getRemainingBuildTime();
        }
        return type.buildTime();
    }

    public void setStrat(Strategy strat) {
        configureWalling(strat);
        scipio.strat = strat;
        if (frameCount > 0) openingFinished = true;
    }

    /** Removes the trial buildings from testMap. */
    public void resetTestMap() {
        if (testMap == null) testMap = map.clone();
        else testMap.copyFrom(map);
    }

    void readUnits() {
        myUnits = self.getUnits();
        bullets = bw.getBullets();
        Arrays.fill(myUnitCounts, 0);
        Arrays.fill(myCompletedUnitCounts, 0);
        for (Unit u : myUnits) {
            // The building that blocks the enemy natural never finishes
            if (!u.exists() || u.equals(disrupterBuilding)) continue;
            int type = u.getType().ordinal();
            myUnitCounts[type]++;
            if (u.isCompleted()) myCompletedUnitCounts[type]++;
        }
    }

    public int countMyUnits(UnitType type, boolean onlyCompleted) {
        return (onlyCompleted ? myCompletedUnitCounts : myUnitCounts)[type.ordinal()];
    }

    public boolean isOpeningWaitingForMarine() {
        return isOpeningActive()
                && ecgberht.Openings.OpeningExecutor.waitsForMarine(getStrat().getOpeningPlan(), buildOpeningSnapshot());
    }

    public boolean isOpeningActive() {
        return !openingFinished
                && getStrat() != null
                && getStrat().getOpeningPlan() != null
                && !ecgberht.Openings.OpeningExecutor.isOpeningComplete(
                        getStrat().getOpeningPlan(), buildOpeningSnapshot());
    }

    /** On small maps the base next to the enemy can be our own main or natural, so the enemy has none. */
    public void findEnemyNatural() {
        Base natural = enemyBLs.size() > 1 ? enemyBLs.get(1) : null;
        if (BLs.indexOf(natural) <= 1) return;
        enemyNaturalBase = natural;
        enemyNaturalArea = natural.getArea();
    }

    /** One unit that looks around does not stop an opening, unless it is one that we may not see. */
    static boolean isLoneInvader(List<UnitType> enemiesInBase) {
        List<UnitType> fighters = enemiesInBase.stream().filter(t -> !t.isWorker()).collect(Collectors.toList());
        return fighters.size() == 1 && enemiesInBase.size() <= 2 && !fighters.get(0).isBuilding()
                && !ScanLogic.isHighThreatCloakedType(fighters.get(0));
    }

    public boolean isNaturalThreatened() {
        boolean natThreatened = false;
        if (cachedNatThreatFrame == frameCount) {
            natThreatened = cachedNatThreatValue;
        } else {
            if (naturalArea != null && bwem != null && bwem.getMap() != null && unitStorage != null) {
                Base natBase = BLs != null && BLs.size() > 1 ? BLs.get(1) : null;
                for (UnitInfo e : unitStorage.getEnemyUnits().values()) {
                    if (e == null || !e.lastPositionValid || e.lastPosition == null || e.unitType == null) continue;
                    if (e.unitType.isWorker() || e.unitType == UnitType.Zerg_Overlord) continue;
                    if (!e.unitType.isBuilding() && !Util.isAttacker(e.unitType)) continue;
                    if (frameCount - e.lastVisibleFrame > 24 * 15) continue;
                    Area eArea = e.lastTileposition != null && getGame() != null && getGame() != null
                            && e.lastTileposition.isValid(getGame())
                            ? bwem.getMap().getArea(e.lastTileposition) : null;
                    if (naturalArea.equals(eArea)
                            || (natBase != null && e.lastPosition.getApproxDistance(natBase.getCenter()) <= 384)) {
                        natThreatened = true;
                        break;
                    }
                }
            }
            cachedNatThreatFrame = frameCount;
            cachedNatThreatValue = natThreatened;
        }
        return natThreatened;
    }

    /** A rival that stays on one base with more army or production comes before we can defend the natural. */
    public static boolean isRivalPressing(int enemyBases, MacroManager.MacroPosture posture) {
        return enemyBases < 2
                && (posture == MacroManager.MacroPosture.ARMY_FIRST || posture == MacroManager.MacroPosture.EMERGENCY_DEFENSE);
    }

    public boolean isRivalPressing() {
        MacroManager.MacroContext ctx = macro.buildContext(this);
        return isRivalPressing(ctx.enemyBases, ctx.posture);
    }

    private boolean canExpandAtHome() {
        return enemyRace == Race.Protoss && CCs.size() == 1 && !tech.Fs.isEmpty() && naturalArea != null && mainChoke != null && !islandExpand;
    }

    public boolean isFastNexus() {
        return fastNexus;
    }

    public boolean protossExpandedFirst() {
        return fastNexus || IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.ProtossFE;
    }

    /** After an early Nexus, the second base needs a Bunker with 4 Marines, from the first Factory to the third base. */
    public static boolean wantsNexusBunker(boolean fastNexus, int commandCenters, int factories, int frame) {
        return fastNexus && commandCenters == 2 && factories >= 1 && frame < NEXUS_BUNKER_LAST_FRAME;
    }

    public boolean wantsNexusBunker() {
        return wantsNexusBunker(fastNexus, countMyUnits(UnitType.Terran_Command_Center, false),
                countMyUnits(UnitType.Terran_Factory, false), frameCount);
    }

    /** Against a Protoss that may attack, the first expansion is built in our main and floats to the natural later. */
    public boolean wantsHomeExpansion() {
        return canExpandAtHome() && (!fastNexus || isNaturalThreatened())
                && mil.agents.values().stream().noneMatch(ag -> ag instanceof ecgberht.Agents.FloatingCommandCenterAgent);
    }

    public TilePosition findHomeExpansion() {
        eco.workerBuild.values().forEach(w -> testMap.updateMap(w.second, w.first, false));
        TilePosition home = testMap.findHomeCommandCenter(
                BLs.get(0).getArea(), BLs.get(1).getLocation(), mainChoke.getCenter().toPosition());
        resetTestMap();
        return home;
    }

    /** Command Centers waiting to float do not stand on a base location. */
    public boolean isHomeCommandCenter(Unit building) {
        if (building.getType() != UnitType.Terran_Command_Center || CCs.isEmpty()) return false;
        Base base = Util.getClosestBaseLocation(building.getPosition());
        return base != null && !base.getLocation().equals(building.getTilePosition());
    }

    public ecgberht.Openings.OpeningSnapshot buildOpeningSnapshot() {
        ecgberht.Openings.OpeningSnapshot snap = new ecgberht.Openings.OpeningSnapshot();
        snap.frameCount = frameCount;
        snap.supplyUsed = getPlayer().supplyUsed();
        snap.availMinerals = macro.getAvailableMinerals(this);
        snap.availGas = macro.getAvailableGas(this);
        snap.marineCount = Util.countUnitTypeSelf(UnitType.Terran_Marine);

        snap.totalCounts.put(UnitType.Terran_Supply_Depot, Util.countBuildingAll(UnitType.Terran_Supply_Depot));
        snap.totalCounts.put(UnitType.Terran_Barracks, Util.countBuildingAll(UnitType.Terran_Barracks));
        snap.totalCounts.put(UnitType.Terran_Refinery, Util.countBuildingAll(UnitType.Terran_Refinery));
        snap.totalCounts.put(UnitType.Terran_Command_Center, Util.countBuildingAll(UnitType.Terran_Command_Center));
        snap.totalCounts.put(UnitType.Terran_Factory, Util.countBuildingAll(UnitType.Terran_Factory));
        snap.totalCounts.put(UnitType.Terran_Bunker, Util.countBuildingAll(UnitType.Terran_Bunker));
        snap.totalCounts.put(UnitType.Terran_Academy, Util.countBuildingAll(UnitType.Terran_Academy));
        snap.totalCounts.put(UnitType.Terran_Engineering_Bay, Util.countBuildingAll(UnitType.Terran_Engineering_Bay));
        snap.totalCounts.put(UnitType.Terran_Starport, Util.countBuildingAll(UnitType.Terran_Starport));
        snap.totalCounts.put(UnitType.Terran_Armory, Util.countBuildingAll(UnitType.Terran_Armory));
        snap.totalCounts.put(UnitType.Terran_Machine_Shop, Util.countBuildingAll(UnitType.Terran_Machine_Shop));
        snap.totalCounts.put(UnitType.Terran_Marine, countMyUnits(UnitType.Terran_Marine, false));
        snap.totalCounts.put(UnitType.Terran_Siege_Tank_Tank_Mode, countMyUnits(UnitType.Terran_Siege_Tank_Tank_Mode, false)
                + countMyUnits(UnitType.Terran_Siege_Tank_Siege_Mode, false));

        snap.completedCCs = CCs.size();
        snap.completedBarracks = tech.MBs.size();
        snap.canTrainMarine = macro.countIdleBarracks(this) > 0
                && getPlayer().supplyTotal() - getPlayer().supplyUsed() >= UnitType.Terran_Marine.supplyRequired();
        snap.completedFactories = tech.Fs.size();
        snap.completedStarports = tech.Ps.size();

        int free = 0;
        for (Entry<Unit, Boolean> entry : vespeneGeysers.entrySet()) {
            if (!Boolean.TRUE.equals(entry.getValue())) free++;
        }
        snap.freeGeysers = free;

        snap.underRealAttack = ecgberht.Modules.MacroManager.isUnderRealBaseAttack(this);
        snap.loneInvader = isLoneInvader(enemyInBase.stream().map(u -> u.unitType).collect(Collectors.toList()));
        snap.enemyIsRushing = IntelligenceAgency.enemyIsRushing();
        snap.wallStopsRush = getStrat().wallNatural
                && IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.MarineRush;

        snap.naturalThreatened = isNaturalThreatened() && !canExpandAtHome();
        snap.ccCancelCooldown = frameCount - lastCancelledCCFrame < 24 * 60;
        fastNexus |= frameCount <= FAST_NEXUS_LAST_FRAME && enemyRace == Race.Protoss
                && IntelligenceAgency.hasExpanded(getGame().enemy());
        snap.fastNexus = fastNexus;
        snap.hasAvailableExpansion = BLs != null && BLs.size() > 1;
        return snap;
    }

    MutablePair<Unit, Unit> getMineralWalkPatchesFortress(Base b) {
        List<Mineral> minerals = new ArrayList<>(b.getArea().getMinerals());
        minerals = minerals.stream().sorted(Comparator.comparing(u -> u.getUnit().getDistance(b.getLocation().toPosition()))).collect(Collectors.toList());
        Unit closer = minerals.get(minerals.size() - 1).getUnit();
        Unit farther = minerals.get(minerals.size() - 2).getUnit();
        if (b.getLocation().equals(new TilePosition(7, 118))) return new MutablePair<>(closer, farther);
        Area centerArea = bwem.getMap().getArea(new TilePosition(bw.mapWidth() / 2, bw.mapHeight() / 2));
        if (centerArea != null) {
            List<Mineral> centerMinerals = new ArrayList<>(centerArea.getMinerals());
            centerMinerals = centerMinerals.stream().sorted(Comparator.comparing(u -> u.getUnit().getDistance(b.getLocation().toPosition()))).collect(Collectors.toList());
            farther = centerMinerals.get(0).getUnit();
        }
        return new MutablePair<>(farther, closer);
    }

    void checkDisrupter() {
        // A Zerg natural that starts 20 s later pays for the cancelled building
        if (disrupterFrame > 0 && frameCount - disrupterFrame >= 24 * 20) {
            if (disrupterBuilding != null && disrupterBuilding.exists()) learningManager.onBlockWorked();
            disrupterFrame = 0;
        }
        if (enemyRace != Race.Zerg || disrupterBuilding == null) return;
        if (disrupterBuilding.getHitPoints() <= 30) {
            disrupterBuilding.cancelConstruction();
            disrupterBuilding = null;
        }
    }

    /**
     * Pure latency-safe guard for cancelConstruction(): tracks local issuance frame so BWAPI
     * latency (2-3 frames before getLastCommandFrame updates) never sends duplicate Cancel Build orders.
     */
    public static boolean shouldIssueCancelConstruction(
            boolean completed,
            boolean underAttack,
            int hitPoints,
            int currentFrame,
            int localLastCancelFrame,
            int bwapiLastCommandFrame) {
        return shouldIssueCancelConstruction(completed, underAttack, hitPoints, 30,
                currentFrame, localLastCancelFrame, bwapiLastCommandFrame);
    }

    // New addons have about 50 HP and one sieged Tank shot deals 70
    static final int ADDON_CANCEL_HP = 100;

    public static boolean shouldIssueCancelConstruction(
            boolean completed,
            boolean underAttack,
            int hitPoints,
            int maxCancelHitPoints,
            int currentFrame,
            int localLastCancelFrame,
            int bwapiLastCommandFrame) {
        if (completed || !underAttack || hitPoints > maxCancelHitPoints) return false;
        if (currentFrame - localLastCancelFrame < 12) return false;
        return currentFrame - bwapiLastCommandFrame >= 8;
    }

    /**
     * Pure pivot decision when an early expansion Command Center is cancelled under attack.
     * Switches greedy FE/14CC openings into a safer 1-base defense/macro strategy.
     */
    public static String choosePivotAfterEarlyCCCancel(
            String stratName, Race enemyRace, int completedCCs, int frameCount) {
        if (stratName == null || completedCCs > 1 || frameCount > 24 * 60 * 5) return null;
        if (!"14CC".equals(stratName)
                && !stratName.contains("GreedyFE")
                && !"OneRaxFE".equals(stratName)
                && !"SiegeExpand".equals(stratName)
                && !"OneFacFE".equals(stratName)) {
            return null;
        }
        return enemyRace == Race.Zerg ? "FullBio" : "BioMech";
    }

    void cancelDyingThings() { // TODO test
        List<Unit> toRemove = new ArrayList<>();
        for (Entry<Unit, Unit> b : eco.workerTask.entrySet()) {
            if (b.getValue().isCompleted()) continue; // Is this even needed??
            if (b.getValue().isUnderAttack() && b.getValue().getHitPoints() <= 30) {
                b.getKey().haltConstruction();
                tech.buildingLot.add(b.getValue());
                toRemove.add(b.getKey());
            }
        }
        for (Unit s : toRemove) {
            workerIdle.add(s);
            eco.workerTask.remove(s);
        }
        lastCancelCommandFrame.entrySet().removeIf(e -> frameCount - e.getValue() > 24 * 10);
        for (Unit b : tech.buildingLot) {
            int localLast = lastCancelCommandFrame.getOrDefault(b.getID(), -1000);
            if (shouldIssueCancelConstruction(
                    b.isCompleted(), b.isUnderAttack(), b.getHitPoints(),
                    frameCount, localLast, b.getLastCommandFrame())) {
                if (b.getType() != UnitType.Terran_Command_Center) {
                    BuildingMap.markKilledBuildingZone(b.getTilePosition(), b.getType(), frameCount, 24 * 25);
                } else {
                    lastCancelledCCFrame = frameCount;
                    String pivot = choosePivotAfterEarlyCCCancel(getStrat().name, enemyRace, CCs.size(), frameCount);
                    if ("FullBio".equals(pivot)) {
                        setStrat(new ecgberht.Strategies.FullBio());
                        if (mainChoke != null) mil.defendPosition = mainChoke.getCenter().toPosition();
                        Ecgberht.transition();
                    } else if ("BioMech".equals(pivot)) {
                        setStrat(new ecgberht.Strategies.BioMech());
                        if (mainChoke != null) mil.defendPosition = mainChoke.getCenter().toPosition();
                        Ecgberht.transition();
                    }
                }
                lastCancelCommandFrame.put(b.getID(), frameCount);
                b.cancelConstruction();
            }
        }
        cancelDyingAddons();
    }

    private void cancelDyingAddons() {
        for (Unit u : myUnits) {
            if (!u.getType().canBuildAddon() || !Util.isBuildingAddon(u)) continue;
            Unit addon = u.getAddon();
            if (addon == null) continue;
            int localLast = lastCancelCommandFrame.getOrDefault(addon.getID(), -1000);
            if (shouldIssueCancelConstruction(addon.isCompleted(), addon.isUnderAttack(), addon.getHitPoints(),
                    ADDON_CANCEL_HP, frameCount, localLast, u.getLastCommandFrame())) {
                lastCancelCommandFrame.put(addon.getID(), frameCount);
                u.cancelAddon();
            }
        }
    }

    public boolean basicCombatUnitsDetected() {
        switch (enemyRace) {
            case Zerg:
                return IntelligenceAgency.enemyHasType(UnitType.Zerg_Zergling);
            case Terran:
                return IntelligenceAgency.enemyHasType(UnitType.Terran_Marine);
            case Protoss:
                return IntelligenceAgency.enemyHasType(UnitType.Protoss_Zealot) || IntelligenceAgency.enemyHasType(UnitType.Protoss_Dragoon);
        }
        return false;
    }

    public boolean basicCombatUnitsDetected(Set<UnitInfo> units) {
        switch (enemyRace) {
            case Zerg:
                return units.stream().anyMatch(u -> u.unitType == UnitType.Zerg_Zergling);
            case Terran:
                return units.stream().anyMatch(u -> u.unitType == UnitType.Terran_Marine);
            case Protoss:
                return units.stream().anyMatch(u -> u.unitType == UnitType.Protoss_Zealot || u.unitType == UnitType.Protoss_Dragoon);
        }
        return false;
    }

    private static final int GAS_EVICT_MIN = 300;
    private static final int RUSH_GAS_EVICT_MIN = 100;

    /**
     * Pure gas-worker scaling with hysteresis & cooldown: prevents Venator's 91x Return Cargo
     * thrashing around 100-200 gas and avoids starving Mech/BioMech Tanks & Siege Mode at 200g.
     */
    public static int computeTargetGasWorkers(
            int availableGas,
            int availableMinerals,
            int refineries,
            int currentWorkerGas,
            boolean pureBioStimOnly,
            int framesSinceLastAdjust) {
        return computeTargetGasWorkers(availableGas, availableMinerals, refineries, currentWorkerGas,
                pureBioStimOnly, framesSinceLastAdjust, false);
    }

    public static int computeTargetGasWorkers(
            int availableGas,
            int availableMinerals,
            int refineries,
            int currentWorkerGas,
            boolean pureBioStimOnly,
            int framesSinceLastAdjust,
            boolean enemyIsRushing) {
        int safeCurrent = Math.max(1, Math.min(3, currentWorkerGas <= 0 ? 3 : currentWorkerGas));
        if (framesSinceLastAdjust < 24 * 8) return safeCurrent;
        // Marines and the Bunker only cost minerals
        if (enemyIsRushing && availableGas >= RUSH_GAS_EVICT_MIN * refineries) return 1;
        // Banked gas is useless while minerals are the bottleneck
        if (availableMinerals < 100 && availableGas >= GAS_EVICT_MIN * refineries) return 1;
        int evictThreshold = pureBioStimOnly ? 300 : 450;
        int restoreThreshold = pureBioStimOnly ? 150 : 200;
        int evictTarget = pureBioStimOnly ? 1 : 2;
        if (availableGas >= evictThreshold) {
            return Math.min(safeCurrent, evictTarget);
        }
        if (availableGas < restoreThreshold && safeCurrent < 3) {
            return safeCurrent + 1;
        }
        return safeCurrent;
    }

    /** While the base that goes before the Factory is next to be built, nobody gathers gas. */
    public boolean savesForFirstBase() {
        return isOpeningActive()
                && ecgberht.Openings.OpeningExecutor.savesForFirstBase(getStrat().getOpeningPlan(), buildOpeningSnapshot());
    }

    static int minersBackToGas(int targetPerRefinery, int refineries, int workersAtGas) {
        return Math.max(0, targetPerRefinery * refineries - workersAtGas);
    }

    // CollectGas only takes idle SCVs, so miners have to be released for it
    private void releaseMinersForGas(int count) {
        List<Unit> miners = eco.workerMining.keySet().stream().filter(u -> !u.isCarryingMinerals())
                .limit(count).collect(Collectors.toList());
        for (Unit miner : miners) {
            eco.mineralsAssigned.computeIfPresent(eco.workerMining.remove(miner), (m, n) -> n - 1);
            workerIdle.add(miner);
        }
    }

    void vespeneManager() {
        try {
            int workersAtGas = eco.workerGas.keySet().size();
            int refineries = eco.refineriesAssigned.size();
            if (refineries == 0) return;
            boolean pureBioStimOnly = getStrat().techToResearch.contains(TechType.Stim_Packs)
                    && !getStrat().techToResearch.contains(TechType.Tank_Siege_Mode);
            boolean savesForBase = savesForFirstBase();
            if (gasWaitedForBase && !savesForBase) {
                releaseMinersForGas(minersBackToGas(getStrat().workerGas <= 0 ? 3 : getStrat().workerGas, refineries, workersAtGas));
            }
            gasWaitedForBase = savesForBase;
            boolean enemyIsRushing = IntelligenceAgency.enemyIsRushing();
            int currentTarget = getStrat().workerGas <= 0 ? 3 : getStrat().workerGas;
            int newTarget = computeTargetGasWorkers(
                    getCash().second, getCash().first, refineries, currentTarget, pureBioStimOnly,
                    frameCount - lastVespeneAdjustFrame, enemyIsRushing);
            if (newTarget < currentTarget) {
                getStrat().workerGas = newTarget;
                lastVespeneAdjustFrame = frameCount;
            } else if (newTarget > currentTarget && workersAtGas / refineries <= currentTarget) {
                getStrat().workerGas = newTarget;
                lastVespeneAdjustFrame = frameCount;
                return;
            }
            int activeTarget = savesForBase ? 0 : getStrat().workerGas <= 0 ? 3 : getStrat().workerGas;
            if (savesForBase || getCash().second >= (enemyIsRushing ? RUSH_GAS_EVICT_MIN : GAS_EVICT_MIN)) {
                Iterator<Entry<Unit, Unit>> iterGas = eco.workerGas.entrySet().iterator();
                while (iterGas.hasNext()) {
                    Entry<Unit, Unit> w = iterGas.next();
                    int assigned = eco.refineriesAssigned.getOrDefault(w.getValue(), 0);
                    if (!shouldEvictGasWorker(assigned, activeTarget, w.getKey().getOrder() == Order.HarvestGas)) {
                        continue;
                    }
                    workerIdle.add(w.getKey());
                    if (w.getKey().isCarryingGas()) {
                        w.getKey().returnCargo(false);
                    } else {
                        w.getKey().stop(false);
                    }
                    eco.refineriesAssigned.put(w.getValue(), Math.max(0, assigned - 1));
                    iterGas.remove();
                    workersAtGas--;
                }
            }
        } catch (Exception e) {
            System.err.println("vespeneManager exception");
            e.printStackTrace();
        }
    }

    public boolean holdsNaturalLine() {
        if (naturalChoke == null || mil.defendPosition == null || mainCC == null || mainCC.first == null) return false;
        long attackers = enemyInBase.stream().filter(u -> Util.isAttacker(u.unitType) && !u.unitType.isWorker()
                && u.lastTileposition != null && mainCC.first.getArea().equals(bwem.getMap().getArea(u.lastTileposition))).count();
        // One enemy that comes and goes must not move the whole army back and forth
        if (attackers >= 2) lastMainAttackFrame = frameCount;
        return ecgberht.Util.RangedMicro.holdsNaturalLine(Util.countBuildingAll(UnitType.Terran_Command_Center),
                mil.defendPosition.getDistance(naturalChoke.getCenter().toPosition()),
                frameCount - lastMainAttackFrame < MAIN_ATTACK_MEMORY);
    }

    public boolean isGoingToExpand() {
        return eco.workerBuild.values().stream().anyMatch(u -> u.first == UnitType.Terran_Command_Center);
    }

    public static boolean isPureIslandMap(int landBasesCount, int islandBasesCount, boolean startAreaHasNeighbors) {
        return islandBasesCount > 0 && (!startAreaHasNeighbors || landBasesCount <= 1);
    }

    public boolean isPureIslandMap() {
        boolean startAreaHasNeighbors = false;
        if (bwem != null && bwem.getMap() != null && self != null) {
            TilePosition startLoc = self.getStartLocation();
            if (startLoc != null && (bw == null || bw == null || startLoc.isValid(bw))) {
                Area startArea = bwem.getMap().getArea(startLoc);
                if (startArea != null && startArea.getAccessibleNeighbors() != null) {
                    startAreaHasNeighbors = !startArea.getAccessibleNeighbors().isEmpty();
                }
            }
        }
        return isPureIslandMap(
                BLs != null ? BLs.size() : 0,
                islandBases != null ? islandBases.size() : 0,
                startAreaHasNeighbors);
    }

    public boolean isIslandBaseEligible(Base b) {
        if (b == null) return false;
        if (hasPendingIslandCC(b)) return false;
        if (BuildingMap.isPlacementBlacklisted(b.getLocation(), UnitType.Terran_Command_Center, frameCount)) {
            return false;
        }
        if (unitStorage != null) {
            Position center = b.getCenter();
            Area islandArea = b.getArea();
            for (UnitInfo e : unitStorage.getEnemyUnits().values()) {
                if (e == null || !e.lastPositionValid || e.lastPosition == null || e.unitType == null) continue;
                if (e.unitType.isWorker()) continue;
                if (!e.unitType.isBuilding() && !e.unitType.canAttack()) continue;
                if (center != null && e.lastPosition.getApproxDistance(center) <= 384.0) return false;
                if (islandArea != null && bwem != null && bwem.getMap() != null) {
                    TilePosition eTile = e.visible && e.tileposition != null
                            ? e.tileposition
                            : (e.lastTileposition != null ? e.lastTileposition : e.lastPosition.toTilePosition());
                    if (eTile != null && bw != null && bw != null && eTile.isValid(bw)) {
                        Area eArea = bwem.getMap().getArea(eTile);
                        if (islandArea.equals(eArea)) return false;
                    }
                }
            }
        }
        return true;
    }

    public boolean hasSafeUntakenLandBase() {
        if (BLs == null || BLs.isEmpty() || self == null || bw == null || bw == null) {
            return false;
        }
        TilePosition main = mainCC != null ? mainCC.second.getTilePosition() : self.getStartLocation();
        for (Base b : BLs) {
            if (b == null || CCs.containsKey(b)) continue;
            if (BuildingMap.isPlacementBlacklisted(b.getLocation(), UnitType.Terran_Command_Center, frameCount)) {
                continue;
            }
            if (!Util.isConnected(b.getLocation(), main)) continue;
            boolean isNatBase = naturalArea != null && naturalArea.equals(b.getArea());
            boolean isVisible = bw.isVisible(b.getLocation());
            boolean isBuildable = !isVisible || bw.isBuildable(b.getLocation(), true);
            boolean hasEnemyBuildingOnSite = isNatBase && !isBuildable
                    && ecgberht.BehaviourTrees.Build.ChoosePosition.hasEnemyBuildingOnBaseFootprint(this, b.getLocation());
            boolean recentlyDestroyed = isNatBase
                    && BuildingMap.isBaseRecentlyDestroyed(b.getLocation(), frameCount);
            if (ecgberht.BehaviourTrees.Build.ChoosePosition.shouldSkipExpansionForUnbuildableTile(
                    isNatBase, CCs.size(), isVisible, isBuildable,
                    hasEnemyBuildingOnSite, recentlyDestroyed)) {
                continue;
            }
            if (b.getArea() != naturalArea && unitStorage != null && bwem != null && bwem.getMap() != null) {
                boolean enemyPresent = false;
                for (UnitInfo ui : unitStorage.getEnemyUnits().values()) {
                    if (ui == null || ui.unitType == null || !ui.lastPositionValid) continue;
                    TilePosition uTile = ui.visible && ui.tileposition != null ? ui.tileposition : ui.lastTileposition;
                    if (uTile == null || !uTile.isValid(bw)) continue;
                    Area uArea = bwem.getMap().getArea(uTile);
                    if (uArea == null || !uArea.equals(b.getArea())) continue;
                    boolean isEnemyBuilding = ui.unitType.isBuilding();
                    boolean isVisibleCombat = ui.visible && !ui.unitType.isWorker()
                            && (ui.unitType.canAttack() || ui.unitType.isSpellcaster());
                    if (isEnemyBuilding || isVisibleCombat) {
                        enemyPresent = true;
                        break;
                    }
                }
                if (enemyPresent) continue;
            }
            return true;
        }
        return false;
    }

    public boolean hasPendingIslandCC(Base island) {
        if (island == null) return false;
        if (islandCCs.containsKey(island)) return true;
        TilePosition loc = island.getLocation();
        for (MutablePair<UnitType, TilePosition> w : eco.workerBuild.values()) {
            if (w.first == UnitType.Terran_Command_Center && loc.equals(w.second)) return true;
        }
        for (Unit b : eco.workerTask.values()) {
            if (b.getType() == UnitType.Terran_Command_Center && b.exists() && loc.equals(b.getTilePosition())) return true;
        }
        for (Unit b : tech.buildingLot) {
            if (b.getType() == UnitType.Terran_Command_Center && b.exists() && loc.equals(b.getTilePosition())) return true;
        }
        return false;
    }

    boolean isWorkerOnIsland(Unit w, Base island) {
        if (w == null || !w.exists() || w.getTransport() != null || island == null) return false;
        if (island.getArea() != null && bwem != null && bwem.getMap() != null
                && bw != null && bw != null) {
            TilePosition wTile = w.getTilePosition();
            if (wTile != null && wTile.isValid(bw)) {
                Area wArea = bwem.getMap().getArea(wTile);
                if (wArea == null) wArea = bwem.getMap().getNearestArea(wTile);
                if (island.getArea().equals(wArea)) return true;
            }
        }
        return island.getCenter() != null && w.getPosition() != null
                && w.getPosition().getApproxDistance(island.getCenter()) <= 384.0;
    }

    public Unit findAvailableWorkerOnIsland(Base island) {
        if (island == null) return null;
        for (Unit w : workerIdle) {
            if (isWorkerOnIsland(w, island)) return w;
        }
        if (bw == null || self == null) return null;
        for (Unit u : myUnits) {
            if (u.getType() != UnitType.Terran_SCV || !u.exists()) continue;
            if (eco.workerBuild.containsKey(u) || eco.workerTask.containsKey(u)
                    || eco.workerMining.containsKey(u) || eco.workerGas.containsKey(u)
                    || eco.repairerTask.containsKey(u) || eco.workerDefenders.containsKey(u)) continue;
            if (u.equals(chosenScout) || u.equals(chosenWorkerDrop)) continue;
            if (isWorkerOnIsland(u, island)) return u;
        }
        return null;
    }

    public int countWorkersOnIsland(Base island) {
        if (island == null || bw == null || self == null) return 0;
        int count = 0;
        for (Unit u : myUnits) {
            if (u.getType() != UnitType.Terran_SCV) continue;
            if (isWorkerOnIsland(u, island)) count++;
        }
        return count;
    }

    public static boolean shouldSendNewDropshipWorkerToIsland(int existingWorkersOnIsland) {
        return existingWorkersOnIsland == 0;
    }

    public void initMineralWalkPatches() {
        List<Unit> mineralPatches = getGame().getMinerals();
        List<Unit> randomEggs = new ArrayList<>();
        for (Unit u : getGame().getAllUnits()) {
            if (u.getType() == UnitType.Zerg_Egg) randomEggs.add(u);
        }
        for (StaticBuilding u : bwem.getMap().getNeutralData().getStaticBuildings()) {
            if (u.getUnit().getType() == UnitType.Protoss_Assimilator) {
                mineralPatches.sort(Comparator.comparingInt((Unit o) -> o.getDistance(u.getUnit())));
                walkingMinerals.add(mineralPatches.get(0));
                walkingMinerals.add(mineralPatches.get(1));
                randomEggs.sort(Comparator.comparingInt((Unit o) -> o.getDistance(u.getUnit())));
                unitStorage.onUnitShow(randomEggs.get(0));
                unitStorage.onUnitShow(randomEggs.get(1));
            }
        }
    }
}






