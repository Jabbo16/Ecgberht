package ecgberht.ass;

import static ecgberht.ass.AgentUtil.distanceSquared;
import static ecgberht.ass.AgentUtil.moveToward;

import org.bk.ass.collection.UnorderedCollection;
import ecgberht.ass.Simulator.Behavior;

public class SuiciderBehavior implements Behavior {

  @Override
  public boolean simUnit(
      int frameSkip,
      Agent agent,
      UnorderedCollection<Agent> allies,
      UnorderedCollection<Agent> enemies) {
    Agent selectedEnemy = null;
    int selectedDistanceSquared =
        agent.groundSeekRangeSquared > 0 ? agent.groundSeekRangeSquared + 1 : Integer.MAX_VALUE;
    for (int i = enemies.size() - 1; i >= 0; i--) {
      Agent enemy = enemies.get(i);
      Weapon wpn = agent.weaponVs(enemy);
      if (enemy.healthShifted >= 1 && wpn.damageShifted != 0 && enemy.detected) {
        int distanceSq = distanceSquared(agent, enemy);
        if (distanceSq < selectedDistanceSquared
            && (agent.groundSeekRangeSquared == 0 || enemy.seekableTarget)) {
          selectedDistanceSquared = distanceSq;
          selectedEnemy = enemy;

          // If we can hit it this frame, we're done searching
          if (selectedDistanceSquared <= agent.speedSquared * frameSkip * frameSkip) {
            break;
          }
        }
      }
    }

    if (selectedEnemy == null) {
      return false;
    }

    // Spider mines are detected once they home in
    agent.detected = true;
    moveToward(frameSkip, agent, selectedEnemy, (float) Math.sqrt(selectedDistanceSquared));

    if (selectedDistanceSquared <= agent.speedSquared * frameSkip * frameSkip) {
      AttackerBehavior.attack(frameSkip, agent, agent.weaponVs(selectedEnemy), selectedEnemy, allies, enemies);
      agent.healthShifted = 0;
    }
    return true;
  }
}
