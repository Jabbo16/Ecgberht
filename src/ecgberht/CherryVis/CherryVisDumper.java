package ecgberht.CherryVis;

import com.github.luben.zstd.Zstd;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import ecgberht.Agents.Agent;
import ecgberht.ConfigManager;
import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.LearningManager;
import ecgberht.Squad;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Barracks;
import org.openbw.bwapi4j.unit.Building;
import org.openbw.bwapi4j.unit.Factory;
import org.openbw.bwapi4j.unit.PlayerUnit;
import org.openbw.bwapi4j.unit.SCV;
import org.openbw.bwapi4j.unit.Starport;
import org.openbw.bwapi4j.unit.Unit;
import org.openbw.bwapi4j.unit.Worker;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

public class CherryVisDumper {
    private static final int BOARD_SAMPLE_INTERVAL = 12;
    private static final int DRAW_SAMPLE_INTERVAL = 24;
    private static final int HEATMAP_SAMPLE_INTERVAL = 120;
    private static final int PROD_STALL_WARN_FRAMES = 72;
    private static final int SUPPLY_BLOCK_WARN_FRAMES = 48;
    private static final int MAX_LOGS_PER_UNIT = 150;
    private static final int MAX_HEATMAP_FRAMES = 180;

    // BWAPI draw command codes (CherryVis / TorchCraft protocol)
    static final int CMD_DRAW_LINE = 20;
    static final int CMD_DRAW_CIRCLE = 23;
    static final int CMD_DRAW_TEXT = 25;

    // Stardust / Brood War palette color indices
    public static final int COLOR_BLACK = 0;
    public static final int COLOR_BROWN = 19;
    public static final int COLOR_GREY = 74;
    public static final int COLOR_RED = 111;
    public static final int COLOR_GREEN = 117;
    public static final int COLOR_CYAN = 128;
    public static final int COLOR_YELLOW = 135;
    public static final int COLOR_TEAL = 159;
    public static final int COLOR_PURPLE = 164;
    public static final int COLOR_BLUE = 165;
    public static final int COLOR_ORANGE = 185;
    public static final int COLOR_WHITE = 255;

    private final GameState gameState;
    private final TraceData traceData;
    private final String writeRootDir = "bwapi-data/write/cherryvis";
    private final String readRootDir = "bwapi-data/read/cherryvis";

    private final Map<String, String> lastBoardValues = new HashMap<>();
    private final Map<String, Integer> lastBoardListSizes = new HashMap<>();
    private final Map<Integer, Squad.Status> lastSquadStatuses = new HashMap<>();
    private final Set<Integer> seenUnitIds = new HashSet<>();
    private final Map<Integer, Integer> lastUnitTypes = new HashMap<>();
    private final Map<Integer, Integer> lastUnitTasks = new HashMap<>();
    private final Map<Integer, String> lastAgentStates = new HashMap<>();
    private final Map<String, Integer> taskKeyToId = new HashMap<>();
    private final Map<String, Map<String, Map<String, Object>>> heatmapFrames = new LinkedHashMap<>();

    private boolean startLogged = false;
    private long lastRecordedCommands = 0;
    private int supplyBlockedFrames = 0;
    private int consecutiveSupplyBlocked = 0;
    private int productionIdleFrames = 0;
    private int consecutiveProdIdle = 0;
    private int ownUnitsLost = 0;
    private int enemyUnitsDestroyed = 0;
    private final Map<String, Integer> ownLossesByType = new TreeMap<>();
    private final Map<String, Integer> enemyKillsByType = new TreeMap<>();

    public CherryVisDumper(GameState gameState) {
        this.gameState = gameState;
        this.traceData = new TraceData();
    }

    TraceData getTraceData() {
        return traceData;
    }

    private boolean isEnabled() {
        return ConfigManager.getConfig() != null
                && ConfigManager.getConfig().ecgConfig != null
                && ConfigManager.getConfig().ecgConfig.enableCherryVisDump;
    }

    private boolean isDrawEnabled() {
        String env = System.getenv("ECGBERHT_CHERRYVIS_DRAW");
        if (env != null && !env.trim().isEmpty()) {
            return "1".equals(env.trim()) || "true".equalsIgnoreCase(env.trim());
        }
        return ConfigManager.getConfig() != null
                && ConfigManager.getConfig().ecgConfig != null
                && ConfigManager.getConfig().ecgConfig.enableCherryVisDraw;
    }

    private boolean isHeatmapsEnabled() {
        String env = System.getenv("ECGBERHT_CHERRYVIS_HEATMAPS");
        if (env != null && !env.trim().isEmpty()) {
            return "1".equals(env.trim()) || "true".equalsIgnoreCase(env.trim());
        }
        return ConfigManager.getConfig() != null
                && ConfigManager.getConfig().ecgConfig != null
                && ConfigManager.getConfig().ecgConfig.enableCherryVisHeatmaps;
    }

    public void onStart() {
        if (!isEnabled() || gameState == null || gameState.getGame() == null) return;
        // Record initial units & static neutrals at frame 1 (matching Stardust CherryVis::initialize)
        for (Unit u : gameState.getGame().getAllUnits()) {
            if (u != null && u.getType() != null) {
                recordUnitFirstSeen(u, 1);
            }
        }
    }

