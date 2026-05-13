package com.keyang.ontology.controller;

import java.util.Map;

import com.keyang.ontology.service.AdminConfigService;
import com.keyang.ontology.service.AuditLogService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
public class AdminConfigController {
    private final AdminConfigService adminConfigService;
    private final AuditLogService auditLogService;

    public AdminConfigController(AdminConfigService adminConfigService, AuditLogService auditLogService) {
        this.adminConfigService = adminConfigService;
        this.auditLogService = auditLogService;
    }

    @GetMapping("/ontology-config")
    public Map<String, Object> ontologyConfig() {
        return adminConfigService.ontologyConfig();
    }

    @PutMapping("/ontology-config/objects/{objectType}")
    public Map<String, Object> updateOntologyObject(@PathVariable String objectType, @RequestBody Map<String, Object> updates) {
        Map<String, Object> result = adminConfigService.updateOntologyObject(objectType, updates);
        auditLogService.record("update_ontology_object", "OntologyObject", objectType, updates);
        return result;
    }

    @PutMapping("/ontology-config/enums/{enumName}")
    public Map<String, Object> updateOntologyEnum(@PathVariable String enumName, @RequestBody Map<String, Object> payload) {
        Map<String, Object> result = adminConfigService.updateOntologyEnum(enumName, payload);
        auditLogService.record("update_ontology_enum", "OntologyEnum", enumName, payload);
        return result;
    }

    @GetMapping("/decision-models")
    public Map<String, Object> decisionModels() {
        return adminConfigService.decisionModels();
    }

    @PutMapping("/decision-models/rules/{code}")
    public Map<String, Object> updateRule(@PathVariable String code, @RequestBody Map<String, Object> updates) {
        Map<String, Object> result = adminConfigService.updateRule(code, updates);
        auditLogService.record("update_rule", "DecisionRule", code, updates);
        return result;
    }

    @PostMapping("/decision-models/rules")
    public Map<String, Object> createRule(@RequestBody Map<String, Object> payload) {
        Map<String, Object> result = adminConfigService.createRule(payload);
        auditLogService.record("create_rule", "DecisionRule", String.valueOf(result.get("code")), result);
        return result;
    }
}
