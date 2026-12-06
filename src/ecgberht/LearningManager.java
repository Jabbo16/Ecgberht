package ecgberht;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import ecgberht.Util.Util;
import org.openbw.bwapi4j.type.Race;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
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

    private void readOpponentHistory(String opponentName) {
        Gson enemyHistoryJSON = new Gson();
        String filename = sanitizeFileName(opponentName) + "_" + enemyInfo.race + "-History.json";
        String[] paths = {"bwapi-data/read/" + filename, "bwapi-data/write/" + filename, "bwapi-data/AI/" + filename};
        try {
            for (String path : paths) {
                if (Files.exists(Paths.get(path))) {
                    try (FileReader reader = new FileReader(path)) {
                        EnemyHistory loaded = enemyHistoryJSON.fromJson(reader, EnemyHistory.class);
                        if (loaded != null) {
                            if (loaded.history == null) loaded.history = new LinkedList<>();
                            enemyHistory = loaded;
                        }
                    }
                    return;
                }
            }
        } catch (Exception e) {
            System.err.println("readOpponentHistory");
            e.printStackTrace();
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
        Gson enemyInfoJSON = new Gson();
        String filename = sanitizeFileName(opponentName) + "_" + enemyInfo.race + ".json";
        String[] paths = {"bwapi-data/read/" + filename, "bwapi-data/write/" + filename, "bwapi-data/AI/" + filename};
        try {
            for (String path : paths) {
                if (Files.exists(Paths.get(path))) {
                    try (FileReader reader = new FileReader(path)) {
                        EnemyInfo loaded = enemyInfoJSON.fromJson(reader, EnemyInfo.class);
                        if (loaded != null) {
                            if (loaded.history == null) loaded.history = new ArrayList<>();
                            enemyInfo = loaded;
                        }
                    }
                    return;
                }
            }
        } catch (Exception e) {
            System.err.println("readOpponentInfo");
            e.printStackTrace();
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
        public LinkedList<EnemyGame> history = new LinkedList<>();

        static class EnemyGame {
            private String opponent;
            private String race;
            private String outcome;
            private String strategy;
            private String mapName;
            public String opponentStrategy;

            EnemyGame(String opponent, Race race, boolean outcome, String strategy, String mapName, IntelligenceAgency.EnemyStrats enemyStrat) {
                this.opponent = opponent;
                this.race = Util.raceToString(race);
                this.outcome = outcome ? "Win" : "Lose";
                this.strategy = strategy;
                this.mapName = mapName;
                this.opponentStrategy = enemyStrat.toString();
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





