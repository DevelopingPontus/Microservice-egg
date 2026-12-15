package com.egg.conceptsexplorer.model;

import java.time.Instant;
import java.util.List;

public final class ConceptModels {

    private ConceptModels() {}

    public record ConceptView(
            int conceptId,
            String fullSlug,
            String conceptSlug,
            String conceptName,
            String definition,
            String purpose,
            String expansionStatus,
            String parentExpansionStatus,
            Instant createdAt,
            int subjectId,
            String subjectSlug,
            String subjectName,
            int categoryId,
            String categorySlug,
            String categoryName
    ) {}

    public record ConceptRelationView(
            int parentConceptId,
            String parentName,
            String parentSlug,
            int childConceptId,
            String childName,
            String childSlug,
            String purposeTagSlug,
            String purposeTagName,
            String explanation
    ) {}

    public record ConceptParameterView(
            int parameterId,
            int conceptId,
            String conceptName,
            String parameterTypeSlug,
            String parameterTypeName,
            String parameterGroup,
            String value,
            Instant createdAt
    ) {}

    /**
     * Payload for the focal-node ("hourglass") DAG explorer:
     * parents above -> center concept (+ parameters) -> children below.
     */
    public record FocalConceptResponse(
            ConceptView concept,
            List<ConceptRelationView> parents,
            List<ConceptRelationView> children,
            List<ConceptParameterView> parameters
    ) {}

    public record LookupItem(int id, String slug, String name) {}

    public record SubjectItem(int id, int categoryId, String slug, String name) {}

    public record ParameterTypeItem(int id, String slug, String name, String parameterGroup, String description) {}

    public record CreateConceptRequest(int subjectId, String slug, String name) {}

    public record UpdateConceptDefinitionRequest(String definition, String purpose, String expansionStatus) {}

    public record SubjectCountReport(String categoryName, String subjectName, long conceptCount) {}

    public record ReusedConceptReport(int conceptId, String conceptName, long parentCount) {}
}
