package ecgberht.BehaviourTrees.Upgrade;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.type.UpgradeType;
import org.openbw.bwapi4j.unit.Armory;
import org.openbw.bwapi4j.unit.EngineeringBay;
import org.openbw.bwapi4j.unit.ResearchingFacility;

public class ChooseWeaponInfUp extends BrainAction {

    public ChooseWeaponInfUp(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Prevents hybrid BioMech strategies from burning gas on Infantry Weapons/Armor when
     * we barely have any Bio units or when Mech Weapons is lagging behind Infantry upgrades.
     */
    public static boolean shouldUpgradeInfantry(
            String stratName,
            int bioUnitCount,
            int mechUnitCount,
            int infUpgradeLevel,
            int mechWeaponLevel,
            boolean hasCompletedArmory) {
        if (stratName == null || !stratName.contains("BioMech")) return true;
        if (bioUnitCount < 6) return false;
        if (hasCompletedArmory && mechUnitCount >= 4 && mechWeaponLevel < infUpgradeLevel) {
            return false;
        }
        return true;
    }

    static boolean canUpgradeInfantryInCurrentGame(GameState gameState, UpgradeType upgradeType) {
        if (!gameState.getStrat().upgradesToResearch.contains(upgradeType)) return false;
        String strat = gameState.getStrat().name;
        if (strat == null || !strat.contains("BioMech")) return true;
        int bioUnits = Util.countUnitTypeSelf(UnitType.Terran_Marine)
                + Util.countUnitTypeSelf(UnitType.Terran_Medic)
                + Util.countUnitTypeSelf(UnitType.Terran_Firebat);
        int mechUnits = Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode)
                + Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Siege_Mode)
                + Util.countUnitTypeSelf(UnitType.Terran_Vulture)
                + Util.countUnitTypeSelf(UnitType.Terran_Goliath);
        boolean hasArmory = gameState.tech.UBs.stream().anyMatch(u -> u instanceof Armory);
        int infLevel = gameState.getPlayer().getUpgradeLevel(upgradeType);
        int mechWeaponLevel = gameState.getPlayer().getUpgradeLevel(UpgradeType.Terran_Vehicle_Weapons);
        return shouldUpgradeInfantry(strat, bioUnits, mechUnits, infLevel, mechWeaponLevel, hasArmory);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.tech.UBs.isEmpty()) return BrainStatus.FAILURE;
            if (!canUpgradeInfantryInCurrentGame(gameState, UpgradeType.Terran_Infantry_Weapons)) {
                return BrainStatus.FAILURE;
            }
            for (ResearchingFacility u : gameState.tech.UBs) {
                if (!(u instanceof EngineeringBay)) continue;
                if (u.canUpgrade(UpgradeType.Terran_Infantry_Weapons) && !u.isResearching() && !u.isUpgrading() && gameState.getPlayer().getUpgradeLevel(UpgradeType.Terran_Infantry_Weapons) < 3) {
                    gameState.tech.chosenUnitUpgrader = u;
                    gameState.chosenUpgrade = UpgradeType.Terran_Infantry_Weapons;
                    return BrainStatus.SUCCESS;
                }
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






