package com.keyang.ontology.controller;

import java.util.List;
import java.util.Map;

import com.keyang.ontology.service.GovernanceService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/governance")
public class GovernanceController {
    private final GovernanceService governanceService;

    public GovernanceController(GovernanceService governanceService) {
        this.governanceService = governanceService;
    }

    @GetMapping("/ontology-graph")
    public Map<String, Object> ontologyGraph() {
        return governanceService.ontologyGraph();
    }

    @GetMapping("/ontology-impact/{objectType}")
    public Map<String, Object> ontologyImpact(@PathVariable("objectType") String objectType) {
        return governanceService.ontologyImpact(objectType);
    }

    @GetMapping("/rule-findings")
    public List<Map<String, Object>> ruleFindings(
            @RequestParam(name = "severity", required = false) String severity,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        return governanceService.ruleFindings(severity, status, limit);
    }

    @PutMapping("/rule-findings/{findingId}")
    public Map<String, Object> updateFinding(@PathVariable("findingId") String findingId, @RequestBody Map<String, Object> payload) {
        return governanceService.updateFinding(findingId, payload);
    }

    @GetMapping("/audit-log")
    public List<Map<String, Object>> auditLog(@RequestParam(name = "limit", defaultValue = "20") int limit) {
        return governanceService.auditLog(limit);
    }

    @GetMapping("/local-operations")
    public Map<String, Object> localOperations() {
        return governanceService.localOperations();
    }

    @GetMapping("/releases")
    public List<Map<String, Object>> releases() {
        return governanceService.releases();
    }

    @PostMapping("/releases")
    public Map<String, Object> createRelease(@RequestBody Map<String, Object> payload) {
        return governanceService.createRelease(payload);
    }
}
