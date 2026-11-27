package ecgberht.brain;

import ecgberht.GameState;

public abstract class BrainAction extends BrainNode {

    public BrainAction(String label, GameState gs) {
        super(label, gs);
    }

    @Override
    public BrainStatus evaluate() {
        BrainStatus status = execute();
        return status != null ? status : BrainStatus.ERROR;
    }

    public abstract BrainStatus execute();
}





