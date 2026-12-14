package com.yourco.ivr.domain.config.json;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.yourco.ivr.domain.config.ConditionMatch;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.domain.config.RiskConditionGroup;

import java.io.IOException;

/**
 * Writes the legacy flat array for a simple {@code ALL} group (no nested groups) and the grouped
 * object form otherwise. This keeps existing brand files byte-compatible after a save.
 */
public class RiskConditionGroupSerializer extends JsonSerializer<RiskConditionGroup> {

    @Override
    public void serialize(RiskConditionGroup value, JsonGenerator generator,
                          SerializerProvider serializers) throws IOException {
        ConditionMatch match = value.getMatch() == null ? ConditionMatch.ALL : value.getMatch();
        boolean nested = value.getGroups() != null && !value.getGroups().isEmpty();
        if (match == ConditionMatch.ALL && !nested) {
            generator.writeStartArray();
            if (value.getConditions() != null) {
                for (RiskCondition condition : value.getConditions()) {
                    generator.writeObject(condition);
                }
            }
            generator.writeEndArray();
            return;
        }
        generator.writeStartObject();
        generator.writeStringField("match", match.name());
        if (value.getConditions() != null && !value.getConditions().isEmpty()) {
            generator.writeFieldName("conditions");
            generator.writeObject(value.getConditions());
        }
        if (nested) {
            generator.writeFieldName("groups");
            generator.writeObject(value.getGroups());
        }
        generator.writeEndObject();
    }
}
