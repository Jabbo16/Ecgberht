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

    private void initBaseStrategies() {
        Consumer<Strategy> addStrat = (strat) -> {
            strategies.put(strat.name, new MutablePair<>(0, 0));
            nameStrat.put(strat.name, strat);
        };
        switch (getGs().enemyRace) {
            case Zerg:
                addStrat.accept(bGFE);
                addStrat.accept(tPW);
                addStrat.accept(pER);
                addStrat.accept(bFE);
                addStrat.accept(fastCC);
                addStrat.accept(bMGFE);
                addStrat.accept(bbs);
                addStrat.accept(bM);
                addStrat.accept(FM);
                addStrat.accept(b);
                addStrat.accept(bMFE);
                addStrat.accept(vR);
                addStrat.accept(tNK);
                break;

            case Terran:
                addStrat.accept(FM);
                addStrat.accept(fastCC);
                addStrat.accept(pER);
                addStrat.accept(bMGFE);
                addStrat.accept(tPW);
                addStrat.accept(bM);
                addStrat.accept(mGFE);
                addStrat.accept(bbs);
                addStrat.accept(bFE);
                addStrat.accept(bGFE);
                addStrat.accept(b);
                addStrat.accept(bMFE);
                addStrat.accept(vR);
                addStrat.accept(tNK);
                break;

            case Protoss:
                addStrat.accept(FM);
                addStrat.accept(jOR);
                addStrat.accept(pER);
                addStrat.accept(fastCC);
                addStrat.accept(mGFE);
                addStrat.accept(bM);
                addStrat.accept(bMGFE);
                addStrat.accept(b);
                addStrat.accept(bGFE);
                addStrat.accept(bMFE);
                addStrat.accept(bFE);
                addStrat.accept(vR);
                addStrat.accept(tNK);
                break;

            case Unknown:
                addStrat.accept(b);
                addStrat.accept(FM);
                addStrat.accept(bM);
                addStrat.accept(bGFE);
                addStrat.accept(bMGFE);
                addStrat.accept(bbs);
                addStrat.accept(mGFE);
                addStrat.accept(jOR);
                addStrat.accept(bMFE);
                addStrat.accept(bFE);
                break;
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

    void choose14CCTransition() {
        double C = 0.75;
        int totalGamesPlayed = getGs().learningManager.getEnemyInfo().wins + getGs().learningManager.getEnemyInfo().losses;
        List<String> validTransitions = new ArrayList<>();
        switch (getGs().enemyRace) {
            case Zerg:
                // Never transition a 2-base 14CC opening into 1-base TwoPortWraith (late 05:35 Starport dies to Mutas)
                validTransitions.addAll(Arrays.asList(bGFE.name, bMGFE.name, bMFE.name));
                break;
            case Terran:
            case Protoss:
                validTransitions.addAll(Arrays.asList(FM.name, bMGFE.name, bGFE.name));
                break;
            default:
                validTransitions.addAll(Arrays.asList(bGFE.name, bMGFE.name, FM.name));
                break;
        }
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
        if (chosen == null) chosen = bGFE;
        Util.sendText("Transitioning from 14CC to " + chosen.name + " with UCB: " + bestUCBStrategyVal);
        strat = chosen;
        syncUnitTech();
        getGs().configureWalling(strat);
        if (getGs().naturalChoke != null) getGs().mil.defendPosition = getGs().naturalChoke.getCenter().toPosition();
    }

    public Strategy createMidgameStrategy(String name) {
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
        return "14CC".equals(stratName) || (stratName != null && stratName.contains("GreedyFE"));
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
            if (getGs().enemyRace == Race.Zerg && EI.naughty) return b;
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
            for (LearningManager.EnemyInfo.StrategyOpponentHistory r : EI.history) {
                if (strategies.containsKey(r.strategyName)) {
                    strategies.get(r.strategyName).first += r.wins;
                    strategies.get(r.strategyName).second += r.losses;
                }
            }
            double maxWinRate = 0.0;
            String bestStrat = null;
            int totalGamesBestS = 0;
            for (Map.Entry<String, MutablePair<Integer, Integer>> s : strategies.entrySet()) {
                if (blockGreedyVsZerg && isGreedyZergOpening(s.getKey())) continue;
                int totalGames = s.getValue().first + s.getValue().second;
                if (totalGames < 2) continue;
                double winRate = (double) s.getValue().first / totalGames;
                if (winRate >= 0.75 && winRate > maxWinRate) {
                    maxWinRate = winRate;
                    bestStrat = s.getKey();
                    totalGamesBestS = totalGames;
                }
            }
            if (maxWinRate != 0.0 && bestStrat != null) {
                Util.sendText("Using best Strategy: " + bestStrat + " with winrate " + maxWinRate * 100 + "% and " + totalGamesBestS + " games played");
                return nameStrat.get(bestStrat);
            }
            double C = 0.7;
            String bestUCBStrategy = null;
            double bestUCBStrategyVal = Double.NEGATIVE_INFINITY;
            for (Map.Entry<String, MutablePair<Integer, Integer>> strat : strategies.entrySet()) {
                if (blockGreedyVsZerg && isGreedyZergOpening(strat.getKey())) continue;
                double val = computeUCB(strat.getValue().first, strat.getValue().second, totalGamesPlayed, C);
                if (!blockGreedyVsZerg && totalGamesPlayed > 0 && strat.getKey().equals("14CC") && getGs().mapSize == 4) val += 0.03;
                if (val > bestUCBStrategyVal) {
                    bestUCBStrategy = strat.getKey();
                    bestUCBStrategyVal = val;
                }
            }
            Strategy chosen = bestUCBStrategy != null ? nameStrat.get(bestUCBStrategy) : null;
            if (chosen == null) chosen = b;
            if (totalGamesPlayed < 1)
                Util.sendText("I dont know you that well yet, lets pick " + chosen.name);
            else Util.sendText("Chose: " + chosen.name + " with UCB: " + bestUCBStrategyVal);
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





