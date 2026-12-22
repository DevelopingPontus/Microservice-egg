package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiClient;
import com.egg.conceptsexplorer.model.ConceptModels.*;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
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
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return sb.toString();
    }

    public String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) return value;
        return value.substring(0, maxLength);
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

    // ============================================================
    // REUSABLE STRUCTURED JSON SCHEMAS
    // ============================================================

    public Map<String, Object> resolveConceptsSchema() {
        return Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("isValidQuery", "rejectionReason", "concepts"),
                "properties", Map.of(
                        "isValidQuery", Map.of("type", "boolean"),
                        "rejectionReason", Map.of("type", List.of("string", "null")),
                        "concepts", Map.of(
                                "type", "array",
                                "items", Map.of(
                                        "type", "object",
                                        "additionalProperties", false,
                                        "required", List.of("matchedConceptId", "name", "category", "subject"),
                                        "properties", Map.of(
                                                "matchedConceptId", Map.of("type", List.of("integer", "null")),
                                                "name", Map.of("type", List.of("string", "null")),
                                                "category", Map.of("type", List.of("string", "null")),
                                                "subject", Map.of("type", List.of("string", "null"))
                                        )
                                )
                        )
                )
        );
    }

    public Map<String, Object> discoveredConceptsSchema(String flagField, String arrayField) {
        return Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("isValidConcept", flagField, arrayField),
                "properties", Map.of(
                        "isValidConcept", Map.of("type", "boolean"),
                        flagField, Map.of("type", "boolean"),
                        arrayField, Map.of(
                                "type", "array",
                                "items", Map.of(
                                        "type", "object",
                                        "additionalProperties", false,
                                        "required", List.of("name", "category", "subject", "aliases"),
                                        "properties", Map.of(
                                                "name", Map.of("type", "string"),
                                                "category", Map.of("type", "string"),
                                                "subject", Map.of("type", "string"),
                                                "aliases", Map.of("type", "array", "items", Map.of("type", "string"))
                                        )
                                )
                        )
                )
        );
    }

    public Map<String, Object> reconcileConceptsSchema() {
        return Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("matches"),
                "properties", Map.of(
                        "matches", Map.of(
                                "type", "array",
                                "items", Map.of(
                                        "type", "object",
                                        "additionalProperties", false,
                                        "required", List.of("proposedIndex", "matchedConceptId", "moveToProposedRealm"),
                                        "properties", Map.of(
                                                "proposedIndex", Map.of("type", "integer"),
                                                "matchedConceptId", Map.of("type", List.of("integer", "null")),
                                                "moveToProposedRealm", Map.of("type", "boolean")
                                        )
                                )
                        )
                )
        );
    }

    public Map<String, Object> duplicateDecisionSchema() {
        return Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("shouldMerge", "keepId", "dropIds", "targetCategory", "targetSubject", "reason"),
                "properties", Map.of(
                        "shouldMerge", Map.of("type", "boolean"),
                        "keepId", Map.of("type", List.of("integer", "null")),
                        "dropIds", Map.of("type", "array", "items", Map.of("type", "integer")),
                        "targetCategory", Map.of("type", List.of("string", "null")),
                        "targetSubject", Map.of("type", List.of("string", "null")),
                        "reason", Map.of("type", "string")
                )
        );
    }

    public Map<String, Object> defineConceptSchema() {
        return Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("definition", "purpose", "aliases"),
                "properties", Map.of(
                        "definition", Map.of("type", "string"),
                        "purpose", Map.of("type", "string"),
                        "aliases", Map.of("type", "array", "items", Map.of("type", "string"))
                )
        );
    }

    public Map<String, Object> suggestParametersSchema() {
        return Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("parameterTypes"),
                "properties", Map.of(
                        "parameterTypes", Map.of(
                                "type", "array",
                                "items", Map.of(
                                        "type", "object",
                                        "additionalProperties", false,
                                        "required", List.of("name", "parameterGroup", "description"),
                                        "properties", Map.of(
                                                "name", Map.of("type", "string"),
                                                "parameterGroup", Map.of("type", "string", "enum", List.of("LEARN", "APPLY", "METRIC")),
                                                "description", Map.of("type", "string")
                                        )
                                )
                        )
                )
        );
    }

    public Map<String, Object> explainRelationSchema() {
        return Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("purposes"),
                "properties", Map.of(
                        "purposes", Map.of(
                                "type", "array",
                                "items", Map.of(
                                        "type", "object",
                                        "additionalProperties", false,
                                        "required", List.of("purposeTag", "explanation"),
                                        "properties", Map.of(
                                                "purposeTag", Map.of("type", "string"),
                                                "explanation", Map.of("type", "string")
                                        )
                                )
                        )
                )
        );
    }

    public Map<String, Object> singleValueSchema() {
        return Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("value"),
                "properties", Map.of("value", Map.of("type", "string"))
        );
    }
}
