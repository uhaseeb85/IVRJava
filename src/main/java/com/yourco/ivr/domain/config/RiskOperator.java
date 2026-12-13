package com.yourco.ivr.domain.config;

/**
 * Comparison operator inside a {@link RiskCondition}.
 *
 * <p>Operators fall into three groups:
 * <ul>
 *   <li>Equality — {@link #EQUALS}, {@link #NOT_EQUALS}: compare a single configured
 *       {@code value} against the factor value. Valid for both enumerated and numeric
 *       factors (numeric equality is value-based, so {@code 5} equals {@code 5.0}).</li>
 *   <li>Set membership — {@link #IN}, {@link #NOT_IN}: compare against the configured
 *       {@code values} list. Valid for both value types.</li>
 *   <li>Ordering — {@link #GREATER_THAN}, {@link #GREATER_OR_EQUAL}, {@link #LESS_THAN},
 *       {@link #LESS_OR_EQUAL}: numeric comparison only; the factor must be
 *       {@link RiskValueType#NUMERIC}.</li>
 * </ul>
 *
 * <p>If the factor is absent from the caller's {@link com.yourco.ivr.domain.RiskProfile},
 * every operator evaluates to {@code false} — including {@code NOT_EQUALS} and {@code NOT_IN}.
 * A missing risk signal never silently satisfies a policy requirement.
 */
public enum RiskOperator {
    EQUALS(false, true),
    NOT_EQUALS(false, true),
    IN(false, false),
    NOT_IN(false, false),
    GREATER_THAN(true, true),
    GREATER_OR_EQUAL(true, true),
    LESS_THAN(true, true),
    LESS_OR_EQUAL(true, true);

    private final boolean numericOnly;
    private final boolean singleValue;

    RiskOperator(boolean numericOnly, boolean singleValue) {
        this.numericOnly = numericOnly;
        this.singleValue = singleValue;
    }

    /** True when this operator only makes sense against a {@link RiskValueType#NUMERIC} factor. */
    public boolean isNumericOnly() {
        return numericOnly;
    }

    /** True when the condition supplies one {@code value}; false when it supplies a {@code values} list. */
    public boolean isSingleValue() {
        return singleValue;
    }
}
