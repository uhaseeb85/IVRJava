package com.yourco.ivr.domain.config;

import lombok.Data;

import java.util.List;

/**
 * Brand-level risk policy: how to react when a level's risk requirements are unmet, plus any
 * brand-specific risk factors beyond the built-in {@code TRUST_ID} / {@code SLX_SCORE} /
 * {@code ANI_MATCH} set.
 *
 * <p>Risk requirements themselves live on {@link LevelRule#getRiskRequirements()} and
 * compensating waivers on {@link TokenPath#getRiskWaivers()}, so a brand can gate each level
 * differently.
 *
 * <p>Example JSON:
 * <pre>
 * "risk": {
 *   "onUnmetRequirement": "CAP",
 *   "factors": [
 *     { "code": "DEVICE_TRUST", "label": "Device Trust", "valueType": "ENUMERATED",
 *       "allowedValues": [ "LOW", "HIGH" ], "defaultValue": "LOW" }
 *   ]
 * }
 * </pre>
 */
@Data
public class RiskPolicyConfig {
    /** Reaction when a level's risk requirements are unmet. Null means {@link RiskUnmetAction#CAP}. */
    private RiskUnmetAction onUnmetRequirement;

    /** Brand-declared factors in addition to the always-available built-in factors. */
    private List<RiskFactorDefinition> factors;
}
