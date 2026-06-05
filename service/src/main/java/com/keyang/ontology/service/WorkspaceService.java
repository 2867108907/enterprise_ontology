package com.keyang.ontology.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

@Service
public class WorkspaceService {
    private final DomainOntologyService domainOntologyService;

    public WorkspaceService(DomainOntologyService domainOntologyService) {
        this.domainOntologyService = domainOntologyService;
    }

    public Map<String, Object> catalog() {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("mode", "ontology_model");
        response.put("sourceOfTruth", "domain-yaml");
        response.put("sourcePath", domainOntologyService.domainModelPath().toString());
        response.put("activeWorkspaceId", domainOntologyService.activeWorkspaceId());
        response.put("workspaces", List.of(domainOntologyService.workspace()));
        return response;
    }

    public Map<String, Object> activeWorkspace() {
        return domainOntologyService.workspace();
    }

    public Map<String, Object> workspace(String workspaceId) {
        String targetId = stringValue(workspaceId);
        if (targetId.isBlank() || domainOntologyService.activeWorkspaceId().equals(targetId)) {
            return domainOntologyService.workspace();
        }
        throw new IllegalArgumentException("本体模型不存在: " + targetId);
    }

    public Map<String, Object> upsertObject(String workspaceId, String objectId, Map<String, Object> payload) {
        workspace(workspaceId);
        return domainOntologyService.upsertObject(objectId, payload);
    }

    public Map<String, Object> validateObject(String workspaceId, String objectId, Map<String, Object> payload) {
        workspace(workspaceId);
        return domainOntologyService.validateObjectDraft(objectId, payload);
    }

    public Map<String, Object> deleteObject(String workspaceId, String objectId) {
        workspace(workspaceId);
        return domainOntologyService.deleteObject(objectId);
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
