package com.egg.conceptsexplorer.ai;

import com.egg.conceptsexplorer.ai.AiDtos.DiscoveredConcept;
import com.egg.conceptsexplorer.model.ConceptModels.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Single source of truth for shared LLM prompt rules, data-to-prompt formatters,
 * and paired (system, user) prompt templates.
 * System and user messages stay separate over HTTP to preserve prompt caching.
 */
public final class PromptTemplates {

    private PromptTemplates() {}

    public record PromptPair(String system, String user) {}

    // 1. Gatekeeping & Scope
    public static final String RULE_FACTUAL_ONLY =
            "- Only list established, standalone, context-free factual concepts.";

    // 2. Text Output Formatting & Naming
    public static final String RULE_TEXT_FORMAT =
            "- Format all names, categories, subjects, and tags in singular, spaced Title Case.";

    public static final String RULE_NAMING =
            "- Use the concise canonical name without redundant subject prefixes.";

    // 3. Taxonomy
    public static final String RULE_TAXONOMY =
            "- Assign each concept its true, canonical broad field as category and a distinct, specific sub-domain as subject. Place universal or cross-domain concepts in their fundamental home field, even if that category is not in the existing list yet. Reuse an existing category/subject only when it truly fits.";

    // 4. Graph Boundaries
    public static final String RULE_NO_SELF_OR_SYNONYM =
            "- List only distinct concepts different from the input concept itself.";

    // 5. Prose & Conciseness
    public static final String RULE_CONCISE_PROSE =
            "- Keep explanations objective, context-free, and concise (1-2 clear sentences).";

    // ============================================================
    // DATA-TO-PROMPT FORMATTERS
    // ============================================================

    public static String formatParentContexts(List<ParentContextRow> rows) {
        if (rows == null || rows.isEmpty()) return "(none yet)";
        return rows.stream()
                .map(row -> {
                    if (row.otherChildren() == null || row.otherChildren().isBlank()) {
                        return "- " + row.parentName();
                    }
                    return "- " + row.parentName() + " (other children: " + limitCsv(row.otherChildren(), 10) + ")";
                })
                .collect(Collectors.joining("\n"));
    }

    public static String formatCandidateConcepts(List<ConceptView> candidates) {
        if (candidates == null || candidates.isEmpty()) return "(none)";
        return candidates.stream()
                .map(c -> c.conceptId() + ": " + c.fullSlug() + " (" + c.conceptName() + ")")
                .collect(Collectors.joining("\n"));
    }

    public static String formatSlugsCsv(List<String> slugs) {
        if (slugs == null || slugs.isEmpty()) return "(none yet)";
        return String.join(", ", slugs);
    }

    public static String limitCsv(String csv, int maxItems) {
        if (csv == null || csv.isBlank()) return "(none)";
        return Arrays.stream(csv.split(", "))
                .limit(maxItems)
                .collect(Collectors.joining(", "));
    }

    // ============================================================
    // PAIRED (SYSTEM + USER) PROMPT BUILDERS
    // ============================================================

    public static PromptPair resolve(
            String query,
            List<String> existingCategories,
            List<String> existingSubjects,
            List<ConceptView> candidates) {
        String user = """
                Requested query: %s
                Existing categories: %s
                Existing subjects: %s
                Closest existing concepts:
                %s
                """.formatted(
                query,
                formatSlugsCsv(existingCategories),
                formatSlugsCsv(existingSubjects),
                formatCandidateConcepts(candidates));
        return new PromptPair(resolveSystemPrompt(), user);
    }

    public static PromptPair expandComponents(
            String conceptName,
            String categoryName,
            String subjectName,
            List<ParentContextRow> parentContexts,
            List<String> existingCategories,
            List<String> existingSubjects) {
        String user = """
                Concept: %s
                Category: %s
                Subject: %s
                Parent concepts (and their other children):
                %s
                Existing categories: %s
                Existing subjects: %s
                """.formatted(
                conceptName,
                categoryName,
                subjectName,
                formatParentContexts(parentContexts),
                formatSlugsCsv(existingCategories),
                formatSlugsCsv(existingSubjects));
        return new PromptPair(expandComponentsSystemPrompt(), user);
    }

    public static PromptPair expandParents(
            String conceptName,
            String categoryName,
            String subjectName,
            List<String> existingCategories,
            List<String> existingSubjects) {
        String user = """
                Concept: %s
                Category: %s
                Subject: %s
                Existing categories: %s
                Existing subjects: %s
                """.formatted(
                conceptName,
                categoryName,
                subjectName,
                formatSlugsCsv(existingCategories),
                formatSlugsCsv(existingSubjects));
        return new PromptPair(expandParentsSystemPrompt(), user);
    }

