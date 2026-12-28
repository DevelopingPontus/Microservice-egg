package com.egg.conceptsexplorer.ai;

import com.egg.conceptsexplorer.ai.AiDtos.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JsonSchemasTest {

    @Test
    @SuppressWarnings("unchecked")
    void derivesStrictSchemaWithNullableAndNestedRecords() {
        Map<String, Object> schema = JsonSchemas.fromRecord(ResolveConceptsResult.class);
        assertEquals("object", schema.get("type"));
        assertEquals(false, schema.get("additionalProperties"));
        assertEquals(List.of("isValidQuery", "rejectionReason", "concepts"), schema.get("required"));

        Map<String, Object> props = (Map<String, Object>) schema.get("properties");
        assertEquals(Map.of("type", "boolean"), props.get("isValidQuery"));
        assertEquals(Map.of("type", List.of("string", "null")), props.get("rejectionReason"));

        Map<String, Object> concepts = (Map<String, Object>) props.get("concepts");
        assertEquals("array", concepts.get("type"));
        Map<String, Object> item = (Map<String, Object>) concepts.get("items");
        assertEquals(List.of("matchedConceptId", "name", "category", "subject"), item.get("required"));
        Map<String, Object> itemProps = (Map<String, Object>) item.get("properties");
        assertEquals(Map.of("type", List.of("integer", "null")), itemProps.get("matchedConceptId"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void derivesEnumConstraintFromAllowedValuesAnnotation() {
        Map<String, Object> schema = JsonSchemas.fromRecord(SuggestParametersResult.class);
        Map<String, Object> props = (Map<String, Object>) schema.get("properties");
        Map<String, Object> arr = (Map<String, Object>) props.get("parameterTypes");
        Map<String, Object> item = (Map<String, Object>) arr.get("items");
        Map<String, Object> itemProps = (Map<String, Object>) item.get("properties");
        Map<String, Object> group = (Map<String, Object>) itemProps.get("parameterGroup");

        assertEquals("string", group.get("type"));
        assertEquals(List.of("LEARN", "APPLY", "METRIC"), group.get("enum"));
    }

    @Test
    void derivesSchemasForAllAiDtoResponseRecords() {
        for (Class<?> dto : List.of(
                DiscoverComponentsResult.class,
                DiscoverParentsResult.class,
                ReconcileConceptsResult.class,
                DuplicateDecision.class,
                DefineConceptResult.class,
                ExplainRelationResult.class,
                CrystallizeParameterResult.class)) {
            Map<String, Object> schema = JsonSchemas.fromRecord(dto);
            assertEquals("object", schema.get("type"));
            assertEquals(false, schema.get("additionalProperties"));
            assertFalse(((List<?>) schema.get("required")).isEmpty());
        }
    }
}
