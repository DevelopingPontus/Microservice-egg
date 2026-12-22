package com.egg.conceptsexplorer.ai;

import java.util.List;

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
            Integer matchedConceptId,
            boolean moveToProposedRealm
    ) {}

    public record ReconcileConceptsResult(
            List<ReconcileMatch> matches
    ) {}

    public record DuplicateDecision(
            boolean shouldMerge,
            Integer keepId,
            List<Integer> dropIds,
            String targetCategory,
            String targetSubject,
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
            String parameterGroup,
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
            Integer matchedConceptId,
            String name,
            String category,
            String subject
    ) {}

    public record ResolveConceptsResult(
            boolean isValidQuery,
            String rejectionReason,
            List<ResolvedConceptItem> concepts
    ) {}

    public record ResolveConceptRequest(String query) {}
}
