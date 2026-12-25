package ecgberht.ass;

import static ecgberht.ass.AgentUtil.distanceSquared;
import static ecgberht.ass.AgentUtil.moveToward;

import org.bk.ass.collection.UnorderedCollection;
import ecgberht.ass.Simulator.Behavior;

public class HealerBehavior implements Behavior {

  // Retrieved from OpenBW
  public static final int MEDICS_HEAL_RANGE_SQUARED = 30 * 30;

  @Override
  public boolean simUnit(
          int frameSkip, Agent agent, UnorderedCollection<Agent> allies, UnorderedCollection<Agent> enemies) {
    if (agent.energyShifted < 256) {
      return true;
    }
    Agent selectedAlly = null;
    int selectedDistanceSquared = Integer.MAX_VALUE;

    if (agent.restoreTarget != null
        && !agent.restoreTarget.healedThisFrame
        && agent.restoreTarget.healthShifted > 0
        && agent.restoreTarget.healthShifted < agent.restoreTarget.maxHealthShifted) {
      int dstSq = distanceSquared(agent, agent.restoreTarget);
      if (dstSq <= MEDICS_HEAL_RANGE_SQUARED) {
        selectedAlly = agent.restoreTarget;
        selectedDistanceSquared = dstSq;
      }
    }

    if (selectedAlly == null) {
      for (int i = allies.size() - 1; i >= 0; i--) {
        Agent ally = allies.get(i);
        if (ally.isOrganic
            && !ally.isStasised()
            && ally.healthShifted < ally.maxHealthShifted
            && !ally.healedThisFrame
            && ally != agent) {

          int distanceSq = distanceSquared(agent, ally);
          if (distanceSq < selectedDistanceSquared) {
            selectedDistanceSquared = distanceSq;
            selectedAlly = ally;

            // If we can heal it this frame, we're done searching
            if (selectedDistanceSquared <= MEDICS_HEAL_RANGE_SQUARED) {
              break;
            }
          }
        }
      }
    }
    agent.restoreTarget = selectedAlly;

    if (selectedAlly == null) {
      return false;
    }

    moveToward(frameSkip, agent, selectedAlly, (float) Math.sqrt(selectedDistanceSquared));
    if (selectedDistanceSquared > MEDICS_HEAL_RANGE_SQUARED) {
      return true;
    }
    // Each energy point heals 2 hit points
    agent.consumeEnergy(100 * frameSkip);
    selectedAlly.healedThisFrame = true;
    selectedAlly.heal(200 * frameSkip);
    return true;
  }
}
