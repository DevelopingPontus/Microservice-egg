package com.egg.conceptsexplorer.controller;

import com.egg.conceptsexplorer.model.ConceptModels.*;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import com.egg.conceptsexplorer.service.AutoExploreScheduler;
import com.egg.conceptsexplorer.service.ConceptAiService;
import com.egg.conceptsexplorer.service.ConceptAuditService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api")
public class ConceptController {

    private final ConceptRepository repo;
    private final ConceptAiService aiService;
    private final AutoExploreScheduler autoExploreScheduler;
    private final ConceptAuditService auditService;

    public ConceptController(
            ConceptRepository repo,
            ConceptAiService aiService,
            AutoExploreScheduler autoExploreScheduler,
            ConceptAuditService auditService) {
        this.repo = repo;
        this.aiService = aiService;
        this.autoExploreScheduler = autoExploreScheduler;
        this.auditService = auditService;
    }

    @GetMapping("/concepts/search")
    public List<ConceptView> search(
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "name") String sort,
            @RequestParam(defaultValue = "10") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return repo.searchConcepts(q, sort, limit, offset);
    }

    @GetMapping("/models")
    public List<AiModelItem> models() {
        aiService.getActiveModelId(); // ensure currently configured model is registered
        return repo.findAllModels();
    }

    @GetMapping("/graph")
    public GraphResponse graph(@RequestParam(required = false) Integer modelId) {
        return new GraphResponse(repo.findAllGraphNodes(modelId), repo.findAllGraphEdges(modelId));
    }

    @GetMapping("/concepts/{id}/focal")
    public FocalConceptResponse getFocal(
            @PathVariable int id,
            @RequestParam(required = false) Integer structureModelId,
            @RequestParam(required = false) Integer definitionModelId) {
        return aiService.buildFocal(id, structureModelId, definitionModelId);
    }

    @PostMapping("/concepts")
    @ResponseStatus(HttpStatus.CREATED)
    public ConceptView create(@RequestBody CreateConceptRequest req) {
        int id = repo.createConceptStub(req.subjectId(), req.slug(), req.name());
        return repo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR));
    }

    @PutMapping("/concepts/{id}/definition")
    public ConceptDefinitionView updateDefinition(@PathVariable int id, @RequestBody UpdateConceptDefinitionRequest req) {
        repo.saveDefinition(id, req.modelId(), req.definition(), req.purpose());
        return repo.findDefinition(id, req.modelId())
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

    @GetMapping("/ai/quota")
    public com.egg.conceptsexplorer.ai.AiClient.QuotaSnapshot quota() {
        return aiService.getQuotaSnapshot();
    }

    @GetMapping("/auto-explore/status")
    public AutoExploreScheduler.AutoExploreStatus autoExploreStatus() {
        return autoExploreScheduler.getStatus();
    }

    @PostMapping("/auto-explore/budget")
    public AutoExploreScheduler.AutoExploreStatus setAutoExploreBudget(
            @RequestParam long tokens,
            @RequestParam(required = false) String provider) {
        return autoExploreScheduler.setTokenBudget(provider, tokens);
    }

    @GetMapping("/admin/audit")
    public ConceptAuditService.AuditReport audit() {
        return auditService.runAudit();
    }

    @PostMapping("/admin/audit/heal")
    public ConceptAuditService.HealResponse healDuplicates(
            @RequestParam(required = false) Integer modelId,
            @RequestParam(defaultValue = "true") boolean dryRun) {
        return auditService.healCrossSubjectDuplicates(modelId, dryRun);
    }

    @PostMapping("/admin/merge")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void merge(@RequestParam int keepId, @RequestParam int dropId) {
        auditService.mergeConcepts(keepId, dropId);
    }

    @PostMapping("/concepts/resolve")
    public List<ConceptView> resolve(@RequestBody ResolveConceptRequest req) {
        aiService.markInteractiveActivity();
        return aiService.resolveOrCreateConcepts(req.query());
    }

    @PostMapping("/concepts/{id}/expand")
    public FocalConceptResponse expand(@PathVariable int id) {
        aiService.markInteractiveActivity();
        return aiService.expandConcept(id);
    }

    @PostMapping("/concepts/{id}/expand-up")
    public FocalConceptResponse expandUp(@PathVariable int id) {
        aiService.markInteractiveActivity();
        return aiService.expandParents(id);
    }

    @PostMapping("/concepts/{id}/define")
    public ConceptDefinitionView define(@PathVariable int id) {
        aiService.markInteractiveActivity();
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
