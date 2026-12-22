package ecgberht;

import com.google.gson.Gson;

import java.io.FileReader;
import java.nio.file.Files;
import java.nio.file.Paths;

public class ConfigManager {

    private static Config config = new Config();

    static void readConfig() {
        Gson configJSON = new Gson();
        String[] paths = {"bwapi-data/AI/config.json", "bwapi-data/read/config.json", "config.json"};
        try {
            for (String path : paths) {
                if (Files.exists(Paths.get(path))) {
                    try (FileReader reader = new FileReader(path)) {
                        Config loaded = configJSON.fromJson(reader, Config.class);
                        config = loaded != null ? loaded : new Config();
                    }
                    if (config.ecgConfig == null) config.ecgConfig = new Config.EcgberhtConfig();
                    if (config.bwapiConfig == null) config.bwapiConfig = new Config.BwapiConfig();
                    return;
                }
            }
            config = new Config();
        } catch (Exception e) {
            System.err.println("readConfig Exception");
            e.printStackTrace();
            config = new Config();
        }
    }

    public static Config getConfig() {
        return config;
    }

    public static class Config {

        public EcgberhtConfig ecgConfig = new EcgberhtConfig();
        BwapiConfig bwapiConfig = new BwapiConfig();

        public static class EcgberhtConfig {
            public boolean sscait = true;
            boolean debugConsole = false;
            boolean debugScreen = false;
            boolean debugText = false;
            boolean sounds = false;
            boolean enableLatCom = true;
            boolean enableSkyCladObserver = false;
            String forceStrat = "";
            public boolean enableCherryVisDump = false;
            public boolean enableCherryVisDraw = true;
            public boolean enableCherryVisHeatmaps = false;
            public int cherryVisMaxSlots = 40;
            public boolean cherryVisOnlyLosses = false;
            boolean debugDisableAttack = false;
            public boolean humanMode = false;
            public boolean testScenarioMode = false;
            int[] scenarioAttackTile = null;
        }

        static class BwapiConfig {
            int localSpeed = 42;
            int frameSkip = 0;
            boolean userInput = true;
            boolean completeMapInformation = false;
        }
    }
}






