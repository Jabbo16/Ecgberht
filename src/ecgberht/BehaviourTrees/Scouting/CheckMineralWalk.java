package ecgberht.BehaviourTrees.Scouting;
import ecgberht.brain.*;

import bwem.Area;
import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.unit.MineralPatch;

public class CheckMineralWalk extends BrainAction {

    public CheckMineralWalk(String name, GameState gh) {
        super(name, gh);
    }

    public static final int MINERAL_WALK_COMMAND_COOLDOWN_FRAMES = 12;

    private MineralPatch movingMineral = null;
    private int movingScoutId = -1;
    private int lastFailedMineralId = -1;
    private int lastCommandFrame = -1000;

    public static boolean canIssueMineralWalkCommand(
            int currentFrame,
            int unitLastCommandFrame,
            int trackedLastCommandFrame) {
        return currentFrame - unitLastCommandFrame >= MINERAL_WALK_COMMAND_COOLDOWN_FRAMES
                && currentFrame - trackedLastCommandFrame >= MINERAL_WALK_COMMAND_COOLDOWN_FRAMES;
    }

    public enum MineralWalkStep {
        WALKING,
        DONE,
        TIMED_OUT
    }

    public static MineralWalkStep evaluateMineralWalkStep(
            boolean mineralExists,
            double distanceToMineral,
            boolean scoutIdle,
            int framesSinceLastCommand) {
        if (!mineralExists || distanceToMineral < 32.0) {
            return MineralWalkStep.DONE;
        }
        if (scoutIdle && framesSinceLastCommand >= 12) {
            return MineralWalkStep.TIMED_OUT;
        }
        return MineralWalkStep.WALKING;
    }

    private MineralPatch getCloserMineral() {
        double bestDist = Double.MAX_VALUE;
        MineralPatch closerMineral = null;
        for (MineralPatch mineralPatch : gameState.walkingMinerals) {
            if (!mineralPatch.isVisible()
                    || mineralPatch.getId() == lastFailedMineralId
                    || gameState.chosenScout.getDistance(mineralPatch) <= 32 * 4) continue;
            double dist = mineralPatch.getDistance(gameState.scoutSLs.iterator().next().getLocation().toPosition());
            if (dist > gameState.chosenScout.getDistance(gameState.scoutSLs.iterator().next().getLocation().toPosition()))
                continue;
            Area mineralArea = gameState.bwem.getMap().getArea(mineralPatch.getTilePosition());
            Area workerArea = gameState.bwem.getMap().getArea(gameState.chosenScout.getTilePosition());
            if (mineralPatch.equals(movingMineral) && mineralArea != null && mineralArea.equals(workerArea)) continue;
            if (dist < bestDist) {
                bestDist = dist;
                closerMineral = mineralPatch;
            }
        }
        return closerMineral;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenScout == null) {
                movingMineral = null;
                movingScoutId = -1;
                lastFailedMineralId = -1;
                lastCommandFrame = -1000;
                return BrainStatus.FAILURE;
            }
            int scoutId = gameState.chosenScout.getId();
            if (movingScoutId != scoutId) {
                movingMineral = null;
                movingScoutId = scoutId;
                lastFailedMineralId = -1;
                lastCommandFrame = -1000;
            }
            if (gameState.scoutSLs.isEmpty() || gameState.walkingMinerals.isEmpty()) {
                movingMineral = null;
                return BrainStatus.SUCCESS;
            }
            if (movingMineral == null) {
                MineralPatch target = getCloserMineral();
                if (target == null) {
                    return BrainStatus.SUCCESS;
                }
                if (!canIssueMineralWalkCommand(
                        gameState.frameCount,
                        gameState.chosenScout.getLastCommandFrame(),
                        lastCommandFrame)) {
                    return BrainStatus.SUCCESS;
                }
                movingMineral = target;
                lastCommandFrame = gameState.frameCount;
                gameState.chosenScout.rightClick(target, false);
                return BrainStatus.FAILURE;
            }
            int framesSinceLastCommand = Math.min(
                    gameState.frameCount - gameState.chosenScout.getLastCommandFrame(),
                    gameState.frameCount - lastCommandFrame);
            MineralWalkStep step = evaluateMineralWalkStep(
                    movingMineral.exists(),
                    gameState.chosenScout.getDistance(movingMineral),
                    gameState.chosenScout.isIdle(),
                    framesSinceLastCommand);
            if (step == MineralWalkStep.WALKING) {
                return BrainStatus.FAILURE;
            }
            if (step == MineralWalkStep.TIMED_OUT) {
                lastFailedMineralId = movingMineral.getId();
            }
            movingMineral = null;
            return BrainStatus.SUCCESS;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






