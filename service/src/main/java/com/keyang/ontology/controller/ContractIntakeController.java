package com.keyang.ontology.controller;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

import com.keyang.ontology.service.ContractIntakeService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/contracts")
public class ContractIntakeController {
    private final ContractIntakeService contractIntakeService;

    public ContractIntakeController(ContractIntakeService contractIntakeService) {
        this.contractIntakeService = contractIntakeService;
    }

    @GetMapping("/schema")
    public Map<String, Object> schema() {
        return contractIntakeService.schema();
    }

    @PutMapping("/schema")
    public Map<String, Object> updateSchema(@RequestBody Map<String, Object> payload) {
        return contractIntakeService.updateSchema(payload);
    }

    @PostMapping("/uploads")
    public Map<String, Object> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "workspaceId", required = false) String workspaceId,
            @RequestParam(value = "dataSourceId", required = false) String dataSourceId,
            @RequestParam(value = "runIntelligence", defaultValue = "false") boolean runIntelligence) {
        return contractIntakeService.upload(file, workspaceId, dataSourceId, runIntelligence);
    }

    @GetMapping("/extractions")
    public List<Map<String, Object>> extractions() {
        return contractIntakeService.listExtractions();
    }

    @GetMapping("/extractions/{id}")
    public Map<String, Object> extraction(@PathVariable String id) {
        return contractIntakeService.extraction(id);
    }

    @PutMapping("/extractions/{id}")
    public Map<String, Object> updateExtraction(@PathVariable String id, @RequestBody Map<String, Object> payload) {
        return contractIntakeService.updateExtraction(id, payload);
    }

    @PostMapping("/extractions/{id}/intelligence")
    public Map<String, Object> refreshIntelligence(@PathVariable String id, @RequestBody(required = false) Map<String, Object> payload) {
        return contractIntakeService.refreshIntelligence(id, payload == null ? Map.of() : payload);
    }

    @PostMapping("/extractions/{id}/intelligence/cancel")
    public Map<String, Object> cancelIntelligence(@PathVariable String id) {
        return contractIntakeService.cancelIntelligence(id);
    }

    @DeleteMapping("/extractions/{id}")
    public Map<String, Object> deleteExtraction(@PathVariable String id) {
        return contractIntakeService.deleteExtraction(id);
    }

    @PostMapping("/extractions/{id}/confirm")
    public Map<String, Object> confirm(@PathVariable String id, @RequestBody(required = false) Map<String, Object> payload) {
        return contractIntakeService.confirm(id, payload == null ? Map.of() : payload);
    }

    @PostMapping("/extractions/{id}/review/resolve")
    public Map<String, Object> resolveReviewItem(@PathVariable String id, @RequestBody(required = false) Map<String, Object> payload) {
        return contractIntakeService.resolveReviewItem(id, payload == null ? Map.of() : payload);
    }

    @PostMapping("/extractions/{id}/review/reopen")
    public Map<String, Object> reopenReviewItem(@PathVariable String id, @RequestBody(required = false) Map<String, Object> payload) {
        return contractIntakeService.reopenReviewItem(id, payload == null ? Map.of() : payload);
    }

    @PostMapping("/relations/{relationId}/confirm")
    public Map<String, Object> confirmRelation(@PathVariable String relationId, @RequestBody(required = false) Map<String, Object> payload) {
        return contractIntakeService.confirmRelation(relationId, payload == null ? Map.of() : payload);
    }

    @PostMapping("/relations/{relationId}/reject")
    public Map<String, Object> rejectRelation(@PathVariable String relationId, @RequestBody(required = false) Map<String, Object> payload) {
        return contractIntakeService.rejectRelation(relationId, payload == null ? Map.of() : payload);
    }

    @PostMapping("/sync")
    public Map<String, Object> sync() {
        return contractIntakeService.syncConfirmed();
    }

    @GetMapping("/business-context")
    public Map<String, Object> businessContext() {
        return contractIntakeService.businessContext();
    }

    @PostMapping("/business-context/customers")
    public Map<String, Object> createBusinessCustomer(@RequestBody Map<String, Object> payload) {
        return contractIntakeService.upsertBusinessCustomer(payload);
    }

    @PutMapping("/business-context/customers/{customerId}")
    public Map<String, Object> updateBusinessCustomer(@PathVariable String customerId, @RequestBody Map<String, Object> payload) {
        return contractIntakeService.upsertBusinessCustomer(withId(payload, customerId));
    }

    @DeleteMapping("/business-context/customers/{customerId}")
    public Map<String, Object> deleteBusinessCustomer(@PathVariable String customerId) {
        return contractIntakeService.deleteBusinessCustomer(customerId);
    }

    @PostMapping("/business-context/projects")
    public Map<String, Object> createBusinessProject(@RequestBody Map<String, Object> payload) {
        return contractIntakeService.upsertBusinessProject(payload);
    }

    @PutMapping("/business-context/projects/{projectId}")
    public Map<String, Object> updateBusinessProject(@PathVariable String projectId, @RequestBody Map<String, Object> payload) {
        return contractIntakeService.upsertBusinessProject(withId(payload, projectId));
    }

    @DeleteMapping("/business-context/projects/{projectId}")
    public Map<String, Object> deleteBusinessProject(@PathVariable String projectId) {
        return contractIntakeService.deleteBusinessProject(projectId);
    }

    @PostMapping("/business-context/bundles")
    public Map<String, Object> createBusinessBundle(@RequestBody Map<String, Object> payload) {
        return contractIntakeService.upsertBusinessBundle(payload);
    }

    @PutMapping("/business-context/bundles/{bundleId}")
    public Map<String, Object> updateBusinessBundle(@PathVariable String bundleId, @RequestBody Map<String, Object> payload) {
        return contractIntakeService.upsertBusinessBundle(withId(payload, bundleId));
    }

    @DeleteMapping("/business-context/bundles/{bundleId}")
    public Map<String, Object> deleteBusinessBundle(@PathVariable String bundleId) {
        return contractIntakeService.deleteBusinessBundle(bundleId);
    }

    private Map<String, Object> withId(Map<String, Object> payload, String id) {
        Map<String, Object> next = new LinkedHashMap<>(payload == null ? Map.of() : payload);
        next.put("id", id);
        return next;
    }
}
