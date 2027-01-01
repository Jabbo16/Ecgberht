package ecgberht.BehaviourTrees.mil.defense;

import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Squad;
import ecgberht.Squad.Status;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Position;
import bwapi.Unit;
import bwapi.UnitType;

import java.util.Map.Entry;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

public class SendDefenders extends BrainAction {

    private static final double RECALL_RADIUS_PX = 1400.0;
    private static final int CANNON_GROUP_RADIUS_PX = 320;
    private static final int MINERS_RADIUS_PX = 160;
    /** SCVs that already fight do not stop at the edge of the first radius. */
    private static final int MINERS_FIGHT_RADIUS_PX = 320;
    private static final int HELP_RADIUS_PX = 320;

    private boolean scvsFightZealots = false;

    public SendDefenders(String name, GameState gh) {
        super(name, gh);
    }

    public static boolean shouldRecallFarSquadForAirHarass(
            boolean airOnly,
            int enemyInBaseCount,
            boolean allAirCoveredByTurrets,
            boolean isCannonRush,
            double squadDistToDefensePos) {
        if (airOnly && !isCannonRush && enemyInBaseCount <= 4 && allAirCoveredByTurrets && squadDistToDefensePos > RECALL_RADIUS_PX) {
            return false;
        }
        return true;
    }

    /** SCVs that defend an early rush. Six lose to a bigger group of zerglings. */
    public static int defendersAgainst(int zerglings) {
        return Math.max(6, (zerglings * 3 + 1) / 2);
    }

    /** Eight SCVs kill a detected Dark Templar in about two seconds. */
    public static int defendersAgainstDarkTemplars(int detectedDarkTemplars) {
        return 8 * detectedDarkTemplars;
    }

    /** One Zealot kills the miners one by one, but 4 SCVs per Zealot win together. */
    public static int defendersAgainstZealots(int zealots) {
        return Math.min(12, Math.max(6, 4 * zealots));
    }

    /** Three Marines beat one Zealot, and fewer need the SCVs. */
    public static boolean needScvsAgainstZealots(int zealots, int armySupplyNearby) {
        return armySupplyNearby < 3 * UnitType.Terran_Marine.supplyRequired() * zealots;
    }

    private boolean isNextToMiners(UnitInfo enemy) {
        int radius = scvsFightZealots ? MINERS_FIGHT_RADIUS_PX : MINERS_RADIUS_PX;
        return gameState.CCs.values().stream().anyMatch(cc -> cc.getDistance(enemy.lastPosition) <= radius);
    }

    private boolean hasOnlyZealots() {
        return gameState.enemyInBase.stream().allMatch(ui -> ui.unitType == UnitType.Protoss_Zealot || ui.unitType.isWorker())
                && gameState.enemyInBase.stream().anyMatch(ui -> ui.unitType == UnitType.Protoss_Zealot);
    }

    private int armySupplyNear(UnitInfo enemy) {
        return gameState.unitStorage.getAllyUnits().values().stream()
                .filter(a -> a.completed && !a.unitType.isWorker() && a.unitType != UnitType.Terran_Medic
                        && !a.unit.isLoaded() && a.getDistance(enemy) <= HELP_RADIUS_PX)
                .mapToInt(a -> a.unitType == UnitType.Terran_Bunker
                        ? a.unit.getLoadedUnits().size() * UnitType.Terran_Marine.supplyRequired()
                        : a.unitType.supplyRequired()).sum();
    }

    /** Six SCVs kill one finished Cannon but not two, and they never catch a Vulture. */
    public static boolean isHopelessForScvs(long finishedCannons, long vultures) {
        return finishedCannons > 1 || vultures > 0;
    }

    /** The attacked SCV defends itself, unless it has a task such as a building. */
    private void hitBack(UnitInfo invader) {
        Unit attacked = invader.unit.getOrderTarget();
        if (gameState.frameCount - invader.lastAttackFrame >= CheckPerimeter.WORKER_ATTACK_MEMORY_FRAMES
                || attacked == null || !attacked.getType().isWorker()) return;
        Unit mineral = gameState.eco.workerMining.remove(attacked);
        if (mineral != null) {
            gameState.eco.mining--;
            gameState.eco.mineralsAssigned.computeIfPresent(mineral, (m, miners) -> miners - 1);
        } else if (!gameState.workerIdle.remove(attacked)) {
            return;
        }
        gameState.eco.workerDefenders.put(attacked, null);
    }

