package com.yourco.ivr.service.brand;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.validator.ValidationResult;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LevelRuleValidator {
    static ValidationResult validate(Map<AuthLevel, LevelRule> levelRules) {
        for (Map.Entry<AuthLevel, LevelRule> entry : levelRules.entrySet()) {
            LevelRule rule = entry.getValue();
            if (rule == null || rule.getPaths() == null || rule.getPaths().isEmpty()) {
                return ValidationResult.error(
                        "Level " + entry.getKey() + " must have at least one token path");
            }
            for (int i = 0; i < rule.getPaths().size(); i++) {
                TokenPath path = rule.getPaths().get(i);
                if (path == null
                        || path.getRequiredTokens() == null
                        || path.getRequiredTokens().isEmpty()
                        || path.getRequiredTokens().stream().anyMatch(java.util.Objects::isNull)) {
                    return ValidationResult.error(
                            "Path "
                                    + i
                                    + " in level "
                                    + entry.getKey()
                                    + " must have required tokens");
                }
            }
        }

        // Monotonicity: each level above NONE must require at least one token that is not
        // required by any lower level. Otherwise a caller could reach a higher level with
        // zero new factors (e.g. escalate to a level whose token set is a subset of the
        // current level's) — a free privilege promotion.
        Set<TokenType> requiredByLower = new HashSet<>();
        List<AuthLevel> ordered = new ArrayList<>(levelRules.keySet());
        ordered.sort(Comparator.comparingInt(AuthLevel::getRank));
        for (AuthLevel level : ordered) {
            Set<TokenType> levelTokens = new HashSet<>();
            for (TokenPath path : levelRules.get(level).getPaths()) {
                levelTokens.addAll(path.getRequiredTokens());
            }
            if (level.getRank() > 0
                    && levelTokens.stream().noneMatch(t -> !requiredByLower.contains(t))) {
                return ValidationResult.error(
                        "Level "
                                + level
                                + " must require at least one token not already required by a lower level");
            }
            requiredByLower.addAll(levelTokens);
        }
        return ValidationResult.ok();
    }
}
