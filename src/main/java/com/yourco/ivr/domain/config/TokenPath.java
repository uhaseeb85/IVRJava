package com.yourco.ivr.domain.config;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.yourco.ivr.domain.TokenType;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class TokenPath {
    /** Optional stable identifier independent of the path's position. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String pathId;

    private String description;

    /**
     * Tokens every caller must provide, in the order the IVR should offer them. The engine
     * prompts for the first token in this list that is not validated yet.
     */
    private List<TokenType> requiredTokens;

    /**
     * Optional mapping from a required token to alternative tokens that can
     * satisfy it. Example: "SSN_LAST4" -> ["ACCOUNT_NUMBER"] means if the
     * client provides ACCOUNT_NUMBER when SSN_LAST4 is required, it will be
     * accepted as a substitute. This does NOT change which tokens are required
     * per the config — it only allows an alternative token to be validated
     * in place of the originally required one.
     */
    private Map<TokenType, List<TokenType>> backupTokens;

    /**
     * Optional risk predicates that make this path <em>eligible</em>. A group combines its
     * conditions with {@code ALL} or {@code ANY} (and may nest groups); the path is used only
     * when the group holds. A failing path is skipped and the next eligible path is tried.
     * Empty/omitted means the path is always eligible.
     *
     * <p>This is how a brand offers a risk-light route and a stronger fallback: path 0 might
     * require only {@code ACCOUNT_NUMBER} when {@code TRUST_ID=GREEN}, while path 1 requires
     * {@code ACCOUNT_NUMBER + PIN} for everyone else. If no path at the target level is
     * eligible the level's risk policy applies (cap to a lower level or redirect to an agent).
     *
     * <p>Eligibility does not remove tokens from a path — use {@link #getRiskWaivers()} for
     * that.
     *
     * @see com.yourco.ivr.domain.config.RiskCondition
     * @see com.yourco.ivr.domain.config.RiskConditionGroup
     */
    private RiskConditionGroup riskConditions;

    /**
     * Optional compensating controls: when a waiver's conditions all hold, its
     * {@code waivedTokens} are dropped from this path's requirements for that session.
     * A path whose tokens are all waived completes on risk signals alone.
     *
     * <p>Example: strong trust (GREEN + SLX ≥ 3) waives the PIN, so the caller reaches the
     * level with the account number only.
     *
     * @see com.yourco.ivr.domain.config.RiskWaiver
     */
    private List<RiskWaiver> riskWaivers;
}
