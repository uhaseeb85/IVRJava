package com.yourco.ivr.domain.config;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.yourco.ivr.domain.AuthLevel;
import lombok.Data;

import java.util.List;

/**
 * One entry in a brand's {@code levelDetermination.rules} list.
 *
 * <p>Rules are evaluated in order; the first rule whose conditions all pass determines the
 * authentication level the system leads the customer to. A rule with an empty (or null)
 * condition list always matches and can be used as an explicit catch-all.
 *
 * <p>Example JSON:
 * <pre>
 * {
 *   "description": "Premium segment customers",
 *   "level": "ELEVATED",
 *   "conditions": [ { "type": "PARTY_ATTRIBUTE", "key": "segment", "value": "PREMIUM" } ]
 * }
 * </pre>
 */
@Data
public class LevelSelectionRule {
    /** Optional stable identifier for scenario expectations and decision explanations. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String ruleId;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String requirementId;

    /** Each alternative is another complete AND group. The first matching group wins. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<ConditionGroup> alternatives;

    @Data
    public static class ConditionGroup {
        private List<LevelCondition> conditions;
        private List<RiskCondition> riskConditions;
    }

    /** Human-readable label for the rule, surfaced in the processing log when it matches. */
    private String description;

    /** The authentication level this rule selects when all conditions pass. */
    private AuthLevel level;

    /** Ordered predicates; all must pass for the rule to match. Empty list = always match. */
    private List<LevelCondition> conditions;

    /**
     * Optional risk predicates, ANDed with {@link #conditions}. Use this to route callers to a
     * level based on trust signals, e.g. select {@code ELEVATED} only for
     * {@code TRUST_ID = GREEN} and {@code SLX_SCORE >= 3}.
     *
     * <p>Null/empty means risk does not participate in this rule.
     *
     * @see com.yourco.ivr.domain.config.RiskCondition
     */
    private List<RiskCondition> riskConditions;
}
