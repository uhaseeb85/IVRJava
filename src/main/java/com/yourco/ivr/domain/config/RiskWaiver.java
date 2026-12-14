package com.yourco.ivr.domain.config;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.yourco.ivr.domain.TokenType;
import lombok.Data;

import java.util.List;

/**
 * A compensating control: when every condition in {@link #getWhen()} passes, the listed tokens
 * are no longer required to complete the enclosing token path.
 *
 * <p>This lets strong risk signals substitute for credentials. Example — a caller with
 * {@code TRUST_ID=GREEN} and {@code SLX_SCORE >= 3} may skip the PIN on the standard path:
 * <pre>
 * {
 *   "description": "Strong trust waives PIN",
 *   "when": [
 *     { "factor": "TRUST_ID", "operator": "EQUALS", "value": "GREEN" },
 *     { "factor": "SLX_SCORE", "operator": "GREATER_OR_EQUAL", "value": "3" }
 *   ],
 *   "waivedTokens": [ "PIN" ]
 * }
 * </pre>
 *
 * <p>An empty/omitted {@code when} list waives unconditionally. Waived tokens must be a subset
 * of the path's {@code requiredTokens} (validated at config time). Waiving every token on a path
 * means the level can be completed on risk alone — a deliberate, documented policy choice.
 */
@Data
public class RiskWaiver {
    /** Optional stable identifier for scenario expectations and decision explanations. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String waiverId;

    /** Human-readable label surfaced in the processing log when the waiver fires. */
    private String description;

    /**
     * Conditions that must hold for the waiver to apply. A group combines its conditions with
     * {@code ALL} or {@code ANY}; empty means the waiver always applies. A plain array is still
     * accepted and means {@code ALL}.
     */
    private RiskConditionGroup when;

    /** Token types removed from the path's requirements while the waiver applies. */
    private List<TokenType> waivedTokens;
}
