package com.yourco.ivr.domain.config;

import lombok.Data;

/** One condition that must pass for the path to be eligible. */
@Data
public class RiskCondition {
    public enum Operator { EQUALS, AT_LEAST, AT_MOST }

    private String signal;
    private Operator operator;
    private String value;
}
