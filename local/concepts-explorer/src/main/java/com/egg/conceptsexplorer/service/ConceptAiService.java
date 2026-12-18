package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiDtos.*;
import com.egg.conceptsexplorer.ai.GeminiClient;
import com.egg.conceptsexplorer.model.ConceptModels.*;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class ConceptAiService {

    private final ConceptRepository repo;
    private final GeminiClient gemini;

    public ConceptAiService(ConceptRepository repo, GeminiClient gemini) {
        this.repo = repo;
        this.gemini = gemini;
    }

    public int getActiveModelId() {
        return repo.findOrCreateModel(gemini.getProvider(), gemini.getModelName());
    }

    public GeminiClient.QuotaSnapshot getQuotaSnapshot() {
        return gemini.getQuotaSnapshot();
    }

    public void markInteractiveActivity() {
        gemini.markInteractiveActivity();
    }

    public record AutoExploreSummary(int nodesExpanded, int depthReached, FocalConceptResponse focal) {}

    /**
     * Safe BFS auto-explorer starting from a concept in the requested direction ('down', 'up', 'both').
     * Skips already-expanded nodes and enforces a strict visited set + maxNodes cap.
     */
    public AutoExploreSummary autoExplore(int startConceptId, String direction, int depth, int maxNodes) {
        int clampedDepth = Math.clamp(depth, 1, 3);
        int clampedMax = Math.clamp(maxNodes, 1, 20);
        String dir = direction == null ? "down" : direction.toLowerCase(Locale.ROOT);
        int modelId = getActiveModelId();

        java.util.Set<Integer> visited = new java.util.HashSet<>();
        java.util.List<Integer> frontier = new java.util.ArrayList<>(List.of(startConceptId));
        visited.add(startConceptId);

        int expandedCount = 0;
        int depthReached = 0;

        for (int level = 0; level < clampedDepth && !frontier.isEmpty() && expandedCount < clampedMax; level++) {
            depthReached = level + 1;
            java.util.List<Integer> nextFrontier = new java.util.ArrayList<>();
            for (int nodeId : frontier) {
                if (expandedCount >= clampedMax) break;
                if ("down".equals(dir) || "both".equals(dir)) {
                    ExpansionState st = repo.findExpansionState(nodeId, modelId);
                    if ("UNEXPANDED".equals(st.expansionStatus())) {
                        expandConcept(nodeId);
                        expandedCount++;
                    }
                    for (ConceptRelationView rel : repo.findChildrenOf(nodeId, modelId)) {
                        if (visited.add(rel.childConceptId())) {
                            nextFrontier.add(rel.childConceptId());
                        }
                    }
                }
                if (("up".equals(dir) || "both".equals(dir)) && expandedCount < clampedMax) {
                    ExpansionState st = repo.findExpansionState(nodeId, modelId);
                    if ("UNEXPANDED".equals(st.parentExpansionStatus())) {
                        expandParents(nodeId);
                        expandedCount++;
                    }
                    for (ConceptRelationView rel : repo.findParentsOf(nodeId, modelId)) {
                        if (visited.add(rel.parentConceptId())) {
                            nextFrontier.add(rel.parentConceptId());
                        }
                    }
                }
            }
            frontier = nextFrontier;
        }

        return new AutoExploreSummary(expandedCount, depthReached, buildFocal(startConceptId, modelId, modelId));
    }

    /**
     * Resolves a user's search query that wasn't picked from existing suggestions:
     * Supports 1 or more concepts in a single query. For each concept:
     * - If it matches an existing concept, only matchedConceptId is returned (name/category/subject are null).
     * - Otherwise creates a canonical UNEXPANDED stub.
     */
    public List<ConceptView> resolveOrCreateConcepts(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Query must not be blank");
        }

        List<ConceptView> candidates = repo.findCandidatesFullText(rawQuery, 10);
        String candidateList = candidates.stream()
                .map(c -> c.conceptId() + ": " + c.fullSlug() + " (" + c.conceptName() + ")")
                .collect(Collectors.joining("\n"));
        String categoriesList = repo.findAllCategories().stream()
                .map(LookupItem::slug)
                .collect(Collectors.joining(", "));
        String subjectsList = repo.findAllSubjects().stream()
                .map(SubjectItem::slug)
                .collect(Collectors.joining(", "));

        String systemPrompt = """
                You are a factual knowledge-graph gatekeeper.
                Given a user query, extract 1 or more valid, context-free factual concepts (NOT personal notes, tasks, or nonsense).
                - If the query contains no valid factual concepts, set isValidQuery = false, concepts = [], and provide a concise 1-sentence rejectionReason explaining why (e.g., fictional character, personal task, or gibberish).
                - Otherwise set rejectionReason = null.
                - For each concept:
                  * If it matches one of the existing concepts, set matchedConceptId to its ID and set name, categorySlug, subjectSlug to null.
                  * Otherwise set matchedConceptId to null and ALWAYS provide non-null name, categorySlug, and subjectSlug:
                    - name: Singular, Title Case noun (e.g., 'Table', 'Primary Key', 'SQL' — NEVER plural like 'Tables' or lowercase like 'table'). Strip redundant subject prefixes (e.g., 'Database Index' under 'databases' MUST be named 'Index', NOT 'Database Index').
                    - categorySlug: Broad field (e.g., 'computer-science', 'mathematics').
                    - subjectSlug: Specific sub-domain inside that category (e.g., 'databases', 'networking'). NEVER repeat the same slug for both categorySlug and subjectSlug.
                """;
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

        Map<String, Object> schema = Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("isValidQuery", "rejectionReason", "concepts"),
                "properties", Map.of(
                        "isValidQuery", Map.of("type", "boolean"),
                        "rejectionReason", Map.of("type", List.of("string", "null")),
                        "concepts", Map.of(
                                "type", "array",
                                "items", Map.of(
                                        "type", "object",
                                        "additionalProperties", false,
                                        "required", List.of("matchedConceptId", "name", "categorySlug", "subjectSlug"),
                                        "properties", Map.of(
                                                "matchedConceptId", Map.of("type", List.of("integer", "null")),
                                                "name", Map.of("type", List.of("string", "null")),
                                                "categorySlug", Map.of("type", List.of("string", "null")),
                                                "subjectSlug", Map.of("type", List.of("string", "null"))
                                        )
                                )
                        )
                )
        );

        ResolveConceptsResult result = gemini.callStructured(
                systemPrompt, userPrompt, "resolve_concepts", schema, ResolveConceptsResult.class);

        if (!result.isValidQuery() || result.concepts() == null || result.concepts().isEmpty()) {
            String reason = (result.rejectionReason() != null && !result.rejectionReason().isBlank())
                    ? result.rejectionReason().trim()
                    : "Input was not recognized as a valid factual concept.";
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, reason);
        }

        java.util.List<ConceptView> resolved = new java.util.ArrayList<>();
        for (ResolvedConceptItem item : result.concepts()) {
            if (item.matchedConceptId() != null && item.matchedConceptId() > 0) {
                var existing = repo.findById(item.matchedConceptId());
                if (existing.isPresent()) {
                    resolved.add(existing.get());
                    continue;
                }
            }
            if (item.name() == null || item.name().isBlank()) continue;

            String catSlug = truncate(toSlug(item.categorySlug()), 120);
            String subSlug = truncate(toSlug(item.subjectSlug()), 120);
            String conceptSlug = truncate(toSlug(item.name()), 150);
            if (conceptSlug.isEmpty()) continue;
            if (catSlug.isEmpty()) catSlug = "general";
            if (subSlug.isEmpty()) subSlug = "general";

            int catId = repo.findOrCreateCategory(catSlug, truncate(toTitle(catSlug), 120));
            int subId = repo.findOrCreateSubject(catId, subSlug, truncate(toTitle(subSlug), 120));
            int conceptId = repo.findOrCreateConceptStub(subId, conceptSlug, truncate(item.name().trim(), 150));
            repo.findById(conceptId).ifPresent(resolved::add);
        }

        if (resolved.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "No valid concepts could be resolved from the query.");
        }
        return resolved;
    }

    /**
     * Stage 1 — Discover child concepts by name, category, and subject (fast DAG expansion).
     */
    public FocalConceptResponse expandConcept(int conceptId) {
        ConceptView concept = repo.findById(conceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found"));

        int modelId = getActiveModelId();
        if (!repo.tryLockForExpansion(conceptId, modelId)) {
            return buildFocal(conceptId, modelId, modelId);
        }

        try {
            String categoriesList = repo.findAllCategories().stream()
                    .map(LookupItem::slug)
                    .collect(Collectors.joining(", "));
            String subjectsList = repo.findAllSubjects().stream()
                    .map(SubjectItem::slug)
                    .collect(Collectors.joining(", "));

            String systemPrompt = """
                    You decompose a single factual concept into the core constituent concepts that make it up.
                    - Only list factual building-block concepts (nouns/ideas), never procedural steps or essay sections.
                    - Always use singular, Title Case names (e.g., 'Table', 'Row', 'Column', 'Constraint' — NEVER plural like 'Tables' or 'Rows').
                    - Strip redundant subject prefixes (e.g., 'Index' under 'databases', NOT 'Database Index').
                    - NEVER include the concept itself, a synonym, or a shorter/longer form of the same concept (e.g., do NOT list 'Index' as a child of 'Database Index').
                    - categorySlug must be the broad field (e.g., 'computer-science') and subjectSlug the specific sub-domain (e.g., 'databases'); NEVER repeat the same slug for both. Reuse existing ones when appropriate.
                    - If the concept is atomic and cannot be meaningfully broken down further, set isLeaf = true and composedOf = [].
                    """;
            String userPrompt = """
                    Concept: %s
                    Category: %s
                    Subject: %s
                    Existing categories: %s
                    Existing subjects: %s
                    """.formatted(concept.conceptName(), concept.categorySlug(), concept.subjectSlug(), categoriesList, subjectsList);

            Map<String, Object> schema = Map.of(
                    "type", "object",
                    "additionalProperties", false,
                    "required", List.of("isValidConcept", "isLeaf", "composedOf"),
                    "properties", Map.of(
                            "isValidConcept", Map.of("type", "boolean"),
                            "isLeaf", Map.of("type", "boolean"),
                            "composedOf", Map.of(
                                    "type", "array",
                                    "items", Map.of(
                                            "type", "object",
                                            "additionalProperties", false,
                                            "required", List.of("name", "categorySlug", "subjectSlug"),
                                            "properties", Map.of(
                                                    "name", Map.of("type", "string"),
                                                    "categorySlug", Map.of("type", "string"),
                                                    "subjectSlug", Map.of("type", "string")
                                            )
                                    )
                            )
                    )
            );

            DiscoverComponentsResult result = gemini.callStructured(
                    systemPrompt, userPrompt, "discover_components", schema, DiscoverComponentsResult.class);

            if (result.isLeaf() || result.composedOf() == null || result.composedOf().isEmpty()) {
                repo.updateExpansionStatus(conceptId, modelId, "LEAF");
            } else {
                for (DiscoveredConcept child : result.composedOf()) {
                    String catSlug = truncate(toSlug(child.categorySlug()), 120);
                    String subSlug = truncate(toSlug(child.subjectSlug()), 120);
                    String childSlug = truncate(toSlug(child.name()), 150);
                    if (childSlug.isEmpty()) continue;

                    int catId = repo.findOrCreateCategory(catSlug, truncate(toTitle(catSlug), 120));
                    int subId = repo.findOrCreateSubject(catId, subSlug, truncate(toTitle(subSlug), 120));
                    int childId = repo.findOrCreateConceptStub(subId, childSlug, truncate(child.name().trim(), 150));
                    if (childId != conceptId) {
                        repo.linkComponent(conceptId, childId, modelId);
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
     * Stage 1b — Discover parent concepts ("What larger concepts is this a key component of?").
     */
    public FocalConceptResponse expandParents(int conceptId) {
        ConceptView concept = repo.findById(conceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found"));

        int modelId = getActiveModelId();
        if (!repo.tryLockForParentExpansion(conceptId, modelId)) {
            return buildFocal(conceptId, modelId, modelId);
        }

        try {
            String categoriesList = repo.findAllCategories().stream()
                    .map(LookupItem::slug)
                    .collect(Collectors.joining(", "));
            String subjectsList = repo.findAllSubjects().stream()
                    .map(SubjectItem::slug)
                    .collect(Collectors.joining(", "));

            String systemPrompt = """
                    Identify 2 to 5 larger factual concepts that the given concept is a direct, core component of.
                    - Only list factual parent concepts (nouns/systems/ideas), never vague categories or tasks.
                    - Always use singular, Title Case names (e.g., 'Relational Database', 'Storage Engine' — NEVER plural).
                    - Do NOT repeat the subject name as a prefix if redundant.
                    - categorySlug must be the broad field (e.g., 'computer-science') and subjectSlug the specific sub-domain (e.g., 'databases'); NEVER repeat the same slug for both. Reuse existing ones when appropriate.
                    - If this concept is already a broad top-level root concept, set isRoot = true and partOf = [].
                    """;
            String userPrompt = """
                    Concept: %s
                    Category: %s
                    Subject: %s
                    Existing categories: %s
                    Existing subjects: %s
                    """.formatted(concept.conceptName(), concept.categorySlug(), concept.subjectSlug(), categoriesList, subjectsList);

            Map<String, Object> schema = Map.of(
                    "type", "object",
                    "additionalProperties", false,
                    "required", List.of("isValidConcept", "isRoot", "partOf"),
                    "properties", Map.of(
                            "isValidConcept", Map.of("type", "boolean"),
                            "isRoot", Map.of("type", "boolean"),
                            "partOf", Map.of(
                                    "type", "array",
                                    "items", Map.of(
                                            "type", "object",
                                            "additionalProperties", false,
                                            "required", List.of("name", "categorySlug", "subjectSlug"),
                                            "properties", Map.of(
                                                    "name", Map.of("type", "string"),
                                                    "categorySlug", Map.of("type", "string"),
                                                    "subjectSlug", Map.of("type", "string")
                                            )
                                    )
                            )
                    )
            );

            DiscoverParentsResult result = gemini.callStructured(
                    systemPrompt, userPrompt, "discover_parents", schema, DiscoverParentsResult.class);

            if (result.isRoot() || result.partOf() == null || result.partOf().isEmpty()) {
                repo.updateParentExpansionStatus(conceptId, modelId, "ROOT");
            } else {
                for (DiscoveredConcept parent : result.partOf()) {
                    String catSlug = truncate(toSlug(parent.categorySlug()), 120);
                    String subSlug = truncate(toSlug(parent.subjectSlug()), 120);
                    String parentSlug = truncate(toSlug(parent.name()), 150);
                    if (parentSlug.isEmpty()) continue;

                    int catId = repo.findOrCreateCategory(catSlug, truncate(toTitle(catSlug), 120));
                    int subId = repo.findOrCreateSubject(catId, subSlug, truncate(toTitle(subSlug), 120));
                    int parentId = repo.findOrCreateConceptStub(subId, parentSlug, truncate(parent.name().trim(), 150));
                    if (parentId != conceptId) {
                        repo.linkComponent(parentId, conceptId, modelId);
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
     * Stage 2 — Define a single concept (definition + purpose) on demand for the active model.
     */
    public ConceptDefinitionView defineConcept(int conceptId) {
        ConceptView concept = repo.findById(conceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found"));

        int modelId = getActiveModelId();
        var existingDef = repo.findDefinition(conceptId, modelId);
        if (existingDef.isPresent()) {
            return existingDef.get();
        }

        String systemPrompt = """
                Provide a concise, objective, context-free definition (what it is), purpose (why it exists / what problem it solves),
                and 0 to 4 common abbreviations or alternate names (aliases, e.g. 'DB', 'RDBMS', 'FK') for the given concept.
                Keep definition and purpose to 1-2 clear sentences each.
                """;
        String userPrompt = "Concept: %s (Category: %s, Subject: %s)"
                .formatted(concept.conceptName(), concept.categoryName(), concept.subjectName());

        Map<String, Object> schema = Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("definition", "purpose", "aliases"),
                "properties", Map.of(
                        "definition", Map.of("type", "string"),
                        "purpose", Map.of("type", "string"),
                        "aliases", Map.of(
                                "type", "array",
                                "items", Map.of("type", "string")
                        )
                )
        );

        DefineConceptResult result = gemini.callStructured(
                systemPrompt, userPrompt, "define_concept", schema, DefineConceptResult.class);

        repo.saveDefinition(conceptId, modelId, result.definition().trim(), result.purpose().trim());
        if (result.aliases() != null) {
            for (String alias : result.aliases()) {
                if (alias != null && !alias.isBlank()) {
                    repo.addConceptAlias(conceptId, truncate(alias.trim(), 120));
                }
            }
        }
        return repo.findDefinition(conceptId, modelId).orElseThrow();
    }

    /**
     * Suggests 3 to 5 relevant parameter types a user might want to crystallize for this concept,
     * reusing existing parameter_types when they fit or creating new domain-specific ones.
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

        Map<String, Object> schema = Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("parameterTypes"),
                "properties", Map.of(
                        "parameterTypes", Map.of(
                                "type", "array",
                                "items", Map.of(
                                        "type", "object",
                                        "additionalProperties", false,
                                        "required", List.of("slug", "name", "parameterGroup", "description"),
                                        "properties", Map.of(
                                                "slug", Map.of("type", "string"),
                                                "name", Map.of("type", "string"),
                                                "parameterGroup", Map.of("type", "string", "enum", List.of("LEARN", "APPLY", "METRIC")),
                                                "description", Map.of("type", "string")
                                        )
                                )
                        )
                )
        );

        SuggestParametersResult result = gemini.callStructured(
                systemPrompt, userPrompt, "suggest_parameters", schema, SuggestParametersResult.class);

        java.util.List<ParameterTypeItem> suggested = new java.util.ArrayList<>();
        if (result.parameterTypes() != null) {
            for (SuggestedParameterType item : result.parameterTypes()) {
                String slug = truncate(toSlug(item.slug()), 80);
                if (slug.isEmpty()) continue;
                String name = truncate((item.name() == null || item.name().isBlank()) ? toTitle(slug) : item.name().trim(), 100);
                String group = item.parameterGroup() == null ? "APPLY" : item.parameterGroup().trim().toUpperCase(Locale.ROOT);
                String desc = (item.description() == null || item.description().isBlank()) ? null : truncate(item.description().trim(), 255);
                int id = repo.findOrCreateParameterType(slug, name, group, desc);
                suggested.add(new ParameterTypeItem(id, slug, name, group, desc));
            }
        }
        return suggested;
    }

    /**
     * Stage 3 — Explain a parent -> child relationship using predefined purpose_tags on demand.
     */
    public List<ConceptRelationView> explainRelation(int parentConceptId, int childConceptId) {
        ConceptView parent = repo.findById(parentConceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Parent concept not found"));
        ConceptView child = repo.findById(childConceptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Child concept not found"));

        List<LookupItem> tags = repo.findAllPurposeTags();
        String existingTags = tags.stream()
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

        Map<String, Object> schema = Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("purposes"),
                "properties", Map.of(
                        "purposes", Map.of(
                                "type", "array",
                                "items", Map.of(
                                        "type", "object",
                                        "additionalProperties", false,
                                        "required", List.of("purposeTagSlug", "explanation"),
                                        "properties", Map.of(
                                                "purposeTagSlug", Map.of("type", "string"),
                                                "explanation", Map.of("type", "string")
                                        )
                                )
                        )
                )
        );

        ExplainRelationResult result = gemini.callStructured(
                systemPrompt, userPrompt, "explain_relation", schema, ExplainRelationResult.class);

        int modelId = getActiveModelId();
        if (result.purposes() != null) {
            for (TaggedExplanation item : result.purposes()) {
                String tagSlug = toSlug(item.purposeTagSlug());
                if (tagSlug.isEmpty()) continue;
                int tagId = repo.findOrCreatePurposeTag(tagSlug, toTitle(tagSlug));
                repo.addRelationPurpose(parentConceptId, childConceptId, modelId, tagId, item.explanation().trim());
            }
        }
        return repo.findChildrenOf(parentConceptId, modelId).stream()
                .filter(r -> r.childConceptId() == childConceptId)
                .toList();
    }

    /**
     * Crystallizes a predefined parameter_type onto a concept on demand.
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

        Map<String, Object> schema = Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("value"),
                "properties", Map.of("value", Map.of("type", "string"))
        );

        CrystallizeParameterResult result = gemini.callStructured(
                systemPrompt, userPrompt, "crystallize_parameter", schema, CrystallizeParameterResult.class);

        repo.addConceptParameter(conceptId, paramType.id(), result.value().trim());
        return repo.findParametersOf(conceptId);
    }

    public FocalConceptResponse buildFocal(int conceptId, Integer structureModelId, Integer definitionModelId) {
        int activeModelId = getActiveModelId();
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

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) return value;
        return value.substring(0, maxLength);
    }

    private static String toSlug(String input) {
        if (input == null) return "";
        String slug = input.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        return slug;
    }

    private static String toTitle(String slug) {
        if (slug == null || slug.isBlank()) return "";
        String[] parts = slug.split("-");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
        }
        return sb.toString();
    }
}
