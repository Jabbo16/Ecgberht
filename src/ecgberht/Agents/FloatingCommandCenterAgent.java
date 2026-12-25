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
    private static final int STUCK_FRAMES = 24 * 180;

    private final TilePosition homeTile;
    private final Position home;
    private final int finishedFrame = getGs().frameCount;

    public FloatingCommandCenterAgent(Unit commandCenter) {
        super(commandCenter);
        homeTile = commandCenter.getTilePosition();
        home = commandCenter.getPosition();
    }

    public static boolean canSettle(boolean naturalThreatened, boolean hasSiegeMode, int tanks, int vultures) {
        return !naturalThreatened || hasSiegeMode && tanks >= 2 || vultures >= 4;
    }

    /** After this long the natural must be blocked, so the bot may expand somewhere else. */
    public boolean isStuck() {
        return getGs().frameCount - finishedFrame > STUCK_FRAMES;
    }

    @Override
    public boolean runAgent() {
        GameState gs = getGs();
        TilePosition natural = gs.BLs.get(1).getLocation();
        if (!myUnit.isFlying() && myUnit.getTilePosition().equals(natural)) {
            Ecgberht.registerCommandCenter(myUnit);
            return true;
        }
        if (gs.frameCount - frameLastOrder < ORDER_COOLDOWN_FRAMES) return false;
        frameLastOrder = gs.frameCount;
        boolean settle = canSettle(gs.isNaturalThreatened(), gs.getPlayer().hasResearched(TechType.Tank_Siege_Mode),
                Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode), Util.countUnitTypeSelf(UnitType.Terran_Vulture));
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
