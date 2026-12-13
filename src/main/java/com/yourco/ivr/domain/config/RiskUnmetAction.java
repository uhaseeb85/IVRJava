package com.yourco.ivr.domain.config;

/**
 * What the engine does when a session's candidate auth level fails its
 * {@link LevelRule#getRiskRequirements()}.
 *
 * @see RiskPolicyConfig#getOnUnmetRequirement()
 */
public enum RiskUnmetAction {
    /**
     * Downgrade to the highest level (at or above the currently achieved level) whose risk
     * requirements pass. If no such level exists the session fails. Default.
     */
    CAP,

    /** Do not downgrade; send the caller to an agent at the requested level. */
    REDIRECT_TO_AGENT
}
