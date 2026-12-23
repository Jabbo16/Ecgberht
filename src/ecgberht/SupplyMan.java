package ecgberht;

import bwapi.*;

public class SupplyMan {

    private int supplyUsed = 8;
    private int supplyTotal = 18;

    SupplyMan(Race race) {
        if (race == Race.Terran) supplyTotal = 20;
    }

    public int getSupplyLeft() {
        return supplyTotal - supplyUsed;
    }

    public int getSupplyUsed() {
        return supplyUsed;
    }

    int getSupplyTotal() {
        return supplyTotal;
    }

    void onCreate(Unit unit) {
        if (unit.getType().isBuilding()) return;
        UnitType type = unit.getType();
        if (type.supplyRequired() > 0) supplyUsed += type.supplyRequired();
    }

    void onComplete(Unit unit) {
        if (unit.getType() == UnitType.Terran_Supply_Depot || unit.getType() == UnitType.Protoss_Pylon || unit.getType() == UnitType.Zerg_Overlord || unit.getType().isResourceDepot()) {
            UnitType type = unit.getType();
            if (type.supplyProvided() > 0) supplyTotal += type.supplyProvided();
        }
    }

    void syncFromPlayer(Player self) {
        if (self == null) return;
        supplyUsed = self.supplyUsed();
        supplyTotal = self.supplyTotal();
    }

    void onDestroy(Unit unit) {
        UnitType type = unit.getType();
        if (unit.getType() == UnitType.Terran_Supply_Depot || unit.getType() == UnitType.Protoss_Pylon || unit.getType() == UnitType.Zerg_Overlord || unit.getType().isResourceDepot()) {
            if ((!unit.getType().isBuilding() || unit.isCompleted()) && type.supplyProvided() > 0) {
                supplyTotal = Math.max(0, supplyTotal - type.supplyProvided());
            }
            return;
        }
        if (type.supplyRequired() > 0) supplyUsed = Math.max(0, supplyUsed - type.supplyRequired());
    }
}





