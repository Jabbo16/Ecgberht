package ecgberht.CherryVis;

import ecgberht.ConfigManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class CherryVisDumperTest {

    private boolean prevDumpEnabled;

    @BeforeEach
    void setUp() {
        prevDumpEnabled = ConfigManager.getConfig().ecgConfig.enableCherryVisDump;
        ConfigManager.getConfig().ecgConfig.enableCherryVisDump = true;
    }

    @AfterEach
    void tearDown() {
        ConfigManager.getConfig().ecgConfig.enableCherryVisDump = prevDumpEnabled;
    }

    @Test
    void unitSeenInfoStoresPixelCoordinates() {
        UnitSeenInfo info = new UnitSeenInfo(42, 7, 1024, 2048);
        assertEquals(42, info.id);
        assertEquals(7, info.type);
        assertEquals(1024, info.x);
        assertEquals(2048, info.y);
    }

    @Test
    void tasksAndUnitUpdatesRecordDeltasCleanly() {
        CherryVisDumper dumper = new CherryVisDumper(null);
        int t1 = dumper.getOrCreateTaskId("SquadManager", "Squad #1 (ATTACK)", 120);
        int t1Again = dumper.getOrCreateTaskId("SquadManager", "Squad #1 (ATTACK)", 240);
        int t2 = dumper.getOrCreateTaskId("AgentManager", "Vulture:HARASS", 240);

        assertEquals(0, t1);
        assertEquals(0, t1Again);
        assertEquals(1, t2);
        assertEquals(2, dumper.getTraceData().tasks.size());
        assertEquals("SquadManager", dumper.getTraceData().tasks.get(0).owner);
        assertEquals(120, dumper.getTraceData().tasks.get(0).creation_frame);

        dumper.recordUnitUpdate(99, 120, "task", t1);
        dumper.recordUnitUpdate(99, 120, "type", 5);
        Map<String, Object> frameUpdates = dumper.getTraceData().units_updates.get("99").get("120");
        assertEquals(t1, frameUpdates.get("task"));
        assertEquals(5, frameUpdates.get("type"));
    }

    @Test
    void logsAttachmentsUnitLogsAndDrawCommandsConformToCherryVisSchema() {
        CherryVisDumper dumper = new CherryVisDumper(null);

        dumper.logEventWithUnit(100, "LOSS Terran_Siege_Tank id=55", 55);
        dumper.logEventWithPos(120, "SQUAD #1 IDLE -> ATTACK", 640, 480);
        dumper.logUnit(55, 100, "DESTROYED Terran_Siege_Tank");

        dumper.drawLine(24, 10, 20, 30, 40, CherryVisDumper.COLOR_RED);
        dumper.drawCircle(24, 100, 200, 48, CherryVisDumper.COLOR_BLUE);
        dumper.drawText(24, 100, 180, "S#1 ATTACK (6)");

        TraceData td = dumper.getTraceData();
        assertEquals(2, td.logs.size());
        assertEquals("unit", td.logs.get(0).attachments.get(0).get("type"));
        assertEquals(55, td.logs.get(0).attachments.get(0).get("id"));
        assertEquals("position", td.logs.get(1).attachments.get(0).get("type"));
        assertEquals(640, td.logs.get(1).attachments.get(0).get("x"));

        assertEquals(1, td.units_logs.get("55").size());
        assertEquals("DESTROYED Terran_Siege_Tank", td.units_logs.get("55").get(0).message);

        List<TraceData.DrawCommand> cmds = td.draw_commands.get("24");
        assertEquals(3, cmds.size());
        assertEquals(CherryVisDumper.CMD_DRAW_LINE, cmds.get(0).code);
        assertEquals(Arrays.asList(10, 20, 30, 40, CherryVisDumper.COLOR_RED), cmds.get(0).args);
        assertEquals(CherryVisDumper.CMD_DRAW_CIRCLE, cmds.get(1).code);
        assertEquals(CherryVisDumper.CMD_DRAW_TEXT, cmds.get(2).code);
        assertEquals("S#1 ATTACK (6)", cmds.get(2).str);
    }

    @Test
    void buildHeatmapFrameMatchesStardustSchema() {
        long[] grid = new long[]{0, 10, 20, 30, 40, 50}; // 3x2 (width=3, height=2)
        Map<String, Object> hm = CherryVisDumper.buildHeatmapFrame("ground_threat", grid, 3, 2, 128, 128);

        assertEquals(Arrays.asList(2, 3), hm.get("dimension"));
        assertEquals(Arrays.asList(0, 0), hm.get("top_left_pixel"));
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) hm.get("summary");
        assertEquals("ground_threat", summary.get("name"));
        assertEquals(0L, summary.get("min"));
        assertEquals(50L, summary.get("max"));
        assertEquals(25.0, (Double) summary.get("mean"), 1e-6);
        assertEquals(Arrays.asList(2, 3), summary.get("shape"));
    }

    @Test
    void ringSlotRotatesAndPersistsAcrossReadWriteDirectories(@TempDir Path tempDir) {
        File readRoot = tempDir.resolve("read/cherryvis").toFile();
        File writeRoot = tempDir.resolve("write/cherryvis").toFile();

        // First game: slot 0, writes "1" to write/cherryvis/next_slot.txt
        assertEquals(0, CherryVisDumper.resolveRingSlot(readRoot, writeRoot, 3));
        // Simulate BASIL copy write -> read
        readRoot.mkdirs();
        assertTrue(new File(writeRoot, "next_slot.txt").renameTo(new File(readRoot, "next_slot.txt")));

        assertEquals(1, CherryVisDumper.resolveRingSlot(readRoot, writeRoot, 3));
        assertTrue(new File(readRoot, "next_slot.txt").delete());
        assertTrue(new File(writeRoot, "next_slot.txt").renameTo(new File(readRoot, "next_slot.txt")));

        assertEquals(2, CherryVisDumper.resolveRingSlot(readRoot, writeRoot, 3));
        assertTrue(new File(readRoot, "next_slot.txt").delete());
        assertTrue(new File(writeRoot, "next_slot.txt").renameTo(new File(readRoot, "next_slot.txt")));

        // Wraps cleanly back to slot 0
        assertEquals(0, CherryVisDumper.resolveRingSlot(readRoot, writeRoot, 3));
    }

    @Test
    void boardListValueClearsTrailingEntriesWhenShrinking() {
        CherryVisDumper dumper = new CherryVisDumper(null);
        HashMap<String, String> board1 = new HashMap<>();
        dumper.setBoardListValue(board1, "squads", Arrays.asList("S1", "S2", "S3"));
        assertEquals("S1", board1.get("squads_001"));
        assertEquals("S2", board1.get("squads_002"));
        assertEquals("S3", board1.get("squads_003"));

        HashMap<String, String> board2 = new HashMap<>();
        dumper.setBoardListValue(board2, "squads", Collections.singletonList("S1"));
        assertNull(board2.get("squads_001")); // unchanged
        assertEquals("", board2.get("squads_002")); // cleared
        assertEquals("", board2.get("squads_003")); // cleared
    }

    @Test
    void buildGameSummaryProducesExpectedFields() {
        Map<String, Object> summary = CherryVisDumper.buildGameSummary(
                "Ecgberht", "Stardust", "Protoss", false, 14400,
                "(4)FightingSpirit.scx", "BioMechFE", "FullMech");
        assertEquals("Ecgberht", summary.get("p0_name"));
        assertEquals("Terran", summary.get("p0_race"));
        assertEquals(false, summary.get("p0_win"));
        assertEquals(true, summary.get("p1_win"));
        assertEquals(false, summary.get("draw"));
        assertEquals(14400, summary.get("game_duration_frames"));
        assertEquals("BioMechFE", summary.get("opening_strategy"));
        assertEquals("FullMech", summary.get("final_strategy"));
        assertNotNull(summary.get("ended_at_utc"));
        assertTrue(String.valueOf(summary.get("ended_at_utc")).endsWith("Z"));
        assertTrue(ConfigManager.getConfig().ecgConfig.cherryVisMaxSlots >= 40);
    }
}
