package ecgberht.BehaviourTrees.Scanner;

import bwem.Base;
import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Squad;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.ScanLogic;
import ecgberht.Util.TankMicro;
import ecgberht.Util.Util;
import ecgberht.brain.BrainAction;
import ecgberht.brain.BrainStatus;
import bwapi.Position;
import bwapi.Unit;
import bwapi.UnitType;

import java.util.ArrayList;
import java.util.List;

public class CheckScan extends BrainAction {

    public CheckScan(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.tech.CSs.isEmpty()) return BrainStatus.FAILURE;

            // Pick highest-energy ready Comsat and compute total scan reserve
            Unit bestComsat = null;
            int maxEnergy = 0;
            int totalAvailableScans = 0;
            for (Unit cs : gameState.tech.CSs) {
                if (cs == null || !cs.exists()) continue;
                int energy = cs.getEnergy();
                totalAvailableScans += energy / 50;
                if (energy >= 50 && energy > maxEnergy) {
                    maxEnergy = energy;
                    bestComsat = cs;
                }
            }
            if (bestComsat == null) return BrainStatus.FAILURE;

            int frame = gameState.frameCount;
            boolean enemyHasCloakedTech = IntelligenceAgency.enemyHasType(
                    UnitType.Protoss_Dark_Templar, UnitType.Zerg_Lurker,
                    UnitType.Protoss_Arbiter, UnitType.Terran_Wraith, UnitType.Terran_Ghost);

            // 1. Prioritize high-threat cloaked/burrowed enemies that our army can actually kill
            if (frame - gameState.startCount > 12 + gameState.getGame().getLatency().id) {
                Position bestCloakedPos = null;
                int bestCloakedScore = Integer.MIN_VALUE;

                List<UnitInfo> undetectedCloaked = new ArrayList<>();
                for (UnitInfo e : gameState.unitStorage.getEnemyUnits().values()) {
                    if (e == null || e.unit == null || e.lastPosition == null) continue;
                    if (e.isUndetected()) {
                        if (frame - e.lastVisibleFrame > 24 * 6) continue;
                        undetectedCloaked.add(e);
                    }
                }

                for (UnitInfo e : undetectedCloaked) {
                    Position ePos = e.lastPosition;
                    boolean covered = ScanLogic.hasActiveScanNear(ePos, frame);
                    boolean vesselNearby = hasNearbyFriendlyVessel(ePos, 260);
                    int firepower = computeReadyFirepowerAgainst(e);
                    int clusterCount = 0;
                    long sumX = 0, sumY = 0;
                    for (UnitInfo other : undetectedCloaked) {
                        if (other.lastPosition != null && other.lastPosition.getApproxDistance(ePos) <= 220) {
                            clusterCount++;
                            sumX += other.lastPosition.getX();
                            sumY += other.lastPosition.getY();
                        }
                    }

                    ScanLogic.CloakedScanContext ctx = new ScanLogic.CloakedScanContext();
                    ctx.targetType = e.unitType;
                    ctx.inOurBase = Util.isInOurBases(e);
                    ctx.readyAlliedFirepower = firepower;
                    ctx.nearbyCloakedCount = Math.max(1, clusterCount);
                    ctx.hasNearbyAlliedVessel = vesselNearby;
                    ctx.coveredByActiveScan = covered;
                    ctx.totalAvailableScans = totalAvailableScans;

                    int score = ScanLogic.scoreCloakedScanCandidate(ctx);
                    if (score > bestCloakedScore) {
                        bestCloakedScore = score;
                        bestCloakedPos = clusterCount > 1
                                ? new Position((int) (sumX / clusterCount), (int) (sumY / clusterCount))
                                : ePos;
                    }
                }

                if (bestCloakedPos != null) {
                    gameState.checkScan = new MutablePair<>(bestComsat, bestCloakedPos);
                    return BrainStatus.SUCCESS;
                }

                // 2. High-ground vision scan for sieged tanks blocked by fog on enemy static defenses / tanks
                Position bestHighGroundPos = findHighGroundTankScanTarget(frame, maxEnergy, enemyHasCloakedTech);
                if (bestHighGroundPos != null) {
                    gameState.checkScan = new MutablePair<>(bestComsat, bestHighGroundPos);
                    return BrainStatus.SUCCESS;
                }
            }

            Position pinnedBase = gameState.getPinnedBaseToScan();
            if (pinnedBase != null && maxEnergy >= (enemyHasCloakedTech ? 100 : 50)
                    && !ScanLogic.hasActiveScanNear(pinnedBase, frame)) {
                gameState.checkScan = new MutablePair<>(bestComsat, pinnedBase);
                return BrainStatus.SUCCESS;
            }

