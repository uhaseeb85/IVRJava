package com.yourco.ivr.service.brand;

import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.domain.config.RiskWaiver;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.validator.ValidationResult;
import java.util.List;
import java.util.Map;

public final class RiskWaiverValidator {
    /** Validates a path's compensating waivers: tokens must be required by the path. */
    static ValidationResult validate(
            String context, TokenPath path, Map<String, RiskFactorDefinition> definitions) {
        if (path == null || path.getRiskWaivers() == null) {
            return ValidationResult.ok();
        }
        for (int j = 0; j < path.getRiskWaivers().size(); j++) {
            RiskWaiver waiver = path.getRiskWaivers().get(j);
            if (waiver == null) {
                return ValidationResult.error(context + " riskWaivers[" + j + "] must not be null");
            }
            if (waiver.getWaivedTokens() == null || waiver.getWaivedTokens().isEmpty()) {
                return ValidationResult.error(
                        context
                                + " riskWaivers["
                                + j
                                + "] must list at least one waivedTokens entry");
            }
            List<TokenType> required =
                    path.getRequiredTokens() != null
                            ? path.getRequiredTokens()
                            : java.util.Collections.emptyList();
            for (TokenType token : waiver.getWaivedTokens()) {
                if (token == null || !required.contains(token)) {
                    return ValidationResult.error(
                            context
                                    + " riskWaivers["
                                    + j
                                    + "] waives "
                                    + token
                                    + " which is not a required token of the path "
                                    + required);
                }
            }
            ValidationResult whenCheck =
                    RiskConditionValidator.validateRiskConditionGroup(
                            context + " riskWaivers[" + j + "].when",
                            waiver.getWhen(),
                            definitions);
            if (!whenCheck.isValid()) {
                return whenCheck;
            }
        }
        return ValidationResult.ok();
    }
}