    public void logEvent(int frame, String message) {
        if (!isEnabled() || message == null) return;
        traceData.logs.add(new TraceData.LogEntry(frame, message));
    }

    public void logEventWithUnit(int frame, String message, int unitId) {
        if (!isEnabled() || message == null) return;
        Map<String, Object> attachment = new LinkedHashMap<>();
        attachment.put("type", "unit");
        attachment.put("id", unitId);
        traceData.logs.add(new TraceData.LogEntry(frame, message, Collections.singletonList(attachment)));
    }

    public void logEventWithPos(int frame, String message, int x, int y) {
        if (!isEnabled() || message == null) return;
        Map<String, Object> attachment = new LinkedHashMap<>();
        attachment.put("type", "position");
        attachment.put("x", x);
        attachment.put("y", y);
        traceData.logs.add(new TraceData.LogEntry(frame, message, Collections.singletonList(attachment)));
    }

    public void logUnit(int unitId, int frame, String message) {
        if (!isEnabled() || unitId < 0 || message == null) return;
        List<TraceData.LogEntry> entries = traceData.units_logs.computeIfAbsent(
                String.valueOf(unitId), k -> new ArrayList<>());
        if (entries.size() < MAX_LOGS_PER_UNIT) {
            entries.add(new TraceData.LogEntry(frame, message));
        }
    }

    public void drawLine(int frame, int x1, int y1, int x2, int y2, int color) {
        if (!isEnabled()) return;
        addDrawCommand(frame, new TraceData.DrawCommand(
                CMD_DRAW_LINE, Arrays.asList(x1, y1, x2, y2, color), "."));
    }

    public void drawCircle(int frame, int x, int y, int radius, int color) {
        if (!isEnabled()) return;
        addDrawCommand(frame, new TraceData.DrawCommand(
                CMD_DRAW_CIRCLE, Arrays.asList(x, y, radius, color), "."));
    }

    public void drawText(int frame, int x, int y, String text) {
        if (!isEnabled() || text == null) return;
        addDrawCommand(frame, new TraceData.DrawCommand(
                CMD_DRAW_TEXT, Arrays.asList(x, y), text));
    }

    private void addDrawCommand(int frame, TraceData.DrawCommand cmd) {
        traceData.draw_commands.computeIfAbsent(String.valueOf(frame), k -> new ArrayList<>()).add(cmd);
    }

    int getOrCreateTaskId(String owner, String name, int frame) {
        String key = owner + "::" + name;
        Integer existing = taskKeyToId.get(key);
        if (existing != null) return existing;
        int id = traceData.tasks.size();
        traceData.tasks.add(new TraceData.TaskEntry(name, owner, -1, frame));
        taskKeyToId.put(key, id);
        return id;
    }

    void recordUnitUpdate(int unitId, int frame, String field, Object value) {
        String uKey = String.valueOf(unitId);
        String fKey = String.valueOf(frame);
        traceData.units_updates
                .computeIfAbsent(uKey, k -> new TreeMap<>(Comparator.comparingInt(Integer::parseInt)))
                .computeIfAbsent(fKey, k -> new LinkedHashMap<>())
                .put(field, value);
    }

    private void recordUnitFirstSeen(Unit u, int frame) {
        if (u == null) return;
        int id = u.getId();
        int effectiveFrame = frame <= 0 ? 1 : frame;
        int typeId = u.getType() != null ? u.getType().getId() : 0;
        if (seenUnitIds.add(id)) {
            traceData.units_first_seen
                    .computeIfAbsent(String.valueOf(effectiveFrame), s -> new ArrayList<>())
                    .add(new UnitSeenInfo(u));
            lastUnitTypes.put(id, typeId);
            recordUnitUpdate(id, effectiveFrame, "type", typeId);
        } else {
            Integer prevType = lastUnitTypes.get(id);
            if (prevType == null || prevType != typeId) {
                lastUnitTypes.put(id, typeId);
                recordUnitUpdate(id, effectiveFrame, "type", typeId);
            }
        }
    }