    public static PromptPair defineConcept(String conceptName, String categoryName, String subjectName) {
        String user = "Concept: %s (Category: %s, Subject: %s)".formatted(conceptName, categoryName, subjectName);
        return new PromptPair(defineConceptSystemPrompt(), user);
    }

    public static PromptPair suggestParameters(
            String conceptName, String categoryName, String subjectName, List<ParameterTypeItem> existingParamTypes) {
        String formatted = (existingParamTypes == null || existingParamTypes.isEmpty())
                ? "(none yet)"
                : existingParamTypes.stream()
                        .map(pt -> pt.name() + " [" + pt.parameterGroup() + "]")
                        .collect(Collectors.joining(", "));
        String user = """
                Concept: %s (Category: %s, Subject: %s)
                Existing parameter types: %s
                """.formatted(conceptName, categoryName, subjectName, formatted);
        return new PromptPair(suggestParametersSystemPrompt(), user);
    }

    public static PromptPair explainRelation(
            String parentName, String parentSubject, String childName, String childSubject, List<LookupItem> existingTags) {
        String formatted = (existingTags == null || existingTags.isEmpty())
                ? "(none yet)"
                : existingTags.stream().map(LookupItem::name).collect(Collectors.joining(", "));
        String user = """
                Parent concept: %s (%s)
                Child concept: %s (%s)
                Existing purposeTag values: %s
                """.formatted(parentName, parentSubject, childName, childSubject, formatted);
        return new PromptPair(explainRelationSystemPrompt(), user);
    }

    public static PromptPair crystallizeParameter(
            String conceptName, String subjectName, String paramName, String paramDescription) {
        String user = """
                Concept: %s (Subject: %s)
                Parameter: %s — %s
                """.formatted(conceptName, subjectName, paramName, paramDescription);
        return new PromptPair(crystallizeParameterSystemPrompt(), user);
    }

    public static PromptPair reconcileConcepts(
            String sourceConceptName,
            List<DiscoveredConcept> proposed,
            Map<Integer, List<ConceptView>> ambiguousCandidates,
            Map<Integer, NeighborSummary> neighborsById) {
        StringBuilder sb = new StringBuilder("Context (expanding concept): ")
                .append(sourceConceptName).append("\n\n");
        for (var entry : ambiguousCandidates.entrySet()) {
            int idx = entry.getKey();
            DiscoveredConcept item = proposed.get(idx);
            String aliasesStr = (item.aliases() == null || item.aliases().isEmpty())
                    ? "none"
                    : String.join(", ", item.aliases());
            sb.append("Proposed [").append(idx).append("]: ")
                    .append(item.name()).append(" (").append(item.category()).append(" / ").append(item.subject())
                    .append(") | aliases: ").append(aliasesStr).append("\n  Candidates:\n");
            for (ConceptView cand : entry.getValue()) {
                NeighborSummary ns = neighborsById.get(cand.conceptId());
                sb.append("    - id=").append(cand.conceptId()).append(": ")
                        .append(cand.conceptName()).append(" (").append(cand.categoryName())
                        .append(" / ").append(cand.subjectName()).append(")")
                        .append(" | parents: ").append(limitCsv(ns != null ? ns.parents() : null, 6))
                        .append(" | children: ").append(limitCsv(ns != null ? ns.children() : null, 6))
                        .append("\n");
            }
        }
        return new PromptPair(reconcileConceptsSystemPrompt(), sb.toString());
    }

    public static PromptPair adjudicateDuplicate(
            String slug,
            List<ConceptView> members,
            Map<Integer, NeighborSummary> neighborsById) {
        StringBuilder sb = new StringBuilder("Duplicate slug group: ").append(slug).append("\n");
        for (ConceptView m : members) {
            NeighborSummary ns = neighborsById.get(m.conceptId());
            sb.append("- id=").append(m.conceptId())
                    .append(": ").append(m.conceptName())
                    .append(" (").append(m.categoryName()).append(" / ").append(m.subjectName()).append(")\n")
                    .append("  parents: ").append(limitCsv(ns != null ? ns.parents() : null, 8)).append("\n")
                    .append("  children: ").append(limitCsv(ns != null ? ns.children() : null, 8)).append("\n");
        }
        return new PromptPair(adjudicateDuplicateSystemPrompt(), sb.toString());
    }

    // ============================================================
    // SYSTEM PROMPTS
    // ============================================================

