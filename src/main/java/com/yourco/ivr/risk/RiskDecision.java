package com.yourco.ivr.risk;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.config.RiskUnmetAction;
import lombok.Value;

import java.util.Collections;
import java.util.List;

/**
 * Outcome of applying a brand's risk policy to a candidate auth level.
 *
 * <p>Exactly one of {@link #isCapped()} / {@link #isBlocked()} is true when the candidate level
 * failed its risk requirements; both are false when the level is fine as requested.
 *
 * @see RiskPolicyEngine#evaluate
 */
@Value
public class RiskDecision {

    /** The level the session wanted (derived or caller-supplied). */
    AuthLevel requestedLevel;

    /** The level the session may actually pursue; equal to {@code requestedLevel} unless capped. */
    AuthLevel effectiveLevel;

    /** True when the request was downgraded to a lower, eligible level. */
    boolean capped;

    /** True when no level at or above the current level is eligible. */
    boolean blocked;

    /** Policy action that produced this decision. */
    RiskUnmetAction action;

    /** Log-safe descriptions of the requirements that failed. */
    List<String> unmetRequirements;

    public static RiskDecision unchanged(AuthLevel level) {
        return new RiskDecision(level, level, false, false, RiskUnmetAction.CAP,
            Collections.emptyList());
    }

    public static RiskDecision capped(AuthLevel requested, AuthLevel effective,
                                      List<String> unmet) {
        return new RiskDecision(requested, effective, true, false, RiskUnmetAction.CAP, unmet);
    }

    public static RiskDecision blocked(AuthLevel requested, List<String> unmet,
                                       RiskUnmetAction action) {
        return new RiskDecision(requested, requested, false, true, action, unmet);
    }

    /** Comma-joined failing requirements, suitable for a response message or log line. */
    public String describeUnmet() {
        return String.join(", ", unmetRequirements);
    }
}
