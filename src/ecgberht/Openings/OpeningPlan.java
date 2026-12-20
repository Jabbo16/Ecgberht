package ecgberht.Openings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable definition of a pro Brood War Terran opening build order and handoff rules.
 */
public final class OpeningPlan {

    public final String openingId;
    public final List<OpeningStep> steps;
    public final int maxFrame;
    public final int maxSupply;
    public final int marineCap;
    public final boolean abortOnRushOrAttack;
    public final String defaultMidgameTarget;

    public OpeningPlan(
            String openingId,
            List<OpeningStep> steps,
            int maxFrame,
            int maxSupply,
            int marineCap,
            boolean abortOnRushOrAttack,
            String defaultMidgameTarget) {
        if (openingId == null || openingId.isEmpty()) {
            throw new IllegalArgumentException("openingId must not be null or empty");
        }
        if (steps == null) {
            throw new IllegalArgumentException("steps must not be null");
        }
        if (maxFrame <= 0) {
            throw new IllegalArgumentException("maxFrame must be > 0, got " + maxFrame);
        }
        if (maxSupply <= 0) {
            throw new IllegalArgumentException("maxSupply must be > 0, got " + maxSupply);
        }
        if (marineCap < 0) {
            throw new IllegalArgumentException("marineCap must be >= 0, got " + marineCap);
        }
        this.openingId = openingId;
        this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
        this.maxFrame = maxFrame;
        this.maxSupply = maxSupply;
        this.marineCap = marineCap;
        this.abortOnRushOrAttack = abortOnRushOrAttack;
        this.defaultMidgameTarget = defaultMidgameTarget;
    }
}
