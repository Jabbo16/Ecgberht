package ecgberht;

import ecgberht.Strategies.*;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;

import java.util.*;
import java.util.function.Consumer;

import static ecgberht.Ecgberht.getGs;

public class StrategyManager {
    private FullBio b = new FullBio();
    private ProxyBBS bbs = new ProxyBBS();
    private BioMech bM = new BioMech();
    private FullBioFE bFE = new FullBioFE();
    private BioMechFE bMFE = new BioMechFE();
    private FullMech FM = new FullMech();
    private BioGreedyFE bGFE = new BioGreedyFE();
    private MechGreedyFE mGFE = new MechGreedyFE();
    private BioMechGreedyFE bMGFE = new BioMechGreedyFE();
    private TwoPortWraith tPW = new TwoPortWraith();
    private ProxyEightRax pER = new ProxyEightRax();
    private VultureRush vR = new VultureRush();
    private TheNitekat tNK = new TheNitekat();
    private JoyORush jOR = new JoyORush();
    private FastCC fastCC = new FastCC();
    private OneRaxFE oneRaxFE = new OneRaxFE();
    private TwoRaxAcademy twoRaxAcademy = new TwoRaxAcademy();
    private SiegeExpand siegeExpand = new SiegeExpand();
    private TwoFacVultureTank twoFacVultureTank = new TwoFacVultureTank();
    private OneFacFE oneFacFE = new OneFacFE();
    private OneOneOne oneOneOne = new OneOneOne();

    public static final double RECENCY_DECAY = 0.88;
    public static final int RECENT_WINDOW = 20;
    public static final double LEGACY_PRIOR_CAP = 4.0;
    public static final double LEGACY_PRIOR_WEIGHT = 0.35;

    public static class EffectiveStats {
        public final double effWins;
        public final double effLosses;
        public final double recentWinRate;
        public final int recentGames;

        public EffectiveStats(double effWins, double effLosses, double recentWinRate, int recentGames) {
            this.effWins = effWins;
            this.effLosses = effLosses;
            this.recentWinRate = recentWinRate;
            this.recentGames = recentGames;
        }
    }

    public Strategy strat;

    private Map<String, MutablePair<Integer, Integer>> strategies = new LinkedHashMap<>();
    private Map<String, Strategy> nameStrat = new LinkedHashMap<>();

    StrategyManager() {
        initBaseStrategies();
        this.strat = initStrat();
        getGs().configureWalling(this.strat);
        AddSpecialUnitsIfParticularMap();
    }

    private void AddSpecialUnitsIfParticularMap() {
        if (getGs().getGame().getBWMap().mapHash().equals("666dd28cd3c85223ebc749a481fc281e58221e4a")) { // GoldRush
            this.strat.trainUnits.add(UnitType.Terran_Wraith);
        }
    }

    public static List<String> getActiveMetaRoster(Race enemyRace) {
        if (enemyRace == null) return Arrays.asList("TwoRaxAcademy", "OneFacFE", "ProxyBBS");
        switch (enemyRace) {
            case Zerg:
                return Arrays.asList("OneRaxFE", "TwoRaxAcademy", "BioMechFE", "TwoPortWraith", "ProxyEightRax", "ProxyBBS");
            case Terran:
                return Arrays.asList("OneFacFE", "TwoFacVultureTank", "OneOneOne", "14CC", "ProxyEightRax", "ProxyBBS");
            case Protoss:
                return Arrays.asList("SiegeExpand", "TwoFacVultureTank", "14CC", "OneOneOne", "ProxyEightRax", "ProxyBBS");
            default:
                return Arrays.asList("TwoRaxAcademy", "OneFacFE", "ProxyBBS");
        }
    }

    public Strategy getStrategyByName(String name) {
        return nameStrat.get(name);
    }

    private void initBaseStrategies() {
        List<Strategy> allStrategies = Arrays.asList(
                oneRaxFE, twoRaxAcademy, siegeExpand, twoFacVultureTank, oneFacFE, oneOneOne,
                b, bbs, bM, bFE, bMFE, FM, bGFE, mGFE, bMGFE, tPW, pER, vR, tNK, jOR, fastCC
        );
        for (Strategy s : allStrategies) {
            nameStrat.put(s.name, s);
        }
        for (String activeName : getActiveMetaRoster(getGs().enemyRace)) {
            if (nameStrat.containsKey(activeName)) {
                strategies.put(activeName, new MutablePair<>(0, 0));
            }
        }
    }

