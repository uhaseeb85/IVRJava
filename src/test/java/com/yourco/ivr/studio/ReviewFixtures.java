package com.yourco.ivr.studio;

import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.policy.PolicyScenario;
import java.util.Collections;

/** Data only. Every workflow action is explicit in the test. */
final class ReviewFixtures {
    private ReviewFixtures() {}

    static Member member(String name, String role, String brand) {
        return new Member(
                name + "@example.test",
                name,
                "Retail",
                role,
                "ACTIVE",
                Collections.singletonList(brand),
                null,
                null,
                false,
                0);
    }

    static BrandAuthConfig identificationBrand(String brand) {
        BrandAuthConfig policy = new BrandAuthConfig();
        policy.setBrandId(brand);
        policy.setIdentificationOnly(true);
        return policy;
    }

    static PolicyScenario identificationScenario() {
        PolicyScenario scenario = new PolicyScenario();
        scenario.setId("identify");
        scenario.setTitle("Identify customer");
        return scenario;
    }

    static Proposal.Input request(BrandAuthConfig policy, PolicyScenario scenario) {
        Proposal.Input input = new Proposal.Input();
        input.policy = policy;
        input.scenarios = Collections.singletonList(scenario);
        return input;
    }
}
