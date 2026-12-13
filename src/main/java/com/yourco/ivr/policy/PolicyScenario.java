package com.yourco.ivr.policy;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.SessionStatus;
import com.yourco.ivr.domain.TokenType;
import lombok.Data;

import java.util.List;
import java.util.Map;

/** A synthetic call and its independently specified acceptance criteria. */
@Data
public class PolicyScenario {
    private String id;
    private String requirementId;
    private String title;
    private Map<String, String> signals;
    private boolean active = true;
    private boolean primaryAni = true;
    private Map<String, String> attributes;
    private AuthLevel requestedLevel;
    private com.yourco.ivr.domain.CustomerPreference preferences;
    /** Synthetic rejection counts by prompt type. No credential values are accepted. */
    private Map<TokenType, Integer> failures;
    private Outcome expected;

    @Data
    public static class Outcome {
        private AuthLevel selectedLevel;
        private AuthLevel effectiveTarget;
        private AuthLevel achievedLevel;
        private SessionStatus status;
        private List<TokenType> prompts;
        private String ruleId;
        private String pathId;
        private List<String> waiverIds;
    }
}