    public void onFrame() {
        if (!isEnabled() || gameState == null) return;
        int frame = gameState.frameCount;

        if (!startLogged) {
            startLogged = true;
            String mapName = gameState.getGame() != null && gameState.getGame().getBWMap() != null
                    ? gameState.getGame().getBWMap().mapFileName() : "Unknown";
            String stratName = gameState.getStrat() != null ? gameState.getStrat().name : "None";
            logEvent(frame, "START map=" + mapName + " strat=" + stratName
                    + " enemyRace=" + gameState.enemyRace
                    + " testScenarioMode=" + gameState.testScenarioMode);
        }

        // Track supply block & idle production every frame for exact counters
        int supplyUsed = gameState.getPlayer() != null ? gameState.getPlayer().supplyUsed() : 0;
        int supplyTotal = gameState.getPlayer() != null ? gameState.getPlayer().supplyTotal() : 0;
        boolean supplyBlocked = supplyTotal > 0 && supplyTotal < 400 && supplyUsed >= supplyTotal;
        if (supplyBlocked) {
            supplyBlockedFrames++;
            consecutiveSupplyBlocked++;
            if (consecutiveSupplyBlocked == SUPPLY_BLOCK_WARN_FRAMES) {
                logEvent(frame, "WARN supply_blocked used=" + (supplyUsed / 2) + "/" + (supplyTotal / 2));
            }
        } else {
            consecutiveSupplyBlocked = 0;
        }

        int idleProd = countIdleProductionBuildings();
        int minerals = gameState.getPlayer() != null ? gameState.getPlayer().minerals() : 0;
        if (idleProd > 0 && minerals >= 150 && !supplyBlocked && supplyUsed < 396) {
            productionIdleFrames++;
            consecutiveProdIdle++;
            if (consecutiveProdIdle == PROD_STALL_WARN_FRAMES) {
                logEvent(frame, "WARN production_stall idleBuildings=" + idleProd
                        + " minerals=" + minerals + " gas=" + gameState.getPlayer().gas());
            }
        } else {
            consecutiveProdIdle = 0;
        }

        // Log squad status transitions immediately (with clickable position attachment)
        if (gameState.sqManager != null) {
            Set<Integer> seenIds = new HashSet<>();
            for (Map.Entry<Integer, Squad> entry : gameState.sqManager.squads.entrySet()) {
                Squad sq = entry.getValue();
                if (sq == null || sq.members.isEmpty()) continue;
                seenIds.add(entry.getKey());
                Squad.Status prev = lastSquadStatuses.put(entry.getKey(), sq.status);
                if (prev != null && prev != sq.status) {
                    String msg = "SQUAD #" + entry.getKey() + " " + prev + " -> " + sq.status
                            + " size=" + sq.members.size();
                    Position center = sq.getSquadCenter();
                    if (center != null) {
                        logEventWithPos(frame, msg, center.getX(), center.getY());
                    } else {
                        logEvent(frame, msg);
                    }
                }
            }
            lastSquadStatuses.keySet().retainAll(seenIds);
        }

        if (frame == 0 || frame % BOARD_SAMPLE_INTERVAL == 0) {
            fillBoard(frame, supplyUsed, supplyTotal, supplyBlocked, idleProd);
            updateUnitTasksAndTypes(frame);
        }

        if (isDrawEnabled() && frame > 0 && frame % DRAW_SAMPLE_INTERVAL == 0) {
            recordDrawCommands(frame);
        }

        if (isHeatmapsEnabled() && frame > 0 && frame % HEATMAP_SAMPLE_INTERVAL == 0) {
            sampleThreatHeatmaps(frame);
        }
    }

