package com.keyang.ontology.controller;

import java.util.Map;

import com.keyang.ontology.service.BusinessGraphService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/graphs")
public class GraphController {
    private final BusinessGraphService businessGraphService;

    public GraphController(BusinessGraphService businessGraphService) {
        this.businessGraphService = businessGraphService;
    }

    @GetMapping("/business")
    public Map<String, Object> business() {
        return businessGraphService.graph();
    }
}
