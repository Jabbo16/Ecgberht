package ecgberht.BehaviourTrees.Scanner;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.Util.ScanLogic;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Order;
import bwapi.Position;
import bwapi.TechType;
import bwapi.Unit;

public class Scan extends BrainAction {

    public Scan(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.checkScan == null) return BrainStatus.FAILURE;
            MutablePair<Unit, Position> pair = gameState.checkScan;
            if (pair.first.getEnergy() >= 50 && pair.first.getOrder() != Order.CastScannerSweep && pair.first.useTech(TechType.Scanner_Sweep, pair.second)) {
                gameState.startCount = gameState.getGame().getFrameCount();
                ScanLogic.recordScan(pair.second, gameState.frameCount);
                gameState.playSound("uav.mp3");
                gameState.checkScan = null;
                return BrainStatus.SUCCESS;
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






