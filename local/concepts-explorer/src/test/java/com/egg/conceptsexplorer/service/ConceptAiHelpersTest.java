package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiClient;
import com.egg.conceptsexplorer.model.ConceptModels.LookupItem;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConceptAiHelpersTest {

    @Mock
    private ConceptRepository repo;

    @Mock
    private AiClient gemini;

    private ConceptAiHelpers helpers;

    @BeforeEach
    void setUp() {
        helpers = new ConceptAiHelpers(repo, gemini);
    }

    @Test
    void toSlugNormalizesCaseSpacesAndSymbols() {
        assertEquals("b-tree", helpers.toSlug("B-Tree"));
        assertEquals("clock-signal", helpers.toSlug("ClockSignal"));
        assertEquals("phase-locked-loop", helpers.toSlug("PhaseLockedLoop"));
        assertEquals("sql-joins", helpers.toSlug("  SQL   Joins!! "));
        assertEquals("3nf", helpers.toSlug("3NF"));
        assertEquals("", helpers.toSlug("   "));
        assertEquals("", helpers.toSlug(null));
    }

    @Test
    void toTitleFormatsKebabSlugToTitleCase() {
        assertEquals("Computer Science", helpers.toTitle("computer-science"));
        assertEquals("Databases", helpers.toTitle("databases"));
        assertEquals("", helpers.toTitle(""));
        assertEquals("", helpers.toTitle(null));
    }

    @Test
    void truncateRespectsMaxLength() {
        assertEquals("abc", helpers.truncate("abcdef", 3));
        assertEquals("abc", helpers.truncate("abc", 10));
        assertNull(helpers.truncate(null, 5));
    }

    @Test
    void upsertCanonicalConceptFallsBackToGeneralWhenCategoryOrSubjectBlank() {
        when(repo.findOrCreateCategory("general", "General")).thenReturn(1);
        when(repo.findOrCreateSubject(1, "general", "General")).thenReturn(2);
        when(repo.findOrCreateConceptStub(2, "index", "Index")).thenReturn(42);

        OptionalInt id = helpers.upsertCanonicalConcept("", null, "  Index  ");

        assertEquals(OptionalInt.of(42), id);
        verify(repo).findOrCreateCategory("general", "General");
        verify(repo).findOrCreateSubject(1, "general", "General");
        verify(repo).findOrCreateConceptStub(2, "index", "Index");
    }

    @Test
    void upsertCanonicalConceptReturnsEmptyForBlankName() {
        assertEquals(OptionalInt.empty(), helpers.upsertCanonicalConcept("computer-science", "databases", "   "));
        verifyNoInteractions(repo);
    }

    @Test
    void existingCategoriesCsvJoinsSlugsCleanly() {
        when(repo.findAllCategories()).thenReturn(List.of(
                new LookupItem(1, "computer-science", "Computer Science"),
                new LookupItem(2, "mathematics", "Mathematics")));

        assertEquals("computer-science, mathematics", helpers.existingCategoriesCsv());
    }

    @Test
    void formatParentContextsHandlesEmptyAndMultipleParents() {
        assertEquals("(none yet)", helpers.formatParentContexts(List.of()));

        String formatted = helpers.formatParentContexts(List.of(
                new com.egg.conceptsexplorer.model.ConceptModels.ParentContextRow("Severity Level", "Impact, Workaround Availability"),
                new com.egg.conceptsexplorer.model.ConceptModels.ParentContextRow("Alert", null)
        ));
        assertEquals(
                "- Severity Level (other children: Impact, Workaround Availability)\n- Alert",
                formatted);
    }
}