            // 3. Surplus-energy scouting scan (always reserves detection energy if enemy has cloaked tech)
            if (!ScanLogic.shouldScoutScan(maxEnergy, totalAvailableScans, enemyHasCloakedTech)) {
                return BrainStatus.FAILURE;
            }
            List<Base> valid = new ArrayList<>();
            for (Base b : gameState.enemyBLs) {
                if (gameState.getGame().isVisible(b.getLocation()) || b.getArea().getAccessibleNeighbors().isEmpty()) {
                    continue;
                }
                if (gameState.enemyMainBase != null && gameState.enemyMainBase.getLocation().equals(b.getLocation())) {
                    continue;
                }
                valid.add(b);
            }
            if (valid.isEmpty()) return BrainStatus.FAILURE;
            Position scoutTarget = Util.getUnitCenterPosition(
                    valid.get(Util.RANDOM.nextInt(valid.size())).getLocation().toPosition(),
                    gameState.enemyRace.getResourceDepot());
            if (ScanLogic.hasActiveScanNear(scoutTarget, frame)) return BrainStatus.FAILURE;
            gameState.checkScan = new MutablePair<>(bestComsat, scoutTarget);
            return BrainStatus.SUCCESS;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }

    private boolean hasNearbyFriendlyVessel(Position targetPos, int radiusPx) {
        for (UnitInfo ally : gameState.unitStorage.getAllyUnits().values()) {
            if (ally != null && ally.unitType == UnitType.Terran_Science_Vessel && ally.unit.exists()
                    && ally.position != null && ally.position.getApproxDistance(targetPos) <= radiusPx) {
                return true;
            }
        }
        return false;
    }

    private int computeReadyFirepowerAgainst(UnitInfo enemy) {
        int firepower = 0;
        Position ePos = enemy.lastPosition;
        if (ePos == null) return 0;

        // Include friendly Bunkers loaded with Marines in range
        for (Unit b : gameState.tech.DBs.keySet()) {
            if (b != null && b.exists() && b.isCompleted() && !b.getLoadedUnits().isEmpty()
                    && b.getPosition().getApproxDistance(ePos) <= 224) {
                firepower += ScanLogic.getAllyFirepowerWeight(UnitType.Terran_Bunker);
            }
        }

        // Count allied combat units in squads that can attack this enemy and are within engagement distance
        int rangeMargin = (enemy.unitType == UnitType.Zerg_Lurker && enemy.burrowed) ? 192 : 128;
        for (Squad s : gameState.sqManager.squads.values()) {
            if (s == null || s.members.isEmpty()) continue;
            // Allow scanning for REGROUP squads if they are actually facing Lurkers/DTs (breaks Scan/Regroup deadlock)
            boolean isLethalCloaked = enemy.unitType == UnitType.Zerg_Lurker
                    || enemy.unitType == UnitType.Protoss_Dark_Templar;
            if (s.status == Squad.Status.REGROUP && !Util.isInOurBases(enemy) && !isLethalCloaked) continue;
            for (UnitInfo ally : s.members) {
                if (ally == null || ally.unit == null || !ally.unit.exists()) continue;
                if (!Util.canAttack(ally, enemy)) continue;
                int attackRange = Math.max(128, Util.getAttackRange(ally, enemy));
                int dist = ally.getDistance(ePos);
                if (Util.isSiegeTank(ally.unitType) && ally.unit.isSieged()) {
                    if (dist >= TankMicro.SIEGE_MIN_RANGE && dist <= TankMicro.SIEGE_MAX_RANGE) {
                        firepower += ScanLogic.getAllyFirepowerWeight(ally.unitType);
                    }
                } else if (dist <= attackRange + rangeMargin) {
                    firepower += ScanLogic.getAllyFirepowerWeight(ally.unitType);
                }
            }
        }

        // Also count allied combat agents (Vultures, Wraiths) in range that are not retreating
        for (ecgberht.Agents.Agent ag : gameState.mil.agents.values()) {
            if (ag == null || ag.unitInfo == null || ag.myUnit == null || !ag.myUnit.exists()) continue;
            if ("Retreat".equals(ag.statusToString()) && !Util.isInOurBases(enemy)) continue;
            UnitInfo ally = ag.unitInfo;
            if (!Util.canAttack(ally, enemy)) continue;
            int attackRange = Math.max(128, Util.getAttackRange(ally, enemy));
            if (ally.getDistance(ePos) <= attackRange + rangeMargin) {
                firepower += ScanLogic.getAllyFirepowerWeight(ally.unitType);
            }
        }
        return firepower;
    }

    private Position findHighGroundTankScanTarget(int frame, int maxEnergy, boolean enemyHasCloakedTech) {
        for (UnitInfo e : gameState.unitStorage.getEnemyUnits().values()) {
            if (e == null || e.flying || e.visible || e.lastPosition == null || e.lastTileposition == null) continue;
            boolean isGroundStatic = e.unitType == UnitType.Protoss_Photon_Cannon
                    || e.unitType == UnitType.Zerg_Sunken_Colony
                    || e.unitType == UnitType.Terran_Bunker;
            boolean isFreshEnemyTank = e.unitType == UnitType.Terran_Siege_Tank_Siege_Mode
                    && (frame - e.lastVisibleFrame <= 24 * 12);
            if (!isGroundStatic && !isFreshEnemyTank) continue;

            int eHeight = gameState.getGame().getGroundHeight(e.lastTileposition);
            int siegedTanksReady = 0;
            int minTankHeight = eHeight;
            for (Squad s : gameState.sqManager.squads.values()) {
                for (UnitInfo ally : s.members) {
                    if (ally != null && Util.isSiegeTank(ally.unitType) && ally.unit.isSieged()
                            && ally.tileposition != null) {
                        int d = ally.getDistance(e.lastPosition);
                        if (d >= TankMicro.SIEGE_MIN_RANGE && d <= TankMicro.SIEGE_MAX_RANGE) {
                            int tHeight = gameState.getGame().getGroundHeight(ally.tileposition);
                            if (tHeight < eHeight) {
                                siegedTanksReady++;
                                if (tHeight < minTankHeight) minTankHeight = tHeight;
                            }
                        }
                    }
                }
            }
            if (ScanLogic.shouldScanHighGroundForTanks(
                    siegedTanksReady, eHeight, minTankHeight,
                    ScanLogic.hasActiveScanNear(e.lastPosition, frame), maxEnergy, enemyHasCloakedTech)) {
                return e.lastPosition;
            }
        }
        return null;
    }
}