    public static double computeUCB(int wins, int losses, int totalGamesPlayed, double c) {
        int sGamesPlayed = wins + losses;
        if (sGamesPlayed <= 0) return 0.85;
        double sWinRate = (double) wins / (double) sGamesPlayed;
        double ratio = Math.max(1.0, (double) Math.max(totalGamesPlayed, sGamesPlayed) / (double) sGamesPlayed);
        double ucbVal = c * Math.sqrt(Math.log(ratio));
        return sWinRate + ucbVal;
    }

    /**
     * Decide when a proxy rush (ProxyBBS / ProxyEightRax) has stalled and should transition to standard macro
     * instead of staying trapped without gas/tech/expansions until 08:00.
     */
    public static boolean shouldExitProxyEarly(int frameCount, int enemyStaticDefenses, boolean enemyHasTier2Tech) {
        if (frameCount >= 24 * 60 * 5) return true; // 5:00 hard cap
        return frameCount >= 24 * 210 && (enemyStaticDefenses >= 2 || enemyHasTier2Tech);
    }

    /**
     * Pressure-aware proxy exit gate (prevents exiting winning ProxyEightRax cheeses too early):
     * keeps pressing the cheese past 03:30 and up to 07:30 whenever our Marines/militia are actively
     * inside/at the enemy base with a strong force and the opponent has neither 2+ static defenses
     * nor a defending Tier-2 army.
     */
    public static boolean shouldExitProxyEarly(
            int frameCount,
            int enemyCompletedStaticDefenses,
            boolean enemyHasCompletedTier2Tech,
            boolean hasUnitsPressuringEnemyBase,
            int myProxyArmySize,
            int estimatedEnemyArmySize) {
        if (frameCount < 24 * 210) return false;        // never abort before 03:30
        if (frameCount >= 24 * 60 * 7 + 24 * 30) return true; // 07:30 absolute cap

        boolean activelyWinningPush = hasUnitsPressuringEnemyBase
                && myProxyArmySize >= 4
                && enemyCompletedStaticDefenses < 2
                && estimatedEnemyArmySize <= myProxyArmySize + 2;
        if (activelyWinningPush) {
            // Only abort a live winning push if opponent finished Tier 2 AND has matched our army
            return enemyHasCompletedTier2Tech && estimatedEnemyArmySize >= myProxyArmySize;
        }
        if (frameCount >= 24 * 60 * 5) return true; // 05:00 cap once push is stalled/repelled
        if (enemyCompletedStaticDefenses >= 2) return true;
        return enemyHasCompletedTier2Tech && estimatedEnemyArmySize >= myProxyArmySize;
    }

    private static Map<String, MutablePair<Integer, Integer>> aggregateHistoryCounts(LearningManager.EnemyInfo ei) {
        Map<String, MutablePair<Integer, Integer>> counts = new LinkedHashMap<>();
        if (ei == null || ei.history == null) return counts;
        for (LearningManager.EnemyInfo.StrategyOpponentHistory r : ei.history) {
            if (r == null || r.strategyName == null) continue;
            MutablePair<Integer, Integer> pair = counts.computeIfAbsent(r.strategyName, k -> new MutablePair<>(0, 0));
            pair.first += r.wins;
            pair.second += r.losses;
        }
        return counts;
    }

