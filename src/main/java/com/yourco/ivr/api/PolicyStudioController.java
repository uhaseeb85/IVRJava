package com.yourco.ivr.api;

import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.policy.PolicyScenarioResult;
import com.yourco.ivr.policy.PolicyWorkspaceService;
import com.yourco.ivr.registry.BrandRulesRegistry;
import com.yourco.ivr.risk.RiskFactorCatalog;
import com.yourco.ivr.studio.Member;
import com.yourco.ivr.studio.Proposal.Input;
import com.yourco.ivr.studio.RequestRow;
import com.yourco.ivr.studio.ReviewResponse;
import com.yourco.ivr.studio.Workflow;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.web.bind.annotation.*;

@RequiredArgsConstructor
@RestController
@RequestMapping("/api/policy-studio")
@Tag(name = "Policy Studio")
public class PolicyStudioController {
    private final BrandRulesRegistry registry;
    private final RiskFactorCatalog factors;
    private final PolicyWorkspaceService service;

    private final Workflow workflow;

    @GetMapping("/brands")
    public List<PolicyWorkspaceService.DirectoryEntry> directory(
            @RequestAttribute("member") Member member) {
        return workflow.directory(member);
    }

    @GetMapping("/requests")
    public List<RequestRow> queue(@RequestAttribute("member") Member member) {
        return workflow.queue(member);
    }

    @PostMapping("/brands")
    public ReviewResponse create(
            @RequestAttribute("member") Member member, @RequestBody Input input) {
        if (input.policy == null) throw new IllegalArgumentException("Include a brand policy.");
        return workflow.start(member, input.policy.getBrandId(), input, true);
    }

    @GetMapping("/brands/{brand}")
    public ReviewResponse workspace(
            @RequestAttribute("member") Member member,
            @PathVariable String brand,
            @RequestParam(required = false) String request) {
        return workflow.read(member, brand, request);
    }

    @PostMapping("/brands/{brand}/{action}")
    public ReviewResponse change(
            @RequestAttribute("member") Member member,
            @PathVariable String brand,
            @PathVariable String action,
            @RequestParam(required = false) String request,
            @RequestBody Input input) {
        if ("START".equals(action) || "RESTORE".equals(action))
            return workflow.start(member, brand, input, false);
        if (request == null) throw new IllegalArgumentException("Open a change request first.");
        return workflow.change(member, brand, request, action, input);
    }

    @GetMapping("/risk-demo")
    @Operation(
            summary =
                    "Review the loaded RISK_DEMO policy and run its synthetic acceptance scenarios")
    public PolicyReview reviewRiskDemo(@RequestAttribute("member") Member member) {
        Member.allow(member.allows("RISK_DEMO"));
        BrandAuthConfig config = registry.get("RISK_DEMO");
        List<PolicyScenarioResult> results = service.demo(config);
        return new PolicyReview(config, factors.forBrand(config), results);
    }

    @Value
    public static class PolicyReview {
        BrandAuthConfig policy;
        List<RiskFactorDefinition> factors;
        List<PolicyScenarioResult> results;
    }
}
