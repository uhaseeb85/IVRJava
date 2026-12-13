package com.yourco.ivr.risk;

import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves the set of risk factors usable by a brand: the built-in factors plus whatever the
 * brand declared in {@code risk.factors}.
 *
 * <p>Factor codes are matched case-insensitively. Built-in definitions always win over a
 * colliding brand declaration; {@link com.yourco.ivr.service.BrandService} rejects such configs
 * at save time, so the fallback only protects runtime against hand-edited files.
 */
@Service
public class RiskFactorCatalog {

    /** All built-in factors, in declaration order. */
    public List<RiskFactorDefinition> builtIns() {
        List<RiskFactorDefinition> defs = new ArrayList<>();
        for (BuiltInRiskFactor factor : BuiltInRiskFactor.values()) {
            defs.add(factor.toDefinition());
        }
        return defs;
    }

    /** Built-ins followed by the brand's declared factors (deduplicated, built-ins first). */
    public List<RiskFactorDefinition> forBrand(BrandAuthConfig config) {
        return new ArrayList<>(indexForBrand(config).values());
    }

    /**
     * Finds a factor definition by code (case-insensitive), or {@code null} when the brand
     * neither uses a built-in with that code nor declares it.
     */
    public RiskFactorDefinition find(BrandAuthConfig config, String code) {
        if (code == null) {
            return null;
        }
        return indexForBrand(config).get(normalise(code));
    }

    /** Normalises a factor code for comparison. */
    public static String normalise(String code) {
        return code == null ? null : code.trim().toUpperCase();
    }

    private Map<String, RiskFactorDefinition> indexForBrand(BrandAuthConfig config) {
        Map<String, RiskFactorDefinition> index = new LinkedHashMap<>();
        for (BuiltInRiskFactor factor : BuiltInRiskFactor.values()) {
            index.put(normalise(factor.code()), factor.toDefinition());
        }
        if (config != null && config.getRisk() != null && config.getRisk().getFactors() != null) {
            for (RiskFactorDefinition def : config.getRisk().getFactors()) {
                if (def == null || def.getCode() == null || def.getCode().trim().isEmpty()) {
                    continue;
                }
                String key = normalise(def.getCode());
                if (!index.containsKey(key)) {
                    index.put(key, def);
                }
            }
        }
        return index.isEmpty() ? Collections.emptyMap() : index;
    }
}
