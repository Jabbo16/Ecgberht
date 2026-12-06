package ecgberht.CherryVis;

import org.openbw.bwapi4j.type.UnitType;

import java.util.*;

class TraceData {
    int _version = 0;
    Map<String, HashMap<String, String>> board_updates = new TreeMap<>(Comparator.comparingInt(Integer::parseInt));
    private Map<String, List<Object>> draw_commands = new TreeMap<>();
    Map<String, Object> game_values = new TreeMap<>();
    private List<String> heatmaps = new ArrayList<>();
    List<LogEntry> logs = new ArrayList<>();
    private List<Object> tasks = new ArrayList<>();
    Map<String, Object> tensors_summaries = new TreeMap<>();
    private List<Object> trees = new ArrayList<>();
    private Map<String, String> types_names = new TreeMap<>();
    Map<String, List<UnitSeenInfo>> units_first_seen = new TreeMap<>();
    Map<String, Object> units_logs = new TreeMap<>();
    Map<String, Object> units_updates = new TreeMap<>();

    static class LogEntry {
        int frame;
        String message;

        LogEntry(int frame, String message) {
            this.frame = frame;
            this.message = message;
        }
    }

    TraceData() {
        for (UnitType it : UnitType.values()) {
            types_names.put(String.valueOf(it.getId()), it.name());
        }
    }
}





