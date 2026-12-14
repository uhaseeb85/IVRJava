package com.yourco.ivr.risk;

import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.domain.config.RiskValueType;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The risk factors the platform understands out of the box.
 *
 * <p>Every brand — even one with no {@code risk} section — can reference these codes in
 * level requirements, waivers, and level-determination rules. Brands add their own factors
 * (e.g. device reputation) by declaring them in {@code risk.factors}; no code change is needed.
 *
 * <p>Built-ins:
 * <ul>
 *   <li>{@link #TRUST_ID} — enumerated {@code RED}/{@code GREEN}. Defaults to {@code RED} when
 *       unknown, so a missing trust signal can never unlock a level.</li>
 *   <li>{@link #SLX_SCORE} — numeric {@code -5..+5}. Defaults to {@code 0}.</li>
 *   <li>{@link #ANI_MATCH} — enumerated {@code MATCH}/{@code PARTIAL}/{@code NO_MATCH}.
 *       Derived from the party lookup (primary ANI = MATCH, secondary = PARTIAL). No default:
 *       when the ANI was never resolved the signal stays absent and conditions on it fail.</li>
 * </ul>
 */
public enum BuiltInRiskFactor {

    TRUST_ID("TRUST_ID", "Trust ID", RiskValueType.ENUMERATED,
        Arrays.asList("RED", "GREEN"), null, null, "RED",
        "Caller trust classification from the trust/identity platform"),

    SLX_SCORE("SLX_SCORE", "SLX Score", RiskValueType.NUMERIC,
        null, new BigDecimal("-5"), new BigDecimal("5"), "0",
        "Caller risk score; +5 is lowest risk, -5 is highest risk"),

    ANI_MATCH("ANI_MATCH", "ANI Match", RiskValueType.ENUMERATED,
        Arrays.asList("MATCH", "PARTIAL", "NO_MATCH"), null, null, null,
        "How well the calling number matches the account on file");

    /** Value of {@link #TRUST_ID} for an untrusted caller. */
    public static final String TRUST_RED = "RED";
    /** Value of {@link #TRUST_ID} for a trusted caller. */
    public static final String TRUST_GREEN = "GREEN";
    /** Value of {@link #ANI_MATCH} when the ANI is the account's primary number. */
    public static final String ANI_MATCH_MATCH = "MATCH";
    /** Value of {@link #ANI_MATCH} when the ANI belongs to the account but is not primary. */
    public static final String ANI_MATCH_PARTIAL = "PARTIAL";

    private final String code;
    private final String label;
    private final RiskValueType valueType;
    private final List<String> allowedValues;
    private final BigDecimal minValue;
    private final BigDecimal maxValue;
    private final String defaultValue;
    private final String description;

    BuiltInRiskFactor(String code, String label, RiskValueType valueType, List<String> allowedValues,
                      BigDecimal minValue, BigDecimal maxValue, String defaultValue, String description) {
        this.code = code;
        this.label = label;
        this.valueType = valueType;
        this.allowedValues = allowedValues != null ? allowedValues : Collections.emptyList();
        this.minValue = minValue;
        this.maxValue = maxValue;
        this.defaultValue = defaultValue;
        this.description = description;
    }

    public String code() {
        return code;
    }

    /** Materialises this built-in as a {@link RiskFactorDefinition} (with {@code builtIn = true}). */
    public RiskFactorDefinition toDefinition() {
        RiskFactorDefinition def = new RiskFactorDefinition();
        def.setCode(code);
        def.setLabel(label);
        def.setValueType(valueType);
        def.setAllowedValues(allowedValues);
        def.setMinValue(minValue);
        def.setMaxValue(maxValue);
        def.setDefaultValue(defaultValue);
        def.setDescription(description);
        def.setBuiltIn(true);
        return def;
    }
}
