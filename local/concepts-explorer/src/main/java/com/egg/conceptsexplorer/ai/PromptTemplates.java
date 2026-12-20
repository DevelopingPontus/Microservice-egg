package com.egg.conceptsexplorer.ai;

/**
 * Single source of truth for shared LLM prompt rules and system prompt templates.
 * Every prompt follows the same Input -> Task -> Rules structure.
 * All slugs are computed deterministically in Java from plain text names.
 */
public final class PromptTemplates {

    private PromptTemplates() {}

    // 1. Gatekeeping & Scope
    public static final String RULE_FACTUAL_ONLY =
            "- Only list factual building-block concepts (nouns/systems/ideas), never procedural steps, tasks, or essay sections.";

    // 2. Text Output Formatting & Naming
    public static final String RULE_TEXT_FORMAT =
            "- Format all names, categories, subjects, and tags in singular, spaced Title Case (never plural, never unspaced PascalCase, never kebab-case).";

    public static final String RULE_NAMING =
            "- Strip redundant subject prefixes from concept names.";

    // 3. Taxonomy
    public static final String RULE_TAXONOMY =
            "- Assign each concept its true, canonical broad field as category and its specific sub-domain as subject — NOT just the parent's category/subject. Place universal or cross-domain concepts in their fundamental home field, even if that category is not in the existing list yet. Reuse an existing category/subject ONLY when it truly fits, and NEVER use the same name for both.";

    // 4. Graph Boundaries
    public static final String RULE_NO_SELF_OR_SYNONYM =
            "- NEVER include the concept itself, a synonym, or a shorter/longer form of the same concept.";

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
                Task: Identify 2 to 5 larger factual concepts that this concept is a direct, core component of. If it is already a broad top-level root concept, set isRoot = true and partOf = [].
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
                Task: Provide its definition (what it is), purpose (why it exists / what problem it solves), and 0 to 4 common English abbreviations or alternate names (aliases).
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
                - Do NOT suggest sub-components, sub-systems, or child concepts.
                - Prefer reusing existing parameter types when they fit; otherwise propose a new name and short description.
                %s
                """.formatted(RULE_TEXT_FORMAT);
    }

    public static String explainRelationSystemPrompt() {
        return """
                Input: A parent concept, a child concept, and existing purpose tags.
                Task: Return 1 to 2 items explaining why the child concept is a component of the parent concept.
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
}