    void choose14CCTransition() {
        double C = 0.75;
        List<String> validTransitions;
        switch (getGs().enemyRace) {
            case Zerg:
                // Never transition a 2-base 14CC opening into 1-base TwoPortWraith (late 05:35 Starport dies to Mutas)
                validTransitions = Arrays.asList(bGFE.name, bMFE.name, bMGFE.name);
                break;
            case Terran:
            case Protoss:
                validTransitions = Arrays.asList(FM.name, mGFE.name, bMFE.name);
                break;
            default:
                validTransitions = Arrays.asList(FM.name, bGFE.name, bMFE.name);
                break;
        }
        LearningManager lm = getGs().learningManager;
        LearningManager.EnemyInfo ei = lm != null ? lm.getEnemyInfo() : null;
        List<LearningManager.EnemyHistory.EnemyGame> recentHistory = lm != null ? lm.getEnemyHistory() : Collections.emptyList();
        Map<String, MutablePair<Integer, Integer>> aggregateCounts = aggregateHistoryCounts(ei);

        String bestUCBStrategy = selectBestStrategyName(
                validTransitions, aggregateCounts, recentHistory,
                getGs().enemyRace, getGs().mapSize, false, C);
        Strategy chosen = bestUCBStrategy != null ? nameStrat.get(bestUCBStrategy) : null;
        if (chosen == null) chosen = getGs().enemyRace == Race.Zerg ? bMFE : FM;
        Util.sendText("Transitioning from 14CC to " + chosen.name);
        strat = chosen;
        getGs().openingFinished = true;
        syncUnitTech();
        getGs().configureWalling(strat);
        if (getGs().naturalChoke != null) getGs().mil.defendPosition = getGs().naturalChoke.getCenter().toPosition();
    }

    public static Strategy createMidgameStrategy(String name) {
        if (name == null) return null;
        switch (name) {
            case "FullMech":
                return new FullMech();
            case "BioGreedyFE":
                return new BioGreedyFE();
            case "BioMechFE":
                return new BioMechFE();
            case "FullBioFE":
                return new FullBioFE();
            case "FullBio":
                return new FullBio();
            case "BioMech":
                return new BioMech();
            case "MechGreedyFE":
                return new MechGreedyFE();
            case "BioMechGreedyFE":
                return new BioMechGreedyFE();
            default:
                return null;
        }
    }

    public static String chooseLurkerTransitionTarget(String stratName, int numCCs, int frameCount) {
        if ((stratName != null && (stratName.contains("FE") || "OneRaxFE".equals(stratName) || "TwoRaxAcademy".equals(stratName)))
                || numCCs >= 2
                || frameCount >= 24 * 60 * 4) {
            return "BioMechFE";
        }
        return "BioMech";
    }

    /**
     * Pure gate deciding when pure-Bio TvZ strategies should transition into BioMech (Siege Tanks
     * + Siege Mode) against Lurker tech so gas is converted into long-range Lurker counters instead
     * of floating 300+ gas while losing pure Bio to burrowed Lurkers.
     */
    public static boolean shouldTransitionBioToBioMechForLurkers(
            String stratName,
            Race enemyRace,
            boolean enemyHasLurkerTech,
            int academies,
            int barracks) {
        if (enemyRace != Race.Zerg || !enemyHasLurkerTech || stratName == null) return false;
        if (!("FullBio".equals(stratName)
                || "FullBioFE".equals(stratName)
                || "BioGreedyFE".equals(stratName)
                || "OneRaxFE".equals(stratName)
                || "TwoRaxAcademy".equals(stratName))) {
            return false;
        }
        return academies >= 1 && barracks >= 2;
    }

    void chooseProxyTransition() {
        double C = 0.8;
        int totalGamesPlayed = getGs().learningManager.getEnemyInfo().wins + getGs().learningManager.getEnemyInfo().losses;
        // Transitioning from Proxy into FullMech (0-3) or TwoPortWraith (0-1) starves production for 3+ minutes
        // (no gas, no home Barracks, no Factory). Keep valid transitions anchored in Bio/BioMech so existing
        // Barracks + Marines stay active while Factory/Tanks scale smoothly.
        List<String> validTransitions = getGs().enemyRace == Race.Zerg
                ? new ArrayList<>(Arrays.asList(b.name, bM.name))
                : new ArrayList<>(Arrays.asList(bM.name, bMFE.name));
        String bestUCBStrategy = null;
        double bestUCBStrategyVal = Double.NEGATIVE_INFINITY;
        for (Map.Entry<String, MutablePair<Integer, Integer>> strat : strategies.entrySet()) {
            if (!validTransitions.contains(strat.getKey())) continue;
            double val = computeUCB(strat.getValue().first, strat.getValue().second, totalGamesPlayed, C);
            if (val > bestUCBStrategyVal) {
                bestUCBStrategy = strat.getKey();
                bestUCBStrategyVal = val;
            }
        }
        Strategy chosen = bestUCBStrategy != null ? nameStrat.get(bestUCBStrategy) : null;
        if (chosen == null) chosen = b;
        Util.sendText("Transitioning from Proxy to " + chosen.name + " with UCB: " + bestUCBStrategyVal);
        strat = chosen;
        getGs().openingFinished = true;
        syncUnitTech();
        getGs().configureWalling(strat);
        // Stay defending the main choke on 1 base after a proxy so Bunkers/Turrets protect the main ramp, not an empty natural.
        if (getGs().CCs.size() >= 2 && getGs().naturalChoke != null) {
            getGs().mil.defendPosition = getGs().naturalChoke.getCenter().toPosition();
        } else if (getGs().mainChoke != null) {
            getGs().mil.defendPosition = getGs().mainChoke.getCenter().toPosition();
        }
    }

