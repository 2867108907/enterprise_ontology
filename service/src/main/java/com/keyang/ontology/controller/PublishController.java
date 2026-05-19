package com.keyang.ontology.controller;

import java.util.List;
import java.util.Map;

import com.keyang.ontology.service.PublishService;
import com.keyang.ontology.service.SemanticGraphService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class PublishController {
    private final PublishService publishService;
    private final SemanticGraphService semanticGraphService;

    public PublishController(PublishService publishService, SemanticGraphService semanticGraphService) {
        this.publishService = publishService;
        this.semanticGraphService = semanticGraphService;
    }

    @GetMapping("/workspaces/{workspaceId}/draft")
    public Map<String, Object> draft(@PathVariable String workspaceId) {
        return publishService.draft(workspaceId, Map.of());
    }

    @PostMapping("/workspaces/{workspaceId}/draft/validate")
    public Map<String, Object> validateDraft(
            @PathVariable String workspaceId,
            @RequestBody(required = false) Map<String, Object> payload) {
        return publishService.validateDraft(workspaceId, payload);
    }

    @PostMapping("/workspaces/{workspaceId}/draft/preview")
    public Map<String, Object> previewDraft(
            @PathVariable String workspaceId,
            @RequestBody(required = false) Map<String, Object> payload) {
        return publishService.previewDraft(workspaceId, payload);
    }

    @PostMapping("/workspaces/{workspaceId}/publish")
    public Map<String, Object> publish(
            @PathVariable String workspaceId,
            @RequestBody(required = false) Map<String, Object> payload) {
        return publishService.publish(workspaceId, payload);
    }

    @GetMapping("/workspaces/{workspaceId}/publish-runs")
    public List<Map<String, Object>> publishRuns(@PathVariable String workspaceId) {
        return publishService.publishRuns(workspaceId);
    }

    @GetMapping("/publish-runs/{runId}")
    public Map<String, Object> publishRun(@PathVariable String runId) {
        return publishService.publishRun(runId);
    }

    @PostMapping("/workspaces/{workspaceId}/versions/{versionId}/activate")
    public Map<String, Object> activateVersion(@PathVariable String workspaceId, @PathVariable String versionId) {
        return semanticGraphService.activatePublishedRun(workspaceId, versionId);
    }
}
