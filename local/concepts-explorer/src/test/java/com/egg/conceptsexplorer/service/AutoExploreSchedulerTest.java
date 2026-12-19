package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiClient;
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
    private AiClient freeGemini;
    @Mock
    private ConceptAiService paidAiService;
    @Mock
    private AiClient paidGemini;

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
        when(repo.countExpansionsForModel(2)).thenReturn(1L);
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
        when(repo.countExpansionsForModel(3)).thenReturn(1L);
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

    @Test
    void phase0_seedsEmptyModelDagFromExistingDevOpsConcept() {
        when(freeGemini.isUserRecentlyActive(any(Duration.class))).thenReturn(false);
        when(freeGemini.hasSpareQuota()).thenReturn(false);
        when(paidGemini.hasSpareQuota()).thenReturn(true);
        when(paidGemini.effectiveBatchSize(3)).thenReturn(1);
        when(paidAiService.getActiveModelId()).thenReturn(3);
        when(repo.countExpansionsForModel(3)).thenReturn(0L);
        var devops = new ConceptView(1097, "computer-science/software-engineering/devops", "devops", "DevOps",
                java.time.Instant.now(), 1, "software-engineering", "Software Engineering",
                1, "computer-science", "Computer Science");
        when(repo.searchConcepts("DevOps", "name", 10, 0)).thenReturn(List.of(devops));
        when(paidGemini.getLastCallTokens()).thenReturn(1000L);

        scheduler.setTokenBudget(5000);
        scheduler.runBackgroundExplore();

        verify(paidAiService, never()).resolveOrCreateConcepts(anyString());
        verify(paidAiService, times(1)).expandConcept(1097);
        assertEquals(4000, scheduler.getStatus().paidRemainingTokenBudget());
    }

    @Test
    void phase2_expandsPeakUpwardWhenAllDownwardNodesDone() {
        when(freeGemini.isUserRecentlyActive(any(Duration.class))).thenReturn(false);
        when(freeGemini.hasSpareQuota()).thenReturn(true);
        when(freeGemini.effectiveBatchSize(3)).thenReturn(1);
        when(freeAiService.getActiveModelId()).thenReturn(2);
        when(repo.countExpansionsForModel(2)).thenReturn(5L);
        when(repo.findUnexpandedConceptIdsForModel(2, 1)).thenReturn(List.of());
        when(repo.findNextPeakToExpandUp(2)).thenReturn(java.util.Optional.of(1097));

        scheduler.runBackgroundExplore();

        verify(freeAiService, never()).expandConcept(anyInt());
        verify(freeAiService, times(1)).expandParents(1097);
    }

    @Test
    void userRecentlyActive_pausesBothFreeAndPaidTracks() {
        when(freeGemini.isUserRecentlyActive(any(Duration.class))).thenReturn(true);
        scheduler.setTokenBudget(10_000);

        scheduler.runBackgroundExplore();

        verifyNoInteractions(freeAiService, paidAiService);
        assertEquals(10_000, scheduler.getStatus().paidRemainingTokenBudget());
    }

    @Test
    void paidTrackCalculatesAccurateMistralUsdSpend() {
        when(freeGemini.isUserRecentlyActive(any(Duration.class))).thenReturn(false);
        when(freeGemini.hasSpareQuota()).thenReturn(false);
        when(paidGemini.hasSpareQuota()).thenReturn(true);
        when(paidGemini.effectiveBatchSize(3)).thenReturn(1);
        when(paidAiService.getActiveModelId()).thenReturn(3);
        when(repo.countExpansionsForModel(3)).thenReturn(1L);
        when(repo.findUnexpandedConceptIdsForModel(3, 1)).thenReturn(List.of(300));
        // 1,000,000 uncached input ($0.21) + 1,000,000 output ($0.60) = $0.81
        when(paidGemini.getLastCallTokens()).thenReturn(2_000_000L);
        when(paidGemini.getLastCallPromptTokens()).thenReturn(1_000_000L);
        when(paidGemini.getLastCallCachedTokens()).thenReturn(0L);
        when(paidGemini.getLastCallCompletionTokens()).thenReturn(1_000_000L);

        scheduler.setTokenBudget(5_000_000L);
        scheduler.runBackgroundExplore();

        assertEquals(0.81, scheduler.getStatus().paidSessionCostUsd(), 0.0001);
    }

    @Test
    void aiExceptionStopsBatchCleanlyWithoutThrowing() {
        when(freeGemini.isUserRecentlyActive(any(Duration.class))).thenReturn(false);
        when(freeGemini.hasSpareQuota()).thenReturn(true);
        when(freeGemini.effectiveBatchSize(3)).thenReturn(3);
        when(freeAiService.getActiveModelId()).thenReturn(2);
        when(repo.countExpansionsForModel(2)).thenReturn(1L);
        when(repo.findUnexpandedConceptIdsForModel(2, 1)).thenReturn(List.of(400));
        when(freeAiService.expandConcept(400)).thenThrow(new IllegalStateException("AI API error (429)"));

        assertDoesNotThrow(() -> scheduler.runBackgroundExplore());
        verify(freeAiService, times(1)).expandConcept(400);
        assertTrue(scheduler.getStatus().lastMessage().contains("429"));
    }
}
