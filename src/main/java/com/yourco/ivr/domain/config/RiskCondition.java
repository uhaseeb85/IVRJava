package com.yourco.ivr.domain.config;

import lombok.Data;

import java.util.List;

/**
 * A single predicate over a risk factor, used in three places:
 * <ul>
 *   <li>{@code levelRules[LEVEL].riskRequirements} — all must pass for that level to be
 *       reachable (see {@link com.yourco.ivr.risk.RiskPolicyEngine}).</li>
 *   <li>{@code levelRules[LEVEL].paths[i].riskWaivers[].when} — all must pass for the waiver
 *       to remove its tokens from the path (compensating controls).</li>
 *   <li>{@code levelDetermination.rules[].riskConditions} — all must pass for the rule to
 *       select its level.</li>
 * </ul>
 *
 * <p>Example JSON:
 * <pre>
 * { "factor": "SLX_SCORE", "operator": "GREATER_OR_EQUAL", "value": "1" }
 * { "factor": "TRUST_ID", "operator": "IN", "values": [ "RED", "GREEN" ] }
 * </pre>
 */
@Data
public class RiskCondition {
    /** Factor code this condition inspects, e.g. {@code TRUST_ID}. */
    private String factor;

    /** Comparison to apply. Defaults to {@code EQUALS} semantics only when explicitly set. */
    private RiskOperator operator;

    /** Expected value for single-value operators ({@code EQUALS}, {@code NOT_EQUALS}, ordering). */
    private String value;

    /** Expected values for set operators ({@code IN}, {@code NOT_IN}). */
    private List<String> values;
}
