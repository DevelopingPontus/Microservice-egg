package com.egg.conceptsexplorer.controller;

import com.egg.conceptsexplorer.ai.AiDtos.ResolveConceptRequest;
import com.egg.conceptsexplorer.model.ConceptModels.*;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import com.egg.conceptsexplorer.service.ConceptAiService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api")
public class ConceptController {

    private final ConceptRepository repo;
    private final ConceptAiService aiService;

    public ConceptController(ConceptRepository repo, ConceptAiService aiService) {
        this.repo = repo;
        this.aiService = aiService;
    }

    @GetMapping("/concepts/search")
    public List<ConceptView> search(
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "name") String sort,
            @RequestParam(defaultValue = "10") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return repo.searchConcepts(q, sort, limit, offset);
    }

    @GetMapping("/concepts/{id}/focal")
    public FocalConceptResponse getFocal(@PathVariable int id) {
        ConceptView concept = repo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found"));
        return new FocalConceptResponse(
                concept,
                repo.findParentsOf(id),
                repo.findChildrenOf(id),
                repo.findParametersOf(id)
        );
    }

    @PostMapping("/concepts")
    @ResponseStatus(HttpStatus.CREATED)
    public ConceptView create(@RequestBody CreateConceptRequest req) {
        int id = repo.createConceptStub(req.subjectId(), req.slug(), req.name());
        return repo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR));
    }

    @PutMapping("/concepts/{id}/definition")
    public ConceptView updateDefinition(@PathVariable int id, @RequestBody UpdateConceptDefinitionRequest req) {
        repo.updateDefinition(id, req.definition(), req.purpose());
        if (req.expansionStatus() != null && !req.expansionStatus().isBlank()) {
            repo.updateExpansionStatus(id, req.expansionStatus());
        }
        return repo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found"));
    }

    @DeleteMapping("/concepts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable int id) {
        if (repo.deleteConcept(id) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept not found");
        }
    }

    @GetMapping("/categories")
    public List<LookupItem> categories() {
        return repo.findAllCategories();
    }

    @GetMapping("/subjects")
    public List<SubjectItem> subjects() {
        return repo.findAllSubjects();
    }

    @GetMapping("/parameter-types")
    public List<ParameterTypeItem> parameterTypes() {
        return repo.findAllParameterTypes();
    }

    @GetMapping("/purpose-tags")
    public List<LookupItem> purposeTags() {
        return repo.findAllPurposeTags();
    }

    @GetMapping("/reports/subjects")
    public List<SubjectCountReport> reportBySubject() {
        return repo.reportCountsBySubject();
    }

    @GetMapping("/reports/reused")
    public List<ReusedConceptReport> reportReused() {
        return repo.reportMostReusedConcepts();
    }

    // ============================================================
    // GEMINI AI ENDPOINTS (3-Stage Pipeline + Parameter Crystallization)
    // ============================================================

    @PostMapping("/concepts/resolve")
    public List<ConceptView> resolve(@RequestBody ResolveConceptRequest req) {
        return aiService.resolveOrCreateConcepts(req.query());
    }

    @PostMapping("/concepts/{id}/expand")
    public FocalConceptResponse expand(@PathVariable int id) {
        return aiService.expandConcept(id);
    }

    @PostMapping("/concepts/{id}/expand-up")
    public FocalConceptResponse expandUp(@PathVariable int id) {
        return aiService.expandParents(id);
    }

    @PostMapping("/concepts/{id}/define")
    public ConceptView define(@PathVariable int id) {
        return aiService.defineConcept(id);
    }

    @PostMapping("/concepts/{parentId}/relations/{childId}/explain")
    public List<ConceptRelationView> explainRelation(@PathVariable int parentId, @PathVariable int childId) {
        return aiService.explainRelation(parentId, childId);
    }

    @PostMapping("/concepts/{id}/parameters/suggest")
    public List<ParameterTypeItem> suggestParameters(@PathVariable int id) {
        return aiService.suggestParameters(id);
    }

    @PostMapping("/concepts/{id}/parameters/{parameterTypeSlug}")
    public List<ConceptParameterView> crystallizeParameter(
            @PathVariable int id,
            @PathVariable String parameterTypeSlug) {
        return aiService.crystallizeParameter(id, parameterTypeSlug);
    }
}
