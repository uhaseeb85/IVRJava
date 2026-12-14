package com.yourco.ivr.service.brand;

import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelDeterminationConfig;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.risk.RiskFactorCatalog;
import com.yourco.ivr.validator.ValidationResult;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class BrandConfigValidator {
    private final RiskPolicyValidator riskPolicy;

    public BrandConfigValidator(RiskFactorCatalog catalog) {
        riskPolicy = new RiskPolicyValidator(catalog);
    }

    /** Preserve first-error order for API clients and imported configurations. */
    public ValidationResult validate(BrandAuthConfig config) {
        if (config.getBrandId() == null || config.getBrandId().trim().isEmpty()) {
            return ValidationResult.error("Brand ID is required").inSection("brand");
        }
        boolean hasLevelRules = config.getLevelRules() != null && !config.getLevelRules().isEmpty();
        // Identification-only brands resolve to a party and stop; they need no level rules.
        if (!config.isIdentificationOnly() && !hasLevelRules) {
            return ValidationResult.error("At least one level rule is required")
                    .inSection("levels");
        }
        if (hasLevelRules) {
            ValidationResult levelCheck = LevelRuleValidator.validate(config.getLevelRules());
            if (!levelCheck.isValid()) {
                return levelCheck.inSection("levels");
            }
        }
        if (config.getLevelDetermination() != null) {
            ValidationResult detCheck = LevelSelectionValidator.validate(config);
            if (!detCheck.isValid()) {
                return detCheck.inSection("rules");
            }
        }
        ValidationResult riskCheck = riskPolicy.validate(config);
        if (!riskCheck.isValid()) {
            return riskCheck.inSection("risk");
        }
        return validatePolicyIds(config).inSection("identifiers");
    }

    private ValidationResult validatePolicyIds(BrandAuthConfig config) {
        List<String> ids = new ArrayList<>();
        LevelDeterminationConfig determination = config.getLevelDetermination();
        if (determination != null && determination.getRules() != null) {
            determination.getRules().forEach(rule -> ids.add(rule.getRuleId()));
        }
        if (config.getLevelRules() != null) {
            for (LevelRule level : config.getLevelRules().values()) {
                for (TokenPath path : level.getPaths()) {
                    ids.add(path.getPathId());
                    if (path.getRiskWaivers() != null) {
                        path.getRiskWaivers().forEach(waiver -> ids.add(waiver.getWaiverId()));
                    }
                }
            }
        }
        Set<String> seen = new HashSet<>();
        for (String id : ids) {
            if (id == null) {
                continue;
            }
            if (id.isEmpty() || !id.equals(id.trim())) {
                return ValidationResult.error(
                        "Policy IDs must be non-blank and have no surrounding whitespace");
            }
            if (!seen.add(id)) {
                return ValidationResult.error("Duplicate policy ID '" + id + "'");
            }
        }
        return ValidationResult.ok();
    }
}
