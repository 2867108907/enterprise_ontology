package com.keyang.ontology.controller;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import com.keyang.ontology.dto.OntologySchemaResponse;
import com.keyang.ontology.service.OntologyInstanceService;
import com.keyang.ontology.service.OntologyQualityService;
import com.keyang.ontology.service.OntologySchemaService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class OntologyController {
    private final OntologySchemaService ontologySchemaService;
    private final OntologyInstanceService ontologyInstanceService;
    private final OntologyQualityService ontologyQualityService;

    public OntologyController(
            OntologySchemaService ontologySchemaService,
            OntologyInstanceService ontologyInstanceService,
            OntologyQualityService ontologyQualityService) {
        this.ontologySchemaService = ontologySchemaService;
        this.ontologyInstanceService = ontologyInstanceService;
        this.ontologyQualityService = ontologyQualityService;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of("status", "ok", "repository", "本体模型内存仓库");
    }

    @GetMapping("/ontology/schema")
    public OntologySchemaResponse schema() {
        return ontologySchemaService.schema();
    }

    @GetMapping("/ontology/instances")
    public Map<String, Object> instances() {
        return ontologyInstanceService.graph();
    }

    @GetMapping("/ontology/active")
    public Map<String, Object> activeOntology() {
        return ontologyQualityService.activeOntology();
    }

    @GetMapping("/ontology/quality")
    public Map<String, Object> quality() {
        return ontologyQualityService.quality();
    }

    @GetMapping("/ontology/exports/{artifact}")
    public ResponseEntity<byte[]> exportArtifact(@PathVariable("artifact") String artifact) throws Exception {
        Path path = ontologyQualityService.artifactPath(artifact);
        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("本体导出物不存在: " + path);
        }
        String fileName = path.getFileName().toString();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(fileName, StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .contentType(contentType(fileName))
                .body(Files.readAllBytes(path));
    }

    private MediaType contentType(String fileName) {
        if (fileName.endsWith(".json")) {
            return MediaType.APPLICATION_JSON;
        }
        if (fileName.endsWith(".ttl")) {
            return MediaType.valueOf("text/turtle");
        }
        if (fileName.endsWith(".yaml") || fileName.endsWith(".yml")) {
            return MediaType.valueOf("application/yaml");
        }
        if (fileName.endsWith(".owl") || fileName.endsWith(".rdf") || fileName.endsWith(".xml")) {
            return MediaType.APPLICATION_XML;
        }
        return MediaType.APPLICATION_OCTET_STREAM;
    }
}
