package com.keyang.ontology.controller;

import java.util.Map;

import com.keyang.ontology.service.BusinessGraphService;
import com.keyang.ontology.service.SemanticGraphService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/graphs")
public class GraphController {
    private final BusinessGraphService businessGraphService;
    private final SemanticGraphService semanticGraphService;

    public GraphController(BusinessGraphService businessGraphService, SemanticGraphService semanticGraphService) {
        this.businessGraphService = businessGraphService;
        this.semanticGraphService = semanticGraphService;
    }

    @GetMapping("/business")
    public Map<String, Object> business() {
        return businessGraphService.graph();
    }

    @GetMapping("/current")
    public Map<String, Object> current() {
        return semanticGraphService.currentGraph();
    }

    @PostMapping("/reload")
    public Map<String, Object> reload(@RequestBody(required = false) Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return semanticGraphService.reloadCurrent();
        }
        String runId = String.valueOf(payload.getOrDefault("runId", payload.getOrDefault("versionId", "")));
        return semanticGraphService.activatePublishedRun(
                String.valueOf(payload.getOrDefault("workspaceId", "")),
                runId);
    }

    @PostMapping("/workspaces/{workspaceId}/versions/{versionId}/activate")
    public Map<String, Object> activateVersion(@PathVariable String workspaceId, @PathVariable String versionId) {
        return semanticGraphService.activatePublishedRun(workspaceId, versionId);
    }
}
