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
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Barracks;
import org.openbw.bwapi4j.unit.Factory;
import org.openbw.bwapi4j.unit.PlayerUnit;
import org.openbw.bwapi4j.unit.Starport;
import org.openbw.bwapi4j.unit.Unit;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class CherryVisDumper {
    private static final int BOARD_SAMPLE_INTERVAL = 12;
    private static final int PROD_STALL_WARN_FRAMES = 72;
    private static final int SUPPLY_BLOCK_WARN_FRAMES = 48;

    private final GameState gameState;
    private final TraceData traceData;
    private final String dir = "bwapi-data/write/cherryvis";

    private final Map<String, String> lastBoardValues = new HashMap<>();
    private final Map<Integer, Squad.Status> lastSquadStatuses = new HashMap<>();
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

    private boolean isEnabled() {
        return ConfigManager.getConfig() != null
                && ConfigManager.getConfig().ecgConfig != null
                && ConfigManager.getConfig().ecgConfig.enableCherryVisDump;
    }

    public void logEvent(int frame, String message) {
        if (!isEnabled() || message == null) return;
        traceData.logs.add(new TraceData.LogEntry(frame, message));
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

        // Log squad status transitions immediately
        if (gameState.sqManager != null) {
            Set<Integer> seenIds = new HashSet<>();
            for (Map.Entry<Integer, Squad> entry : gameState.sqManager.squads.entrySet()) {
                Squad sq = entry.getValue();
                if (sq == null || sq.members.isEmpty()) continue;
                seenIds.add(entry.getKey());
                Squad.Status prev = lastSquadStatuses.put(entry.getKey(), sq.status);
                if (prev != null && prev != sq.status) {
                    logEvent(frame, "SQUAD #" + entry.getKey() + " " + prev + " -> " + sq.status
                            + " size=" + sq.members.size());
                }
            }
            lastSquadStatuses.keySet().retainAll(seenIds);
        }

        if (frame == 0 || frame % BOARD_SAMPLE_INTERVAL == 0) {
            fillBoard(frame, supplyUsed, supplyTotal, supplyBlocked, idleProd);
        }
    }

    public void onUnitShow(Unit u) {
        if (!isEnabled() || u == null || gameState == null || gameState.getIH() == null) return;
        String frame = String.valueOf(gameState.getIH().getFrameCount());
        UnitSeenInfo unitSeenInfo = new UnitSeenInfo(u);
        traceData.units_first_seen.computeIfAbsent(frame, s -> new ArrayList<>()).add(unitSeenInfo);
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
                logEvent(frame, "LOSS " + type.name() + " id=" + u.getId());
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

    private String resolveOutputDirectory(String opponentName) {
        String envOverride = System.getenv("ECGBERHT_CHERRYVIS_DIR");
        if (envOverride != null && !envOverride.trim().isEmpty()) {
            File outDir = new File(envOverride.trim());
            if (!outDir.exists()) outDir.mkdirs();
            if (outDir.exists() && outDir.isDirectory()) {
                return outDir.getAbsolutePath() + File.separator;
            }
        }
        File root = new File(dir);
        if (!root.exists() && !root.mkdirs()) {
            System.err.println("Couldnt create CherryVis dump folder: " + dir);
            return null;
        }
        String selfName = gameState.getPlayer() != null
                ? LearningManager.sanitizeFileName(gameState.getPlayer().getName()) : "Ecgberht";
        String safeEnemy = LearningManager.sanitizeFileName(opponentName);
        int i = 1;
        while (i <= 1000) {
            String path = dir + "/" + selfName + "_vs_" + safeEnemy + "_" + i + ".rep.cvis/";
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

    public void onEnd(boolean win, String startStrat) {
        if (!isEnabled() || gameState == null) return;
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

        String path = resolveOutputDirectory(opponentName);
        if (path != null) {
            Util.sendText("Writing traceData to: " + path);
            writeJSONCompressed(traceData, path + "trace.json");
        }
    }

    private void putIfChanged(HashMap<String, String> board, String key, String value) {
        String prev = lastBoardValues.get(key);
        if (!Objects.equals(prev, value)) {
            board.put(key, value);
            lastBoardValues.put(key, value);
        }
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





