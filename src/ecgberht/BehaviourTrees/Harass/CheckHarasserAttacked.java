package ecgberht.BehaviourTrees.Harass;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.UnitInfo;
import ecgberht.Util.UtilMicro;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.unit.Attacker;
import org.openbw.bwapi4j.unit.Building;
import org.openbw.bwapi4j.unit.Worker;

import java.util.Comparator;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

public class CheckHarasserAttacked extends BrainAction {
    public CheckHarasserAttacked(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.enemyMainBase == null) {
                gameState.chosenUnitToHarass = null;
                gameState.chosenHarasser = null;
                return BrainStatus.FAILURE;
            }
            if (gameState.chosenUnitToHarass != null) {
                if (!gameState.bw.getBWMap().isValidPosition(gameState.chosenUnitToHarass.getPosition())) {
                    gameState.chosenUnitToHarass = null;
                }
            }
            UnitInfo attacker = null;
            int workers = 0;
            Set<UnitInfo> attackers = new TreeSet<>();
            //Thanks to @N00byEdge for cleaner code
            for (UnitInfo u : gameState.unitStorage.getAllyUnits().get(gameState.chosenHarasser).attackers) {
                if (!(u.unit instanceof Building) && u.unit instanceof Attacker && u.unit.exists()) {
                    if (u.unit instanceof Worker) {
                        workers++;
                        attacker = u;
                    }
                    attackers.add(u);
                }
            }
            if (workers > 1) {
                gameState.learningManager.setHarass(true);
                gameState.chosenUnitToHarass = null;
                return BrainStatus.FAILURE;
            }
            if (attackers.isEmpty()) {
                if (!gameState.getGame().getBWMap().isVisible(gameState.enemyMainBase.getLocation()) &&
                        gameState.chosenUnitToHarass == null) {
                    UtilMicro.moveSCV(gameState.chosenHarasser, gameState.enemyMainBase.getLocation().toPosition());
                }
                return BrainStatus.SUCCESS;
            } else {
                boolean winHarass = gameState.sim.simulateHarass(gameState.chosenHarasser, attackers, 70);
                if (winHarass) {
                    if (workers == 1 && !attacker.unit.equals(gameState.chosenUnitToHarass)) {
                        UtilMicro.attack(gameState.chosenHarasser, attacker);
                        gameState.chosenUnitToHarass = attacker.unit;
                        return BrainStatus.SUCCESS;
                    }
                } else {
                    if (IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.Unknown) {
                        gameState.explore = true;
                        gameState.chosenUnitToHarass = null;
                        UtilMicro.stop(gameState.chosenHarasser);
                        return BrainStatus.FAILURE;
                    } else if (gameState.chosenHarasser.getHitPoints() <= 15) {
                        gameState.workerIdle.add(gameState.chosenHarasser);
                        gameState.chosenHarasser.stop(false);
                        gameState.chosenHarasser = null;
                        gameState.chosenUnitToHarass = null;
                    } else {
                        //Position kite = UtilMicro.kiteAway(gameState.chosenHarasser, attackers);
                        Optional<UnitInfo> closestUnit = attackers.stream().min(Comparator.comparing(u -> u.getDistance(gameState.chosenHarasser)));
                        Position kite = closestUnit.map(unit1 -> UtilMicro.kiteAwayAlt(gameState.chosenHarasser.getPosition(), unit1.position)).orElse(null);
                        if (kite != null && gameState.bw.getBWMap().isValidPosition(kite)) {
                            UtilMicro.move(gameState.chosenHarasser, kite);
                            gameState.chosenUnitToHarass = null;
                        } else {
                            kite = UtilMicro.kiteAway(gameState.chosenHarasser, attackers);
                            if (kite != null && gameState.bw.getBWMap().isValidPosition(kite)) {
                                UtilMicro.move(gameState.chosenHarasser, kite);
                                gameState.chosenUnitToHarass = null;
                            }
                        }
                    }
                    return BrainStatus.FAILURE;
                }
            }
            return BrainStatus.SUCCESS;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }

}






