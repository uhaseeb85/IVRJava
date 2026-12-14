package com.yourco.ivr.service.brand;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.LevelSelectionRule;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.domain.config.RiskValueType;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.risk.BuiltInRiskFactor;
import com.yourco.ivr.risk.RiskFactorCatalog;
import com.yourco.ivr.validator.ValidationResult;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class RiskPolicyValidator {
    private final RiskFactorCatalog riskFactorCatalog;

    RiskPolicyValidator(RiskFactorCatalog riskFactorCatalog) {
        this.riskFactorCatalog = riskFactorCatalog;
    }

    // ── Risk policy validation ───────────────────────────────────────────────

    /**
     * Validates everything risk-related in a brand config:
     *
     * <ul>
     *   <li>declared custom factors (non-blank/unique codes, no built-in collisions, coherent value
     *       domains and defaults);
     *   <li>{@code levelRules[*].riskRequirements} conditions;
     *   <li>{@code levelRules[*].paths[*].riskWaivers} — waived tokens must belong to the path,
     *       conditions must be valid;
     *   <li>{@code levelDetermination.rules[*].riskConditions}.
     * </ul>
     *
     * Built-in factors ({@code TRUST_ID}, {@code SLX_SCORE}, {@code ANI_MATCH}) are always
     * available, so a brand can gate levels on risk without declaring anything.
     */
    ValidationResult validate(BrandAuthConfig config) {
        ValidationResult factorsCheck = validateRiskFactorDefinitions(config);
        if (!factorsCheck.isValid()) {
            return factorsCheck;
        }

        Map<String, RiskFactorDefinition> definitions = new HashMap<>();
        for (RiskFactorDefinition def : riskFactorCatalog.forBrand(config)) {
            definitions.put(RiskFactorCatalog.normalise(def.getCode()), def);
        }

        if (config.getLevelRules() != null) {
            for (Map.Entry<AuthLevel, LevelRule> entry : config.getLevelRules().entrySet()) {
                LevelRule rule = entry.getValue();
                if (rule == null) {
                    continue;
                }
                ValidationResult reqCheck =
                        RiskConditionValidator.validateRiskConditionGroup(
                                "level " + entry.getKey() + " riskRequirements",
                                rule.getRiskRequirements(),
                                definitions);
                if (!reqCheck.isValid()) {
                    return reqCheck;
                }
                if (rule.getPaths() != null) {
                    for (int i = 0; i < rule.getPaths().size(); i++) {
                        TokenPath path = rule.getPaths().get(i);
                        ValidationResult conditionCheck =
                                RiskConditionValidator.validateRiskConditionGroup(
                                        "level "
                                                + entry.getKey()
                                                + " path "
                                                + i
                                                + " riskConditions",
                                        path != null ? path.getRiskConditions() : null,
                                        definitions);
                        if (!conditionCheck.isValid()) {
                            return conditionCheck;
                        }
                        ValidationResult waiverCheck =
                                RiskWaiverValidator.validate(
                                        "level " + entry.getKey() + " path " + i,
                                        path,
                                        definitions);
                        if (!waiverCheck.isValid()) {
                            return waiverCheck;
                        }
                    }
                }
            }
        }

        if (config.getLevelDetermination() != null
                && config.getLevelDetermination().getRules() != null) {
            List<LevelSelectionRule> rules = config.getLevelDetermination().getRules();
            for (int i = 0; i < rules.size(); i++) {
                LevelSelectionRule rule = rules.get(i);
                if (rule == null) {
                    continue;
                }
                ValidationResult check =
                        RiskConditionValidator.validateRiskConditions(
                                "levelDetermination rule " + i + " riskConditions",
                                rule.getRiskConditions(),
                                definitions);
                if (!check.isValid()) {
                    return check;
                }
                if (rule.getAlternatives() != null) {
                    for (LevelSelectionRule.ConditionGroup group : rule.getAlternatives()) {
                        check =
                                RiskConditionValidator.validateRiskConditions(
                                        "Rule " + (i + 1) + " alternative",
                                        group.getRiskConditions(),
                                        definitions);
                        if (!check.isValid()) return check;
                    }
                }
            }
        }
        return ValidationResult.ok();
    }

    /** Validates the brand's custom factor declarations against the built-in catalog. */
    private ValidationResult validateRiskFactorDefinitions(BrandAuthConfig config) {
        if (config.getRisk() == null || config.getRisk().getFactors() == null) {
            return ValidationResult.ok();
        }
        Set<String> builtInCodes = new HashSet<>();
        for (BuiltInRiskFactor factor : BuiltInRiskFactor.values()) {
            builtInCodes.add(RiskFactorCatalog.normalise(factor.code()));
        }

        List<RiskFactorDefinition> factors = config.getRisk().getFactors();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < factors.size(); i++) {
            RiskFactorDefinition def = factors.get(i);
            if (def == null) {
                return ValidationResult.error("risk.factors[" + i + "] must not be null");
            }
            if (RiskConditionValidator.isBlank(def.getCode())) {
                return ValidationResult.error("risk.factors[" + i + "] must define a code");
            }
            String code = RiskFactorCatalog.normalise(def.getCode());
            if (builtInCodes.contains(code)) {
                return ValidationResult.error(
                        "risk factor '"
                                + def.getCode()
                                + "' is built in and cannot be redefined; pick a different code");
            }
            if (!seen.add(code)) {
                return ValidationResult.error("Duplicate risk factor code '" + def.getCode() + "'");
            }
            if (def.getValueType() == null) {
                return ValidationResult.error(
                        "risk factor '"
                                + def.getCode()
                                + "' must define a valueType (ENUMERATED or NUMERIC)");
            }
            if (def.getValueType() == RiskValueType.ENUMERATED) {
                if (def.getAllowedValues() == null || def.getAllowedValues().isEmpty()) {
                    return ValidationResult.error(
                            "ENUMERATED risk factor '"
                                    + def.getCode()
                                    + "' must declare allowedValues");
                }
                for (String allowed : def.getAllowedValues()) {
                    if (RiskConditionValidator.isBlank(allowed)) {
                        return ValidationResult.error(
                                "risk factor '"
                                        + def.getCode()
                                        + "' has a blank entry in allowedValues");
                    }
                }
            } else if (def.getMinValue() != null
                    && def.getMaxValue() != null
                    && def.getMinValue().compareTo(def.getMaxValue()) > 0) {
                return ValidationResult.error(
                        "risk factor '" + def.getCode() + "' has minValue greater than maxValue");
            }
            if (def.getDefaultValue() != null) {
                ValidationResult defaultCheck =
                        RiskConditionValidator.validateRiskValue(
                                def,
                                def.getDefaultValue(),
                                "Default value for risk factor '" + def.getCode() + "'");
                if (!defaultCheck.isValid()) {
                    return defaultCheck;
                }
            }
        }
        return ValidationResult.ok();
    }
}
