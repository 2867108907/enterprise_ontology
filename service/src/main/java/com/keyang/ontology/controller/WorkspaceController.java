package com.keyang.ontology.controller;

import java.util.Map;

import com.keyang.ontology.service.WorkspaceService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class WorkspaceController {
    private final WorkspaceService workspaceService;

    public WorkspaceController(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @GetMapping("/workspaces")
    public Map<String, Object> workspaces() {
        return workspaceService.catalog();
    }

    @GetMapping("/workspaces/{workspaceId}")
    public Map<String, Object> workspace(@PathVariable String workspaceId) {
        return workspaceService.workspace(workspaceId);
    }

    @PostMapping("/workspaces")
    public Map<String, Object> createWorkspace(@RequestBody Map<String, Object> payload) {
        return workspaceService.createWorkspace(payload);
    }

    @PutMapping("/workspaces/{workspaceId}")
    public Map<String, Object> updateWorkspace(@PathVariable String workspaceId, @RequestBody Map<String, Object> payload) {
        return workspaceService.updateWorkspace(workspaceId, payload);
    }

    @DeleteMapping("/workspaces/{workspaceId}")
    public Map<String, Object> deleteWorkspace(
            @PathVariable String workspaceId,
            @RequestParam(defaultValue = "") String confirm) {
        return workspaceService.deleteWorkspace(workspaceId, confirm);
    }

    @PostMapping("/workspaces/{workspaceId}/draft/reset")
    public Map<String, Object> resetDraft(@PathVariable String workspaceId) {
        return workspaceService.resetDraft(workspaceId);
    }

    @PostMapping("/workspaces/{workspaceId}/datasets")
    public Map<String, Object> upsertDataset(@PathVariable String workspaceId, @RequestBody Map<String, Object> payload) {
        return workspaceService.upsertDataset(workspaceId, payload);
    }

    @PostMapping("/workspaces/{workspaceId}/objects")
    public Map<String, Object> createObject(@PathVariable String workspaceId, @RequestBody Map<String, Object> payload) {
        return workspaceService.upsertObject(workspaceId, "", payload);
    }

    @PutMapping("/workspaces/{workspaceId}/objects/{objectId}")
    public Map<String, Object> updateObject(
            @PathVariable String workspaceId,
            @PathVariable String objectId,
            @RequestBody Map<String, Object> payload) {
        return workspaceService.upsertObject(workspaceId, objectId, payload);
    }

    @DeleteMapping("/workspaces/{workspaceId}/objects/{objectId}")
    public Map<String, Object> deleteObject(@PathVariable String workspaceId, @PathVariable String objectId) {
        return workspaceService.deleteObject(workspaceId, objectId);
    }

    @PostMapping("/workspaces/{workspaceId}/objects/from-table")
    public Map<String, Object> createObjectFromTable(@PathVariable String workspaceId, @RequestBody Map<String, Object> payload) {
        return workspaceService.createObjectFromTable(workspaceId, payload);
    }

    @PostMapping("/workspaces/{workspaceId}/ontology/suggestions")
    public Map<String, Object> suggestOntology(@PathVariable String workspaceId, @RequestBody Map<String, Object> payload) {
        return workspaceService.suggestOntology(workspaceId, payload);
    }

    @PostMapping("/workspaces/{workspaceId}/ontology/apply")
    public Map<String, Object> applyOntologySuggestions(@PathVariable String workspaceId, @RequestBody Map<String, Object> payload) {
        return workspaceService.applyOntologySuggestions(workspaceId, payload);
    }

    @PostMapping("/workspaces/{workspaceId}/value-sets")
    public Map<String, Object> createValueSet(@PathVariable String workspaceId, @RequestBody Map<String, Object> payload) {
        return workspaceService.upsertValueSet(workspaceId, "", payload);
    }

    @PutMapping("/workspaces/{workspaceId}/value-sets/{valueSetId}")
    public Map<String, Object> updateValueSet(
            @PathVariable String workspaceId,
            @PathVariable String valueSetId,
            @RequestBody Map<String, Object> payload) {
        return workspaceService.upsertValueSet(workspaceId, valueSetId, payload);
    }

    @DeleteMapping("/workspaces/{workspaceId}/value-sets/{valueSetId}")
    public Map<String, Object> deleteValueSet(@PathVariable String workspaceId, @PathVariable String valueSetId) {
        return workspaceService.deleteValueSet(workspaceId, valueSetId);
    }

    @PostMapping("/workspaces/{workspaceId}/rules")
    public Map<String, Object> createRule(@PathVariable String workspaceId, @RequestBody Map<String, Object> payload) {
        return workspaceService.upsertRule(workspaceId, "", payload);
    }

    @PutMapping("/workspaces/{workspaceId}/rules/{ruleCode}")
    public Map<String, Object> updateRule(
            @PathVariable String workspaceId,
            @PathVariable String ruleCode,
            @RequestBody Map<String, Object> payload) {
        return workspaceService.upsertRule(workspaceId, ruleCode, payload);
    }

    @DeleteMapping("/workspaces/{workspaceId}/rules/{ruleCode}")
    public Map<String, Object> deleteRule(@PathVariable String workspaceId, @PathVariable String ruleCode) {
        return workspaceService.deleteRule(workspaceId, ruleCode);
    }
}
