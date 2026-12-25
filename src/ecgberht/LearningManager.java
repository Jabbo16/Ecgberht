package ecgberht;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import ecgberht.Util.Util;
import bwapi.Race;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

public class LearningManager {

    private EnemyHistory enemyHistory = new EnemyHistory();
    private EnemyInfo enemyInfo;
    private final String dir = "bwapi-data/write/";

    LearningManager(String name, Race race) {
        enemyInfo = new EnemyInfo(name, race);
    }

    public static String sanitizeFileName(String name) {
        if (name == null || name.trim().isEmpty()) return "Unknown";
        return name.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    public static void mergeEnemyInfo(EnemyInfo primary, EnemyInfo legacy) {
        if (primary == null || legacy == null || primary.legacyMerged) return;
        primary.wins += legacy.wins;
        primary.losses += legacy.losses;
        primary.naughty = primary.naughty || legacy.naughty;
        primary.defendHarass = primary.defendHarass || legacy.defendHarass;
        if (primary.history == null) primary.history = new ArrayList<>();
        if (legacy.history != null) {
            for (EnemyInfo.StrategyOpponentHistory leg : legacy.history) {
                if (leg == null || leg.strategyName == null) continue;
                boolean merged = false;
                for (EnemyInfo.StrategyOpponentHistory cur : primary.history) {
                    if (cur != null && cur.mapSize == leg.mapSize && leg.strategyName.equals(cur.strategyName)) {
                        cur.wins += leg.wins;
                        cur.losses += leg.losses;
                        merged = true;
                        break;
                    }
                }
                if (!merged) {
                    EnemyInfo.StrategyOpponentHistory copy = new EnemyInfo.StrategyOpponentHistory(leg.strategyName, leg.mapSize, true);
                    copy.wins = leg.wins;
                    copy.losses = leg.losses;
                    primary.history.add(copy);
                }
            }
        }
        primary.legacyMerged = true;
    }

    public static void mergeEnemyHistory(EnemyHistory primary, EnemyHistory legacy) {
        if (primary == null || legacy == null || primary.legacyMerged) return;
        if (primary.history == null) primary.history = new LinkedList<>();
        if (legacy.history != null && !legacy.history.isEmpty()) {
            LinkedList<EnemyHistory.EnemyGame> combined = new LinkedList<>(legacy.history);
            combined.addAll(primary.history);
            primary.history = combined;
        }
        primary.legacyMerged = true;
    }

    private <T> T readFirstExisting(Gson gson, String filename, Class<T> clazz) {
        return readFirstValid(gson, clazz,
                "bwapi-data/read/" + filename, "bwapi-data/write/" + filename, "bwapi-data/AI/" + filename);
    }

    /** Damaged or empty files do not stop the search in the next folder. */
    public static <T> T readFirstValid(Gson gson, Class<T> clazz, String... paths) {
        for (String path : paths) {
            if (!new File(path).exists()) continue;
            try (FileReader reader = new FileReader(path)) {
                T loaded = gson.fromJson(reader, clazz);
                if (loaded != null) return loaded;
            } catch (Exception e) {
                System.err.println("readFirstValid " + path);
                e.printStackTrace();
            }
        }
        return null;
    }

    private void readOpponentHistory(String opponentName) {
        Gson gson = new Gson();
        String sanitized = sanitizeFileName(opponentName);
        String sanitizedFile = sanitized + "_" + enemyInfo.race + "-History.json";
        String legacyFile = opponentName + "_" + enemyInfo.race + "-History.json";
        EnemyHistory loaded = readFirstExisting(gson, sanitizedFile, EnemyHistory.class);
        EnemyHistory legacy = !legacyFile.equals(sanitizedFile)
                ? readFirstExisting(gson, legacyFile, EnemyHistory.class) : null;
        if (loaded != null) {
            if (loaded.history == null) loaded.history = new LinkedList<>();
            if (legacy != null && !loaded.legacyMerged) {
                mergeEnemyHistory(loaded, legacy);
            }
            enemyHistory = loaded;
        } else if (legacy != null) {
            if (legacy.history == null) legacy.history = new LinkedList<>();
            legacy.legacyMerged = true;
            enemyHistory = legacy;
        }
    }

    private void writeJSON(Object content, String path) {
        Gson aux = new GsonBuilder().setPrettyPrinting().create();
        File directory = new File(dir);
        if (!directory.exists()) directory.mkdirs();
        try (FileWriter writer = new FileWriter(path)) {
            aux.toJson(content, writer);
        } catch (IOException e) {
            System.err.println("writeJSON");
            e.printStackTrace();
        }
    }

    private void writeOpponentInfo(String name, boolean enemyIsRandom) {
        if (enemyIsRandom && enemyInfo.naughty) enemyInfo.naughty = false;
        String path = dir + sanitizeFileName(name) + "_" + enemyInfo.race + ".json";
        Util.sendText("Writing result to: " + path);
        writeJSON(enemyInfo, path);
    }

    private void writeOpponentHistory(String name) {
        String path = dir + sanitizeFileName(name) + "_" + enemyInfo.race + "-History.json";
        Util.sendText("Writing history to: " + path);
        writeJSON(enemyHistory, path);
    }

    private void readOpponentInfo(String opponentName) {
        Gson gson = new Gson();
        String sanitized = sanitizeFileName(opponentName);
        String sanitizedFile = sanitized + "_" + enemyInfo.race + ".json";
        String legacyFile = opponentName + "_" + enemyInfo.race + ".json";
        EnemyInfo loaded = readFirstExisting(gson, sanitizedFile, EnemyInfo.class);
        EnemyInfo legacy = !legacyFile.equals(sanitizedFile)
                ? readFirstExisting(gson, legacyFile, EnemyInfo.class) : null;
        if (loaded != null) {
            if (loaded.history == null) loaded.history = new ArrayList<>();
            if (legacy != null && !loaded.legacyMerged) {
                mergeEnemyInfo(loaded, legacy);
            }
            enemyInfo = loaded;
        } else if (legacy != null) {
            if (legacy.history == null) legacy.history = new ArrayList<>();
            legacy.legacyMerged = true;
            enemyInfo = legacy;
        }
    }

    EnemyInfo getEnemyInfo() {
        return enemyInfo;
    }

    LinkedList<EnemyHistory.EnemyGame> getEnemyHistory() {
        return enemyHistory.history;
    }

    public void setRace(String raceToString) {
        if (enemyInfo.race == null) enemyInfo.race = raceToString;
    }

    public boolean isNaughty() {
        return enemyInfo.naughty;
    }

    void onEnd(String stratName, int mapSize, boolean win, String opponentName, Race enemyRace, String mapName, boolean enemyIsRandom, IntelligenceAgency.EnemyStrats enemyStrat) {
        enemyInfo.updateStrategyOpponentHistory(stratName, mapSize, win);
        enemyHistory.history.add(new EnemyHistory.EnemyGame(opponentName, enemyRace, win, stratName, mapName, enemyStrat));
        if (win) enemyInfo.wins++;
        else enemyInfo.losses++;
        writeOpponentInfo(opponentName, enemyIsRandom);
        writeOpponentHistory(opponentName);
    }

    void setNaughty(boolean naughty) {
        enemyInfo.naughty = naughty;
    }

    /**
     * The first 3 blocks of an enemy natural are a try, later at least half of them must work. It tries again
     * every 5 games, because the opponent may change its opening.
     */
    static boolean isBlockWorthIt(int tries, int works, int games) {
        return tries < 3 || works * 2 >= tries || games % 5 == 0;
    }

    public boolean isBlockWorthIt() {
        return isBlockWorthIt(enemyInfo.blockTries, enemyInfo.blockWorks, enemyInfo.wins + enemyInfo.losses);
    }

    public void onBlockStarted() {
        enemyInfo.blockTries++;
    }

    public void onBlockWorked() {
        enemyInfo.blockWorks++;
    }

    public boolean defendHarass() {
        return enemyInfo.defendHarass;
    }

    public void setHarass(boolean harass) {
        enemyInfo.defendHarass = harass;
    }

    void onStart(String name, String raceToString) {
        setRace(raceToString);
        readOpponentInfo(name);
        readOpponentHistory(name);
    }

    public static class EnemyHistory {
        public boolean legacyMerged = false;
        public LinkedList<EnemyGame> history = new LinkedList<>();

        public static class EnemyGame {
            private String opponent;
            private String race;
            private String outcome;
            private String strategy;
            private String mapName;
            public String opponentStrategy;

            public EnemyGame(String opponent, Race race, boolean outcome, String strategy, String mapName, IntelligenceAgency.EnemyStrats enemyStrat) {
                this.opponent = opponent;
                this.race = race != null ? Util.raceToString(race) : "Unknown";
                this.outcome = outcome ? "Win" : "Lose";
                this.strategy = strategy;
                this.mapName = mapName;
                this.opponentStrategy = enemyStrat != null ? enemyStrat.toString() : "Unknown";
            }

            public String getStrategy() {
                return strategy;
            }

            public String getOutcome() {
                return outcome;
            }

            public boolean isWin() {
                return "Win".equalsIgnoreCase(outcome);
            }

            public String getOpponentStrategy() {
                return opponentStrategy;
            }

            public String getMapName() {
                return mapName;
            }
        }
    }

    public static class EnemyInfo {
        public String opponent;
        public String race;
        public int wins = 0;
        public int losses = 0;
        public boolean naughty = false;
        public boolean defendHarass = false;
        public int blockTries = 0;
        public int blockWorks = 0;
        public boolean legacyMerged = false;
        public List<StrategyOpponentHistory> history = new ArrayList<>();

        EnemyInfo(String opponent, Race race) {
            this.opponent = opponent;
            this.race = Util.raceToString(race);
        }

        void updateStrategyOpponentHistory(String strategyName, int mapSize, boolean win) {
            for (StrategyOpponentHistory data : history) {
                if (data.mapSize == mapSize && data.strategyName.equals(strategyName)) {
                    if (win) data.wins++;
                    else data.losses++;
                    return;
                }
            }
            StrategyOpponentHistory newData = new StrategyOpponentHistory(strategyName, mapSize, win);
            history.add(newData);
        }

        static class StrategyOpponentHistory {
            int losses = 0;
            int mapSize;
            int wins = 0;
            String strategyName;

            StrategyOpponentHistory(String strategyName, int mapSize, boolean win) {
                this.strategyName = strategyName;
                this.mapSize = mapSize;
                if (win) this.wins++;
                else this.losses++;
            }
        }
    }
}





