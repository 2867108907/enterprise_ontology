package com.keyang.ontology.controller;

import java.util.Map;

import com.keyang.ontology.dto.AskRequest;
import com.keyang.ontology.dto.AskResponse;
import com.keyang.ontology.dto.OntologySchemaResponse;
import com.keyang.ontology.dto.SparqlRequest;
import com.keyang.ontology.dto.SparqlResponse;
import com.keyang.ontology.service.AskService;
import com.keyang.ontology.service.CodingModelClient;
import com.keyang.ontology.service.OntologySchemaService;
import com.keyang.ontology.service.SparqlService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class SparqlController {
    private final SparqlService sparqlService;
    private final OntologySchemaService ontologySchemaService;
    private final AskService askService;
    private final CodingModelClient codingModelClient;

    public SparqlController(
            SparqlService sparqlService,
            OntologySchemaService ontologySchemaService,
            AskService askService,
            CodingModelClient codingModelClient) {
        this.sparqlService = sparqlService;
        this.ontologySchemaService = ontologySchemaService;
        this.askService = askService;
        this.codingModelClient = codingModelClient;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of("status", "ok", "repository", "关系图谱内存仓库");
    }

    @PostMapping("/sparql")
    public SparqlResponse query(@RequestBody SparqlRequest request) {
        return sparqlService.query(request.query(), request.limit());
    }

    @GetMapping("/ontology/schema")
    public OntologySchemaResponse schema() {
        return ontologySchemaService.schema();
    }

    @GetMapping("/model-settings")
    public Map<String, Object> modelSettings() {
        return codingModelClient.publicSettings();
    }

    @GetMapping("/ask/example-questions")
    public Map<String, Object> exampleQuestions() {
        return Map.of("questions", askService.exampleQuestions());
    }

    @PostMapping("/ask")
    public AskResponse ask(@RequestBody AskRequest request) {
        return askService.ask(request.question(), request.provider(), request.limit(), request.context(), request.thinking());
    }
}
