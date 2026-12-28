package com.egg.conceptsexplorer.ai;

import com.egg.conceptsexplorer.ai.JsonSchemas.AllowedValues;
import com.egg.conceptsexplorer.ai.JsonSchemas.NullableField;

import java.util.List;

/**
 * Single source of truth for LLM structured-output contracts.
 * {@link JsonSchemas#fromRecord(Class)} derives the strict JSON Schema directly from these records.
 */
public final class AiDtos {

    private AiDtos() {}

    public record DiscoveredConcept(
            String name,
            String category,
            String subject,
            List<String> aliases
    ) {}

    public record ReconcileMatch(
            int proposedIndex,
            @NullableField Integer matchedConceptId,
            boolean moveToProposedRealm
    ) {}

    public record ReconcileConceptsResult(
            List<ReconcileMatch> matches
    ) {}

    public record DuplicateDecision(
            boolean shouldMerge,
            @NullableField Integer keepId,
            List<Integer> dropIds,
            @NullableField String targetCategory,
            @NullableField String targetSubject,
            String reason
    ) {}

    public record DiscoverComponentsResult(
            boolean isValidConcept,
            boolean isLeaf,
            List<DiscoveredConcept> composedOf
    ) {}

    public record DiscoverParentsResult(
            boolean isValidConcept,
            boolean isRoot,
            List<DiscoveredConcept> partOf
    ) {}

    public record SuggestedParameterType(
            String name,
            @AllowedValues({"LEARN", "APPLY", "METRIC"}) String parameterGroup,
            String description
    ) {}

    public record SuggestParametersResult(
            List<SuggestedParameterType> parameterTypes
    ) {}

    public record DefineConceptResult(
            String definition,
            String purpose,
            List<String> aliases
    ) {}

    public record TaggedExplanation(
            String purposeTag,
            String explanation
    ) {}

    public record ExplainRelationResult(
            List<TaggedExplanation> purposes
    ) {}

    public record CrystallizeParameterResult(
            String value
    ) {}

    public record ResolvedConceptItem(
            @NullableField Integer matchedConceptId,
            @NullableField String name,
            @NullableField String category,
            @NullableField String subject
    ) {}

    public record ResolveConceptsResult(
            boolean isValidQuery,
            @NullableField String rejectionReason,
            List<ResolvedConceptItem> concepts
    ) {}

    public record ResolveConceptRequest(String query) {}
}
