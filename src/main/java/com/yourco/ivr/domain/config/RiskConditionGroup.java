package com.yourco.ivr.domain.config;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.yourco.ivr.domain.config.json.RiskConditionGroupDeserializer;
import com.yourco.ivr.domain.config.json.RiskConditionGroupSerializer;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * A boolean grouping of {@link RiskCondition}s and nested groups.
 *
 * <p>Used by every risk requirement in a brand config:
 * {@link LevelRule#getRiskRequirements()}, {@link TokenPath#getRiskConditions()} and
 * {@link RiskWaiver#getWhen()}. A group combines its own {@code conditions} and its nested
 * {@code groups} using {@link #getMatch()}:
 * <ul>
 *   <li>{@code ALL} — every condition and every nested group must hold;</li>
 *   <li>{@code ANY} — at least one condition or nested group must hold.</li>
 * </ul>
 *
 * <p>Grouping is recursive, so {@code (A AND B) OR C} is:
 * <pre>
 * {
 *   "match": "ANY",
 *   "conditions": [ { "factor": "C", ... } ],
 *   "groups": [
 *     { "match": "ALL", "conditions": [ { "factor": "A", ... }, { "factor": "B", ... } ] }
 *   ]
 * }
 * </pre>
 *
 * <p>For backwards compatibility a plain array is still accepted and means
 * {@code match=ALL} with those conditions:
 * <pre>[ { "factor": "TRUST_ID", "operator": "EQUALS", "value": "GREEN" } ]</pre>
 * A simple {@code ALL} group is also written back as a plain array, so existing brand files keep
 * their shape.
 *
 * <p>An omitted or empty {@code ALL} group means "no requirements" (always satisfied). An empty
 * {@code ANY} group is rejected at validation time.
 */
@Data
@JsonDeserialize(using = RiskConditionGroupDeserializer.class)
@JsonSerialize(using = RiskConditionGroupSerializer.class)
public class RiskConditionGroup {

    /** How {@link #conditions} and {@link #groups} combine; defaults to {@link ConditionMatch#ALL}. */
    private ConditionMatch match = ConditionMatch.ALL;

    /** Leaf predicates evaluated directly against the risk profile. */
    private List<RiskCondition> conditions = new ArrayList<>();

    /** Nested groups, evaluated before combining with {@link #match}. */
    private List<RiskConditionGroup> groups = new ArrayList<>();

    /** True when neither conditions nor nested groups are configured. */
    public boolean isEmpty() {
        return (conditions == null || conditions.isEmpty())
            && (groups == null || groups.isEmpty());
    }

    /** Wraps a flat condition list as an {@code ALL} group (the legacy shape). */
    public static RiskConditionGroup allOf(List<RiskCondition> conditions) {
        RiskConditionGroup group = new RiskConditionGroup();
        group.setMatch(ConditionMatch.ALL);
        group.setConditions(conditions == null ? new ArrayList<>() : new ArrayList<>(conditions));
        return group;
    }

    /** Wraps a condition list as an {@code ANY} group. */
    public static RiskConditionGroup anyOf(List<RiskCondition> conditions) {
        RiskConditionGroup group = new RiskConditionGroup();
        group.setMatch(ConditionMatch.ANY);
        group.setConditions(conditions == null ? new ArrayList<>() : new ArrayList<>(conditions));
        return group;
    }

    /** Number of direct children (leaf conditions + nested groups). */
    public int childCount() {
        int conditions = this.conditions == null ? 0 : this.conditions.size();
        int groups = this.groups == null ? 0 : this.groups.size();
        return conditions + groups;
    }
}
