package com.egg.conceptsexplorer.model;

import java.time.Instant;
import java.util.List;

public final class ConceptModels {

    private ConceptModels() {}

    public record AiModelItem(
            int id,
            String provider,
            String modelName
    ) {}

    public record ConceptView(
            int conceptId,
            String fullSlug,
            String conceptSlug,
            String conceptName,
            Instant createdAt,
            int subjectId,
            String subjectSlug,
            String subjectName,
            int categoryId,
            String categorySlug,
            String categoryName
    ) {}

    public record ConceptDefinitionView(
            int conceptId,
            int modelId,
            String modelName,
            String definition,
            String purpose,
            Instant createdAt
    ) {}

    public record ConceptRelationView(
            int parentConceptId,
            String parentName,
            String parentSlug,
            int childConceptId,
            String childName,
            String childSlug,
            int modelId,
            String modelName,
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

    public record ExpansionState(
            String expansionStatus,
            String parentExpansionStatus
    ) {}

    public record ParentContextRow(
            String parentName,
            String otherChildren
    ) {}

    public record NeighborSummary(
            int conceptId,
            String parents,
            String children
    ) {}

    /**
     * Payload for the focal-node ("hourglass") DAG explorer with independent
     * Structure Model and Definition Model selection.
     */
    public record FocalConceptResponse(
            ConceptView concept,
            ConceptDefinitionView definition,
            String expansionStatus,
            String parentExpansionStatus,
            List<ConceptRelationView> parents,
            List<ConceptRelationView> children,
            List<ConceptParameterView> parameters,
            Integer structureModelId,
            Integer definitionModelId,
            int activeModelId
    ) {}

    public record LookupItem(int id, String slug, String name) {}

    public record SubjectItem(int id, int categoryId, String slug, String name) {}

    public record ParameterTypeItem(int id, String slug, String name, String parameterGroup, String description) {}

    public record CreateConceptRequest(int subjectId, String slug, String name) {}

    public record UpdateConceptDefinitionRequest(int modelId, String definition, String purpose) {}

    public record ResolveConceptRequest(String query) {}

    public record SubjectCountReport(String categoryName, String subjectName, long conceptCount) {}

    public record ReusedConceptReport(int conceptId, String conceptName, long parentCount) {}

    public record GraphNode(
            int id,
            String name,
            String fullSlug,
            String subjectName,
            String categoryName,
            String expansionStatus,
            String parentExpansionStatus
    ) {}

    public record GraphEdge(int source, int target, int modelId) {}

    public record GraphResponse(List<GraphNode> nodes, List<GraphEdge> links) {}
}
