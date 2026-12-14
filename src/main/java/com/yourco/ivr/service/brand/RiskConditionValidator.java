package com.yourco.ivr.service.brand;

import com.yourco.ivr.domain.config.ConditionMatch;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.domain.config.RiskConditionGroup;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.domain.config.RiskValueType;
import com.yourco.ivr.risk.RiskFactorCatalog;
import com.yourco.ivr.validator.ValidationResult;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public final class RiskConditionValidator {

    /**
     * Validates a condition group recursively. Null or an empty {@code ALL} group means "no
     * restrictions"; an empty {@code ANY} group can never match and is rejected.
     */
    static ValidationResult validateRiskConditionGroup(
            String context,
            RiskConditionGroup group,
            Map<String, RiskFactorDefinition> definitions) {
        if (group == null) {
            return ValidationResult.ok();
        }
        if (group.isEmpty() && group.getMatch() == ConditionMatch.ANY) {
            return ValidationResult.error(
                    context + " (ANY) must define at least one condition or group");
        }
        ValidationResult conditions =
                validateRiskConditions(context, group.getConditions(), definitions);
        if (!conditions.isValid()) {
            return conditions;
        }
        if (group.getGroups() != null) {
            for (int i = 0; i < group.getGroups().size(); i++) {
                RiskConditionGroup child = group.getGroups().get(i);
                if (child == null) {
                    return ValidationResult.error(
                            context + ".groups[" + i + "] must not be null");
                }
                ValidationResult check =
                        validateRiskConditionGroup(
                                context + ".groups[" + i + "]", child, definitions);
                if (!check.isValid()) {
                    return check;
                }
            }
        }
        return ValidationResult.ok();
    }

    /** Validates a condition list against the factor catalog. Null/empty means no restrictions. */
    static ValidationResult validateRiskConditions(
            String context,
            List<RiskCondition> conditions,
            Map<String, RiskFactorDefinition> definitions) {
        if (conditions == null) {
            return ValidationResult.ok();
        }
        for (int i = 0; i < conditions.size(); i++) {
            RiskCondition condition = conditions.get(i);
            if (condition == null) {
                return ValidationResult.error(context + "[" + i + "] must not be null");
            }
            if (isBlank(condition.getFactor())) {
                return ValidationResult.error(context + "[" + i + "] must define a factor");
            }
            RiskFactorDefinition def =
                    definitions.get(RiskFactorCatalog.normalise(condition.getFactor()));
            if (def == null) {
                return ValidationResult.error(
                        context
                                + "["
                                + i
                                + "] references unknown risk factor '"
                                + condition.getFactor()
                                + "'; declare it in risk.factors or use a built-in "
                                + "(TRUST_ID, SLX_SCORE, ANI_MATCH)");
            }
            if (condition.getOperator() == null) {
                return ValidationResult.error(context + "[" + i + "] must define an operator");
            }
            if (condition.getOperator().isNumericOnly()
                    && def.getValueType() != RiskValueType.NUMERIC) {
                return ValidationResult.error(
                        context
                                + "["
                                + i
                                + "] uses operator "
                                + condition.getOperator()
                                + " which requires a NUMERIC factor, but '"
                                + def.getCode()
                                + "' is "
                                + def.getValueType());
            }
            if (condition.getOperator().isSingleValue()) {
                if (isBlank(condition.getValue())) {
                    return ValidationResult.error(
                            context
                                    + "["
                                    + i
                                    + "] ("
                                    + condition.getOperator()
                                    + ") must define a value");
                }
                ValidationResult valueCheck =
                        validateRiskValue(def, condition.getValue(), context + "[" + i + "]");
                if (!valueCheck.isValid()) {
                    return valueCheck;
                }
            } else {
                if (condition.getValues() == null || condition.getValues().isEmpty()) {
                    return ValidationResult.error(
                            context
                                    + "["
                                    + i
                                    + "] ("
                                    + condition.getOperator()
                                    + ") must define a non-empty values list");
                }
                for (String value : condition.getValues()) {
                    ValidationResult valueCheck =
                            validateRiskValue(def, value, context + "[" + i + "]");
                    if (!valueCheck.isValid()) {
                        return valueCheck;
                    }
                }
            }
        }
        return ValidationResult.ok();
    }

    /** Checks a value against a factor's domain (allowed values or numeric range). */
    static ValidationResult validateRiskValue(
            RiskFactorDefinition def, String value, String context) {
        if (isBlank(value)) {
            return ValidationResult.error(context + " requires a non-empty value");
        }
        String trimmed = value.trim();
        if (def.getValueType() == RiskValueType.NUMERIC) {
            BigDecimal number;
            try {
                number = new BigDecimal(trimmed);
            } catch (NumberFormatException e) {
                return ValidationResult.error(
                        context
                                + " value '"
                                + value
                                + "' is not a number (factor '"
                                + def.getCode()
                                + "' is NUMERIC)");
            }
            if (def.getMinValue() != null && number.compareTo(def.getMinValue()) < 0) {
                return ValidationResult.error(
                        context
                                + " value "
                                + value
                                + " is below the minimum "
                                + def.getMinValue().toPlainString()
                                + " for factor '"
                                + def.getCode()
                                + "'");
            }
            if (def.getMaxValue() != null && number.compareTo(def.getMaxValue()) > 0) {
                return ValidationResult.error(
                        context
                                + " value "
                                + value
                                + " is above the maximum "
                                + def.getMaxValue().toPlainString()
                                + " for factor '"
                                + def.getCode()
                                + "'");
            }
            return ValidationResult.ok();
        }
        if (def.getAllowedValues() != null && !def.getAllowedValues().isEmpty()) {
            for (String allowed : def.getAllowedValues()) {
                if (allowed != null && allowed.equalsIgnoreCase(trimmed)) {
                    return ValidationResult.ok();
                }
            }
            return ValidationResult.error(
                    context
                            + " value '"
                            + value
                            + "' is not allowed for factor '"
                            + def.getCode()
                            + "'; allowed: "
                            + def.getAllowedValues());
        }
        return ValidationResult.ok();
    }

    static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
