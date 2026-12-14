package com.yourco.ivr.service.brand;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelCondition;
import com.yourco.ivr.domain.config.LevelConditionType;
import com.yourco.ivr.domain.config.LevelDeterminationConfig;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.LevelSelectionRule;
import com.yourco.ivr.validator.ValidationResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class LevelSelectionValidator {

    /**
     * Validates the {@code levelDetermination} section: it must define a default level; every
     * selected level (rule levels and default) must exist in the brand's {@code levelRules} so the
     * engine can resolve token paths for it; every condition must declare a supported type, and
     * {@code PARTY_ATTRIBUTE} conditions must declare both a key and a value (a missing value would
     * silently match every party lacking the attribute). Null entries are rejected so a malformed
     * rule list fails at config time instead of NPEing the engine.
     */
    static ValidationResult validate(BrandAuthConfig config) {
        LevelDeterminationConfig det = config.getLevelDetermination();
        Map<AuthLevel, LevelRule> levelRules = config.getLevelRules();

        if (det.getDefaultLevel() == null) {
            return ValidationResult.error(
                    "levelDetermination must define a defaultLevel (used when no rule matches)");
        }

        if (det.getRules() != null) {
            for (int i = 0; i < det.getRules().size(); i++) {
                LevelSelectionRule rule = det.getRules().get(i);
                if (rule == null) {
                    return ValidationResult.error(
                            "levelDetermination rule " + i + " must not be null");
                }
                if (rule.getLevel() == null) {
                    return ValidationResult.error(
                            "levelDetermination rule " + i + " must define a level");
                }
                if (levelRules == null || !levelRules.containsKey(rule.getLevel())) {
                    return ValidationResult.error(
                            "levelDetermination rule "
                                    + i
                                    + " selects level "
                                    + rule.getLevel()
                                    + " which is not defined in levelRules");
                }
                List<LevelCondition> conditions = new ArrayList<>();
                if (rule.getConditions() != null) conditions.addAll(rule.getConditions());
                if (rule.getAlternatives() != null && !rule.getAlternatives().isEmpty()) {
                    if (conditions.isEmpty()
                            && (rule.getRiskConditions() == null
                                    || rule.getRiskConditions().isEmpty())) {
                        return ValidationResult.error(
                                "Rule " + (i + 1) + " needs a condition in its first group");
                    }
                    for (LevelSelectionRule.ConditionGroup group : rule.getAlternatives()) {
                        if (group == null
                                || ((group.getConditions() == null
                                                || group.getConditions().isEmpty())
                                        && (group.getRiskConditions() == null
                                                || group.getRiskConditions().isEmpty()))) {
                            return ValidationResult.error(
                                    "Rule " + (i + 1) + " has an empty alternative group");
                        }
                        if (group.getConditions() != null) conditions.addAll(group.getConditions());
                    }
                }
                if (!conditions.isEmpty()) {
                    for (int j = 0; j < conditions.size(); j++) {
                        LevelCondition cond = conditions.get(j);
                        if (cond == null) {
                            return ValidationResult.error(
                                    "levelDetermination rule "
                                            + i
                                            + " condition "
                                            + j
                                            + " must not be null");
                        }
                        if (cond.getType() == null) {
                            return ValidationResult.error(
                                    "levelDetermination rule "
                                            + i
                                            + " condition "
                                            + j
                                            + " must define a type");
                        }
                        if (cond.getType() == LevelConditionType.PARTY_ATTRIBUTE
                                && (cond.getKey() == null
                                        || cond.getKey().trim().isEmpty()
                                        || cond.getValue() == null
                                        || cond.getValue().trim().isEmpty())) {
                            return ValidationResult.error(
                                    "levelDetermination rule "
                                            + i
                                            + " condition "
                                            + j
                                            + " (PARTY_ATTRIBUTE) must define both a key and a value");
                        }
                    }
                }
            }
        }

        if (levelRules == null || !levelRules.containsKey(det.getDefaultLevel())) {
            return ValidationResult.error(
                    "levelDetermination defaultLevel "
                            + det.getDefaultLevel()
                            + " is not defined in levelRules");
        }
        return ValidationResult.ok();
    }
}
