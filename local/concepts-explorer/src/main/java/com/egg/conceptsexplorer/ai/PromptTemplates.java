package com.egg.conceptsexplorer.ai;

/**
 * Single source of truth for shared LLM prompt rules and system prompt templates.
 * Keeps naming, taxonomy, and factual-only constraints consistent across all AI stages.
 */
public final class PromptTemplates {

    private PromptTemplates() {}

    public static final String RULE_FACTUAL_ONLY =
            "- Only list factual building-block concepts (nouns/systems/ideas), never procedural steps, tasks, or essay sections.";

    public static final String RULE_NAMING =
            "- Always use singular, spaced Title Case names (e.g., 'Table', 'Primary Key', 'Clock Signal' — NEVER plural like 'Tables' and NEVER PascalCase without spaces like 'ClockSignal'). Strip redundant subject prefixes (e.g., 'Index' under 'databases', NOT 'Database Index').";

    public static final String RULE_NO_SELF_OR_SYNONYM =
            "- NEVER include the concept itself, a synonym, or a shorter/longer form of the same concept (e.g., do NOT list 'Index' as a child of 'Database Index').";

    public static final String RULE_TAXONOMY =
            "- Assign each concept its true, canonical domain categorySlug and subjectSlug — NOT just the parent's category/subject. Universal physical/math concepts (e.g., 'Hertz', 'Second', 'Supremum') belong in 'physics' or 'mathematics' even if those categories are not in the existing list yet. Use specific subjects (e.g., 'incident-management', 'programming-languages', 'metrology') instead of broad catch-alls. Reuse an existing category/subject ONLY when it truly fits, and NEVER repeat the same slug for both categorySlug and subjectSlug.";

    public static String resolveSystemPrompt() {
        return """
                You are a factual knowledge-graph gatekeeper.
                Given a user query, extract 1 or more valid, context-free factual concepts (NOT personal notes, tasks, or nonsense).
                - If the query contains no valid factual concepts, set isValidQuery = false, concepts = [], and provide a concise 1-sentence rejectionReason explaining why (e.g., fictional character, personal task, or gibberish).
                - Otherwise set rejectionReason = null.
                - For each concept:
                  * If it matches one of the existing concepts, set matchedConceptId to its ID and set name, categorySlug, subjectSlug to null.
                  * Otherwise set matchedConceptId to null and ALWAYS provide non-null name, categorySlug, and subjectSlug:
                %s
                %s
                """.formatted(RULE_NAMING, RULE_TAXONOMY);
    }

    public static String expandComponentsSystemPrompt() {
        return """
                You decompose a single factual concept into the core constituent concepts that make it up.
                %s
                %s
                %s
                %s
                - If the concept is atomic and cannot be meaningfully broken down further, set isLeaf = true and composedOf = [].
                """.formatted(RULE_FACTUAL_ONLY, RULE_NAMING, RULE_NO_SELF_OR_SYNONYM, RULE_TAXONOMY);
    }

    public static String expandParentsSystemPrompt() {
        return """
                Identify 2 to 5 larger factual concepts that the given concept is a direct, core component of.
                %s
                %s
                %s
                %s
                - If this concept is already a broad top-level root concept, set isRoot = true and partOf = [].
                """.formatted(RULE_FACTUAL_ONLY, RULE_NAMING, RULE_NO_SELF_OR_SYNONYM, RULE_TAXONOMY);
    }
}
