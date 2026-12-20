package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiDtos.*;
import com.egg.conceptsexplorer.ai.AiClient;
import com.egg.conceptsexplorer.ai.PromptTemplates;
import com.egg.conceptsexplorer.model.ConceptModels.*;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.stream.Collectors;

/**
 * Orchestrator service composing atomic operations from ConceptAiHelpers.
 */
@Service
public class ConceptAiService {

    private final ConceptRepository repo;
    private final AiClient gemini;
    private final ConceptAiHelpers helpers;

    public ConceptAiService(ConceptRepository repo, AiClient gemini, ConceptAiHelpers helpers) {
        this.repo = repo;
        this.gemini = gemini;
        this.helpers = helpers;
    }

    public int getActiveModelId() {
        return helpers.getActiveModelId();
    }

    public AiClient.QuotaSnapshot getQuotaSnapshot() {
        return gemini.getQuotaSnapshot();
    }

    public void markInteractiveActivity() {
        gemini.markInteractiveActivity();
    }

    /**
     * Resolves a user query into 1 or more canonical concepts (reusing existing matches or creating stubs).
     */
    public List<ConceptView> resolveOrCreateConcepts(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Query must not be blank");
        }

        String categoriesList = helpers.existingCategoriesCsv();
        String subjectsList = helpers.existingSubjectsCsv();
        String candidateList = helpers.candidateConceptsList(rawQuery, 10);

        String systemPrompt = PromptTemplates.resolveSystemPrompt();
        String userPrompt = """
                Requested query: %s
                Existing categories: %s
                Existing subjects: %s
                Closest existing concepts:
                %s
                """.formatted(
                rawQuery.trim(),
                categoriesList.isEmpty() ? "(none yet - create a clean broad categorySlug)" : categoriesList,
                subjectsList.isEmpty() ? "(none yet - create a clean subjectSlug)" : subjectsList,
                candidateList.isEmpty() ? "(none)" : candidateList);

        ResolveConceptsResult result = gemini.callStructured(
                systemPrompt, userPrompt, "resolve_concepts", helpers.resolveConceptsSchema(), ResolveConceptsResult.class);