    private boolean areAllInvadersCoveredByTurrets() {
        if (gameState.tech.Ts.isEmpty() || gameState.enemyInBase.isEmpty()) return false;
        for (UnitInfo inv : gameState.enemyInBase) {
            if (inv == null) continue;
            Position pos = inv.visible && inv.position != null ? inv.position : inv.lastPosition;
            if (pos == null) continue;
            boolean covered = false;
            for (Unit t : gameState.tech.Ts) {
                if (t.getType().isBuilding() && t.exists() && t.isCompleted() && t.getPosition().getApproxDistance(pos) <= 256.0) {
                    covered = true;
                    break;
                }
            }
            if (!covered) return false;
        }
        return true;
    }

    @Override
    public BrainStatus execute() {
        try {
            boolean air_only = true;
            boolean cannon_rush = false;
            for (UnitInfo ui : gameState.enemyInBase) {
                if (ui == null) continue;
                if (ui.flying || ui.cloaked || ui.burrowed)
                    continue;
                if (!cannon_rush && (ui.unitType == UnitType.Protoss_Pylon || ui.unitType == UnitType.Protoss_Photon_Cannon))
                    cannon_rush = true;
                air_only = false;
            }
            Set<UnitInfo> friends = new TreeSet<>();
            for (Squad s : gameState.sqManager.squads.values())
                friends.addAll(s.members);
            boolean bunker = false;
            if (!gameState.tech.DBs.isEmpty()) {
                for (Unit b : gameState.tech.DBs.keySet()) {
                    UnitInfo bUI = gameState.unitStorage.getAllyUnits().get(b);
                    if (bUI != null) friends.add(bUI);
                }
                bunker = true;
            }
            int zerglings = (int) gameState.enemyInBase.stream()
                    .filter(ui -> ui != null && ui.unitType == UnitType.Zerg_Zergling).count();
            int defenders = defendersAgainst(zerglings);
            UnitInfo singleInvader = gameState.enemyInBase.size() == 1 ? gameState.enemyInBase.iterator().next() : null;
            boolean singleScoutWorker = singleInvader != null && singleInvader.unitType != null && singleInvader.unitType.isWorker();
            if (singleScoutWorker) {
                defenders = 1;
                hitBack(singleInvader);
            }
            MutablePair<Boolean, Boolean> battleWin = new MutablePair<>(true, false);
            // Marines with Medics kill the SCVs one by one, which are worth more repairing the Bunker
            boolean bioPush = IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.BioPush;
            if (!singleScoutWorker && !bioPush && IntelligenceAgency.enemyIsRushing()) {
                if (gameState.enemyInBase.size() + friends.size() < 40) {
                    battleWin = gameState.sim.simulateDefenseBattle(friends, gameState.enemyInBase, 150, bunker);
                }
                // if (gameState.enemyInBase.size() >= 3 * friends.size()) battleWin.first =
                // false;
            }
            if (cannon_rush)
                battleWin.first = false;
            int darkTemplars = (int) gameState.enemyInBase.stream()
                    .filter(ui -> ui != null && ui.unitType == UnitType.Protoss_Dark_Templar && ui.visible && ui.detected && Util.isInOurBases(ui)).count();
            if (darkTemplars > 0) {
                air_only = false;
                battleWin.first = false;
                defenders = defendersAgainstDarkTemplars(darkTemplars);
            }
            boolean early = gameState.frameCount <= IntelligenceAgency.RUSH_END_FRAME;
            if (gameState.eco.workerDefenders.isEmpty()) scvsFightZealots = false;
            Set<UnitInfo> zealots = !early ? new TreeSet<>()
                    : gameState.enemyInBase.stream()
                    .filter(ui -> ui != null && ui.unitType == UnitType.Protoss_Zealot && ui.visible
                            && isNextToMiners(ui))
                    .collect(Collectors.toCollection(TreeSet::new));
            if (!scvsFightZealots && zealots.stream().noneMatch(z -> needScvsAgainstZealots(zealots.size(), armySupplyNear(z)))) {
                zealots.clear();
            }
            if (!zealots.isEmpty()) {
                battleWin.first = false;
                defenders = Math.max(defenders, defendersAgainstZealots(zealots.size()));
            } else if (early && !cannon_rush && hasOnlyZealots()) {
                // On the way to far Zealots the SCVs arrive, and die, one by one
                battleWin = new MutablePair<>(true, false);
                CheckPerimeter.releaseDefenders(gameState);
            } else if (scvsFightZealots) {
                CheckPerimeter.releaseDefenders(gameState);
            }
            scvsFightZealots = !zealots.isEmpty();
            if (isHopelessForScvs(
                    gameState.enemyInBase.stream().filter(ui -> ui.unitType == UnitType.Protoss_Photon_Cannon && ui.completed
                            && gameState.mil.attackPosition != null
                            && ui.lastPosition.getApproxDistance(gameState.mil.attackPosition) <= CANNON_GROUP_RADIUS_PX).count(),
                    gameState.enemyInBase.stream().filter(ui -> ui.unitType == UnitType.Terran_Vulture).count())) {
                defenders = 0;
                CheckPerimeter.releaseDefenders(gameState);
            }
            int frame = gameState.frameCount;
            int notFound = 0;
            if (!air_only && ((!battleWin.first || battleWin.second) || singleScoutWorker)) {
                while (gameState.eco.workerDefenders.size() + notFound < defenders && !gameState.workerIdle.isEmpty()) {
                    Unit closestWorker = null;
                    Position chosen = gameState.mil.attackPosition;
                    for (Unit u : gameState.workerIdle) {
                        if (u.getLastCommandFrame() == frame)
                            continue;
                        if ((closestWorker == null || u.getDistance(chosen) < closestWorker.getDistance(chosen))) {
                            closestWorker = u;
                        }
                    }
                    if (closestWorker != null) {
                        gameState.eco.workerDefenders.put(closestWorker, null);
                        gameState.workerIdle.remove(closestWorker);
                    } else
                        notFound++;
                }
                notFound = 0;
                while (gameState.eco.workerDefenders.size() + notFound < defenders
                        && !gameState.eco.workerMining.isEmpty()) {
                    Unit closestWorker = null;
                    Position chosen = gameState.mil.attackPosition;
                    for (Entry<Unit, Unit> u : gameState.eco.workerMining.entrySet()) {
                        if (u.getKey().getLastCommandFrame() == frame)
                            continue;
                        if ((closestWorker == null
                                || u.getKey().getDistance(chosen) < closestWorker.getDistance(chosen))) {
                            closestWorker = u.getKey();
                        }
                    }
                    if (closestWorker != null) {
                        if (gameState.eco.workerMining.containsKey(closestWorker)) {
                            Unit mineral = gameState.eco.workerMining.get(closestWorker);
                            gameState.eco.workerDefenders.put(closestWorker, null);
                            if (gameState.eco.mineralsAssigned.containsKey(mineral)) {
                                gameState.eco.mining--;
                                gameState.eco.mineralsAssigned.put(mineral,
                                        gameState.eco.mineralsAssigned.get(mineral) - 1);
                            }
                            gameState.eco.workerMining.remove(closestWorker);
                        }
                    } else
                        notFound++;
                }
                for (Entry<Unit, Position> u : gameState.eco.workerDefenders.entrySet()) {
                    if (frame - u.getKey().getLastCommandFrame() < 6)
                        continue;
                    if (gameState.mil.attackPosition != null) {
                        gameState.eco.workerDefenders.put(u.getKey(), gameState.mil.attackPosition);
                        if (singleScoutWorker && singleInvader.unit != null && singleInvader.visible) {
                            Unit scouter = singleInvader.unit;
                            Unit lastTarget = u.getKey().getOrderTarget();
                            if (lastTarget != null && lastTarget.equals(scouter))
                                continue;
                            u.getKey().attack(scouter);
                        } else {
                            Unit toAttack = gameState.getUnitToAttack(u.getKey(),
                                    zealots.isEmpty() ? gameState.enemyInBase : zealots);
                            Position closestDefense = null;
                            // SCVs that turn their back on an enemy next to them die without hitting it
                            if (gameState.learningManager.isNaughty()
                                    && (toAttack == null || u.getKey().getDistance(toAttack) > 160)) {
                                if (!gameState.tech.DBs.isEmpty())
                                    closestDefense = gameState.tech.DBs.keySet().iterator().next().getPosition();
                                if (closestDefense == null)
                                    closestDefense = gameState.getNearestCC(u.getKey().getPosition(), false);
                                if (closestDefense != null && u.getKey().getDistance(
                                        closestDefense) > UnitType.Terran_Marine.groundWeapon().maxRange() * 0.95) {
                                    ecgberht.Util.UtilMicro.moveSCV(u.getKey(), closestDefense);
                                    continue;
                                }
                            }
                            if (toAttack != null) {
                                Unit lastTarget = u.getKey().getOrderTarget();
                                if (lastTarget != null && lastTarget.equals(toAttack))
                                    continue;
                                u.getKey().attack(toAttack);
                            } else {
                                Position lastTargetPosition = u.getKey().getOrderTargetPosition();
                                if (lastTargetPosition != null
                                        && lastTargetPosition.getApproxDistance(gameState.mil.attackPosition) <= 48)
                                    continue;
                                ecgberht.Util.UtilMicro.attack(u.getKey(), gameState.mil.attackPosition);
                            }
                        }
                    }
                }
            }
            if ((air_only || !singleScoutWorker)
                    && !gameState.getStrat().name.equals("ProxyBBS")
                    && !gameState.getStrat().name.equals("ProxyEightRax")) {
                if (gameState.mil.attackPosition != null) {
                    boolean smallIncursion = gameState.enemyInBase.size() <= 2 && !cannon_rush;
                    boolean turretsCoveringAir = air_only && areAllInvadersCoveredByTurrets();
                    int assignedDefenseSquads = 0;
                    Squad closestSquad = null;
                    double closestDist = Double.MAX_VALUE;
                    for (Squad sq : gameState.sqManager.squads.values()) {
                        if (sq == null || sq.members.isEmpty()) continue;
                        Position sc = sq.getSquadCenter();
                        double d = sc != null ? sc.getApproxDistance(gameState.mil.attackPosition) : Double.MAX_VALUE;
                        boolean leavesToOthers = sq.leavesToOthers(gameState.enemyInBase);
                        if (leavesToOthers && (!sq.canShootUp() || d > RECALL_RADIUS_PX)) {
                            if (sq.status == Status.DEFENSE) sq.setStatus(Status.IDLE, gameState.frameCount);
                            continue;
                        }
                        if (d < closestDist) {
                            closestDist = d;
                            closestSquad = sq;
                        }
                        if (!shouldRecallFarSquadForAirHarass(
                                air_only, gameState.enemyInBase.size(), turretsCoveringAir, cannon_rush, d)) {
                            continue;
                        }
                        if (!smallIncursion || d <= RECALL_RADIUS_PX) {
                            // Next to the SCVs, because a few marines alone die before the SCVs reach them
                            Position home = zerglings > 0 && !battleWin.first && gameState.learningManager.isNaughty()
                                    && sc != null ? gameState.getNearestCC(sc, false) : null;
                            sq.giveAttackOrder(home != null ? home : gameState.mil.attackPosition);
                            sq.setStatus(Status.DEFENSE, gameState.frameCount);
                            assignedDefenseSquads++;
                        }
                    }
                    if (assignedDefenseSquads == 0 && closestSquad != null
                            && shouldRecallFarSquadForAirHarass(
                                    air_only, gameState.enemyInBase.size(), turretsCoveringAir, cannon_rush, closestDist)) {
                        closestSquad.giveAttackOrder(gameState.mil.attackPosition);
                        closestSquad.setStatus(Status.DEFENSE, gameState.frameCount);
                    }
                } else {
                    for (Squad sq : gameState.sqManager.squads.values()) {
                        if (sq.status == Status.DEFENSE
                                && gameState.frameCount - sq.getLastStatusChangeFrame() < ecgberht.Util.SquadMovement.DEFENSE_MIN_HOLD_FRAMES) {
                            continue;
                        }
                        // One worker does not call back the squads that fight far away
                        Position sc = sq.getSquadCenter();
                        if (sq.status != Status.DEFENSE && sc != null && gameState.mil.attackPosition != null
                                && sc.getApproxDistance(gameState.mil.attackPosition) > RECALL_RADIUS_PX) {
                            continue;
                        }
                        sq.setStatus(Status.IDLE, gameState.frameCount);
                        sq.attack = null;
                    }
                }
            }
            // SCVs are enough against a worker, and the defense mode would call the proxy squads home
            if (singleScoutWorker && gameState.getStrat().proxy) gameState.mil.defense = false;
            gameState.mil.attackPosition = null;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}