    private void updateUnitTasksAndTypes(int frame) {
        if (gameState == null) return;

        // 1. Track unit morphs / type changes for all known own units (e.g. Tank Siege <-> Tank mode)
        for (Unit u : gameState.unitStorage.getAllyUnits().keySet()) {
            if (u == null || !u.exists() || u.getType() == null) continue;
            int id = u.getId();
            int typeId = u.getType().getId();
            if (!seenUnitIds.contains(id)) {
                recordUnitFirstSeen(u, frame);
            } else {
                Integer prevType = lastUnitTypes.get(id);
                if (prevType != null && prevType != typeId) {
                    lastUnitTypes.put(id, typeId);
                    recordUnitUpdate(id, frame, "type", typeId);
                    logUnit(id, frame, "TYPE -> " + u.getType().name());
                }
            }
        }

        // 2. Squad memberships
        if (gameState.sqManager != null) {
            for (Map.Entry<Integer, Squad> entry : gameState.sqManager.squads.entrySet()) {
                Squad sq = entry.getValue();
                if (sq == null || sq.members.isEmpty()) continue;
                String taskName = "Squad #" + entry.getKey() + " (" + sq.status + ")";
                int taskId = getOrCreateTaskId("SquadManager", taskName, frame);
                for (UnitInfo ui : sq.members) {
                    if (ui == null || ui.unit == null) continue;
                    assignUnitTask(ui.unit.getId(), taskId, taskName, frame, true);
                }
            }
        }

        // 3. Dedicated Agents (Vulture, Wraith, Vessel, Dropship, Bunker, FloatingBarracks)
        Set<Integer> activeAgentIds = new HashSet<>();
        for (Map.Entry<Unit, Agent> entry : gameState.mil.agents.entrySet()) {
            Unit u = entry.getKey();
            Agent ag = entry.getValue();
            if (u == null || ag == null) continue;
            int id = u.getId();
            activeAgentIds.add(id);
            String agentType = ag.getClass().getSimpleName().replace("Agent", "");
            String status = ag.statusToString();
            String taskName = agentType + ":" + status;
            int taskId = getOrCreateTaskId("AgentManager", taskName, frame);
            assignUnitTask(id, taskId, taskName, frame, false);
            String prevState = lastAgentStates.put(id, status);
            if (prevState == null || !prevState.equals(status)) {
                logUnit(id, frame, agentType + " -> " + status);
            }
        }
        lastAgentStates.keySet().retainAll(activeAgentIds);

        // 4. Economy / Worker tasks
        if (gameState.eco != null) {
            if (!gameState.eco.workerMining.isEmpty()) {
                int mineTask = getOrCreateTaskId("Economy", "Mine", frame);
                for (Worker w : gameState.eco.workerMining.keySet()) {
                    if (w != null) assignUnitTask(w.getId(), mineTask, "Mine", frame, false);
                }
            }
            if (!gameState.eco.workerGas.isEmpty()) {
                int gasTask = getOrCreateTaskId("Economy", "Gas", frame);
                for (Worker w : gameState.eco.workerGas.keySet()) {
                    if (w != null) assignUnitTask(w.getId(), gasTask, "Gas", frame, false);
                }
            }
            for (Map.Entry<SCV, MutablePair<UnitType, TilePosition>> e : gameState.eco.workerBuild.entrySet()) {
                if (e.getKey() != null && e.getValue() != null && e.getValue().first != null) {
                    String name = "Build:" + e.getValue().first.name();
                    int tid = getOrCreateTaskId("Economy", name, frame);
                    assignUnitTask(e.getKey().getId(), tid, name, frame, true);
                }
            }
            for (Map.Entry<SCV, Building> e : gameState.eco.workerTask.entrySet()) {
                if (e.getKey() != null && e.getValue() != null && e.getValue().getType() != null) {
                    String name = "Construct:" + e.getValue().getType().name();
                    int tid = getOrCreateTaskId("Economy", name, frame);
                    assignUnitTask(e.getKey().getId(), tid, name, frame, false);
                }
            }
            if (!gameState.eco.repairerTask.isEmpty()) {
                int repairTask = getOrCreateTaskId("Economy", "Repair", frame);
                for (SCV w : gameState.eco.repairerTask.keySet()) {
                    if (w != null) assignUnitTask(w.getId(), repairTask, "Repair", frame, false);
                }
            }
            if (!gameState.eco.workerDefenders.isEmpty()) {
                int defendTask = getOrCreateTaskId("Economy", "WorkerDefend", frame);
                for (Worker w : gameState.eco.workerDefenders.keySet()) {
                    if (w != null) assignUnitTask(w.getId(), defendTask, "WorkerDefend", frame, false);
                }
            }
        }
        if (gameState.chosenScout != null) {
            int scoutTask = getOrCreateTaskId("Scouting", "Scout", frame);
            assignUnitTask(gameState.chosenScout.getId(), scoutTask, "Scout", frame, true);
        }
        if (gameState.chosenHarasser != null) {
            int harassTask = getOrCreateTaskId("Scouting", "Harass", frame);
            assignUnitTask(gameState.chosenHarasser.getId(), harassTask, "Harass", frame, true);
        }
    }

    private void assignUnitTask(int unitId, int taskId, String taskName, int frame, boolean alsoLogUnit) {
        Integer prev = lastUnitTasks.put(unitId, taskId);
        if (prev == null || prev != taskId) {
            recordUnitUpdate(unitId, frame, "task", taskId);
            if (alsoLogUnit) {
                logUnit(unitId, frame, "TASK -> " + taskName);
            }
        }
    }

    private void recordDrawCommands(int frame) {
        if (gameState == null) return;

        // Draw active squads: circle + target vector + label
        if (gameState.sqManager != null) {
            for (Map.Entry<Integer, Squad> entry : gameState.sqManager.squads.entrySet()) {
                Squad sq = entry.getValue();
                if (sq == null || sq.members.isEmpty()) continue;
                Position center = sq.getSquadCenter();
                if (center == null) continue;
                int color = colorForSquadStatus(sq.status);
                drawCircle(frame, center.getX(), center.getY(), 48, color);
                drawText(frame, center.getX(), Math.max(0, center.getY() - 16),
                        "S#" + entry.getKey() + " " + sq.status + " (" + sq.members.size() + ")");
                if (sq.attack != null) {
                    drawLine(frame, center.getX(), center.getY(), sq.attack.getX(), sq.attack.getY(), color);
                }
            }
        }

        // Draw active agents' states
        for (Map.Entry<Unit, Agent> entry : gameState.mil.agents.entrySet()) {
            Unit u = entry.getKey();
            Agent ag = entry.getValue();
            if (u == null || ag == null || !u.exists()) continue;
            Position pos = u.getPosition();
            if (pos == null) continue;
            String label = ag.getClass().getSimpleName().replace("Agent", "") + ":" + ag.statusToString();
            drawText(frame, pos.getX(), pos.getY(), label);
        }

        // Draw defense perimeter anchor if active
        if (gameState.mil.defense && gameState.mil.defendPosition != null) {
            Position dp = gameState.mil.defendPosition;
            drawCircle(frame, dp.getX(), dp.getY(), 96, COLOR_BLUE);
            drawText(frame, dp.getX(), dp.getY(), "DEFENSE");
        }
    }

    private int colorForSquadStatus(Squad.Status status) {
        if (status == null) return COLOR_GREY;
        switch (status) {
            case ATTACK:
                return COLOR_RED;
            case ADVANCE:
                return COLOR_ORANGE;
            case DEFENSE:
                return COLOR_BLUE;
            case REGROUP:
                return COLOR_YELLOW;
            default:
                return COLOR_GREY;
        }
    }

