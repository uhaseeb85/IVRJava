package com.yourco.ivr.domain.config;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/** A brand-defined input and its domain of valid values. */
@Data
public class RiskSignalDefinition {
    public enum Type { ENUM, NUMBER }

    private String code;
    private Type type;
    private List<String> allowedValues;
    private BigDecimal min;
    private BigDecimal max;
}
