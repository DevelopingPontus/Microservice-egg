package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiClient;
import com.egg.conceptsexplorer.model.ConceptModels.*;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.stream.Collectors;

/**
 * Atomic, reusable helper operations for ConceptAiService.
 * Public for direct JUnit testing while kept private inside ConceptAiService.
 */
@Component
public class ConceptAiHelpers {

    private final ConceptRepository repo;
    private final AiClient gemini;

    public ConceptAiHelpers(ConceptRepository repo, AiClient gemini) {
        this.repo = repo;
        this.gemini = gemini;
    }

    // ============================================================
    // ATOMIC STRING & SLUG NORMALIZATION
    // ============================================================

    public String toSlug(String input) {
        if (input == null) return "";
        return input
                .replaceAll("([a-z])([A-Z])", "$1-$2")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
    }

    public String toTitle(String slug) {
        if (slug == null || slug.isBlank()) return "";
        String[] parts = slug.split("-");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }

    public String truncate(String val, int maxLen) {
        if (val == null) return null;
        return val.length() <= maxLen ? val : val.substring(0, maxLen);
    }

    // ============================================================
    // ATOMIC DB CONTEXT & UPSERT OPERATIONS
    // ============================================================

    public int getActiveModelId() {
        return repo.findOrCreateModel(
                gemini.getProvider(),
                AiClient.normalizeModelName(gemini.getModelName(), gemini.getTemperature().orElse(null)));
    }

    public String existingCategoriesCsv() {
        return repo.findAllCategories().stream()
                .map(LookupItem::slug)
                .collect(Collectors.joining(", "));
    }

    public String existingSubjectsCsv() {
        return repo.findAllSubjects().stream()
                .map(SubjectItem::slug)
                .collect(Collectors.joining(", "));
    }

    public String existingCategoriesCsvForModel(int modelId) {
        String csv = String.join(", ", repo.findCategorySlugsForModel(modelId));
        return csv.isEmpty() ? "(none yet)" : csv;
    }

    public String existingSubjectsCsvForModel(int modelId) {
        String csv = String.join(", ", repo.findSubjectSlugsForModel(modelId));
        return csv.isEmpty() ? "(none yet)" : csv;
    }

    public record ParentContext(String parentName, List<String> otherChildren) {}

    public List<ParentContext> loadParentContexts(int conceptId, int modelId) {
        return repo.findParentsOf(conceptId, modelId).stream()
                .map(p -> {
                    List<String> otherChildren = repo.findChildrenOf(p.parentConceptId(), modelId).stream()
                            .filter(c -> c.childConceptId() != conceptId)
                            .map(ConceptRelationView::childName)
                            .distinct()
                            .limit(10)
                            .toList();
                    return new ParentContext(p.parentName(), otherChildren);
                })
                .distinct()
                .toList();
    }

    public String formatParentContexts(List<ParentContext> contexts) {
        if (contexts == null || contexts.isEmpty()) return "(none yet)";
        return contexts.stream()
                .map(ctx -> ctx.otherChildren().isEmpty()
                        ? "- " + ctx.parentName()
                        : "- " + ctx.parentName() + " (other children: " + String.join(", ", ctx.otherChildren()) + ")")
                .collect(Collectors.joining("\n"));
    }

    public String candidateConceptsList(String rawQuery, int limit) {
        return repo.findCandidatesFullText(rawQuery, limit).stream()
                .map(c -> c.conceptId() + ": " + c.fullSlug() + " (" + c.conceptName() + ")")
                .collect(Collectors.joining("\n"));
    }

    /**
     * Atomically normalizes and upserts Category -> Subject -> Concept stub.
     * Returns empty if the concept name produces an empty slug.
     */
    public OptionalInt upsertCanonicalConcept(String rawCategory, String rawSubject, String rawName) {
        if (rawName == null || rawName.isBlank()) return OptionalInt.empty();

        String conceptSlug = truncate(toSlug(rawName), 150);
        if (conceptSlug.isEmpty()) return OptionalInt.empty();

        String catSlug = truncate(toSlug(rawCategory), 120);
        String subSlug = truncate(toSlug(rawSubject), 120);
        if (catSlug.isEmpty()) catSlug = "general";
        if (subSlug.isEmpty()) subSlug = "general";

        String catName = (rawCategory != null && !rawCategory.isBlank() && !rawCategory.contains("-"))
                ? truncate(rawCategory.trim(), 120)
                : truncate(toTitle(catSlug), 120);
        String subName = (rawSubject != null && !rawSubject.isBlank() && !rawSubject.contains("-"))
                ? truncate(rawSubject.trim(), 120)
                : truncate(toTitle(subSlug), 120);

        int catId = repo.findOrCreateCategory(catSlug, catName);
        int subId = repo.findOrCreateSubject(catId, subSlug, subName);
        int conceptId = repo.findOrCreateConceptStub(subId, conceptSlug, truncate(rawName.trim(), 150));
        return OptionalInt.of(conceptId);
    }
}
