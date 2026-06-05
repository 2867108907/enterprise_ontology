package com.keyang.ontology.service;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.annotation.PostConstruct;
import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.repository.Repository;
import org.eclipse.rdf4j.repository.sail.SailRepository;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.sail.memory.MemoryStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class SemanticGraphService {
    private final Repository repository;
    private final ObjectProvider<OntologySchemaService> ontologySchemaService;
    private final Path defaultOntologyPath;
    private final Path defaultInstancesPath;
    private Map<String, Object> currentGraph;

    public SemanticGraphService(
            Repository repository,
            ObjectProvider<OntologySchemaService> ontologySchemaService,
            @Value("${semantic.ontologyPath}") String defaultOntologyPath,
            @Value("${semantic.instancesPath:}") String defaultInstancesPath) {
        this.repository = repository;
        this.ontologySchemaService = ontologySchemaService;
        this.defaultOntologyPath = Path.of(defaultOntologyPath).toAbsolutePath().normalize();
        this.defaultInstancesPath = optionalPath(defaultInstancesPath);
        this.currentGraph = graphInfo("startup-default", this.defaultOntologyPath, this.defaultInstancesPath, "created");
    }

    @PostConstruct
    public void loadDefaultOntology() {
        reloadDefault();
    }

    public synchronized Map<String, Object> currentGraph() {
        return new LinkedHashMap<>(currentGraph);
    }

    public synchronized Map<String, Object> reload(Path ontologyPath) {
        return reloadInternal("manual", ontologyPath.toAbsolutePath().normalize(), defaultInstancesPath, "active");
    }

    public synchronized Map<String, Object> reloadDefault() {
        return reloadInternal("startup-default", defaultOntologyPath, defaultInstancesPath, "active");
    }

    private Map<String, Object> reloadInternal(String versionId, Path ontologyPath, Path instancesPath, String status) {
        validateOntologyFile(ontologyPath);
        validateInstancesFile(instancesPath);
        parseIntoTemporaryRepository(versionId, ontologyPath, instancesPath);
        try (var connection = repository.getConnection()) {
            connection.clear();
            addOntologyFile(connection, versionId, ontologyPath);
            addInstancesFile(connection, versionId, instancesPath);
        } catch (Exception exc) {
            throw new IllegalStateException("刷新本体模型失败: " + exc.getMessage(), exc);
        }
        ontologySchemaService.ifAvailable(OntologySchemaService::clearCache);
        currentGraph = graphInfo(versionId, ontologyPath, instancesPath, status);
        return currentGraph();
    }

    private void parseIntoTemporaryRepository(String versionId, Path ontologyPath, Path instancesPath) {
        Repository probe = new SailRepository(new MemoryStore());
        probe.init();
        try (var connection = probe.getConnection()) {
            addOntologyFile(connection, versionId, ontologyPath);
            addInstancesFile(connection, versionId, instancesPath);
        } catch (Exception exc) {
            throw new IllegalStateException("本体文件校验失败: " + exc.getMessage(), exc);
        } finally {
            probe.shutDown();
        }
    }

    private void addOntologyFile(org.eclipse.rdf4j.repository.RepositoryConnection connection, String versionId, Path ontologyPath) throws Exception {
        connection.add(new File(ontologyPath.toString()), "", RDFFormat.RDFXML);
        connection.add(new File(ontologyPath.toString()), "", RDFFormat.RDFXML, graphIri(connection, versionId, "schema"));
    }

    private void addInstancesFile(org.eclipse.rdf4j.repository.RepositoryConnection connection, String versionId, Path instancesPath) throws Exception {
        if (instancesPath == null) {
            return;
        }
        connection.add(new File(instancesPath.toString()), "", RDFFormat.TURTLE);
        connection.add(new File(instancesPath.toString()), "", RDFFormat.TURTLE, graphIri(connection, versionId, "instances"));
    }

    private void validateOntologyFile(Path ontologyPath) {
        if (!Files.isRegularFile(ontologyPath) || !Files.isReadable(ontologyPath)) {
            throw new IllegalArgumentException("ontologyPath 不存在或不可读取: " + ontologyPath);
        }
        if (!ontologyPath.getFileName().toString().endsWith(".owl")) {
            throw new IllegalArgumentException("ontologyPath 必须指向 .owl 文件。");
        }
    }

    private void validateInstancesFile(Path instancesPath) {
        if (instancesPath == null) {
            return;
        }
        if (!Files.isRegularFile(instancesPath) || !Files.isReadable(instancesPath)) {
            throw new IllegalArgumentException("instancesPath 不存在或不可读取: " + instancesPath);
        }
        if (!instancesPath.getFileName().toString().endsWith(".ttl")) {
            throw new IllegalArgumentException("instancesPath 必须指向 .ttl 文件。");
        }
    }

    private Path optionalPath(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return Path.of(value).toAbsolutePath().normalize();
    }

    private Map<String, Object> graphInfo(String versionId, Path ontologyPath, Path instancesPath, String status) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("versionId", versionId);
        row.put("ontologyPath", ontologyPath.toString());
        if (instancesPath != null) {
            row.put("instancesPath", instancesPath.toString());
        }
        row.put("loadedFiles", loadedFiles(ontologyPath, instancesPath));
        row.put("namedGraphs", namedGraphs(versionId, instancesPath));
        row.put("graphManifest", graphManifest(versionId, ontologyPath, instancesPath));
        row.put("status", status);
        row.put("loadedAt", OffsetDateTime.now().toString());
        return row;
    }

    private List<Map<String, Object>> loadedFiles(Path ontologyPath, Path instancesPath) {
        List<Map<String, Object>> files = new ArrayList<>();
        files.add(Map.of("role", "ontology", "path", ontologyPath.toString(), "format", "RDFXML"));
        if (instancesPath != null) {
            files.add(Map.of("role", "instances", "path", instancesPath.toString(), "format", "TURTLE"));
        }
        return files;
    }

    private Map<String, Object> graphManifest(String versionId, Path ontologyPath, Path instancesPath) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("ontologyPath", ontologyPath.toString());
        if (instancesPath != null) {
            manifest.put("instancesPath", instancesPath.toString());
        }
        manifest.put("namedGraphs", namedGraphs(versionId, instancesPath));
        manifest.put("defaultGraphCompatibility", true);
        return manifest;
    }

    private List<Map<String, Object>> namedGraphs(String versionId, Path instancesPath) {
        List<Map<String, Object>> graphs = new ArrayList<>();
        graphs.add(namedGraph(versionId, "schema", "OCAP本体结构"));
        if (instancesPath != null) {
            graphs.add(namedGraph(versionId, "instances", "OCAP事实实例"));
        }
        return graphs;
    }

    private Map<String, Object> namedGraph(String versionId, String layer, String label) {
        return Map.of(
                "layer", layer,
                "label", label,
                "iri", graphIriValue(versionId, layer));
    }

    private IRI graphIri(org.eclipse.rdf4j.repository.RepositoryConnection connection, String versionId, String layer) {
        return connection.getValueFactory().createIRI(graphIriValue(versionId, layer));
    }

    private String graphIriValue(String versionId, String layer) {
        return "urn:keyang:ontology:%s:%s".formatted(safePath(versionId), layer);
    }

    private String safePath(String value) {
        String safe = String.valueOf(value == null ? "" : value).toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
        return safe.isBlank() ? "ontology" : safe;
    }
}
