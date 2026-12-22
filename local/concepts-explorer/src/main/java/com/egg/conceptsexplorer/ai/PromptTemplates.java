package com.egg.conceptsexplorer.ai;

/**
 * Single source of truth for shared LLM prompt rules and system prompt templates.
 * Every prompt follows the same Input -> Task -> Rules structure using positive-only rules.
 * All slugs are computed deterministically in Java from plain text names.
 */
public final class PromptTemplates {

    private PromptTemplates() {}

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
                Task: Decompose the concept into the core constituent concepts that make it up. If it is atomic and cannot be meaningfully broken down further, set isLeaf = true and composedOf = [].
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
                Task: Identify the larger factual concepts that this concept is a direct, core component of. If it is already a broad top-level root concept, set isRoot = true and partOf = [].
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
                Input: Proposed concepts (each with proposedIndex, name, category, subject, aliases) and candidate existing concepts from the database (each with id, name, category, subject).
                Task: For each proposed concept, return its proposedIndex, the matchedConceptId of the existing candidate that represents the exact same concept (including synonyms, abbreviations, or redundant-prefix variants), or null if it is genuinely distinct, and moveToProposedRealm (true only if matchedConceptId is non-null AND the proposed category/subject is a strictly more fundamental home realm than the existing candidate's current realm).
                Rules:
                - Match even when category or subject differs if both refer to the same underlying entity or idea reused across fields.
                - Keep moveToProposedRealm = false unless the proposed realm is clearly the concept's more fundamental home field.
                - Return one entry per proposedIndex.
                """;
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
