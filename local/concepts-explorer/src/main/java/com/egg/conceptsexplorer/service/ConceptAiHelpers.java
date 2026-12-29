package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiClient;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.OptionalInt;

/**
 * Atomic, reusable string/slug normalization and canonical DB upsert helpers.
 * Prompt formatting lives in {@link com.egg.conceptsexplorer.ai.PromptTemplates}.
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

    public String toSlug(String input, int maxLen) {
        String slug = toSlug(input);
        if (slug.length() <= maxLen) return slug;
        return slug.substring(0, maxLen).replaceAll("-+$", "");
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
    // ATOMIC DB UPSERT OPERATIONS
    // ============================================================

    public int getActiveModelId() {
        return repo.findOrCreateModel(
                gemini.getProvider(),
                AiClient.normalizeModelName(gemini.getModelName(), gemini.getTemperature().orElse(null)));
    }

    /**
     * Atomically normalizes and upserts Category -> Subject -> Concept stub.
     * Returns empty if the concept name produces an empty slug.
     */
    public OptionalInt upsertCanonicalConcept(String rawCategory, String rawSubject, String rawName) {
        if (rawName == null || rawName.isBlank()) return OptionalInt.empty();

        String conceptSlug = toSlug(rawName, 150);
        if (conceptSlug.isEmpty()) return OptionalInt.empty();

        String catSlug = toSlug(rawCategory, 120);
        String subSlug = toSlug(rawSubject, 120);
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
