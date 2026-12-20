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
            OptionalInt createdId = helpers.upsertCanonicalConcept(item.categorySlug(), item.subjectSlug(), item.name());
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
            List<ConceptRelationView> parents = repo.findParentsOf(conceptId, modelId).stream()
                    .limit(5)
                    .toList();
            String parentsCsv = parents.stream()
                    .map(ConceptRelationView::parentName)
                    .distinct()
                    .collect(Collectors.joining(", "));
            String siblingsCsv = parents.stream()
                    .flatMap(p -> repo.findChildrenOf(p.parentConceptId(), modelId).stream())
                    .filter(c -> c.childConceptId() != conceptId)
                    .map(ConceptRelationView::childName)
                    .distinct()
                    .limit(12)
                    .collect(Collectors.joining(", "));
            String userPrompt = """
                    Concept: %s
                    Category: %s
                    Subject: %s
                    Parent concepts: %s
                    Sibling concepts: %s
                    Existing categories: %s
                    Existing subjects: %s
                    """.formatted(
                    concept.conceptName(),
                    concept.categorySlug(),
                    concept.subjectSlug(),
                    parentsCsv.isEmpty() ? "(none yet)" : parentsCsv,
                    siblingsCsv.isEmpty() ? "(none yet)" : siblingsCsv,
                    helpers.existingCategoriesCsvForModel(modelId),
                    helpers.existingSubjectsCsvForModel(modelId));

            DiscoverComponentsResult result = gemini.callStructured(
                    systemPrompt, userPrompt, "discover_components",
                    helpers.discoveredConceptsSchema("isLeaf", "composedOf"), DiscoverComponentsResult.class);

            if (result.isLeaf() || result.composedOf() == null || result.composedOf().isEmpty()) {
                repo.updateExpansionStatus(conceptId, modelId, "LEAF");
            } else {
                for (DiscoveredConcept child : result.composedOf()) {
                    OptionalInt childId = helpers.upsertCanonicalConcept(child.categorySlug(), child.subjectSlug(), child.name());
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
                    """.formatted(concept.conceptName(), concept.categorySlug(), concept.subjectSlug(),
                    helpers.existingCategoriesCsvForModel(modelId), helpers.existingSubjectsCsvForModel(modelId));

            DiscoverParentsResult result = gemini.callStructured(
                    systemPrompt, userPrompt, "discover_parents",
                    helpers.discoveredConceptsSchema("isRoot", "partOf"), DiscoverParentsResult.class);

            if (result.isRoot() || result.partOf() == null || result.partOf().isEmpty()) {
                repo.updateParentExpansionStatus(conceptId, modelId, "ROOT");
            } else {
                for (DiscoveredConcept parent : result.partOf()) {
                    OptionalInt parentId = helpers.upsertCanonicalConcept(parent.categorySlug(), parent.subjectSlug(), parent.name());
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

        String systemPrompt = """
                Provide a concise, objective, context-free definition (what it is), purpose (why it exists / what problem it solves),
                and 0 to 4 common English abbreviations or alternate names (aliases, e.g. 'DB', 'RDBMS', 'FK') for the given concept.
                Keep definition and purpose to 1-2 clear sentences each.
                """;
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

        String systemPrompt = """
                Suggest the genuinely relevant factual attributes for the given concept, classified into 3 strict lenses:
                - LEARN: how to study/understand it (e.g., 'difficulty', 'estimated-study-minutes', 'mental-model', 'analogy').
                - APPLY: how to use it well in practice (e.g., 'key-tradeoff', 'common-pitfall', 'when-to-use', 'best-practice').
                - METRIC: objective measurable values, formulas, or limits (e.g., 'time-complexity', 'space-complexity', 'formula', 'typical-latency').
                Do NOT suggest sub-components, sub-systems, or child concepts (e.g., do NOT suggest 'Storage Engine Architecture' for 'Database' or 'Cost Model' for 'Query Optimizer').
                Prefer reusing existing parameter types from the list when they fit; otherwise propose a new concise lowercase kebab-case slug with a clean name and short description.
                """;
        String userPrompt = """
                Concept: %s (Category: %s, Subject: %s)
                Existing parameter types: %s
                """.formatted(concept.conceptName(), concept.categoryName(), concept.subjectName(), existingParamTypes);

        SuggestParametersResult result = gemini.callStructured(
                systemPrompt, userPrompt, "suggest_parameters", helpers.suggestParametersSchema(), SuggestParametersResult.class);

        List<ParameterTypeItem> suggested = new ArrayList<>();
        if (result.parameterTypes() != null) {
            for (SuggestedParameterType item : result.parameterTypes()) {
                String slug = helpers.truncate(helpers.toSlug(item.slug()), 80);
                if (slug.isEmpty()) continue;
                String name = helpers.truncate((item.name() == null || item.name().isBlank()) ? helpers.toTitle(slug) : item.name().trim(), 100);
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

        String systemPrompt = """
                Explain why the child concept is a component of the parent concept.
                Return 1 to 2 items. Prefer reusing an existing purposeTagSlug from the list when one fits; if none fit well, propose a new concise single-word lowercase kebab-case purposeTagSlug (e.g., 'secure', 'modular').
                Keep each explanation to 1 clear sentence.
                """;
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
                String tagSlug = helpers.truncate(helpers.toSlug(item.purposeTagSlug()), 80);
                if (tagSlug.isEmpty()) continue;
                int tagId = repo.findOrCreatePurposeTag(tagSlug, helpers.truncate(helpers.toTitle(tagSlug), 100));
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

        String systemPrompt = "Provide a concise, factual value for the requested parameter of the given concept.";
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