    void updateStrat() {
        if (strat.trainUnits.contains(UnitType.Terran_Firebat) && getGs().enemyRace == Race.Zerg) {
            if (getGs().maxBats < 3) getGs().maxBats = 3;
        } else {
            getGs().maxBats = 0;
        }
        syncUnitTech();
    }

    void syncUnitTech() {
        boolean hasVultures = strat.trainUnits.contains(UnitType.Terran_Vulture) || getGs().unitStorage.getAllyUnits().values().stream().anyMatch(u -> u.unitType == UnitType.Terran_Vulture);
        if (hasVultures) {
            strat.techToResearch.add(org.openbw.bwapi4j.type.TechType.Spider_Mines);
            strat.upgradesToResearch.add(org.openbw.bwapi4j.type.UpgradeType.Ion_Thrusters);
        }

        boolean wantsCloak = ecgberht.BehaviourTrees.Upgrade.ChooseWraithCloak.shouldResearchCloakingField(
                strat.name,
                (int) getGs().unitStorage.getAllyUnits().values().stream().filter(u -> u.unitType == UnitType.Terran_Wraith).count(),
                getGs().mil.wraithsTrained,
                !getGs().islandBases.isEmpty());
        if (wantsCloak) {
            strat.techToResearch.add(org.openbw.bwapi4j.type.TechType.Cloaking_Field);
        }

        if (getGs().enemyRace == Race.Zerg
                && strat.buildUnits.contains(UnitType.Terran_Science_Facility)) {
            strat.techToResearch.add(org.openbw.bwapi4j.type.TechType.Irradiate);
        }
    }

    private boolean alwaysZealotRushes() {
        if (getGs().enemyRace != Race.Protoss) return false;
        List<String> zealots = new ArrayList<>(Arrays.asList("purplewavelet", "wulibot", "flash", "carstennielsen"));
        return zealots.contains(getGs().learningManager.getEnemyInfo().opponent.toLowerCase().replace(" ", ""));
    }

    private Strategy getRandomStrategy() {
        int index = java.util.concurrent.ThreadLocalRandom.current().nextInt(nameStrat.entrySet().size());
        Iterator<Map.Entry<String, Strategy>> iter = nameStrat.entrySet().iterator();
        for (int i = 0; i < index; i++) {
            iter.next();
        }
       return iter.next().getValue();
    }

    public static boolean isGreedyZergOpening(String stratName) {
        return "14CC".equals(stratName)
                || "OneRaxFE".equals(stratName)
                || (stratName != null && stratName.contains("GreedyFE"));
    }

