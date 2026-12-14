package com.yourco.ivr.studio;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.policy.PolicyScenarioResult;
import com.yourco.ivr.policy.PolicyWorkspaceService.Review;
import java.util.List;
import java.util.Map;

/** A brand preview has no request fields. Existing clients expect a flat JSON envelope. */
public class ReviewResponse {
    @JsonUnwrapped public final Review review;
    public final String environment;

    public ReviewResponse(Review review, String environment) {
        this.review = review;
        this.environment = environment;
    }

    public static final class Detail extends ReviewResponse {
        @JsonUnwrapped public final NextStep nextStep;
        public final Proposal request;
        public List<TokenType> formatOnly;

        @JsonInclude(JsonInclude.Include.NON_NULL)
        public List<PolicyScenarioResult> regression;

        public List<Map<String, Object>> history;
        public Integer lastSeen;
        public List<String> participants;

        @JsonInclude(JsonInclude.Include.NON_NULL)
        public List<String> reviewers;

        public Detail(Review review, String environment, Proposal request, NextStep nextStep) {
            super(review, environment);
            this.request = request;
            this.nextStep = nextStep;
        }
    }
}
