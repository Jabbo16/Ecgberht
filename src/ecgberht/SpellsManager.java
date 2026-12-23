package ecgberht;

import bwapi.Unit;

import java.util.Map;
import java.util.TreeMap;

import static ecgberht.Ecgberht.getGs;

public class SpellsManager {
    private static final int SPELL_RESERVATION_TIMEOUT_FRAMES = 24 * 6;

    public Map<Unit, Unit> irradiatedUnits = new TreeMap<>();
    public Map<Unit, Unit> defenseMatrixedUnits = new TreeMap<>();
    public Map<Unit, Unit> EMPedUnits = new TreeMap<>();
    private Map<Unit, Integer> irradiatedFrames = new TreeMap<>();
    private Map<Unit, Integer> matrixFrames = new TreeMap<>();
    private Map<Unit, Integer> empFrames = new TreeMap<>();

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

    private boolean isExpired(Map<Unit, Integer> frames, Unit vessel) {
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
            Unit target = u.getValue();
            boolean shieldsDepleted = target.getType().maxShields() > 0 && target.getShields() <= 1;
            boolean remove = !target.exists() || !u.getKey().exists()
                    || shieldsDepleted || isExpired(empFrames, u.getKey());
            if (remove) empFrames.remove(u.getKey());
            return remove;
        });
    }

    public boolean isUnitIrradiated(Unit u) {
        return irradiatedUnits.containsValue(u);
    }

    public boolean isDefenseMatrixed(Unit u) {
        return defenseMatrixedUnits.containsValue(u);
    }

    public boolean isUnitEMPed(Unit u) {
        return EMPedUnits.containsValue(u);
    }

    public void addIrradiated(Unit vessel, Unit unit) {
        irradiatedUnits.put(vessel, unit);
        if (getGs() != null) irradiatedFrames.put(vessel, getGs().frameCount);
    }

    public void addDefenseMatrixed(Unit vessel, Unit unit) {
        defenseMatrixedUnits.put(vessel, unit);
        if (getGs() != null) matrixFrames.put(vessel, getGs().frameCount);
    }

    public void addEMPed(Unit vessel, Unit unit) {
        EMPedUnits.put(vessel, unit);
        if (getGs() != null) empFrames.put(vessel, getGs().frameCount);
    }

}





