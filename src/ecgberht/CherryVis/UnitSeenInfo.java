package ecgberht.CherryVis;

import bwapi.Position;
import bwapi.Unit;

class UnitSeenInfo {
    final int id;
    final int type;
    final int x;
    final int y;

    UnitSeenInfo(Unit u) {
        this.id = u.getID();
        this.type = u.getType() != null ? u.getType().id : 0;
        Position pos = u.getPosition();
        if (pos != null) {
            this.x = pos.getX();
            this.y = pos.getY();
        } else {
            this.x = 0;
            this.y = 0;
        }
    }

    UnitSeenInfo(int id, int type, int x, int y) {
        this.id = id;
        this.type = type;
        this.x = x;
        this.y = y;
    }
}
