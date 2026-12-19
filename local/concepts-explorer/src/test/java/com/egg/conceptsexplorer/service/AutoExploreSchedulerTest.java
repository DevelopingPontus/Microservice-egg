package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.GeminiClient;
import com.egg.conceptsexplorer.model.ConceptModels.ConceptView;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AutoExploreSchedulerTest {

    @Mock
    private ConceptRepository repo;
    @Mock
    private ConceptAiService freeAiService;
    @Mock
    private GeminiClient freeGemini;
    @Mock
    private ConceptAiService paidAiService;
    @Mock
    private GeminiClient paidGemini;

    private AutoExploreScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new AutoExploreScheduler(
                repo,
                freeAiService,
                freeGemini,
                paidAiService,
                paidGemini,
                true,
                "immediate",
                3,
                "00:00",
                5,
                "DevOps"
        );
    }

    @Test
    void paidTrackNeverRunsWhenBudgetIsZero_whileFreeTrackRunsAutomatically() {
        when(freeGemini.isUserRecentlyActive(any(Duration.class))).thenReturn(false);
        when(freeGemini.hasSpareQuota()).thenReturn(true);
        when(freeGemini.effectiveBatchSize(3)).thenReturn(1);
        when(freeAiService.getActiveModelId()).thenReturn(2);
        when(repo.searchConcepts("", "name", 1, 0)).thenReturn(List.of(mock(ConceptView.class)));
        when(repo.findUnexpandedConceptIdsForModel(2, 1)).thenReturn(List.of(100));

        scheduler.runBackgroundExplore();

        verify(freeAiService, times(1)).expandConcept(100);
        verifyNoInteractions(paidAiService);
        assertEquals(0, scheduler.getStatus().paidRemainingTokenBudget());
        assertEquals(0, scheduler.getStatus().paidExpandedThisSession());
    }

    @Test
    void paidTrackDeductsTokensAndStopsMidBatchWhenBudgetExhausted() {
        when(freeGemini.isUserRecentlyActive(any(Duration.class))).thenReturn(false);
        when(freeGemini.hasSpareQuota()).thenReturn(false); // free track paused

        when(paidGemini.hasSpareQuota()).thenReturn(true);
        when(paidGemini.effectiveBatchSize(3)).thenReturn(3);
        when(paidAiService.getActiveModelId()).thenReturn(3);
        when(repo.searchConcepts("", "name", 1, 0)).thenReturn(List.of(mock(ConceptView.class)));
        when(repo.findUnexpandedConceptIdsForModel(3, 1)).thenReturn(List.of(201), List.of(202), List.of(203));
        // Each call uses 1,200 tokens -> budget of 2,000 allows 2 calls (2,400 used -> remaining clamped to 0),
        // and the 3rd step in the batch MUST NOT execute.
        when(paidGemini.getLastCallTokens()).thenReturn(1200L, 1200L);

        scheduler.setTokenBudget(2000);
        scheduler.runBackgroundExplore();

        verify(paidAiService, times(1)).expandConcept(201);
        verify(paidAiService, times(1)).expandConcept(202);
        verify(paidAiService, never()).expandConcept(203);
        assertEquals(0, scheduler.getStatus().paidRemainingTokenBudget());
        assertEquals(2400, scheduler.getStatus().paidSessionTokensUsed());
        assertEquals(2, scheduler.getStatus().paidExpandedThisSession());
    }

    @Test
    void setTokenBudgetNegativeClampsToZero_neverUnlimited() {
        scheduler.setTokenBudget(-500);
        assertEquals(0, scheduler.getStatus().paidRemainingTokenBudget());

        when(freeGemini.isUserRecentlyActive(any(Duration.class))).thenReturn(false);
        when(freeGemini.hasSpareQuota()).thenReturn(false);
        scheduler.runBackgroundExplore();

        verifyNoInteractions(paidAiService);
    }

    @Test
    void setTokenBudgetThrowsWhenMistralNotConfigured() {
        var noPaidScheduler = new AutoExploreScheduler(
                repo, freeAiService, freeGemini, null, null,
                true, "immediate", 3, "00:00", 5, "DevOps"
        );

        assertThrows(IllegalStateException.class, () -> noPaidScheduler.setTokenBudget(10_000));
        assertFalse(noPaidScheduler.getStatus().paidConfigured());
    }
}
