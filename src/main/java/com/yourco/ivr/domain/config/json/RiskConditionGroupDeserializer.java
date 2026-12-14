package com.yourco.ivr.domain.config.json;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.JavaType;
import com.yourco.ivr.domain.config.ConditionMatch;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.domain.config.RiskConditionGroup;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Reads both the legacy flat array form and the grouped object form of risk conditions.
 *
 * <p>Array input is treated as {@code {"match": "ALL", "conditions": [...]}} so every existing
 * brand file keeps working without migration.
 */
public class RiskConditionGroupDeserializer extends JsonDeserializer<RiskConditionGroup> {

    @Override
    public RiskConditionGroup deserialize(JsonParser parser, DeserializationContext context)
            throws IOException {
        if (parser.currentToken() == JsonToken.VALUE_NULL) {
            return null;
        }
        JsonNode node = parser.getCodec().readTree(parser);
        if (node == null || node.isNull()) {
            return null;
        }
        JavaType conditionsType = context.getTypeFactory()
            .constructCollectionType(List.class, RiskCondition.class);
        JavaType groupsType = context.getTypeFactory()
            .constructCollectionType(List.class, RiskConditionGroup.class);

        if (node.isArray()) {
            RiskConditionGroup legacy = new RiskConditionGroup();
            legacy.setMatch(ConditionMatch.ALL);
            legacy.setConditions(context.readTreeAsValue(node, conditionsType));
            return legacy;
        }
        if (!node.isObject()) {
            return context.reportInputMismatch(RiskConditionGroup.class,
                "Risk conditions must be a condition list or a group object");
        }
        RiskConditionGroup group = new RiskConditionGroup();
        JsonNode match = node.get("match");
        if (match != null && !match.isNull()) {
            group.setMatch(parseMatch(match.asText()));
        }
        JsonNode conditions = node.get("conditions");
        if (conditions != null && conditions.isArray()) {
            group.setConditions(context.readTreeAsValue(conditions, conditionsType));
        }
        JsonNode groups = node.get("groups");
        if (groups != null && groups.isArray()) {
            group.setGroups(context.readTreeAsValue(groups, groupsType));
        }
        return group;
    }

    private static ConditionMatch parseMatch(String value) {
        if (value == null || value.trim().isEmpty()) {
            return ConditionMatch.ALL;
        }
        return ConditionMatch.valueOf(value.trim().toUpperCase(Locale.ROOT));
    }
}