    public static EffectiveStats computeEffectiveStats(
            String stratName,
            List<LearningManager.EnemyHistory.EnemyGame> chronologicalHistory,
            int aggregateWins,
            int aggregateLosses) {
        double effWins = 0.0;
        double effLosses = 0.0;
        int recentWins = 0;
        int recentGames = 0;
        int totalHistoryGamesForStrat = 0;

        if (stratName != null && chronologicalHistory != null) {
            for (int i = chronologicalHistory.size() - 1; i >= 0; i--) {
                LearningManager.EnemyHistory.EnemyGame g = chronologicalHistory.get(i);
                if (g == null || !stratName.equals(g.getStrategy())) continue;
                totalHistoryGamesForStrat++;
                if (recentGames < RECENT_WINDOW) {
                    int age = recentGames;
                    double w = Math.pow(RECENCY_DECAY, age);
                    if (g.isWin()) {
                        effWins += w;
                        recentWins++;
                    } else {
                        effLosses += w;
                    }
                    recentGames++;
                }
            }
        }

        double recentWinRate = recentGames > 0 ? (double) recentWins / recentGames : 0.0;
        int safeWins = Math.max(0, aggregateWins);
        int safeLosses = Math.max(0, aggregateLosses);
        int totalAgg = safeWins + safeLosses;
        int olderGames = Math.max(0, totalAgg - totalHistoryGamesForStrat);
        if (olderGames > 0 && totalAgg > 0) {
            double priorGames = Math.min(LEGACY_PRIOR_CAP, olderGames * LEGACY_PRIOR_WEIGHT);
            double aggWR = (double) safeWins / totalAgg;
            effWins += priorGames * aggWR;
            effLosses += priorGames * (1.0 - aggWR);
        }
        return new EffectiveStats(effWins, effLosses, recentWinRate, recentGames);
    }

    public static double computeDecayedUCB(EffectiveStats stats, double totalEffGames, double c) {
        double effGames = stats.effWins + stats.effLosses;
        if (effGames <= 1e-9) return 0.85;
        double wr = stats.effWins / effGames;
        double ratio = Math.max(1.0, Math.max(totalEffGames, effGames) / effGames);
        double score = wr + c * Math.sqrt(Math.log(ratio));
        if (stats.recentGames >= 5 && stats.recentWinRate >= 0.80) score += 0.08;
        return score;
    }

    public static String selectBestStrategyName(
            List<String> activeRoster,
            Map<String, MutablePair<Integer, Integer>> aggregateCounts,
            List<LearningManager.EnemyHistory.EnemyGame> recentHistory,
            Race enemyRace,
            int mapSize,
            boolean blockGreedyVsZerg,
            double c) {
        if (activeRoster == null || activeRoster.isEmpty()) return null;
        List<String> eligible = new ArrayList<>();
        for (String name : activeRoster) {
            if (name == null) continue;
            if (blockGreedyVsZerg && enemyRace == Race.Zerg && isGreedyZergOpening(name)) continue;
            eligible.add(name);
        }
        if (eligible.isEmpty()) return null;

        Map<String, EffectiveStats> statsByName = new LinkedHashMap<>();
        double totalEffGames = 0.0;
        for (String name : eligible) {
            MutablePair<Integer, Integer> agg = aggregateCounts != null ? aggregateCounts.get(name) : null;
            int aggWins = agg != null ? agg.first : 0;
            int aggLosses = agg != null ? agg.second : 0;
            EffectiveStats stats = computeEffectiveStats(name, recentHistory, aggWins, aggLosses);
            statsByName.put(name, stats);
            totalEffGames += stats.effWins + stats.effLosses;
        }

        String bestName = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (String name : eligible) {
            double score = computeDecayedUCB(statsByName.get(name), totalEffGames, c);
            if (!blockGreedyVsZerg && enemyRace != Race.Zerg && totalEffGames > 0 && "14CC".equals(name) && mapSize == 4) {
                score += 0.03;
            }
            if (score > bestScore) {
                bestScore = score;
                bestName = name;
            }
        }
        return bestName;
    }

    /**
     * Blocks exploring/selecting greedy TvZ openings (14CC, *GreedyFE) when the opponent has
     * played EarlyPool or NinePool in >= 50% of a 3+ game recorded history.
     */
    public static boolean shouldBlockGreedyVsZerg(List<String> opponentStrategies) {
        if (opponentStrategies == null || opponentStrategies.size() < 3) return false;
        int poolCount = 0;
        for (String s : opponentStrategies) {
            if ("EarlyPool".equals(s) || "NinePool".equals(s)) poolCount++;
        }
        return poolCount * 2 >= opponentStrategies.size();
    }