        if (!result.isValidQuery() || result.concepts() == null || result.concepts().isEmpty()) {
            String reason = (result.rejectionReason() != null && !result.rejectionReason().isBlank())
                    ? result.rejectionReason().trim()
                    : "Input was not recognized as a valid factual concept.";
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, reason);
        }

        List<ConceptView> resolved = new ArrayList<>();
        for (ResolvedConceptItem item : result.concepts()) {
            if (item.matchedConceptId() != null && item.matchedConceptId() > 0) {
                var existing = repo.findById(item.matchedConceptId());
                if (existing.isPresent()) {
                    resolved.add(existing.get());
                    continue;
                }
            }
            OptionalInt createdId = helpers.upsertCanonicalConcept(item.category(), item.subject(), item.name());
            if (createdId.isPresent()) {
                repo.findById(createdId.getAsInt()).ifPresent(resolved::add);
            }
        }

        if (resolved.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "No valid concepts could be resolved from the query.");
        }
        return resolved;
    }

    /**
     * Stage 1a — Discover child concepts that compose this concept.
     */
    public FocalConceptResponse expandConcept(int conceptId) {
        ConceptView concept = repo.findById(conceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found"));

        int modelId = helpers.getActiveModelId();
        if (!repo.tryLockForExpansion(conceptId, modelId)) {
            return buildFocal(conceptId, modelId, modelId);
        }

        try {
            String systemPrompt = PromptTemplates.expandComponentsSystemPrompt();
            List<ConceptRelationView> parents = repo.findParentsOf(conceptId, modelId);
            String parentContext = parents.stream()
                    .map(p -> {
                        String sibs = repo.findChildrenOf(p.parentConceptId(), modelId).stream()
                                .filter(c -> c.childConceptId() != conceptId)
                                .map(ConceptRelationView::childName)
                                .distinct()
                                .limit(10)
                                .collect(Collectors.joining(", "));
                        return sibs.isEmpty()
                                ? "- " + p.parentName()
                                : "- " + p.parentName() + " (other children: " + sibs + ")";
                    })
                    .distinct()
                    .collect(Collectors.joining("\n"));
            String userPrompt = """
                    Concept: %s
                    Category: %s
                    Subject: %s
                    Parent concepts (and their other children):
                    %s
                    Existing categories: %s
                    Existing subjects: %s
                    """.formatted(
                    concept.conceptName(),
                    concept.categoryName(),
                    concept.subjectName(),
                    parentContext.isEmpty() ? "(none yet)" : parentContext,
                    helpers.existingCategoriesCsvForModel(modelId),
                    helpers.existingSubjectsCsvForModel(modelId));

            DiscoverComponentsResult result = gemini.callStructured(
                    systemPrompt, userPrompt, "discover_components",
                    helpers.discoveredConceptsSchema("isLeaf", "composedOf"), DiscoverComponentsResult.class);

            if (result.isLeaf() || result.composedOf() == null || result.composedOf().isEmpty()) {
                repo.updateExpansionStatus(conceptId, modelId, "LEAF");
            } else {
                for (DiscoveredConcept child : result.composedOf()) {
                    OptionalInt childId = helpers.upsertCanonicalConcept(child.category(), child.subject(), child.name());
                    if (childId.isPresent() && childId.getAsInt() != conceptId) {
                        repo.linkComponent(conceptId, childId.getAsInt(), modelId);
                    }
                }
                repo.updateExpansionStatus(conceptId, modelId, "EXPANDED");
            }
            return buildFocal(conceptId, modelId, modelId);
        } catch (RuntimeException e) {
            repo.updateExpansionStatus(conceptId, modelId, "UNEXPANDED");
            throw e;
        }
    }

    /**
     * Stage 1b — Discover parent concepts that this concept is a core component of.
     */
    public FocalConceptResponse expandParents(int conceptId) {
        ConceptView concept = repo.findById(conceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found"));

        int modelId = helpers.getActiveModelId();
        if (!repo.tryLockForParentExpansion(conceptId, modelId)) {
            return buildFocal(conceptId, modelId, modelId);
        }

        try {
            String systemPrompt = PromptTemplates.expandParentsSystemPrompt();
            String userPrompt = """
                    Concept: %s
                    Category: %s
                    Subject: %s
                    Existing categories: %s
                    Existing subjects: %s
                    """.formatted(concept.conceptName(), concept.categoryName(), concept.subjectName(),
                    helpers.existingCategoriesCsvForModel(modelId), helpers.existingSubjectsCsvForModel(modelId));

            DiscoverParentsResult result = gemini.callStructured(
                    systemPrompt, userPrompt, "discover_parents",
                    helpers.discoveredConceptsSchema("isRoot", "partOf"), DiscoverParentsResult.class);

            if (result.isRoot() || result.partOf() == null || result.partOf().isEmpty()) {
                repo.updateParentExpansionStatus(conceptId, modelId, "ROOT");
            } else {
                for (DiscoveredConcept parent : result.partOf()) {
                    OptionalInt parentId = helpers.upsertCanonicalConcept(parent.category(), parent.subject(), parent.name());
                    if (parentId.isPresent() && parentId.getAsInt() != conceptId) {
                        repo.linkComponent(parentId.getAsInt(), conceptId, modelId);
                    }
                }
                repo.updateParentExpansionStatus(conceptId, modelId, "EXPANDED");
            }
            return buildFocal(conceptId, modelId, modelId);
        } catch (RuntimeException e) {
            repo.updateParentExpansionStatus(conceptId, modelId, "UNEXPANDED");
            throw e;
        }
    }

    /**
     * Stage 2 — Define a single concept (What + Why + Aliases) for the active model.
     */
    public ConceptDefinitionView defineConcept(int conceptId) {
        ConceptView concept = repo.findById(conceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found"));

        int modelId = helpers.getActiveModelId();
        var existingDef = repo.findDefinition(conceptId, modelId);
        if (existingDef.isPresent()) {
            return existingDef.get();
        }

        String systemPrompt = PromptTemplates.defineConceptSystemPrompt();
        String userPrompt = "Concept: %s (Category: %s, Subject: %s)"
                .formatted(concept.conceptName(), concept.categoryName(), concept.subjectName());

        DefineConceptResult result = gemini.callStructured(
                systemPrompt, userPrompt, "define_concept", helpers.defineConceptSchema(), DefineConceptResult.class);

        repo.saveDefinition(conceptId, modelId, result.definition().trim(), result.purpose().trim());
        if (result.aliases() != null) {
            for (String alias : result.aliases()) {
                if (alias != null && !alias.isBlank()) {
                    repo.addConceptAlias(conceptId, helpers.truncate(alias.trim(), 120));
                }
            }
        }
        return repo.findDefinition(conceptId, modelId).orElseThrow();
    }

    /**
     * Suggests relevant parameter types classified into LEARN | APPLY | METRIC lenses.
     */
    public List<ParameterTypeItem> suggestParameters(int conceptId) {
        ConceptView concept = repo.findById(conceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found"));

        String existingParamTypes = repo.findAllParameterTypes().stream()
                .map(pt -> pt.slug() + " [" + pt.parameterGroup() + "] (" + pt.name() + ")")
                .collect(Collectors.joining(", "));

        String systemPrompt = PromptTemplates.suggestParametersSystemPrompt();
        String userPrompt = """
                Concept: %s (Category: %s, Subject: %s)
                Existing parameter types: %s
                """.formatted(concept.conceptName(), concept.categoryName(), concept.subjectName(), existingParamTypes);

        SuggestParametersResult result = gemini.callStructured(
                systemPrompt, userPrompt, "suggest_parameters", helpers.suggestParametersSchema(), SuggestParametersResult.class);

        List<ParameterTypeItem> suggested = new ArrayList<>();
        if (result.parameterTypes() != null) {
            for (SuggestedParameterType item : result.parameterTypes()) {
                String name = item.name() == null ? "" : helpers.truncate(item.name().trim(), 100);
                String slug = helpers.truncate(helpers.toSlug(name), 80);
                if (slug.isEmpty()) continue;
                String group = item.parameterGroup() == null ? "APPLY" : item.parameterGroup().trim().toUpperCase(Locale.ROOT);
                String desc = (item.description() == null || item.description().isBlank()) ? null : helpers.truncate(item.description().trim(), 255);
                int id = repo.findOrCreateParameterType(slug, name, group, desc);
                suggested.add(new ParameterTypeItem(id, slug, name, group, desc));
            }
        }
        return suggested;
    }

    /**
     * Stage 3 — Explain a parent -> child relationship using existing or newly created purpose_tags.
     */
    public List<ConceptRelationView> explainRelation(int parentConceptId, int childConceptId) {
        ConceptView parent = repo.findById(parentConceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Parent concept not found"));
        ConceptView child = repo.findById(childConceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Child concept not found"));

        String existingTags = repo.findAllPurposeTags().stream()
                .map(LookupItem::slug)
                .collect(Collectors.joining(", "));

        String systemPrompt = PromptTemplates.explainRelationSystemPrompt();
        String userPrompt = """
                Parent concept: %s (%s)
                Child concept: %s (%s)
                Existing purposeTagSlug values: %s
                """.formatted(parent.conceptName(), parent.subjectName(), child.conceptName(), child.subjectName(), existingTags);

        ExplainRelationResult result = gemini.callStructured(
                systemPrompt, userPrompt, "explain_relation", helpers.explainRelationSchema(), ExplainRelationResult.class);

        int modelId = helpers.getActiveModelId();
        if (result.purposes() != null) {
            for (TaggedExplanation item : result.purposes()) {
                String tagName = item.purposeTag() == null ? "" : item.purposeTag().trim();
                String tagSlug = helpers.truncate(helpers.toSlug(tagName), 80);
                if (tagSlug.isEmpty()) continue;
                int tagId = repo.findOrCreatePurposeTag(tagSlug, helpers.truncate(tagName, 100));
                repo.addRelationPurpose(parentConceptId, childConceptId, modelId, tagId, item.explanation().trim());
            }
        }
        return repo.findChildrenOf(parentConceptId, modelId).stream()
                .filter(r -> r.childConceptId() == childConceptId)
                .toList();
    }

    /**
     * Crystallizes a single parameter_type value onto a concept on demand.
     */
    public List<ConceptParameterView> crystallizeParameter(int conceptId, String parameterTypeSlug) {
        ConceptView concept = repo.findById(conceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found"));
        ParameterTypeItem paramType = repo.findParameterTypeBySlug(parameterTypeSlug)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Parameter type not found"));

        String systemPrompt = PromptTemplates.crystallizeParameterSystemPrompt();
        String userPrompt = """
                Concept: %s (Subject: %s)
                Parameter: %s — %s
                """.formatted(concept.conceptName(), concept.subjectName(), paramType.name(), paramType.description());

        CrystallizeParameterResult result = gemini.callStructured(
                systemPrompt, userPrompt, "crystallize_parameter", helpers.singleValueSchema(), CrystallizeParameterResult.class);

        repo.addConceptParameter(conceptId, paramType.id(), result.value().trim());
        return repo.findParametersOf(conceptId);
    }

    public FocalConceptResponse buildFocal(int conceptId, Integer structureModelId, Integer definitionModelId) {
        int activeModelId = helpers.getActiveModelId();
        int effectiveStructureModel = structureModelId != null ? structureModelId : activeModelId;
        ConceptView concept = repo.findById(conceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found"));
        ExpansionState state = repo.findExpansionState(conceptId, effectiveStructureModel);
        ConceptDefinitionView def = repo.findDefinition(conceptId, definitionModelId).orElse(null);
        return new FocalConceptResponse(
                concept,
                def,
                state.expansionStatus(),
                state.parentExpansionStatus(),
                repo.findParentsOf(conceptId, structureModelId),
                repo.findChildrenOf(conceptId, structureModelId),
                repo.findParametersOf(conceptId),
                structureModelId,
                definitionModelId,
                activeModelId
        );
    }
}
