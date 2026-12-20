package com.egg.conceptsexplorer.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptTemplatesTest {

    @Test
    void allDiscoveryPromptsShareCanonicalNamingAndTaxonomyRules() {
        String resolve = PromptTemplates.resolveSystemPrompt();
        String expand = PromptTemplates.expandComponentsSystemPrompt();
        String parents = PromptTemplates.expandParentsSystemPrompt();

        for (String prompt : new String[]{resolve, expand, parents}) {
            assertTrue(prompt.contains(PromptTemplates.RULE_NAMING));
            assertTrue(prompt.contains(PromptTemplates.RULE_TAXONOMY));
        }
        assertTrue(expand.contains(PromptTemplates.RULE_FACTUAL_ONLY));
        assertTrue(expand.contains(PromptTemplates.RULE_NO_SELF_OR_SYNONYM));
        assertTrue(parents.contains(PromptTemplates.RULE_FACTUAL_ONLY));
        assertTrue(parents.contains(PromptTemplates.RULE_NO_SELF_OR_SYNONYM));
    }
}
