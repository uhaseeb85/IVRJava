package com.yourco.ivr.risk;

import com.yourco.ivr.domain.IvrSession;
import com.yourco.ivr.domain.RiskProfile;
import com.yourco.ivr.domain.RiskSignalSource;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.domain.config.RiskValueType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a session's {@link RiskProfile} once the caller's party is known.
 *
 * <p>Precedence (highest first):
 * <ol>
 *   <li>Explicit {@code riskSignals} on the start/transfer request — lets the IVR platform pass
 *       risk context it already computed, and lets operators simulate scenarios.</li>
 *   <li>Signals returned by the configured {@link RiskSignalProvider}s (trust platform, stub).</li>
 *   <li>The factor's configured {@code default} — {@code TRUST_ID} defaults to {@code RED},
 *       {@code SLX_SCORE} to {@code 0}; other factors may have no default and stay absent.</li>
 * </ol>
 *
 * <p>An unknown factor code or a value outside the factor's domain is rejected with
 * {@link IllegalArgumentException} (mapped to HTTP 400) so bad risk input never silently
 * changes a policy decision. A provider failure is logged and skipped — the profile then falls
 * back to defaults, which fail closed.
 */
@Service
public class RiskProfileService {

    private static final Logger log = LoggerFactory.getLogger(RiskProfileService.class);

    private final RiskFactorCatalog catalog;
    private final List<RiskSignalProvider> providers;

    public RiskProfileService(RiskFactorCatalog catalog, List<RiskSignalProvider> providers) {
        this.catalog = catalog;
        this.providers = providers;
    }

    /**
     * Resolves the profile for {@code session}.
     *
     * @param requestSignals optional caller-supplied overrides (may be {@code null})
     * @throws IllegalArgumentException if a supplied factor is unknown or its value is invalid
     */
    public RiskProfile resolve(BrandAuthConfig config, IvrSession session,
                               Map<String, String> requestSignals) {
        Map<String, RiskFactorDefinition> definitions = definitions(config);
        RiskProfile profile = new RiskProfile();

        applyProviderSignals(profile, definitions, config, session);
        applyRequestSignals(profile, definitions, config, requestSignals);
        applyDefaults(profile, definitions);
        return profile;
    }

    /**
     * Validates request-supplied signals and returns a profile containing only those values,
     * tagged {@link RiskSignalSource#REQUEST}. Used at session creation so the signals survive
     * a multi-round disambiguation and can be completed once the party is known.
     *
     * @throws IllegalArgumentException if a supplied factor is unknown or its value is invalid
     */
    public RiskProfile requestSignalsOnly(BrandAuthConfig config, Map<String, String> requestSignals) {
        RiskProfile profile = new RiskProfile();
        applyRequestSignals(profile, definitions(config), config, requestSignals);
        return profile;
    }

    /** Resolves synthetic inputs and configured defaults without querying signal providers. */
    public RiskProfile resolveForScenario(BrandAuthConfig config, Map<String, String> signals) {
        Map<String, RiskFactorDefinition> definitions = definitions(config);
        RiskProfile profile = new RiskProfile();
        applyRequestSignals(profile, definitions, config, signals);
        applyDefaults(profile, definitions);
        return profile;
    }

    /** Returns the request-sourced entries of a profile (empty when none / when null). */
    public Map<String, String> requestValues(RiskProfile profile) {
        Map<String, String> values = new LinkedHashMap<>();
        if (profile == null || profile.getValues() == null) {
            return values;
        }
        for (Map.Entry<String, String> entry : profile.getValues().entrySet()) {
            if (profile.source(entry.getKey()) == RiskSignalSource.REQUEST) {
                values.put(entry.getKey(), entry.getValue());
            }
        }
        return values;
    }

    /** Index of factor definitions keyed by normalised code. */
    private Map<String, RiskFactorDefinition> definitions(BrandAuthConfig config) {
        Map<String, RiskFactorDefinition> index = new LinkedHashMap<>();
        for (RiskFactorDefinition def : catalog.forBrand(config)) {
            if (def != null && def.getCode() != null) {
                index.put(RiskFactorCatalog.normalise(def.getCode()), def);
            }
        }
        return index;
    }

