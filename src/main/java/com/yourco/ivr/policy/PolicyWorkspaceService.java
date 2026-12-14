package com.yourco.ivr.policy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.exception.UnknownBrandException;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelSelectionRule;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.policy.PolicyWorkspace.*;
import com.yourco.ivr.risk.RiskFactorCatalog;
import com.yourco.ivr.service.BrandService;
import com.yourco.ivr.validator.ValidationResult;
import lombok.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/** Coordinates SQLite drafts and the filesystem-backed runtime registry in this application. */
@Service
public class PolicyWorkspaceService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final BrandService brands;
    private final RiskFactorCatalog factors;
    private final PolicyScenarioRunner runner;
    private final List<PolicyScenario> examples;

    public PolicyWorkspaceService(JdbcTemplate jdbc, ObjectMapper mapper, BrandService brands,
                                  RiskFactorCatalog factors, PolicyScenarioRunner runner) throws IOException {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.brands = brands;
        this.factors = factors;
        this.runner = runner;
        try (InputStream input = new ClassPathResource("policy-scenarios/risk-demo.json").getInputStream()) {
            examples = mapper.readValue(input, new TypeReference<List<PolicyScenario>>() { });
        }
    }

    @Value
    public static class Review {
        PolicyWorkspace workspace;
        List<RiskFactorDefinition> factors;
        Map<TokenType, String> tokens;
        AuthLevel[] levels;
        List<String> issues;
        List<PolicyScenarioResult> published;
        List<PolicyScenarioResult> proposed;
    }

    public List<PolicyScenarioResult> evaluate(BrandAuthConfig config, List<PolicyScenario> scenarios) {
        return scenarios.stream().map(s -> runner.run(config, s)).collect(Collectors.toList());
    }

    public List<PolicyScenarioResult> demo(BrandAuthConfig config) {
        return evaluate(config, examples);
    }

    @Value
    public static class DirectoryEntry {
        BrandAuthConfig policy;
        Stage stage;
        boolean published;
        int revision;
    }

    public List<DirectoryEntry> directory() {
        synchronized (brands) {
            Map<String, DirectoryEntry> entries = new LinkedHashMap<>();
            for (BrandAuthConfig policy : brands.listAll()) {
                entries.put(policy.getBrandId(), new DirectoryEntry(policy, Stage.PUBLISHED, true, 0));
            }
            jdbc.query("SELECT brand_id, document FROM policy_workspace", rs -> {
                String id = rs.getString("brand_id");
                PolicyWorkspace state = decode(rs.getString("document"));
                boolean published = entries.containsKey(id);
                if (state.getDraft() != null && (published || state.getVersions().isEmpty())) {
                    entries.put(id, new DirectoryEntry(state.getDraft(), state.getStage(), published, state.getRevision()));
                }
            });
            return new ArrayList<>(entries.values());
        }
    }

    public Review create(Change change) {
        synchronized (brands) {
            BrandAuthConfig policy = change.getPolicy();
            require(policy != null && policy.getBrandId() != null
                && policy.getBrandId().matches("[A-Za-z0-9_-]+"),
                "Use letters, numbers, underscores or hyphens for the brand ID.");
            String brand = policy.getBrandId();
            Integer existing = jdbc.queryForObject(
                "SELECT COUNT(*) FROM policy_workspace WHERE brand_id = ? COLLATE NOCASE", Integer.class, brand);
            if (existing != 0 || !brands.isAvailable(brand)) {
                throw new Conflict("This brand ID is already in use. Open its policy or choose another ID.");
            }
            ValidationResult validation = brands.validate(policy);
            require(validation.isValid(), validation.getMessage());
            PolicyWorkspace state = new PolicyWorkspace();
            state.setStage(Stage.DRAFT);
            state.setDraft(policy);
            if (change.getScenarios() != null) {
                validateScenarios(change.getScenarios());
                state.setScenarios(change.getScenarios());
            }
            record(state, "CREATE", null, null);
            Review result = describe(state);
            persist(brand, state);
            return result;
        }
    }

    public void discardNewBrand(String brand, int revision) {
        synchronized (brands) {
            PolicyWorkspace state = load(brand);
            require(state.getVersions().isEmpty(), "Only an unpublished brand can be removed here.");
            if (jdbc.update("DELETE FROM policy_workspace WHERE brand_id = ? AND revision = ?", brand, revision) != 1) {
                throw new Conflict("This draft changed. Reload before discarding it.");
            }
        }
    }

    /**
     * Drops the pending edits for {@code brand} and returns the workspace to the live policy.
     * A brand that was never published loses its whole workspace row, so it disappears from the
     * directory instead of leaving an orphaned draft behind.
     */
    public void discardDraft(String brand) {
        synchronized (brands) {
            List<String> rows = jdbc.queryForList(
                "SELECT document FROM policy_workspace WHERE brand_id = ?", String.class, brand);
            if (rows.isEmpty()) {
                return;  // no draft persisted yet — nothing to discard
            }
            PolicyWorkspace state = decode(rows.get(0));
            if (state.getVersions().isEmpty()) {
                jdbc.update("DELETE FROM policy_workspace WHERE brand_id = ?", brand);
                return;
            }
            state.setDraft(null);
            state.setStage(Stage.PUBLISHED);
            state.setOutdated(false);
            state.setRevision(state.getRevision() + 1);
            record(state, "DISCARD", null, null);
            persist(brand, state);
        }
    }

    public Review review(String brand) {
        synchronized (brands) {
            return describe(load(brand));
        }
    }

    /** Loads the current baseline without running its acceptance scenarios. */
    public PolicyWorkspace baseline(String brand) {
        synchronized (brands) {
            return load(brand);
        }
    }

    /**
     * An empty review for a brand that no longer exists — returned after discarding a draft
     * for a brand that was never published.
     */
    public Review discarded() {
        Map<TokenType, String> tokens = new EnumMap<>(TokenType.class);
        for (TokenType token : TokenType.values()) tokens.put(token, token.getDisplayName());
        return new Review(new PolicyWorkspace(), Collections.emptyList(), tokens,
            AuthLevel.values(), Collections.emptyList(), Collections.emptyList(),
            Collections.emptyList());
    }

    public Review describe(PolicyWorkspace state) {
        BrandAuthConfig active = state.getVersions().isEmpty() ? null : state.latest().getPolicy();
        BrandAuthConfig candidate = state.getDraft() == null ? active : state.getDraft();
        List<String> issues = validate(candidate);
        List<PolicyScenarioResult> baseline = active == null ? Collections.emptyList() : evaluate(active, state.getScenarios());
        List<PolicyScenarioResult> proposed = !issues.isEmpty() ? Collections.emptyList()
            : candidate == active ? baseline : evaluate(candidate, state.getScenarios());
        Map<TokenType, String> tokens = new EnumMap<>(TokenType.class);
        for (TokenType token : TokenType.values()) tokens.put(token, token.getDisplayName());
        return new Review(state, factors.forBrand(candidate), tokens, AuthLevel.values(), issues, baseline, proposed);
    }

    /** Compatibility entry for existing workspace drafts. Studio requests go through Workflow. */
    public Review change(String brand, Action action, Change change) {
        synchronized (brands) {
            PolicyWorkspace state = load(brand);
            if (!Objects.equals(change.getRevision(), state.getRevision())) {
                throw new Conflict("This policy changed in another window. Reload before continuing.");
            }
            if (state.isOutdated() && action != Action.DISCARD) {
                throw new Conflict("Published configuration changed outside Studio. Discard the outdated draft to reload.");
            }
            switch (action) {
                case SAVE:
                    require(state.getStage() == Stage.PUBLISHED || state.getStage() == Stage.DRAFT,
                        "Return this policy to draft before editing.");
                    require(change.getPolicy() != null && brand.equals(change.getPolicy().getBrandId()), "Brand mismatch");
                    validateScenarios(change.getScenarios());
                    state.setDraft(change.getPolicy());
                    state.setScenarios(change.getScenarios());
                    state.setStage(Stage.DRAFT);
                    break;
                case SUBMIT:
                    requireStage(state, Stage.DRAFT);
                    verify(state);
                    state.setStage(Stage.IN_REVIEW);
                    break;
                case RETURN:
                    require(state.getStage() == Stage.IN_REVIEW || state.getStage() == Stage.APPROVED,
                        "Only reviewed policies can be returned.");
                    state.setStage(Stage.DRAFT);
                    break;
                case APPROVE:
                    requireStage(state, Stage.IN_REVIEW);
                    require(hasText(change.getReviewer()), "Enter the reviewer's name.");
                    verify(state);
                    state.setStage(Stage.APPROVED);
                    break;
                case PUBLISH:
                    requireStage(state, Stage.APPROVED);
                    verify(state);
                    if (state.getVersions().isEmpty() && !brands.isAvailable(brand)) {
                        throw new Conflict("This brand ID or filename is now in use. Reload before publishing.");
                    }
                    // A durable intent lets the next read finish a publish interrupted after file replacement.
                    state.setStage(Stage.PUBLISHING);
                    persist(brand, state);
                    brands.save(state.getDraft());
                    snapshot(state, state.getDraft());
                    break;
                case RESTORE:
                    requireStage(state, Stage.PUBLISHED);
                    Version source = state.getVersions().stream().filter(v -> v.getNumber() == change.getVersion())
                        .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown policy version"));
                    state.setDraft(source.getPolicy());
                    state.setScenarios(source.getScenarios());
                    state.setStage(Stage.DRAFT);
                    break;
                case DISCARD:
                    require(state.getDraft() != null, "There is no draft to discard.");
                    require(!state.getVersions().isEmpty(), "Remove the unpublished draft from Brands.");
                    state.setDraft(null);
                    state.setScenarios(state.latest().getScenarios());
                    state.setOutdated(false);
                    state.setStage(Stage.PUBLISHED);
                    break;
                default: throw new IllegalArgumentException("Unknown policy action");
            }
            if (action != Action.SAVE) record(state, action.name(), change.getReviewer(),
                action == Action.RESTORE ? "From version " + change.getVersion() : change.getNote());
            Review result = describe(state);
            persist(brand, state);
            return result;
        }
    }

    private List<String> validate(BrandAuthConfig policy) {
        List<String> issues = new ArrayList<>();
        ValidationResult check = brands.validate(policy);
        if (!check.isValid()) {
            issues.add(check.getMessage());
            return issues;
        }
        if (!policy.isIdentificationOnly() && policy.getLevelDetermination() != null
                && policy.getLevelDetermination().getRules() != null) {
            List<LevelSelectionRule> rules = policy.getLevelDetermination().getRules();
            Set<Set<Object>> previous=new HashSet<>();
            for (int i = 0; i < rules.size(); i++) {
                LevelSelectionRule row = rules.get(i);
                List<LevelSelectionRule.ConditionGroup> groups=new ArrayList<>();
                LevelSelectionRule.ConditionGroup first=new LevelSelectionRule.ConditionGroup();
                first.setConditions(row.getConditions());
                first.setRiskConditions(row.getRiskConditions());
                groups.add(first);
                if (row.getAlternatives()!=null) groups.addAll(row.getAlternatives());
                for (LevelSelectionRule.ConditionGroup group:groups) {
                    Set<Object> predicates=new HashSet<>();
                    if (group.getConditions()!=null) predicates.addAll(group.getConditions());
                    if (group.getRiskConditions()!=null) predicates.addAll(group.getRiskConditions());
                    if (!predicates.isEmpty() && !previous.add(predicates))
                        issues.add("Rule "+(i+1)+" repeats an earlier condition group. The first match wins.");
                    Map<String,String> facts=new HashMap<>();
                    if (group.getConditions()!=null) for (com.yourco.ivr.domain.config.LevelCondition condition:group.getConditions()) {
                        if (condition.getType()!=com.yourco.ivr.domain.config.LevelConditionType.PARTY_ATTRIBUTE) continue;
                        String prior=facts.put(condition.getKey(),condition.getValue());
                        if (prior!=null && !prior.equals(condition.getValue()))
                            issues.add("Rule "+(i+1)+" requires conflicting values for "+condition.getKey()+".");
                    }
                }
                if (i < rules.size()-1 && (row.getConditions() == null || row.getConditions().isEmpty())
                        && (row.getRiskConditions() == null || row.getRiskConditions().isEmpty())) {
                    issues.add("Rule " + (i + 1) + " matches everyone and hides all following rules.");
                }
            }
        }
        return issues;
    }

    public void validateScenarios(List<PolicyScenario> scenarios) {
        require(scenarios != null, "Include the scenarios with the draft.");
        Set<String> ids = new HashSet<>();
        for (PolicyScenario scenario : scenarios) {
            require(scenario != null && hasText(scenario.getId()) && ids.add(scenario.getId()),
                "Give each scenario a unique ID.");
            if (scenario.getSignals() == null) scenario.setSignals(Collections.emptyMap());
            PolicyScenario.Outcome expected = scenario.getExpected();
            if (expected != null) {
                if (expected.getPrompts() == null) expected.setPrompts(Collections.emptyList());
                if (expected.getWaiverIds() == null) expected.setWaiverIds(Collections.emptyList());
            }
        }
    }

    public void verify(PolicyWorkspace state) {
        Review result = describe(state);
        require(result.issues.isEmpty(), String.join(" ", result.issues));
        require(!result.proposed.isEmpty(), "Add an acceptance scenario before review.");
        for (PolicyScenarioResult row : result.proposed) {
            require(hasText(row.getScenario().getTitle()), "Name each scenario before review.");
            require(row.isPassed(), "Review the acceptance criteria for " + row.getScenario().getTitle());
        }
    }

    private PolicyWorkspace decode(String document) {
        try {
            return mapper.readValue(document, PolicyWorkspace.class);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read the saved policy history", e);
        }
    }

    private PolicyWorkspace load(String brand) {
        List<String> rows = jdbc.queryForList("SELECT document FROM policy_workspace WHERE brand_id = ?", String.class, brand);
        if (rows.isEmpty()) {
            PolicyWorkspace state = new PolicyWorkspace();
            if ("RISK_DEMO".equals(brand)) state.setScenarios(examples);
            snapshot(state, brands.get(brand));
            state.latest().setDate(null);
            persist(brand, state);
            return state;
        }
        PolicyWorkspace state = decode(rows.get(0));
        BrandAuthConfig active;
        try {
            active = brands.get(brand);
        } catch (UnknownBrandException missing) {
            if (!state.getVersions().isEmpty()) throw missing;
            if (state.getStage() == Stage.PUBLISHING) {
                state.setStage(Stage.APPROVED);
                persist(brand, state);
            }
            return state;
        }
        boolean recovered = state.getStage() == Stage.PUBLISHING;
        if (recovered) {
            if (active.equals(state.getDraft())) {
                snapshot(state, active);
                record(state, "PUBLISH", null, "Recovered after file replacement");
            } else {
                state.setStage(Stage.APPROVED);
            }
        }
        if (state.getVersions().isEmpty() || !active.equals(state.latest().getPolicy())) {
            if (state.getDraft() == null) {
                snapshot(state, active);
            } else {
                state.setOutdated(true);
                addVersion(state, active, state.getVersions().isEmpty() ? Collections.emptyList() : state.latest().getScenarios());
            }
            record(state, "EXTERNAL", null, "Configuration changed outside Studio");
            persist(brand, state);
        } else if (recovered) {
            persist(brand, state);
        }
        return state;
    }

    /** Called only for a release whose Studio approvals have been verified. */
    public void activate(String id, String actor, PolicyWorkspace proposal) {
        synchronized (brands) {
            String brand = proposal.getDraft().getBrandId();
            boolean existing = jdbc.queryForObject("SELECT COUNT(*) FROM policy_workspace WHERE brand_id=?",Integer.class,brand)>0;
            PolicyWorkspace live = existing ? load(brand) : new PolicyWorkspace();
            if (live.getVersions().isEmpty()) {
                if (!brands.isAvailable(brand)) throw new Conflict("Brand already exists.");
            } else if (!live.getVersions().equals(proposal.getVersions())) {
                throw new Conflict("The live policy changed. Compare the new release before continuing.");
            }
            live.setDraft(proposal.getDraft());
            live.setScenarios(proposal.getScenarios());
            live.setOutdated(false);
            live.setActivatingRequest(id);
            live.setStage(Stage.PUBLISHING);
            persist(brand,live);
            brands.save(live.getDraft());
            snapshot(live,live.getDraft());
            record(live,"PUBLISH",actor,id);
            persist(brand,live);
        }
    }

    private void snapshot(PolicyWorkspace state, BrandAuthConfig config) {
        addVersion(state, config, state.getScenarios());
        state.latest().setRequestId(state.getActivatingRequest());
        state.setActivatingRequest(null);
        state.setDraft(null);
        state.setStage(Stage.PUBLISHED);
    }

    private void addVersion(PolicyWorkspace state, BrandAuthConfig config, List<PolicyScenario> scenarios) {
        Version version = new Version();
        version.setNumber(state.getVersions().size() + 1);
        version.setDate(Instant.now().toString());
        version.setPolicy(config);
        version.setScenarios(scenarios);
        state.getVersions().add(version);
    }

    private void record(PolicyWorkspace state, String action, String reviewer, String note) {
        Event event = new Event();
        event.setAction(action);
        event.setReviewer(reviewer);
        event.setNote(note);
        event.setVersion(state.getVersions().size() + (state.getDraft() == null ? 0 : 1));
        state.getEvents().add(event);
    }

    private void persist(String brand, PolicyWorkspace state) {
        int previous = state.getRevision();
        state.setRevision(previous + 1);
        try {
            String document = mapper.writeValueAsString(state);
            int count = previous == 0
                ? jdbc.update("INSERT OR IGNORE INTO policy_workspace (brand_id, revision, document) VALUES (?, ?, ?)",
                    brand, state.getRevision(), document)
                : jdbc.update("UPDATE policy_workspace SET revision = ?, document = ? WHERE brand_id = ? AND revision = ?",
                    state.getRevision(), document, brand, previous);
            if (count != 1) throw new Conflict("Policy changed while saving. Reload this workspace.");
        } catch (IOException e) {
            throw new IllegalStateException("Could not serialize the policy workspace", e);
        }
    }

    private static boolean hasText(String text) {
        return text != null && !text.trim().isEmpty();
    }

    private static void requireStage(PolicyWorkspace state, Stage expected) {
        require(state.getStage() == expected, "Policy must be " + expected + " before this action.");
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }

    public static class Conflict extends RuntimeException {
        public Conflict(String message) { super(message); }
    }
}
