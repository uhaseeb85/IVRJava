package com.yourco.ivr.policy;

import com.yourco.ivr.domain.RiskProfile;
import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

@Value
@Builder
@Jacksonized
public class PolicyScenarioResult {
    PolicyScenario scenario;
    PolicyScenario.Outcome actual;
    RiskProfile resolvedSignals;
    String selectionReason;
    String pathDescription;
    List<String> unmetRequirements;
    boolean passed;
    String error;
}
