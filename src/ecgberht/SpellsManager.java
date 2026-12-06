package ecgberht;

import org.openbw.bwapi4j.unit.MobileUnit;
import org.openbw.bwapi4j.unit.PlayerUnit;
import org.openbw.bwapi4j.unit.ScienceVessel;
import org.openbw.bwapi4j.unit.SpellCaster;

import java.util.Map;
import java.util.TreeMap;

import static ecgberht.Ecgberht.getGs;

public class SpellsManager {
    private static final int SPELL_RESERVATION_TIMEOUT_FRAMES = 24 * 6;

    public Map<ScienceVessel, PlayerUnit> irradiatedUnits = new TreeMap<>();
    public Map<ScienceVessel, MobileUnit> defenseMatrixedUnits = new TreeMap<>();
    public Map<ScienceVessel, PlayerUnit> EMPedUnits = new TreeMap<>();
    private Map<ScienceVessel, Integer> irradiatedFrames = new TreeMap<>();
    private Map<ScienceVessel, Integer> matrixFrames = new TreeMap<>();
    private Map<ScienceVessel, Integer> empFrames = new TreeMap<>();

    void onFrameSpellManager() {
        try {
            updateIrradiated();
            updateDefenseMatrixed();
            updateEMPed();
        } catch (Exception e) {
            System.err.println("onFrameSpellManager Exception");
            e.printStackTrace();
        }
    }

    private boolean isExpired(Map<ScienceVessel, Integer> frames, ScienceVessel vessel) {
        if (getGs() == null) return false;
        Integer castFrame = frames.get(vessel);
        return castFrame != null && (getGs().frameCount - castFrame) > SPELL_RESERVATION_TIMEOUT_FRAMES;
    }

    private void updateIrradiated() {
        irradiatedUnits.entrySet().removeIf(u -> {
            boolean remove = u.getValue().isIrradiated() || !u.getValue().exists() || !u.getKey().exists()
                    || isExpired(irradiatedFrames, u.getKey());
            if (remove) irradiatedFrames.remove(u.getKey());
            return remove;
        });
    }

    private void updateDefenseMatrixed() {
        defenseMatrixedUnits.entrySet().removeIf(u -> {
            boolean remove = u.getValue().isDefenseMatrixed() || !u.getValue().exists() || !u.getKey().exists()
                    || isExpired(matrixFrames, u.getKey());
            if (remove) matrixFrames.remove(u.getKey());
            return remove;
        });
    }

    private void updateEMPed() {
        EMPedUnits.entrySet().removeIf(u -> {
            PlayerUnit target = u.getValue();
            boolean shieldsDepleted = target.getType().maxShields() > 0 && target.getShields() <= 1;
            boolean energyDepleted = target.getType().maxShields() == 0
                    && target instanceof SpellCaster && ((SpellCaster) target).getEnergy() <= 1;
            boolean remove = !target.exists() || !u.getKey().exists()
                    || shieldsDepleted || energyDepleted || isExpired(empFrames, u.getKey());
            if (remove) empFrames.remove(u.getKey());
            return remove;
        });
    }

    public boolean isUnitIrradiated(PlayerUnit u) {
        return irradiatedUnits.containsValue(u);
    }

    public boolean isDefenseMatrixed(MobileUnit u) {
        return defenseMatrixedUnits.containsValue(u);
    }

    public boolean isUnitEMPed(PlayerUnit u) {
        return EMPedUnits.containsValue(u);
    }

    public void addIrradiated(ScienceVessel vessel, PlayerUnit unit) {
        irradiatedUnits.put(vessel, unit);
        if (getGs() != null) irradiatedFrames.put(vessel, getGs().frameCount);
    }

    public void addDefenseMatrixed(ScienceVessel vessel, MobileUnit unit) {
        defenseMatrixedUnits.put(vessel, unit);
        if (getGs() != null) matrixFrames.put(vessel, getGs().frameCount);
    }

    public void addEMPed(ScienceVessel vessel, PlayerUnit unit) {
        EMPedUnits.put(vessel, unit);
        if (getGs() != null) empFrames.put(vessel, getGs().frameCount);
    }

}





