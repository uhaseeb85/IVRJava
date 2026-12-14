package com.yourco.ivr.risk;

import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.domain.config.RiskSignalDefinition;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.validator.ValidationResult;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Validates configured risk inputs and evaluates them independently of credential collection. */
public final class RiskSignals {

    private RiskSignals() {}

    public static ValidationResult validate(BrandAuthConfig config) {
        List<RiskSignalDefinition> definitions = config.getRiskSignals();
        Map<String, RiskSignalDefinition> lookup = new LinkedHashMap<>();
        if (definitions != null) {
            for (RiskSignalDefinition definition : definitions) {
                if (definition == null || definition.getCode() == null
                        || !definition.getCode().matches("[A-Z][A-Z0-9_]{0,39}")) {
                    return ValidationResult.error("Use a risk signal ID like TRUST_ID (up to 40 characters).");
                }
                String code = definition.getCode();
                if (lookup.putIfAbsent(code, definition) != null) {
                    return ValidationResult.error("Duplicate risk signal " + code);
                }
                if (definition.getType() == RiskSignalDefinition.Type.ENUM) {
                    List<String> values = definition.getAllowedValues();
                    if (values == null || values.isEmpty() || new HashSet<>(values).size() != values.size()
                            || values.stream().anyMatch(value -> value == null || !value.matches("[A-Za-z0-9_-]{1,40}"))) {
                        return ValidationResult.error(code + " needs distinct allowed values like RED and GREEN.");
                    }
                } else if (definition.getType() == RiskSignalDefinition.Type.NUMBER) {
                    if (definition.getMin() == null || definition.getMax() == null
                            || definition.getMin().compareTo(definition.getMax()) > 0) {
                        return ValidationResult.error(code + " needs a numeric minimum and maximum in order.");
                    }
                } else {
                    return ValidationResult.error(code + " needs a risk signal type.");
                }
            }
        }
        if (config.getLevelRules() == null) return ValidationResult.ok();
        for (LevelRule rule : config.getLevelRules().values()) {
            for (TokenPath path : rule.getPaths()) {
                if (path.getRiskConditions() == null) continue;
                for (RiskCondition condition : path.getRiskConditions()) {
                    RiskSignalDefinition signal = condition == null ? null : lookup.get(condition.getSignal());
                    if (!validCondition(signal, condition)) {
                        return ValidationResult.error("Path " + (path.getPathIndex() + 1)
                            + " has an invalid risk check. Choose a defined signal and valid comparison value.");
                    }
                }
            }
        }
        return ValidationResult.ok();
    }

    public static Map<String, String> validateInput(BrandAuthConfig config, Map<String, String> values) {
        if (values == null || values.isEmpty()) return Collections.emptyMap();
        Map<String, String> accepted = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            RiskSignalDefinition signal = find(config, entry.getKey());
            if (signal == null) throw new IllegalArgumentException("Risk input contains an undefined signal.");
            if (!validValue(signal, entry.getValue())) {
                throw new IllegalArgumentException("Risk input is invalid for " + signal.getCode() + ".");
            }
            accepted.put(signal.getCode(), entry.getValue());
        }
        return accepted;
    }

    public static boolean eligible(BrandAuthConfig config, TokenPath path, Map<String, String> values) {
        if (path.getRiskConditions() == null) return true;
        for (RiskCondition condition : path.getRiskConditions()) {
            if (!matches(config, condition, values)) return false;
        }
        return true;
    }

    /** Uses the same comparisons for a call and a simulation. A missing value never matches. */
    public static boolean matches(BrandAuthConfig config, RiskCondition condition, Map<String, String> values) {
        if (condition == null) return false;
        RiskSignalDefinition signal = find(config, condition.getSignal());
        String actual = values.get(condition.getSignal());
        if (!validCondition(signal, condition) || !validValue(signal, actual)) return false;
        if (signal.getType() == RiskSignalDefinition.Type.ENUM) {
            return actual.equals(condition.getValue());
        }
        int order = new BigDecimal(actual).compareTo(new BigDecimal(condition.getValue()));
        switch (condition.getOperator()) {
            case EQUALS: return order == 0;
            case AT_LEAST: return order >= 0;
            case AT_MOST: return order <= 0;
            default: return false;
        }
    }

    private static RiskSignalDefinition find(BrandAuthConfig config, String code) {
        if (config.getRiskSignals() == null) return null;
        return config.getRiskSignals().stream()
            .filter(Objects::nonNull)
            .filter(signal -> Objects.equals(signal.getCode(), code))
            .findFirst().orElse(null);
    }

    private static boolean validCondition(RiskSignalDefinition signal, RiskCondition condition) {
        return signal != null && condition != null && condition.getOperator() != null
            && (signal.getType() == RiskSignalDefinition.Type.NUMBER
                || condition.getOperator() == RiskCondition.Operator.EQUALS)
            && validValue(signal, condition.getValue());
    }

    private static boolean validValue(RiskSignalDefinition signal, String value) {
        if (value == null || value.length() > 40) return false;
        if (signal.getType() == RiskSignalDefinition.Type.ENUM) {
            return signal.getAllowedValues() != null && signal.getAllowedValues().contains(value);
        }
        if (signal.getType() != RiskSignalDefinition.Type.NUMBER
                || signal.getMin() == null || signal.getMax() == null) return false;
        try {
            BigDecimal number = new BigDecimal(value);
            return number.compareTo(signal.getMin()) >= 0 && number.compareTo(signal.getMax()) <= 0;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }
}
