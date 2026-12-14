package com.yourco.ivr.domain.config;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * Declares a risk factor and its value domain.
 *
 * <p>Three factors are built in and always available ({@code TRUST_ID}, {@code SLX_SCORE},
 * {@code ANI_MATCH} — see {@link com.yourco.ivr.risk.BuiltInRiskFactor}). A brand can declare
 * additional factors in {@code risk.factors}; once declared they can be used in that brand's
 * conditions exactly like the built-ins. This is how new risk levels are added without a code
 * change.
 *
 * <p>Example JSON (inside {@code risk.factors}):
 * <pre>
 * {
 *   "code": "DEVICE_TRUST",
 *   "label": "Device Trust",
 *   "valueType": "ENUMERATED",
 *   "allowedValues": [ "LOW", "HIGH" ],
 *   "defaultValue": "LOW",
 *   "description": "Mobile device / browser reputation"
 * }
 * </pre>
 */
@Data
public class RiskFactorDefinition {
    /** Stable factor code referenced by conditions, e.g. {@code TRUST_ID}. Case-insensitive. */
    private String code;

    /** Human-readable name shown in the admin console and logs. */
    private String label;

    /** Value domain; determines comparison semantics and which operators are legal. */
    private RiskValueType valueType;

    /** Allowed tokens for {@link RiskValueType#ENUMERATED} factors; ignored for numeric factors. */
    private List<String> allowedValues;

    /** Optional inclusive lower bound for {@link RiskValueType#NUMERIC} factors. */
    private BigDecimal minValue;

    /** Optional inclusive upper bound for {@link RiskValueType#NUMERIC} factors. */
    private BigDecimal maxValue;

    /**
     * Value used when neither the caller's request nor the signal provider supplies this factor.
     * When null, the factor stays absent and every condition on it fails (fail-closed).
     */
    private String defaultValue;

    /** Free-text explanation of what the factor measures. */
    private String description;

    /**
     * True for the three platform-provided factors. Informational only — brand configs must not
     * set it (declaring a built-in code in {@code risk.factors} is rejected at validation).
     */
    private boolean builtIn;
}
