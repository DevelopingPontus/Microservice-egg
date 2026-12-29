package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiDtos.*;
import com.egg.conceptsexplorer.ai.AiClient;
import com.egg.conceptsexplorer.ai.PromptTemplates;
import com.egg.conceptsexplorer.model.ConceptModels.*;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConceptAiServiceTest {

    @Mock
    private ConceptRepository repo;

    @Mock
    private AiClient gemini;

    private ConceptAiService service;

    private static final ConceptView INDEX_CONCEPT = new ConceptView(
            2, "computer-science/databases/index", "index", "Index", Instant.now(),
            1, "databases", "Databases", 1, "computer-science", "Computer Science"
    );

    @BeforeEach
    void setUp() {
        ConceptAiHelpers helpers = new ConceptAiHelpers(repo, gemini);
        service = new ConceptAiService(repo, gemini, helpers);
    }

    @Test
    void resolveRejectsBlankQueryWith400() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.resolveOrCreateConcepts("   "));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(gemini);
    }

    @Test
    void resolveRejectsInvalidQueryWithReasonAndNoWrites() {
        when(repo.findAllCategories()).thenReturn(List.of());
        when(repo.findAllSubjects()).thenReturn(List.of());
        when(repo.findCandidatesFullText("Batman", 10)).thenReturn(List.of());
        when(gemini.callStructured(any(PromptTemplates.PromptPair.class), eq("resolve_concepts"), eq(ResolveConceptsResult.class)))
                .thenReturn(new ResolveConceptsResult(false, "Batman is a fictional character.", List.of()));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.resolveOrCreateConcepts("Batman"));
        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, ex.getStatusCode());
        assertEquals("Batman is a fictional character.", ex.getReason());
        verify(repo, never()).findOrCreateConceptStub(anyInt(), anyString(), anyString());
    }

    @Test
    void resolveReusesExistingMatchedConceptId() {
        when(repo.findAllCategories()).thenReturn(List.of());
        when(repo.findAllSubjects()).thenReturn(List.of());
        when(repo.findCandidatesFullText("Index", 10)).thenReturn(List.of(INDEX_CONCEPT));
        when(gemini.callStructured(any(PromptTemplates.PromptPair.class), eq("resolve_concepts"), eq(ResolveConceptsResult.class)))
                .thenReturn(new ResolveConceptsResult(true, null,
                        List.of(new ResolvedConceptItem(2, null, null, null))));
        when(repo.findById(2)).thenReturn(Optional.of(INDEX_CONCEPT));

        List<ConceptView> result = service.resolveOrCreateConcepts("Index");

        assertEquals(1, result.size());
        assertEquals(2, result.get(0).conceptId());
        verify(repo, never()).findOrCreateConceptStub(anyInt(), anyString(), anyString());
    }

    @Test
    void expandConceptSkipsAiWhenLockNotAcquired() {
        when(repo.findById(2)).thenReturn(Optional.of(INDEX_CONCEPT));
        when(gemini.getProvider()).thenReturn("groq");
        when(gemini.getModelName()).thenReturn("openai/gpt-oss-20b");
        when(repo.findOrCreateModel("groq", "openai/gpt-oss-20b")).thenReturn(1);
        when(repo.tryLockForExpansion(2, 1)).thenReturn(false);
        when(repo.findExpansionState(2, 1)).thenReturn(new ExpansionState("EXPANDED", "UNEXPANDED"));
        when(repo.findDefinition(2, 1)).thenReturn(Optional.empty());
        when(repo.findParentsOf(2, 1)).thenReturn(List.of());
        when(repo.findChildrenOf(2, 1)).thenReturn(List.of());
        when(repo.findParametersOf(2)).thenReturn(List.of());

        FocalConceptResponse focal = service.expandConcept(2);

        assertEquals("EXPANDED", focal.expansionStatus());
        verify(gemini, never()).callStructured(any(PromptTemplates.PromptPair.class), anyString(), any());
    }

    @Test
    void expandConceptResetsStatusToUnexpandedOnAiFailure() {
        when(repo.findById(2)).thenReturn(Optional.of(INDEX_CONCEPT));
        when(gemini.getProvider()).thenReturn("groq");
        when(gemini.getModelName()).thenReturn("openai/gpt-oss-20b");
        when(repo.findOrCreateModel("groq", "openai/gpt-oss-20b")).thenReturn(1);
        when(repo.tryLockForExpansion(2, 1)).thenReturn(true);
        when(repo.findCategorySlugsForModel(1)).thenReturn(List.of());
        when(repo.findSubjectSlugsForModel(1)).thenReturn(List.of());
        when(gemini.callStructured(any(PromptTemplates.PromptPair.class), eq("discover_components"), eq(DiscoverComponentsResult.class)))
                .thenThrow(new IllegalStateException("AI API error (429)"));

        assertThrows(IllegalStateException.class, () -> service.expandConcept(2));
        verify(repo).updateExpansionStatus(2, 1, "UNEXPANDED");
    }

    @Test
    void expandConceptMarksLeafWhenNoChildrenReturned() {
        when(repo.findById(2)).thenReturn(Optional.of(INDEX_CONCEPT));
        when(gemini.getProvider()).thenReturn("groq");
        when(gemini.getModelName()).thenReturn("openai/gpt-oss-20b");
        when(repo.findOrCreateModel("groq", "openai/gpt-oss-20b")).thenReturn(1);
        when(repo.tryLockForExpansion(2, 1)).thenReturn(true);
        when(repo.findCategorySlugsForModel(1)).thenReturn(List.of());
        when(repo.findSubjectSlugsForModel(1)).thenReturn(List.of());
        when(gemini.callStructured(any(PromptTemplates.PromptPair.class), eq("discover_components"), eq(DiscoverComponentsResult.class)))
                .thenReturn(new DiscoverComponentsResult(true, true, List.of()));
        when(repo.findExpansionState(2, 1)).thenReturn(new ExpansionState("LEAF", "UNEXPANDED"));
        when(repo.findDefinition(2, 1)).thenReturn(Optional.empty());
        when(repo.findParentsOf(2, 1)).thenReturn(List.of());
        when(repo.findChildrenOf(2, 1)).thenReturn(List.of());
        when(repo.findParametersOf(2)).thenReturn(List.of());

        FocalConceptResponse focal = service.expandConcept(2);

        verify(repo).updateExpansionStatus(2, 1, "LEAF");
        assertEquals("LEAF", focal.expansionStatus());
    }

    @Test
    void defineConceptSkipsAiWhenAlreadyDefinedForModel() {
        ConceptDefinitionView existing = new ConceptDefinitionView(
                2, 1, "openai/gpt-oss-20b", "A lookup structure.", "Speeds up queries.", Instant.now());
        when(repo.findById(2)).thenReturn(Optional.of(INDEX_CONCEPT));
        when(gemini.getProvider()).thenReturn("groq");
        when(gemini.getModelName()).thenReturn("openai/gpt-oss-20b");
        when(repo.findOrCreateModel("groq", "openai/gpt-oss-20b")).thenReturn(1);
        when(repo.findDefinition(2, 1)).thenReturn(Optional.of(existing));

        ConceptDefinitionView result = service.defineConcept(2);

        assertEquals("A lookup structure.", result.definition());
        verify(gemini, never()).callStructured(any(PromptTemplates.PromptPair.class), anyString(), any());
    }
}