    private void sampleThreatHeatmaps(int frame) {
        if (gameState == null || gameState.threatMap == null || gameState.getGame() == null
                || gameState.getGame().getBWMap() == null) {
            return;
        }
        ThreatMap tm = gameState.threatMap;
        int w = tm.width;
        int h = tm.height;
        int mapW = gameState.getGame().getBWMap().mapWidth();
        int mapH = gameState.getGame().getBWMap().mapHeight();

        long[] ground = new long[w * h];
        long[] air = new long[w * h];
        long groundMax = 0;
        long airMax = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                long gv = Math.round(tm.getGroundThreat(x, y) * 10.0);
                long av = Math.round(tm.getAirThreat(x, y) * 10.0);
                ground[y * w + x] = gv;
                air[y * w + x] = av;
                if (gv > groundMax) groundMax = gv;
                if (av > airMax) airMax = av;
            }
        }
        if (groundMax > 0) {
            addHeatmapFrame("ground_threat", frame, ground, w, h, mapW, mapH);
        }
        if (airMax > 0) {
            addHeatmapFrame("air_threat", frame, air, w, h, mapW, mapH);
        }
    }

    void addHeatmapFrame(String key, int frame, long[] data, int sizeX, int sizeY, int mapWidthTiles, int mapHeightTiles) {
        Map<String, Map<String, Object>> frames = heatmapFrames.computeIfAbsent(key, k -> new LinkedHashMap<>());
        if (frames.size() >= MAX_HEATMAP_FRAMES) return;
        frames.put(String.valueOf(frame), buildHeatmapFrame(key, data, sizeX, sizeY, mapWidthTiles, mapHeightTiles));
    }

    static Map<String, Object> buildHeatmapFrame(
            String name, long[] data, int sizeX, int sizeY, int mapWidthTiles, int mapHeightTiles) {
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        long sum = 0;
        for (long v : data) {
            if (v < min) min = v;
            if (v > max) max = v;
            sum += v;
        }
        if (data.length == 0) {
            min = 0;
            max = 0;
        }
        double mean = data.length > 0 ? (double) sum / data.length : 0.0;
        double variance = 0.0;
        for (long v : data) {
            double diff = v - mean;
            variance += diff * diff;
        }
        double stddev = data.length > 0 ? Math.sqrt(variance / data.length) : 0.0;

        Map<String, Object> hist = new LinkedHashMap<>();
        hist.put("max", max);
        hist.put("min", min);
        hist.put("num_buckets", 1);
        hist.put("values", Collections.singletonList(0));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("hist", hist);
        summary.put("max", max);
        summary.put("min", min);
        summary.put("mean", mean);
        summary.put("median", 0);
        summary.put("name", name);
        summary.put("shape", Arrays.asList(sizeY, sizeX));
        summary.put("std", stddev);

        Map<String, Object> frameData = new LinkedHashMap<>();
        frameData.put("data", data);
        frameData.put("dimension", Arrays.asList(sizeY, sizeX));
        frameData.put("scaling", Arrays.asList(
                (mapHeightTiles * 32.0) / Math.max(1, sizeY),
                (mapWidthTiles * 32.0) / Math.max(1, sizeX)));
        frameData.put("top_left_pixel", Arrays.asList(0, 0));
        frameData.put("summary", summary);
        return frameData;
    }

    public void onUnitShow(Unit u) {
        if (!isEnabled() || u == null || gameState == null || gameState.getIH() == null) return;
        recordUnitFirstSeen(u, gameState.getIH().getFrameCount());
    }

    public void onUnitMorph(Unit u) {
        if (!isEnabled() || u == null || gameState == null || gameState.getIH() == null) return;
        int frame = gameState.getIH().getFrameCount();
        recordUnitFirstSeen(u, frame);
        if (u.getType() != null) {
            logUnit(u.getId(), frame, "MORPH -> " + u.getType().name());
        }
    }

    public void onUnitDestroy(Unit u) {
        if (!isEnabled() || u == null || gameState == null) return;
        if (!(u instanceof PlayerUnit)) return;
        PlayerUnit pu = (PlayerUnit) u;
        if (pu.getPlayer() == null || gameState.getPlayer() == null) return;
        UnitType type = u.getType();
        if (type == null || type.isNeutral() || type == UnitType.Spell_Scanner_Sweep) return;

        int frame = gameState.frameCount;
        if (pu.getPlayer().getId() == gameState.getPlayer().getId()) {
            ownUnitsLost++;
            ownLossesByType.merge(type.name(), 1, Integer::sum);
            if (isNotableLoss(type)) {
                logEventWithUnit(frame, "LOSS " + type.name() + " id=" + u.getId(), u.getId());
                logUnit(u.getId(), frame, "DESTROYED " + type.name());
            }
        } else if (pu.getPlayer().isEnemy()) {
            enemyUnitsDestroyed++;
            enemyKillsByType.merge(type.name(), 1, Integer::sum);
        }
    }

    private boolean isNotableLoss(UnitType type) {
        return type == UnitType.Terran_Command_Center
                || type == UnitType.Terran_Bunker
                || type == UnitType.Terran_Siege_Tank_Tank_Mode
                || type == UnitType.Terran_Siege_Tank_Siege_Mode
                || type == UnitType.Terran_Science_Vessel
                || type == UnitType.Terran_Dropship
                || type == UnitType.Terran_Wraith
                || type == UnitType.Terran_Barracks
                || type == UnitType.Terran_Factory;
    }

    private int countIdleProductionBuildings() {
        int idle = 0;
        boolean mechStrat = gameState.getStrat() != null
                && ecgberht.Agents.FloatingBarracksTactics.isMechStrategy(gameState.getStrat().name);
        boolean mechRaxDone = mechStrat && Util.countUnitTypeSelf(UnitType.Terran_Marine) >= 3;
        if (!mechRaxDone) {
            for (Barracks b : gameState.tech.MBs) {
                if (b != null && b.exists() && b.isCompleted() && !b.isFlying() && !b.isTraining()
                        && !gameState.mil.agents.containsKey(b)) idle++;
            }
        }
        for (Factory f : gameState.tech.Fs) {
            if (f != null && f.exists() && f.isCompleted() && !f.isFlying() && !f.isTraining() && !f.isBuildingAddon())
                idle++;
        }
        for (Starport p : gameState.tech.Ps) {
            if (p != null && p.exists() && p.isCompleted() && !p.isFlying() && !p.isTraining() && !p.isBuildingAddon())
                idle++;
        }
        return idle;
    }

    private void writeJSONCompressed(Object content, String path) {
        Gson aux = new GsonBuilder().create();
        String data = aux.toJson(content);
        byte[] compressedData = Zstd.compress(data.getBytes(StandardCharsets.UTF_8));
        try (OutputStream writer = new FileOutputStream(new File(path))) {
            writer.write(compressedData);
        } catch (IOException e) {
            System.err.println("writeJSONCompressed");
            e.printStackTrace();
        }
    }

    private void writeJSONPlain(Object content, String path) {
        Gson aux = new GsonBuilder().setPrettyPrinting().create();
        try (Writer writer = new OutputStreamWriter(new FileOutputStream(new File(path)), StandardCharsets.UTF_8)) {
            writer.write(aux.toJson(content));
        } catch (IOException e) {
            System.err.println("writeJSONPlain");
            e.printStackTrace();
        }
    }

    static int resolveRingSlot(File readRoot, File writeRoot, int maxSlots) {
        int slot = 0;
        File[] candidates = new File[]{
                new File(readRoot, "next_slot.txt"),
                new File(writeRoot, "next_slot.txt")
        };
        for (File f : candidates) {
            if (f.exists() && f.isFile()) {
                try {
                    String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
                    slot = Math.floorMod(Integer.parseInt(raw), maxSlots);
                    break;
                } catch (Exception ignored) {
                }
            }
        }
        if (!writeRoot.exists()) writeRoot.mkdirs();
        int nextSlot = (slot + 1) % maxSlots;
        try {
            Files.write(new File(writeRoot, "next_slot.txt").toPath(),
                    String.valueOf(nextSlot).getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
        return slot;
    }

    private static void cleanDirectory(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isFile()) f.delete();
        }
    }

    private String resolveOutputDirectory(String opponentName) {
        String envOverride = System.getenv("ECGBERHT_CHERRYVIS_DIR");
        if (envOverride != null && !envOverride.trim().isEmpty()) {
            File outDir = new File(envOverride.trim());
            if (!outDir.exists()) outDir.mkdirs();
            if (outDir.exists() && outDir.isDirectory()) {
                return outDir.getAbsolutePath() + File.separator;
            }
        }

        File writeRoot = new File(writeRootDir);
        if (!writeRoot.exists() && !writeRoot.mkdirs()) {
            System.err.println("Couldnt create CherryVis dump folder: " + writeRootDir);
            return null;
        }

        int maxSlots = ConfigManager.getConfig() != null && ConfigManager.getConfig().ecgConfig != null
                ? ConfigManager.getConfig().ecgConfig.cherryVisMaxSlots : 40;
        String maxSlotsEnv = System.getenv("ECGBERHT_CHERRYVIS_MAX_SLOTS");
        if (maxSlotsEnv != null && !maxSlotsEnv.trim().isEmpty()) {
            try {
                maxSlots = Integer.parseInt(maxSlotsEnv.trim());
            } catch (NumberFormatException ignored) {
            }
        }

        // Ring buffer mode (BASIL-safe: keeps read/ well below BASIL's 100 MB uncompressed publish limit)
        if (maxSlots > 0) {
            int slot = resolveRingSlot(new File(readRootDir), writeRoot, maxSlots);
            File slotDir = new File(writeRoot, "slot_" + slot + ".rep.cvis");
            if (!slotDir.exists() && !slotDir.mkdirs()) {
                return null;
            }
            cleanDirectory(slotDir);
            return slotDir.getAbsolutePath() + File.separator;
        }

        String selfName = gameState.getPlayer() != null
                ? LearningManager.sanitizeFileName(gameState.getPlayer().getName()) : "Ecgberht";
        String safeEnemy = LearningManager.sanitizeFileName(opponentName);
        int i = 1;
        while (i <= 1000) {
            String path = writeRootDir + "/" + selfName + "_vs_" + safeEnemy + "_" + i + ".rep.cvis/";
            File directory = new File(path);
            if (directory.exists()) {
                i++;
                continue;
            }
            if (directory.mkdirs()) return path;
            i++;
        }
        return null;
    }

    static Map<String, Object> buildGameSummary(
            String selfName,
            String opponentName,
            String enemyRace,
            boolean win,
            int durationFrames,
            String mapName,
            String startStrat,
            String endStrat) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("p0_name", selfName != null ? selfName : "Ecgberht");
        summary.put("p0_race", "Terran");
        summary.put("p0_win", win);
        summary.put("p0_crash", false);
        summary.put("p1_name", opponentName != null ? opponentName : "Unknown");
        summary.put("p1_race", enemyRace != null ? enemyRace : "Unknown");
        summary.put("p1_win", !win && durationFrames > 0);
        summary.put("draw", durationFrames == 0);
        summary.put("game_duration_frames", durationFrames);
        summary.put("map", mapName != null ? mapName : "Unknown");
        summary.put("opening_strategy", startStrat != null ? startStrat : endStrat);
        summary.put("final_strategy", endStrat != null ? endStrat : "None");
        summary.put("ended_at_utc", java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString());
        return summary;
    }

    public void onEnd(boolean win, String startStrat) {
        if (!isEnabled() || gameState == null) return;

        // Optional BASIL losses-only filter (ignored when explicit ECGBERHT_CHERRYVIS_DIR override is used)
        String envOverride = System.getenv("ECGBERHT_CHERRYVIS_DIR");
        boolean onlyLosses = ConfigManager.getConfig() != null && ConfigManager.getConfig().ecgConfig != null
                && ConfigManager.getConfig().ecgConfig.cherryVisOnlyLosses;
        if (onlyLosses && win && (envOverride == null || envOverride.trim().isEmpty())) {
            return;
        }

        String selfName = gameState.getPlayer() != null ? gameState.getPlayer().getName() : "Ecgberht";
        String opponentName = (gameState.getIH() != null && gameState.getIH().enemy() != null)
                ? gameState.getIH().enemy().getName()
                : "Sandbox";
        String mapName = gameState.getGame() != null && gameState.getGame().getBWMap() != null
                ? gameState.getGame().getBWMap().mapFileName() : "Unknown";
        String endStrat = gameState.getStrat() != null ? gameState.getStrat().name : "None";
        int duration = gameState.frameCount;

        logEvent(duration, "END win=" + win + " durationFrames=" + duration
                + " startStrat=" + startStrat + " endStrat=" + endStrat
                + " ownLosses=" + ownUnitsLost + " enemyKills=" + enemyUnitsDestroyed);

        traceData.game_values.put("win", win);
        traceData.game_values.put("durationFrames", duration);
        traceData.game_values.put("mapName", mapName);
        traceData.game_values.put("opponent", opponentName);
        traceData.game_values.put("startStrat", startStrat != null ? startStrat : endStrat);
        traceData.game_values.put("endStrat", endStrat);
        traceData.game_values.put("testScenarioMode", gameState.testScenarioMode);
        traceData.game_values.put("totalCommandsIssued", UtilMicro.getTotalCommandsIssued());
        traceData.game_values.put("supplyBlockedFrames", supplyBlockedFrames);
        traceData.game_values.put("productionIdleFrames", productionIdleFrames);
        traceData.game_values.put("ownUnitsLost", ownUnitsLost);
        traceData.game_values.put("enemyUnitsDestroyed", enemyUnitsDestroyed);
        traceData.game_values.put("ownLossesByType", ownLossesByType);
        traceData.game_values.put("enemyKillsByType", enemyKillsByType);
        traceData.game_values.put("tasksRecorded", traceData.tasks.size());
        traceData.game_values.put("drawCommandFrames", traceData.draw_commands.size());
        traceData.game_values.put("unitsWithLogs", traceData.units_logs.size());

        String path = resolveOutputDirectory(opponentName);
        if (path != null) {
            // Write optional heatmap files first and register them in traceData.heatmaps
            for (Map.Entry<String, Map<String, Map<String, Object>>> hm : heatmapFrames.entrySet()) {
                if (hm.getValue().isEmpty()) continue;
                String name = hm.getKey();
                int firstFrame = Integer.parseInt(hm.getValue().keySet().iterator().next());
                String filename = "heatmap_" + name + ".json.zstd";
                writeJSONCompressed(hm.getValue(), path + filename);
                traceData.heatmaps.add(new TraceData.HeatmapMeta(filename, firstFrame, name));
            }

            Util.sendText("Writing traceData to: " + path);
            writeJSONCompressed(traceData, path + "trace.json");

            Map<String, Object> summary = buildGameSummary(
                    selfName, opponentName, String.valueOf(gameState.enemyRace),
                    win, duration, mapName, startStrat, endStrat);
            writeJSONPlain(summary, path + "game_summary.json");
        }
    }

    private void putIfChanged(HashMap<String, String> board, String key, String value) {
        String prev = lastBoardValues.get(key);
        if (!Objects.equals(prev, value)) {
            board.put(key, value);
            lastBoardValues.put(key, value);
        }
    }

    void setBoardListValue(HashMap<String, String> board, String key, List<String> values) {
        int prevCount = lastBoardListSizes.getOrDefault(key, 0);
        int limit = Math.max(prevCount, values.size());
        for (int i = 1; i <= limit; i++) {
            String elemKey = String.format("%s_%03d", key, i);
            String val = i <= values.size() ? values.get(i - 1) : "";
            putIfChanged(board, elemKey, val);
        }
        lastBoardListSizes.put(key, values.size());
    }

    private void fillBoard(int frameInt, int supplyUsed, int supplyTotal, boolean supplyBlocked, int idleProd) {
        String frame = String.valueOf(frameInt);
        HashMap<String, String> board = new HashMap<>();

        int minerals = gameState.getPlayer() != null ? gameState.getPlayer().minerals() : 0;
        int gas = gameState.getPlayer() != null ? gameState.getPlayer().gas() : 0;
        long totalCmds = UtilMicro.getTotalCommandsIssued();
        long cmdsDelta = Math.max(0, totalCmds - lastRecordedCommands);
        lastRecordedCommands = totalCmds;

        int scvs = Util.countUnitTypeSelf(UnitType.Terran_SCV);
        int visibleEnemies = 0;
        for (UnitInfo e : gameState.unitStorage.getEnemyUnits().values()) {
            if (e != null && e.visible) visibleEnemies++;
        }

        // Compact squad & agent status summaries
        Map<String, Integer> squadByState = new TreeMap<>();
        if (gameState.sqManager != null) {
            for (Squad sq : gameState.sqManager.squads.values()) {
                if (sq != null && !sq.members.isEmpty()) {
                    squadByState.merge(sq.status.name(), 1, Integer::sum);
                }
            }
        }
        Map<String, Integer> agentByState = new TreeMap<>();
        for (Agent ag : gameState.mil.agents.values()) {
            if (ag != null) {
                String key = ag.getClass().getSimpleName().replace("Agent", "") + ":" + ag.statusToString();
                agentByState.merge(key, 1, Integer::sum);
            }
        }

        putIfChanged(board, "minerals", String.valueOf(minerals));
        putIfChanged(board, "gas", String.valueOf(gas));
        putIfChanged(board, "supply", (supplyUsed / 2) + "/" + (supplyTotal / 2));
        putIfChanged(board, "supplyBlocked", String.valueOf(supplyBlocked));
        putIfChanged(board, "scvCount", String.valueOf(scvs));
        putIfChanged(board, "armySize", String.valueOf(gameState.getArmySize()));
        putIfChanged(board, "idleProdBuildings", String.valueOf(idleProd));
        putIfChanged(board, "cmdsInWindow", String.valueOf(cmdsDelta));
        putIfChanged(board, "squadStates", squadByState.isEmpty() ? "None" : squadByState.toString());
        putIfChanged(board, "agentStates", agentByState.isEmpty() ? "None" : agentByState.toString());
        putIfChanged(board, "enemyKnown", String.valueOf(gameState.unitStorage.getEnemyUnits().size()));
        putIfChanged(board, "enemyVisible", String.valueOf(visibleEnemies));
        putIfChanged(board, "defense", String.valueOf(gameState.mil.defense));
        putIfChanged(board, "strategy", gameState.getStrat() != null ? gameState.getStrat().name : "None");
        putIfChanged(board, "enemyStrat", String.valueOf(IntelligenceAgency.getEnemyStrat()));
        putIfChanged(board, "chosenUpgrade", getStringObject(gameState.chosenUpgrade));
        putIfChanged(board, "chosenResearch", getStringObject(gameState.chosenResearch));
        putIfChanged(board, "chosenTrainingFacility", getStringUnitTypeUnit(gameState.chosenTrainingFacility));
        putIfChanged(board, "chosenToBuild", getStringObject(gameState.chosenToBuild));
        putIfChanged(board, "eco.deltaCash", getStringObject(gameState.eco.deltaCash));
        putIfChanged(board, "firstExpand", getStringObject(gameState.firstExpand));
        putIfChanged(board, "maxFirebats", String.valueOf(gameState.maxBats));
        putIfChanged(board, "maxGoliaths", String.valueOf(gameState.maxGoliaths));
        putIfChanged(board, "maxVessels", String.valueOf(gameState.maxVessels));
        putIfChanged(board, "maxWraiths", String.valueOf(gameState.maxWraiths));

        if (!board.isEmpty()) {
            traceData.board_updates.put(frame, board);
        }
    }

    private String getStringObject(Object obj) {
        return Objects.toString(obj, "None");
    }

    private String getStringUnitTypeUnit(Unit unit) {
        return unit != null ? unit.getType().toString() : "None";
    }
}
