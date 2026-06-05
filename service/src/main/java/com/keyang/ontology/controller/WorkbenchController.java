package com.keyang.ontology.controller;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.keyang.ontology.service.SemanticWorkbenchService;
import com.keyang.ontology.service.SemanticWorkbenchService.MappingExportArtifact;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/workbench")
public class WorkbenchController {
    private final SemanticWorkbenchService semanticWorkbenchService;

    public WorkbenchController(SemanticWorkbenchService semanticWorkbenchService) {
        this.semanticWorkbenchService = semanticWorkbenchService;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return semanticWorkbenchService.overview();
    }

    @GetMapping("/data-sources")
    public Map<String, Object> dataSources() {
        return semanticWorkbenchService.dataSources();
    }

    @PutMapping("/data-sources/{sourceId}")
    public Map<String, Object> saveDataSource(
            @PathVariable("sourceId") String sourceId,
            @RequestBody Map<String, Object> payload) {
        return semanticWorkbenchService.upsertDataSource(sourceId, payload);
    }

    @DeleteMapping("/data-sources/{sourceId}")
    public Map<String, Object> deleteDataSource(@PathVariable("sourceId") String sourceId) {
        return semanticWorkbenchService.deleteDataSource(sourceId);
    }

    @GetMapping("/mappings")
    public Map<String, Object> mappings() {
        return semanticWorkbenchService.mappings();
    }

    @PutMapping("/mappings/{ruleId}")
    public Map<String, Object> saveMappingRule(
            @PathVariable("ruleId") String ruleId,
            @RequestBody Map<String, Object> payload) {
        return semanticWorkbenchService.upsertMappingRule(ruleId, payload);
    }

    @DeleteMapping("/mappings/{ruleId}")
    public Map<String, Object> deleteMappingRule(@PathVariable("ruleId") String ruleId) {
        return semanticWorkbenchService.deleteMappingRule(ruleId);
    }

    @GetMapping("/jobs/rdf/preview")
    public Map<String, Object> rdfJobPreview() {
        return semanticWorkbenchService.rdfJobPreview();
    }

    @PostMapping("/jobs/rdf/run")
    public Map<String, Object> runRdfJob() {
        return semanticWorkbenchService.runRdfJob();
    }

    @GetMapping("/jobs/inference/preview")
    public Map<String, Object> inferenceJobPreview() {
        return semanticWorkbenchService.inferenceJobPreview();
    }

    @PostMapping("/jobs/inference/run")
    public Map<String, Object> runInferenceJob() {
        return semanticWorkbenchService.runInferenceJob();
    }

    @GetMapping("/reasoning")
    public Map<String, Object> reasoning() {
        return semanticWorkbenchService.reasoning();
    }

    @GetMapping("/reasoning/chains")
    public Map<String, Object> reasoningChains(
            @RequestParam(value = "material", required = false) String material,
            @RequestParam(value = "workOrder", required = false) String workOrder,
            @RequestParam(value = "product", required = false) String product) {
        return semanticWorkbenchService.reasoningChains(material, workOrder, product);
    }

    @PutMapping("/reasoning/rules/{ruleId}")
    public Map<String, Object> saveReasoningRule(
            @PathVariable("ruleId") String ruleId,
            @RequestBody Map<String, Object> payload) {
        return semanticWorkbenchService.upsertReasoningRule(ruleId, payload);
    }

    @DeleteMapping("/reasoning/rules/{ruleId}")
    public Map<String, Object> deleteReasoningRule(@PathVariable("ruleId") String ruleId) {
        return semanticWorkbenchService.deleteReasoningRule(ruleId);
    }

    @GetMapping("/query")
    public Map<String, Object> query(@RequestParam(value = "question", required = false) String question) {
        return semanticWorkbenchService.queryExplanation(question);
    }

    @PostMapping("/query")
    public Map<String, Object> queryPost(@RequestBody(required = false) Map<String, Object> payload) {
        Object question = payload == null ? "" : payload.get("question");
        return semanticWorkbenchService.queryExplanation(question == null ? "" : String.valueOf(question));
    }

    @GetMapping("/exports")
    public Map<String, Object> exports() {
        return semanticWorkbenchService.exports();
    }

    @GetMapping("/exports/{artifact}")
    public ResponseEntity<byte[]> exportMappingArtifact(
            @PathVariable("artifact") String artifact,
            @RequestParam(value = "download", defaultValue = "false") boolean download) {
        MappingExportArtifact export = semanticWorkbenchService.mappingExport(artifact);
        ContentDisposition disposition = download
                ? ContentDisposition.attachment().filename(export.fileName(), StandardCharsets.UTF_8).build()
                : ContentDisposition.inline().filename(export.fileName(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.valueOf(export.mediaType()))
                .body(export.content().getBytes(StandardCharsets.UTF_8));
    }
}
