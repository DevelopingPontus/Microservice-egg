package com.egg.conceptsexplorer.ai;

/**
 * Single source of truth for shared LLM prompt rules and system prompt templates.
 * All slugs are computed deterministically in Java from plain text names — the LLM never formats slugs.
 */
public final class PromptTemplates {

    private PromptTemplates() {}

    // 1. Gatekeeping & Scope
    public static final String RULE_FACTUAL_ONLY =
            "- Only list factual building-block concepts (nouns/systems/ideas), never procedural steps, tasks, or essay sections.";

    // 2. Naming
    public static final String RULE_NAMING =
            "- Always use singular, spaced Title Case names (e.g., 'Table', 'Primary Key', 'Clock Signal' — NEVER plural like 'Tables' and NEVER PascalCase without spaces like 'ClockSignal'). Strip redundant subject prefixes (e.g., 'Index' under 'Databases', NOT 'Database Index').";

    // 3. Taxonomy
    public static final String RULE_TAXONOMY =
            "- Assign each concept its true, canonical domain category and subject in plain Title Case (e.g., 'Computer Science' / 'Incident Management', 'Physics' / 'Metrology', 'Mathematics' / 'Order Theory') — NOT just the parent's category/subject. Universal physical/math concepts belong in 'Physics' or 'Mathematics' even if not in the existing list yet. Reuse an existing category/subject ONLY when it truly fits, and NEVER use the same name for both category and subject.";

    // 4. Graph Boundaries
    public static final String RULE_NO_SELF_OR_SYNONYM =
            "- NEVER include the concept itself, a synonym, or a shorter/longer form of the same concept (e.g., do NOT list 'Index' as a child of 'Database Index').";

    // 5. Prose & Conciseness
    public static final String RULE_CONCISE_PROSE =
            "- Keep explanations objective, context-free, and concise (1-2 clear sentences).";

    public static String resolveSystemPrompt() {
        return """
                You are a factual knowledge-graph gatekeeper.
                Given a user query, extract 1 or more valid, context-free factual concepts (NOT personal notes, tasks, or nonsense).
                - If the query contains no valid factual concepts, set isValidQuery = false, concepts = [], and provide a concise 1-sentence rejectionReason explaining why (e.g., fictional character, personal task, or gibberish).
                - Otherwise set rejectionReason = null.
                - For each concept:
                  * If it matches one of the existing concepts, set matchedConceptId to its ID and set name, category, subject to null.
                  * Otherwise set matchedConceptId to null and ALWAYS provide non-null name, category, and subject:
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

    public static String defineConceptSystemPrompt() {
        return """
                Provide an objective, context-free definition (what it is), purpose (why it exists / what problem it solves),
                and 0 to 4 common English abbreviations or alternate names (aliases, e.g. 'DB', 'RDBMS', 'FK') for the given concept.
                %s
                """.formatted(RULE_CONCISE_PROSE);
    }

    public static String suggestParametersSystemPrompt() {
        return """
                Suggest the genuinely relevant factual attributes for the given concept, classified into 3 strict lenses:
                - LEARN: how to study/understand it (e.g., 'Difficulty', 'Estimated Study Minutes', 'Mental Model', 'Analogy').
                - APPLY: how to use it well in practice (e.g., 'Key Tradeoff', 'Common Pitfall', 'When To Use', 'Best Practice').
                - METRIC: objective measurable values, formulas, or limits (e.g., 'Time Complexity', 'Space Complexity', 'Formula', 'Typical Latency').
                Do NOT suggest sub-components, sub-systems, or child concepts (e.g., do NOT suggest 'Storage Engine Architecture' for 'Database').
                Prefer reusing existing parameter types from the list when they fit; otherwise propose a clean Title Case name and short description.
                """;
    }

    public static String explainRelationSystemPrompt() {
        return """
                Explain why the child concept is a component of the parent concept.
                Return 1 to 2 items. Prefer reusing an existing purposeTag from the list when one fits; otherwise propose a concise single-word Title Case purposeTag (e.g., 'Secure', 'Modular').
                %s
                """.formatted(RULE_CONCISE_PROSE);
    }

    public static String crystallizeParameterSystemPrompt() {
        return "Provide a concise, factual value for the requested parameter of the given concept.";
    }
}
