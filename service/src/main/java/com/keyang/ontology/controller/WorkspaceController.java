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
    public Map<String, Object> workspace(@PathVariable("workspaceId") String workspaceId) {
        return workspaceService.workspace(workspaceId);
    }

    @PutMapping("/workspaces/{workspaceId}/objects/{objectId}")
    public Map<String, Object> updateObject(
            @PathVariable("workspaceId") String workspaceId,
            @PathVariable("objectId") String objectId,
            @RequestBody Map<String, Object> payload) {
        return workspaceService.upsertObject(workspaceId, objectId, payload);
    }

    @PostMapping("/workspaces/{workspaceId}/objects/{objectId}/validate")
    public Map<String, Object> validateObject(
            @PathVariable("workspaceId") String workspaceId,
            @PathVariable("objectId") String objectId,
            @RequestBody Map<String, Object> payload) {
        return workspaceService.validateObject(workspaceId, objectId, payload);
    }

    @DeleteMapping("/workspaces/{workspaceId}/objects/{objectId}")
    public Map<String, Object> deleteObject(
            @PathVariable("workspaceId") String workspaceId,
            @PathVariable("objectId") String objectId) {
        return workspaceService.deleteObject(workspaceId, objectId);
    }

}