    private void applyProviderSignals(RiskProfile profile,
                                      Map<String, RiskFactorDefinition> definitions,
                                      BrandAuthConfig config,
                                      IvrSession session) {
        RiskSignalContext context = new RiskSignalContext(
            session.getCallerId(), session.getBrandId(), session.getMatchedParty());
        for (RiskSignalProvider provider : providers) {
            Map<String, String> signals;
            try {
                signals = provider.lookup(context);
            } catch (RuntimeException e) {
                log.warn("Risk signal provider {} failed for caller {} — continuing without it",
                    provider.getClass().getSimpleName(), session.getCallerId(), e);
                continue;
            }
            if (signals == null) {
                continue;
            }
            for (Map.Entry<String, String> entry : signals.entrySet()) {
                RiskFactorDefinition def = definitions.get(RiskFactorCatalog.normalise(entry.getKey()));
                if (def == null) {
                    log.debug("Ignoring risk signal {} from {} — not declared for brand {}",
                        entry.getKey(), provider.getClass().getSimpleName(), config.getBrandId());
                    continue;
                }
                try {
                    profile.put(RiskFactorCatalog.normalise(def.getCode()),
                        canonicalValue(def, entry.getValue()), RiskSignalSource.PROVIDER);
                } catch (IllegalArgumentException e) {
                    log.warn("Ignoring invalid risk signal {} from {}: {}",
                        entry.getKey(), provider.getClass().getSimpleName(), e.getMessage());
                }
            }
        }
    }

    private void applyRequestSignals(RiskProfile profile,
                                     Map<String, RiskFactorDefinition> definitions,
                                     BrandAuthConfig config,
                                     Map<String, String> requestSignals) {
        if (requestSignals == null) {
            return;
        }
        for (Map.Entry<String, String> entry : requestSignals.entrySet()) {
            String code = entry.getKey();
            if (code == null || code.trim().isEmpty()) {
                throw new IllegalArgumentException("riskSignals contains a blank factor code");
            }
            RiskFactorDefinition def = definitions.get(RiskFactorCatalog.normalise(code));
            if (def == null) {
                throw new IllegalArgumentException("Unknown risk factor '" + code + "' for brand "
                    + config.getBrandId() + ". Declared factors: " + definitions.keySet());
            }
            profile.put(RiskFactorCatalog.normalise(def.getCode()),
                canonicalValue(def, entry.getValue()), RiskSignalSource.REQUEST);
        }
    }

    private void applyDefaults(RiskProfile profile, Map<String, RiskFactorDefinition> definitions) {
        for (Map.Entry<String, RiskFactorDefinition> entry : definitions.entrySet()) {
            RiskFactorDefinition def = entry.getValue();
            if (profile.contains(entry.getKey()) || def.getDefaultValue() == null) {
                continue;
            }
            try {
                profile.put(entry.getKey(), canonicalValue(def, def.getDefaultValue()),
                    RiskSignalSource.DEFAULT);
            } catch (IllegalArgumentException e) {
                log.warn("Invalid default for risk factor {}: {}", def.getCode(), e.getMessage());
            }
        }
    }

    /**
     * Validates {@code raw} against the factor's domain and returns the canonical value
     * (configured casing for enumerated factors, plain decimal for numeric ones).
     *
     * @throws IllegalArgumentException if the value is missing, out of domain, or unparseable
     */
    static String canonicalValue(RiskFactorDefinition def, String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException(
                "Risk factor " + def.getCode() + " requires a non-empty value");
        }
        String value = raw.trim();
        if (def.getValueType() == RiskValueType.NUMERIC) {
            BigDecimal number = parseNumber(value, def);
            BigDecimal min = def.getMinValue();
            BigDecimal max = def.getMaxValue();
            if (min != null && number.compareTo(min) < 0) {
                throw new IllegalArgumentException("Value " + value + " for risk factor "
                    + def.getCode() + " is below the minimum " + min.toPlainString());
            }
            if (max != null && number.compareTo(max) > 0) {
                throw new IllegalArgumentException("Value " + value + " for risk factor "
                    + def.getCode() + " is above the maximum " + max.toPlainString());
            }
            return number.stripTrailingZeros().toPlainString();
        }
        if (def.getAllowedValues() != null && !def.getAllowedValues().isEmpty()) {
            for (String allowed : def.getAllowedValues()) {
                if (allowed != null && allowed.equalsIgnoreCase(value)) {
                    return allowed;
                }
            }
            throw new IllegalArgumentException("Invalid value '" + value + "' for risk factor "
                + def.getCode() + "; allowed values: " + def.getAllowedValues());
        }
        return value;
    }

    private static BigDecimal parseNumber(String value, RiskFactorDefinition def) {
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Value '" + value + "' for risk factor "
                + def.getCode() + " is not a number");
        }
    }
}
