package com.yourco.ivr.domain.config;

/**
 * How the children of a {@link RiskConditionGroup} combine.
 *
 * <p>{@link #ALL} is the historical behaviour: every condition had to hold. {@link #ANY} lets a
 * brand describe alternatives, e.g. "trusted caller <em>or</em> a high behaviour score".
 */
public enum ConditionMatch {
    /** Every child must hold (logical AND). */
    ALL,
    /** At least one child must hold (logical OR). */
    ANY
}