    private Strategy initStrat() {
        try {
            LearningManager.EnemyInfo EI = getGs().learningManager.getEnemyInfo();
            String forcedStrat = ConfigManager.getConfig().ecgConfig.forceStrat;
            if (!forcedStrat.equals("")) {
                if (forcedStrat.toLowerCase().equals("random")) {
                    Strategy randomStrategy = this.getRandomStrategy();
                    Util.sendText("Picked random strategy " + randomStrategy.name);
                    return randomStrategy;
                } else if (nameStrat.containsKey(forcedStrat)) {
                    Util.sendText("Picked forced strategy " + forcedStrat);
                    if (forcedStrat.equals("14CC")) {
                        for (LearningManager.EnemyInfo.StrategyOpponentHistory r : EI.history) {
                            if (strategies.containsKey(r.strategyName)) {
                                strategies.get(r.strategyName).first += r.wins;
                                strategies.get(r.strategyName).second += r.losses;
                            }
                        }
                    }
                    return nameStrat.get(forcedStrat);
                }
            }
            if (ConfigManager.getConfig().ecgConfig.humanMode && Math.round(Math.random() * 10) < 5) {
                return this.getRandomStrategy();
            }
            if (getGs().enemyRace == Race.Zerg && EI.naughty) return twoRaxAcademy;
            if (getGs().bw.getBWMap().mapHash().equals("6f5295624a7e3887470f3f2e14727b1411321a67")) { // Plasma!!!
                getGs().maxWraiths = 200; // HELL
                return new PlasmaWraithHell();
            }
            if (alwaysZealotRushes()) {
                IntelligenceAgency.setEnemyStrat(IntelligenceAgency.EnemyStrats.ZealotRush);
                bFE.armyForExpand += 5;
                bFE.workerGas = 2;
                return bFE;
            }
            removeStrategiesMapSpecific();
            boolean blockGreedyVsZerg = false;
            if (getGs().enemyRace == Race.Zerg) {
                List<String> oppStrats = new ArrayList<>();
                for (LearningManager.EnemyHistory.EnemyGame g : getGs().learningManager.getEnemyHistory()) {
                    if (g != null) oppStrats.add(g.opponentStrategy);
                }
                blockGreedyVsZerg = shouldBlockGreedyVsZerg(oppStrats);
            }
            int totalGamesPlayed = EI.wins + EI.losses;
            if (EI.history != null) {
                for (LearningManager.EnemyInfo.StrategyOpponentHistory r : EI.history) {
                    if (r != null && strategies.containsKey(r.strategyName)) {
                        strategies.get(r.strategyName).first += r.wins;
                        strategies.get(r.strategyName).second += r.losses;
                    }
                }
            }
            String bestUCBStrategy = selectBestStrategyName(
                    new ArrayList<>(strategies.keySet()),
                    strategies,
                    getGs().learningManager.getEnemyHistory(),
                    getGs().enemyRace,
                    getGs().mapSize,
                    blockGreedyVsZerg,
                    0.7);
            Strategy chosen = bestUCBStrategy != null ? nameStrat.get(bestUCBStrategy) : null;
            if (chosen == null) {
                if (getGs().enemyRace == Race.Zerg) chosen = twoRaxAcademy;
                else if (getGs().enemyRace == Race.Terran) chosen = oneFacFE;
                else if (getGs().enemyRace == Race.Protoss) chosen = siegeExpand;
                else chosen = b;
            }
            if (totalGamesPlayed < 1)
                Util.sendText("I dont know you that well yet, lets pick " + chosen.name);
            else Util.sendText("Chose: " + chosen.name + " with decayed UCB");
            return chosen;
        } catch (Exception e) {
            System.err.println("Error initStrat, using default strategy");
            e.printStackTrace();
            return b;
        }
    }

    private void removeStrategiesMapSpecific() {
        Consumer<Strategy> removeStrat = (strat) -> {
            strategies.remove(strat.name);
            nameStrat.remove(strat.name);
        };
        if (getGs().getGame().getBWMap().mapHash().equals("666dd28cd3c85223ebc749a481fc281e58221e4a")) { // GoldRush
            removeStrat.accept(pER);
            removeStrat.accept(bbs);
            removeStrat.accept(tNK);
            removeStrat.accept(jOR);
        }
    }
}





