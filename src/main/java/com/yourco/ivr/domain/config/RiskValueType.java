package com.yourco.ivr.domain.config;

/**
 * The value domain of a risk factor.
 *
 * <p>{@link #ENUMERATED} factors take one of a fixed set of tokens (e.g. {@code TRUST_ID}
 * is {@code RED} or {@code GREEN}); {@link #NUMERIC} factors take a decimal score within an
 * optional range (e.g. {@code SLX_SCORE} is {@code -5..+5}). The type drives both config
 * validation and how conditions compare values: enumerated factors compare as (case-insensitive)
 * strings, numeric factors compare as {@link java.math.BigDecimal}s.
 */
public enum RiskValueType {
    /** Fixed set of allowed tokens declared in {@code allowedValues}. */
    ENUMERATED,
    /** Decimal number, optionally bounded by {@code minValue}/{@code maxValue}. */
    NUMERIC
}
