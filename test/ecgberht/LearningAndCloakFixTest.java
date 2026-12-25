package ecgberht;

import com.google.gson.Gson;
import ecgberht.BehaviourTrees.Upgrade.ChooseWraithCloak;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import bwapi.Race;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

public class LearningAndCloakFixTest {

    @Test
    void naturalBlockStopsAgainstOpponentsThatIgnoreIt() {
        assertTrue(LearningManager.isBlockWorthIt(0, 0, 1));
        assertTrue(LearningManager.isBlockWorthIt(2, 0, 2), "Three tries before it gives up");
        assertFalse(LearningManager.isBlockWorthIt(3, 1, 4));
        assertTrue(LearningManager.isBlockWorthIt(3, 1, 5), "Another try every 5 games");
        assertTrue(LearningManager.isBlockWorthIt(4, 2, 4));
    }

    @Test
    void mergeEnemyInfoAndHistory_areIdempotentAndPreserveChronology() {
        LearningManager.EnemyInfo primary = new LearningManager.EnemyInfo("Sample Opp", Race.Zerg);
        primary.wins = 1;
        primary.losses = 2;
        primary.naughty = true;
        primary.updateStrategyOpponentHistory("FullBio", 4, true);

        LearningManager.EnemyInfo legacy = new LearningManager.EnemyInfo("Sample Opp", Race.Zerg);
        legacy.wins = 10;
        legacy.losses = 5;
        legacy.defendHarass = true;
        legacy.updateStrategyOpponentHistory("FullBio", 4, false);
        legacy.history.get(0).wins = 8;
        legacy.history.get(0).losses = 2;
        legacy.updateStrategyOpponentHistory("BioGreedyFE", 2, true);

        LearningManager.mergeEnemyInfo(primary, legacy);
        assertEquals(11, primary.wins);
        assertEquals(7, primary.losses);
        assertTrue(primary.naughty);
        assertTrue(primary.defendHarass);
        assertTrue(primary.legacyMerged);
        assertEquals(2, primary.history.size());
        assertEquals(9, primary.history.get(0).wins);
        assertEquals(2, primary.history.get(0).losses);

        // Calling a second time is a strict no-op (no double-counting!)
        LearningManager.mergeEnemyInfo(primary, legacy);
        assertEquals(11, primary.wins);
        assertEquals(7, primary.losses);

        LearningManager.EnemyHistory ph = new LearningManager.EnemyHistory();
        ph.history.add(new LearningManager.EnemyHistory.EnemyGame("Sample Opp", Race.Zerg, true, "FullBio", "Map2", IntelligenceAgency.EnemyStrats.FastHatch));
        LearningManager.EnemyHistory lh = new LearningManager.EnemyHistory();
        lh.history.add(new LearningManager.EnemyHistory.EnemyGame("Sample Opp", Race.Zerg, false, "14CC", "Map1", IntelligenceAgency.EnemyStrats.EarlyPool));

        LearningManager.mergeEnemyHistory(ph, lh);
        assertEquals(2, ph.history.size());
        assertEquals("EarlyPool", ph.history.get(0).opponentStrategy);
        assertEquals("FastHatch", ph.history.get(1).opponentStrategy);
        assertTrue(ph.legacyMerged);

        // Idempotent second call
        LearningManager.mergeEnemyHistory(ph, lh);
        assertEquals(2, ph.history.size());
    }

    @Test
    void readFirstValid_skipsDamagedAndEmptyFiles(@TempDir Path dir) throws IOException {
        String damaged = Files.write(dir.resolve("damaged.json"), "{\"wins\": 3, \"hist".getBytes()).toString();
        String empty = Files.write(dir.resolve("empty.json"), new byte[0]).toString();
        String good = Files.write(dir.resolve("good.json"), "{\"wins\": 7}".getBytes()).toString();
        String missing = dir.resolve("missing.json").toString();

        assertEquals(7, LearningManager.readFirstValid(
                new Gson(), LearningManager.EnemyInfo.class, missing, damaged, empty, good).wins);
        assertNull(LearningManager.readFirstValid(new Gson(), LearningManager.EnemyInfo.class, missing, damaged));
    }

    @Test
    void cloakingFieldGate_blocksWasteInBioMechWithoutWraiths() {
        assertFalse(ChooseWraithCloak.shouldResearchCloakingField("BioMech", 0, 0, false));
        assertFalse(ChooseWraithCloak.shouldResearchCloakingField("BioMechFE", 1, 1, false));
        assertTrue(ChooseWraithCloak.shouldResearchCloakingField("BioMechFE", 2, 2, false));
        assertTrue(ChooseWraithCloak.shouldResearchCloakingField("TwoPortWraith", 0, 0, false));
        assertTrue(ChooseWraithCloak.shouldResearchCloakingField("PlasmaWraithHell", 0, 0, false));
        assertTrue(ChooseWraithCloak.shouldResearchCloakingField("BioMech", 0, 0, true));
    }
}
