package com.egg.conceptsexplorer.ai;

import com.egg.conceptsexplorer.model.ConceptModels.ParentContextRow;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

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

    @Test
    void formatParentContextsHandlesEmptyAndMultipleParents() {
        assertEquals("(none yet)", PromptTemplates.formatParentContexts(List.of()));

        String formatted = PromptTemplates.formatParentContexts(List.of(
                new ParentContextRow("Severity Level", "Impact, Workaround Availability"),
                new ParentContextRow("Alert", null)
        ));
        assertEquals(
                "- Severity Level (other children: Impact, Workaround Availability)\n- Alert",
                formatted);
    }

    @Test
    void formatSlugsCsvHandlesEmptyAndList() {
        assertEquals("(none yet)", PromptTemplates.formatSlugsCsv(List.of()));
        assertEquals("computer-science, mathematics", PromptTemplates.formatSlugsCsv(List.of("computer-science", "mathematics")));
    }
}