    public static String resolveSystemPrompt() {
        return """
                Input: A user query, existing categories/subjects, and closest existing concepts.
                Task: Extract 1 or more valid, context-free factual concepts. If none are valid, set isValidQuery = false, concepts = [], and give a 1-sentence rejectionReason; otherwise set rejectionReason = null.
                Rules:
                - If a concept matches an existing one, set matchedConceptId and leave name, category, and subject null.
                - Otherwise set matchedConceptId = null and provide non-null name, category, and subject:
                %s
                %s
                %s
                """.formatted(RULE_TEXT_FORMAT, RULE_NAMING, RULE_TAXONOMY);
    }

    public static String expandComponentsSystemPrompt() {
        return """
                Input: A concept, its category/subject, its parent concepts (and their other children), and existing categories/subjects.
                Task: Decompose the concept into the core constituent concepts that make it up. If it is atomic and cannot be meaningfully broken down further, set isBoundary = true and concepts = [].
                Rules:
                %s
                %s
                %s
                %s
                %s
                """.formatted(RULE_FACTUAL_ONLY, RULE_TEXT_FORMAT, RULE_NAMING, RULE_NO_SELF_OR_SYNONYM, RULE_TAXONOMY);
    }

    public static String expandParentsSystemPrompt() {
        return """
                Input: A concept, its category/subject, and existing categories/subjects.
                Task: Identify the larger factual concepts that this concept is a direct, core component of. If it is already a broad top-level root concept, set isBoundary = true and concepts = [].
                Rules:
                %s
                %s
                %s
                %s
                %s
                """.formatted(RULE_FACTUAL_ONLY, RULE_TEXT_FORMAT, RULE_NAMING, RULE_NO_SELF_OR_SYNONYM, RULE_TAXONOMY);
    }

    public static String defineConceptSystemPrompt() {
        return """
                Input: A concept with its category and subject.
                Task: Provide its definition (what it is), purpose (why it exists / what problem it solves), and any common English abbreviations or alternate names (aliases).
                Rules:
                %s
                """.formatted(RULE_CONCISE_PROSE);
    }

    public static String suggestParametersSystemPrompt() {
        return """
                Input: A concept with its category/subject and a list of existing parameter types.
                Task: Suggest genuinely relevant factual attributes for the concept, classified into 3 strict lenses:
                - LEARN: how to study/understand it.
                - APPLY: how to use it well in practice.
                - METRIC: objective measurable values, formulas, or limits.
                Rules:
                - Suggest attributes and properties only (rather than sub-components or child concepts).
                - Prefer reusing existing parameter types when they fit; otherwise propose a new name and short description.
                %s
                """.formatted(RULE_TEXT_FORMAT);
    }

    public static String explainRelationSystemPrompt() {
        return """
                Input: A parent concept, a child concept, and existing purpose tags.
                Task: Explain why the child concept is a component of the parent concept.
                Rules:
                - Prefer reusing an existing purposeTag when one fits; otherwise propose a concise single-word purposeTag.
                %s
                %s
                """.formatted(RULE_TEXT_FORMAT, RULE_CONCISE_PROSE);
    }

    public static String crystallizeParameterSystemPrompt() {
        return """
                Input: A concept and a requested parameter with its description.
                Task: Provide a concise, factual value for that parameter.
                """;
    }

    public static String reconcileConceptsSystemPrompt() {
        return """
                Input: The expanding concept name, proposed concepts (each with proposedIndex, name, category, subject, aliases), and candidate existing concepts from the database (each with id, name, category, subject, parents, children).
                Task: For each proposed concept, return its proposedIndex, the matchedConceptId of the existing candidate that means the exact same thing (including synonyms, abbreviations, or redundant-prefix variants), or null if it has a genuinely distinct meaning, and moveToProposedRealm (true only if matchedConceptId is non-null AND the proposed category/subject is a more accurate fundamental home realm than the candidate's current realm).
                Rules:
                - Match even when category or subject differs if both mean the exact same underlying concept.
                - Return one entry per proposedIndex.
                %s
                """.formatted(RULE_TAXONOMY);
    }

    public static String adjudicateDuplicateSystemPrompt() {
        return """
                Input: A group of existing database concepts sharing the same slug (each with id, name, category, subject, plus its parent and child concepts).
                Task: Decide if they mean the exact same thing (shouldMerge = true) or genuinely distinct meanings (shouldMerge = false). If shouldMerge = true, set keepId to the best existing record, list the other IDs in dropIds, and optionally set targetCategory and targetSubject (or null to keep keepId's current realm) if the merged concept belongs in a more accurate home realm. Otherwise set keepId = null, dropIds = [], targetCategory = null, targetSubject = null. Provide a 1-sentence reason.
                Rules:
                %s
                %s
                """.formatted(RULE_TEXT_FORMAT, RULE_TAXONOMY);
    }
}
