package ecgberht.CherryVis;

import org.openbw.bwapi4j.type.UnitType;

import java.util.*;

class TraceData {
    int _version = 0;
    Map<String, HashMap<String, String>> board_updates = new TreeMap<>(Comparator.comparingInt(Integer::parseInt));
    Map<String, List<DrawCommand>> draw_commands = new TreeMap<>(Comparator.comparingInt(Integer::parseInt));
    Map<String, Object> game_values = new TreeMap<>();
    List<HeatmapMeta> heatmaps = new ArrayList<>();
    List<LogEntry> logs = new ArrayList<>();
    List<TaskEntry> tasks = new ArrayList<>();
    Map<String, Object> tensors_summaries = new TreeMap<>();
    List<Object> trees = new ArrayList<>();
    Map<String, String> types_names = new TreeMap<>();
    Map<String, List<UnitSeenInfo>> units_first_seen = new TreeMap<>(Comparator.comparingInt(Integer::parseInt));
    Map<String, List<LogEntry>> units_logs = new TreeMap<>();
    Map<String, Map<String, Map<String, Object>>> units_updates = new TreeMap<>();

    static class LogEntry {
        int frame;
        String message;
        List<Map<String, Object>> attachments;

        LogEntry(int frame, String message) {
            this(frame, message, null);
        }

        LogEntry(int frame, String message, List<Map<String, Object>> attachments) {
            this.frame = frame;
            this.message = message;
            this.attachments = (attachments != null && !attachments.isEmpty()) ? attachments : null;
        }
    }

    static class TaskEntry {
        String name;
        String owner;
        int upc_id;
        int creation_frame;

        TaskEntry(String name, String owner, int upcId, int creationFrame) {
            this.name = name;
            this.owner = owner;
            this.upc_id = upcId;
            this.creation_frame = creationFrame;
        }
    }

    static class DrawCommand {
        int code;
        List<Integer> args;
        String str;

        DrawCommand(int code, List<Integer> args, String str) {
            this.code = code;
            this.args = args;
            this.str = str;
        }
    }

    static class HeatmapMeta {
        String filename;
        int first_frame;
        String name;

        HeatmapMeta(String filename, int firstFrame, String name) {
            this.filename = filename;
            this.first_frame = firstFrame;
            this.name = name;
        }
    }

    TraceData() {
        for (UnitType it : UnitType.values()) {
            types_names.put(String.valueOf(it.getId()), it.name());
        }
    }
}
