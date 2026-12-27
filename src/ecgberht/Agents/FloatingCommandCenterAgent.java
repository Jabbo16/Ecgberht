package ecgberht.Agents;

import bwapi.Order;
import bwapi.Position;
import bwapi.TechType;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;
import ecgberht.BehaviourTrees.Build.Build;
import ecgberht.Ecgberht;
import ecgberht.GameState;
import ecgberht.Util.Util;

import static ecgberht.Ecgberht.getGs;

/** Command Center built in the main, which floats to the natural when the enemy lets it settle there. */
public class FloatingCommandCenterAgent extends Agent {

    private static final int ORDER_COOLDOWN_FRAMES = 24;
    private static final int LEAVE_COOLDOWN_FRAMES = 8;
    /** An army out of sight for 15 seconds may still be at the natural. */
    private static final int MIN_AWAY_FRAMES = 24 * 60;
    private static final int STUCK_FRAMES = 24 * 180;

    private final TilePosition homeTile;
    private final Position home;
    private final int finishedFrame = getGs().frameCount;
    private final boolean fled;
    private boolean leaving;

    public FloatingCommandCenterAgent(Unit commandCenter) {
        this(commandCenter, commandCenter.getPosition(), false);
    }

    /** Leaves the natural to the enemy and waits at the refuge. */
    public FloatingCommandCenterAgent(Unit commandCenter, Position refuge) {
        this(commandCenter, refuge, true);
    }

    private FloatingCommandCenterAgent(Unit commandCenter, Position home, boolean fled) {
        super(commandCenter);
        homeTile = commandCenter.getTilePosition();
        this.home = home;
        this.fled = fled;
        leaving = fled;
    }

    public static boolean canSettle(boolean naturalThreatened, boolean hasSiegeMode, int tanks, int vultures) {
        return !naturalThreatened || hasSiegeMode && tanks >= 2 || vultures >= 4;
    }

    /** After this long the natural must be blocked, so the bot may expand somewhere else. */
    public boolean isStuck() {
        return getGs().frameCount - finishedFrame > STUCK_FRAMES;
    }

    private void leave(GameState gs) {
        // Its place stays reserved in the building map, because it comes back
        if (myUnit.isFlying()) {
            leaving = false;
            return;
        }
        if (gs.frameCount - frameLastOrder < LEAVE_COOLDOWN_FRAMES) return;
        frameLastOrder = gs.frameCount;
        if (myUnit.isTraining()) {
            myUnit.cancelTrain();
        } else {
            myUnit.lift();
        }
    }

    @Override
    public boolean runAgent() {
        GameState gs = getGs();
        TilePosition natural = gs.BLs.get(1).getLocation();
        if (leaving) {
            leave(gs);
            return false;
        }
        if (!myUnit.isFlying() && myUnit.getTilePosition().equals(natural)) {
            Ecgberht.registerCommandCenter(myUnit);
            if (fled && gs.naturalChoke != null) gs.mil.defendPosition = gs.naturalChoke.getCenter().toPosition();
            return true;
        }
        if (gs.frameCount - frameLastOrder < ORDER_COOLDOWN_FRAMES) return false;
        frameLastOrder = gs.frameCount;
        boolean lastBase = fled && gs.CCs.isEmpty();
        boolean tooSoon = fled && !lastBase && gs.frameCount - finishedFrame < MIN_AWAY_FRAMES;
        boolean settle = lastBase || !tooSoon && canSettle(gs.isNaturalThreatened(), gs.getPlayer().hasResearched(TechType.Tank_Siege_Mode),
                Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode),
                fled ? 0 : Util.countUnitTypeSelf(UnitType.Terran_Vulture));
        if (!myUnit.isFlying()) {
            if (settle && myUnit.lift()) {
                gs.map.updateMap(homeTile, UnitType.Terran_Command_Center, true);
                gs.resetTestMap();
            }
        } else if (!settle) {
            myUnit.move(home);
        } else if (myUnit.getOrder() != Order.BuildingLand && !myUnit.land(natural)) {
            // The game does not let it land on our own units
            Build.moveAlliesAside(gs, myUnit, natural, UnitType.Terran_Command_Center);
        }
        return false;
    }
}
