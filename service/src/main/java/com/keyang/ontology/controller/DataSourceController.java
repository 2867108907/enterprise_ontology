package com.keyang.ontology.controller;

import java.util.Map;

import com.keyang.ontology.service.PlatformDataSourceService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/data-sources")
public class DataSourceController {
    private final PlatformDataSourceService dataSourceService;

    public DataSourceController(PlatformDataSourceService dataSourceService) {
        this.dataSourceService = dataSourceService;
    }

    @GetMapping
    public Map<String, Object> catalog() {
        return dataSourceService.catalog();
    }

    @PostMapping
    public Map<String, Object> upsert(@RequestBody Map<String, Object> payload) {
        return dataSourceService.upsert(payload);
    }

    @GetMapping("/{id}")
    public Map<String, Object> dataSource(@PathVariable String id) {
        return dataSourceService.dataSource(id);
    }

    @PostMapping("/{id}/test")
    public Map<String, Object> test(@PathVariable String id) {
        return dataSourceService.testConnection(id);
    }

    @GetMapping("/{id}/tables")
    public Map<String, Object> tables(@PathVariable String id) {
        return dataSourceService.tables(id);
    }

    @GetMapping("/{id}/tables/{table}/schema")
    public Map<String, Object> tableSchema(@PathVariable String id, @PathVariable String table) {
        return dataSourceService.tableSchema(id, table);
    }

    @GetMapping("/{id}/tables/{table}/profile")
    public Map<String, Object> tableProfile(@PathVariable String id, @PathVariable String table) {
        return dataSourceService.tableProfile(id, table);
    }

    @GetMapping("/{id}/tables/{table}/sample")
    public Map<String, Object> sampleRows(
            @PathVariable String id,
            @PathVariable String table,
            @RequestParam(defaultValue = "20") Integer limit) {
        return dataSourceService.sampleRows(id, table, limit);
    }
}
