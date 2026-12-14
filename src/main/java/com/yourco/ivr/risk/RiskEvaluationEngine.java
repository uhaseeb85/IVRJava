package com.yourco.ivr.risk;

import com.yourco.ivr.domain.RiskProfile;
import com.yourco.ivr.domain.RiskSignalSource;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.ConditionMatch;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.domain.config.RiskConditionGroup;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.domain.config.RiskOperator;
import com.yourco.ivr.domain.config.RiskValueType;
import com.yourco.ivr.domain.config.RiskWaiver;
import com.yourco.ivr.domain.config.TokenPath;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Evaluates risk conditions and derives the effective token requirements of a path.
 *
 * <p>Comparison semantics:
 * <ul>
 *   <li>Enumerated factors compare case-insensitively.</li>
 *   <li>Numeric factors compare as {@link BigDecimal}s, so {@code 5} equals {@code 5.0}.</li>
 *   <li>Ordering operators on a non-numeric factor never match.</li>
 *   <li>A factor absent from the profile never matches — including {@code NOT_EQUALS} and
 *       {@code NOT_IN} (fail-closed).</li>
 * </ul>
 *
 * <p>Condition descriptions used in logs contain only the configured factor/operator/expected
 * value; the observed profile is described separately by {@link #describeProfile(RiskProfile)}.
 */
@Service
public class RiskEvaluationEngine {

    private final RiskFactorCatalog catalog;

    public RiskEvaluationEngine(RiskFactorCatalog catalog) {
        this.catalog = catalog;
    }

    /**
     * Legacy flat-list overload: every condition must hold, equivalent to an {@code ALL} group.
     */
    public List<String> unmetRequirements(BrandAuthConfig config,
                                          List<RiskCondition> conditions,
                                          RiskProfile profile) {
        return unmetConditions(config, RiskConditionGroup.allOf(conditions), profile);
    }

    /** True only when every condition holds; empty/null list always holds. */
    public boolean allMatch(BrandAuthConfig config,
                            List<RiskCondition> conditions,
                            RiskProfile profile) {
        return unmetConditions(config, RiskConditionGroup.allOf(conditions), profile).isEmpty();
    }

    /** True when the group holds; a null or empty group always holds. */
    public boolean matchesGroup(BrandAuthConfig config,
                                RiskConditionGroup group,
                                RiskProfile profile) {
        return unmetConditions(config, group, profile).isEmpty();
    }

    /**
     * Conditions inside {@code group} that do not hold. An empty result means the group holds
     * (and also means "no requirements").
     *
     * <p>{@link ConditionMatch#ALL} reports every failing leaf and every failing nested group;
     * {@link ConditionMatch#ANY} reports a single alternative description when nothing matched.
     */
    public List<String> unmetConditions(BrandAuthConfig config,
                                        RiskConditionGroup group,
                                        RiskProfile profile) {
        if (group == null || group.isEmpty()) {
            return Collections.emptyList();
        }
        List<RiskCondition> conditions = group.getConditions() == null
            ? Collections.emptyList() : group.getConditions();
        List<RiskConditionGroup> groups = group.getGroups() == null
            ? Collections.emptyList() : group.getGroups();

        if (group.getMatch() == ConditionMatch.ANY) {
            for (RiskCondition condition : conditions) {
                if (condition != null && matches(config, condition, profile)) {
                    return Collections.emptyList();
                }
            }
            for (RiskConditionGroup child : groups) {
                if (child != null && unmetConditions(config, child, profile).isEmpty()) {
                    return Collections.emptyList();
                }
            }
            return Collections.singletonList("none of " + describeGroup(group));
        }

        List<String> unmet = new ArrayList<>();
        for (RiskCondition condition : conditions) {
            if (condition == null) {
                continue;
            }
            if (!matches(config, condition, profile)) {
                unmet.add(describe(condition));
            }
        }
        for (RiskConditionGroup child : groups) {
            if (child != null && !child.isEmpty()) {
                unmet.addAll(unmetConditions(config, child, profile));
            }
        }
        return unmet;
    }

    /** Evaluates a single condition. Unknown/malformed conditions evaluate to {@code false}. */
    public boolean matches(BrandAuthConfig config, RiskCondition condition, RiskProfile profile) {
        if (condition == null || condition.getOperator() == null) {
            return false;
        }
        String code = RiskFactorCatalog.normalise(condition.getFactor());
        String actual = profile != null ? profile.value(code) : null;
        if (actual == null) {
            return false;
        }
        RiskFactorDefinition def = catalog.find(config, condition.getFactor());
        RiskOperator operator = condition.getOperator();

        switch (operator) {
            case EQUALS:
                return equalsValue(actual, condition.getValue(), def);
            case NOT_EQUALS:
                // A condition without an expected value cannot be negated into a pass:
                // keep it fail-closed like every other malformed condition.
                return condition.getValue() != null
                    && !equalsValue(actual, condition.getValue(), def);
            case IN:
                return anyEquals(actual, condition.getValues(), def);
            case NOT_IN:
                return condition.getValues() != null && !condition.getValues().isEmpty()
                    && !anyEquals(actual, condition.getValues(), def);
            default:
                return compareNumeric(actual, condition.getValue(), def, operator);
        }
    }

    /**
     * True when the path's {@link TokenPath#getRiskConditions()} group holds, i.e. the engine may
     * use this path for the current risk profile. Empty/omitted conditions mean always eligible.
     */
    public boolean isPathEligible(BrandAuthConfig config, RiskProfile profile, TokenPath path) {
        if (path == null) {
            return false;
        }
        return matchesGroup(config, path.getRiskConditions(), profile);
    }

    /**
     * Token types removed from {@code path} by waivers whose conditions currently hold.
     * An empty (or null) {@code when} list waives unconditionally.
     */
    public Set<TokenType> waivedTokens(BrandAuthConfig config, RiskProfile profile, TokenPath path) {
        Set<TokenType> waived = EnumSet.noneOf(TokenType.class);
        for (RiskWaiver waiver : matchingWaivers(config, profile, path)) {
            waived.addAll(waiver.getWaivedTokens());
        }
        return waived;
    }

    /** Returns the configured waivers that apply, in policy order. */
    public List<RiskWaiver> matchingWaivers(BrandAuthConfig config, RiskProfile profile, TokenPath path) {
        if (path == null || path.getRiskWaivers() == null) {
            return Collections.emptyList();
        }
        List<RiskWaiver> matches = new ArrayList<>();
        for (RiskWaiver waiver : path.getRiskWaivers()) {
            if (waiver == null || waiver.getWaivedTokens() == null) {
                continue;
            }
            if (matchesGroup(config, waiver.getWhen(), profile)) {
                matches.add(waiver);
            }
        }
        return matches;
    }

    /**
     * The path's {@code requiredTokens} minus everything a currently-firing waiver removes,
     * preserving the configured prompt order. Never null; may be empty when risk alone satisfies
     * the path.
     */
    public List<TokenType> effectiveRequiredTokens(BrandAuthConfig config,
                                                   RiskProfile profile,
                                                   TokenPath path) {
        if (path == null || path.getRequiredTokens() == null) {
            return Collections.emptyList();
        }
        Set<TokenType> waived = waivedTokens(config, profile, path);
        List<TokenType> required = new ArrayList<>();
        for (TokenType token : path.getRequiredTokens()) {
            if (token != null && !waived.contains(token) && !required.contains(token)) {
                required.add(token);
            }
        }
        return required;
    }

    /** Human-readable, log-safe rendering of one condition, e.g. {@code SLX_SCORE GREATER_OR_EQUAL 3}. */
    public String describe(RiskCondition condition) {
        if (condition == null) {
            return "<null condition>";
        }
        RiskOperator operator = condition.getOperator();
        String expected = operator != null && !operator.isSingleValue()
            ? String.valueOf(condition.getValues())
            : String.valueOf(condition.getValue());
        return condition.getFactor() + " " + (operator != null ? operator.name() : "?") + " " + expected;
    }

    /** Log-safe rendering of a whole group, e.g. {@code (TRUST_ID EQUALS GREEN OR SLX_SCORE GREATER_OR_EQUAL 3)}. */
    public String describeGroup(RiskConditionGroup group) {
        if (group == null || group.isEmpty()) {
            return "<no conditions>";
        }
        String joiner = group.getMatch() == ConditionMatch.ANY ? " OR " : " AND ";
        List<String> parts = new ArrayList<>();
        if (group.getConditions() != null) {
            for (RiskCondition condition : group.getConditions()) {
                if (condition != null) {
                    parts.add(describe(condition));
                }
            }
        }
        if (group.getGroups() != null) {
            for (RiskConditionGroup child : group.getGroups()) {
                if (child != null && !child.isEmpty()) {
                    parts.add(describeGroup(child));
                }
            }
        }
        if (parts.isEmpty()) {
            return "<no conditions>";
        }
        return parts.size() == 1 ? parts.get(0) : "(" + String.join(joiner, parts) + ")";
    }

    /** Flattens every leaf condition in {@code group}, in evaluation order (diagnostics/tests). */
    public List<String> describeConditions(RiskConditionGroup group) {
        List<String> descriptions = new ArrayList<>();
        collectDescriptions(group, descriptions);
        return descriptions;
    }

    private void collectDescriptions(RiskConditionGroup group, List<String> descriptions) {
        if (group == null) {
            return;
        }
        if (group.getConditions() != null) {
            for (RiskCondition condition : group.getConditions()) {
                if (condition != null) {
                    descriptions.add(describe(condition));
                }
            }
        }
        if (group.getGroups() != null) {
            for (RiskConditionGroup child : group.getGroups()) {
                collectDescriptions(child, descriptions);
            }
        }
    }

    /** Renders the resolved profile for the processing log, e.g. {@code TRUST_ID=GREEN (provider)}. */
    public String describeProfile(RiskProfile profile) {
        if (profile == null || profile.isEmpty()) {
            return "[none]";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : profile.getValues().entrySet()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
            RiskSignalSource source = profile.source(entry.getKey());
            if (source != null) {
                sb.append(" (").append(source.name().toLowerCase()).append(')');
            }
        }
        return sb.toString();
    }

    // ── Comparison helpers ──────────────────────────────────────────────────

    private static boolean equalsValue(String actual, String expected, RiskFactorDefinition def) {
        if (expected == null) {
            return false;
        }
        if (isNumeric(def)) {
            BigDecimal left = parse(actual);
            BigDecimal right = parse(expected);
            return left != null && right != null && left.compareTo(right) == 0;
        }
        return actual.trim().equalsIgnoreCase(expected.trim());
    }

    private static boolean anyEquals(String actual, List<String> expectedValues, RiskFactorDefinition def) {
        if (expectedValues == null) {
            return false;
        }
        for (String expected : expectedValues) {
            if (equalsValue(actual, expected, def)) {
                return true;
            }
        }
        return false;
    }

    private static boolean compareNumeric(String actual, String expected,
                                          RiskFactorDefinition def, RiskOperator operator) {
        if (!isNumeric(def) || expected == null) {
            return false;
        }
        BigDecimal left = parse(actual);
        BigDecimal right = parse(expected);
        if (left == null || right == null) {
            return false;
        }
        int cmp = left.compareTo(right);
        switch (operator) {
            case GREATER_THAN:
                return cmp > 0;
            case GREATER_OR_EQUAL:
                return cmp >= 0;
            case LESS_THAN:
                return cmp < 0;
            case LESS_OR_EQUAL:
                return cmp <= 0;
            default:
                return false;
        }
    }

    private static boolean isNumeric(RiskFactorDefinition def) {
        return def != null && def.getValueType() == RiskValueType.NUMERIC;
    }

    private static BigDecimal parse(String value) {
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
