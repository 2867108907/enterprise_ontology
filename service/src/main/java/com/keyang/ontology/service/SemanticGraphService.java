package com.keyang.ontology.service;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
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
    private final ObjectProvider<SparqlValidator> sparqlValidator;
    private final ObjectProvider<AskService> askService;
    private final WorkspaceService workspaceService;
    private final ObjectMapper objectMapper;
    private final Path projectRoot;
    private final Path publishRoot;
    private final Path publishRunsPath;
    private final Path defaultOntologyPath;
    private final Path defaultInstancesPath;
    private Map<String, Object> currentGraph;

    public SemanticGraphService(
            Repository repository,
            ObjectProvider<OntologySchemaService> ontologySchemaService,
            ObjectProvider<SparqlValidator> sparqlValidator,
            ObjectProvider<AskService> askService,
            WorkspaceService workspaceService,
            ObjectMapper objectMapper,
            @Value("${platform.projectRoot}") String projectRoot,
            @Value("${platform.publishRunsPath}") String publishRunsPath,
            @Value("${semantic.ontologyPath}") String defaultOntologyPath,
            @Value("${semantic.instancesPath}") String defaultInstancesPath) {
        this.repository = repository;
        this.ontologySchemaService = ontologySchemaService;
        this.sparqlValidator = sparqlValidator;
        this.askService = askService;
        this.workspaceService = workspaceService;
        this.objectMapper = objectMapper;
        this.projectRoot = Path.of(projectRoot).toAbsolutePath().normalize();
        this.publishRoot = this.projectRoot.resolve("output").resolve("publish").toAbsolutePath().normalize();
        this.publishRunsPath = resolvePath(publishRunsPath);
        this.defaultOntologyPath = resolvePath(defaultOntologyPath);
        this.defaultInstancesPath = resolvePath(defaultInstancesPath);
        this.currentGraph = graphInfo(
                WorkspaceService.ACTIVE_WORKSPACE_ID,
                "startup-default",
                this.defaultOntologyPath,
                this.defaultInstancesPath,
                "loaded_at_startup");
    }

    @PostConstruct
    public void restoreActivePublishedGraph() {
        try {
            Map<String, Object> workspace = workspaceService.activeWorkspace();
            String workspaceId = stringValue(workspace.get("id"));
            String runId = stringValue(workspace.get("lastPublishRunId"));
            if (!workspaceId.isBlank()
                    && !WorkspaceService.ACTIVE_WORKSPACE_ID.equals(workspaceId)
                    && !runId.isBlank()) {
                activatePublishedRun(workspaceId, runId, "restored_active");
            }
        } catch (Exception exc) {
            currentGraph.put("restoreStatus", "failed");
            currentGraph.put("restoreError", exc.getMessage());
        }
    }

    public synchronized Map<String, Object> currentGraph() {
        return new LinkedHashMap<>(currentGraph);
    }

    public synchronized Map<String, Object> reload(String workspaceId, String versionId, Path ontologyPath, Path instancesPath) {
        Path normalizedOntologyPath = normalizePath(ontologyPath);
        Path normalizedInstancesPath = normalizePath(instancesPath);
        ensurePublishedOrDefaultPath(normalizedOntologyPath, "ontologyPath");
        ensurePublishedOrDefaultPath(normalizedInstancesPath, "instancesPath");
        return reloadInternal(workspaceId, versionId, normalizedOntologyPath, normalizedInstancesPath, "active");
    }

    public synchronized Map<String, Object> activatePublishedRun(String workspaceId, String runId) {
        return activatePublishedRun(workspaceId, runId, "active");
    }

    public synchronized Map<String, Object> reloadCurrent() {
        Map<String, Object> workspace = workspaceService.activeWorkspace();
        String workspaceId = stringValue(workspace.get("id"));
        String runId = stringValue(workspace.get("lastPublishRunId"));
        if (!workspaceId.isBlank()
                && !WorkspaceService.ACTIVE_WORKSPACE_ID.equals(workspaceId)
                && !runId.isBlank()) {
            return activatePublishedRun(workspaceId, runId);
        }
        return reloadDefault();
    }

    private Map<String, Object> activatePublishedRun(String workspaceId, String runId, String status) {
        PublishedGraph graph = resolvePublishedGraph(workspaceId, runId);
        return reloadInternal(graph.workspaceId(), graph.runId(), graph.ontologyPath(), graph.instancesPath(), status);
    }

    private Map<String, Object> reloadInternal(String workspaceId, String versionId, Path ontologyPath, Path instancesPath, String status) {
        validateGraphFiles(ontologyPath, instancesPath);
        parseGraphIntoTemporaryRepository(ontologyPath, instancesPath);
        try (var connection = repository.getConnection()) {
            connection.clear();
            addGraphFiles(connection, ontologyPath, instancesPath);
        } catch (Exception exc) {
            throw new IllegalStateException("刷新 RDF4J 图谱失败: " + exc.getMessage(), exc);
        }
        ontologySchemaService.ifAvailable(OntologySchemaService::clearCache);
        sparqlValidator.ifAvailable(SparqlValidator::clearCache);
        askService.ifAvailable(AskService::clearCache);
        currentGraph = graphInfo(workspaceId, versionId, ontologyPath, instancesPath, status);
        return currentGraph();
    }

    public synchronized Map<String, Object> reloadDefault() {
        return reloadInternal(WorkspaceService.ACTIVE_WORKSPACE_ID, "startup-default", defaultOntologyPath, defaultInstancesPath, "active");
    }

    private void parseGraphIntoTemporaryRepository(Path ontologyPath, Path instancesPath) {
        Repository probe = new SailRepository(new MemoryStore());
        probe.init();
        try (var connection = probe.getConnection()) {
            addGraphFiles(connection, ontologyPath, instancesPath);
        } catch (Exception exc) {
            throw new IllegalStateException("RDF 图谱文件校验失败: " + exc.getMessage(), exc);
        } finally {
            probe.shutDown();
        }
    }

    private void addGraphFiles(org.eclipse.rdf4j.repository.RepositoryConnection connection, Path ontologyPath, Path instancesPath) throws Exception {
        connection.add(new File(ontologyPath.toString()), "", RDFFormat.RDFXML);
        connection.add(new File(instancesPath.toString()), "", RDFFormat.TURTLE);
    }

    private PublishedGraph resolvePublishedGraph(String workspaceId, String runId) {
        String normalizedWorkspaceId = stringValue(workspaceId);
        String normalizedRunId = stringValue(runId);
        if (normalizedWorkspaceId.isBlank()) {
            throw new IllegalArgumentException("workspaceId 不能为空。");
        }
        if (normalizedRunId.isBlank()) {
            throw new IllegalArgumentException("runId 不能为空。");
        }

        Map<String, Object> run = readRuns().stream()
                .filter(row -> normalizedRunId.equals(row.get("runId")))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("发布运行不存在: " + normalizedRunId));
        String runWorkspaceId = stringValue(run.get("workspaceId"));
        if (!normalizedWorkspaceId.equals(runWorkspaceId)) {
            throw new IllegalArgumentException("发布运行不属于该业务域: " + normalizedRunId);
        }
        if (!"Succeeded".equalsIgnoreCase(stringValue(run.get("status")))) {
            throw new IllegalArgumentException("只能激活已成功发布的运行版本: " + normalizedRunId);
        }

        Map<String, Object> artifacts = mapValue(run.get("artifacts"));
        Path ontologyPath = resolveArtifactPath(run, runWorkspaceId, normalizedRunId, "ontology.owl", artifacts.get("ontology.owl"));
        Path instancesPath = resolveArtifactPath(run, runWorkspaceId, normalizedRunId, "business-instances.ttl", artifacts.get("business-instances.ttl"));
        ensurePublishedPath(ontologyPath, "ontologyPath");
        ensurePublishedPath(instancesPath, "instancesPath");
        return new PublishedGraph(runWorkspaceId, normalizedRunId, ontologyPath, instancesPath);
    }

    private Path resolveArtifactPath(Map<String, Object> run, String workspaceId, String runId, String fileName, Object configuredPath) {
        List<Path> candidates = new ArrayList<>();
        String configured = stringValue(configuredPath);
        if (!configured.isBlank()) {
            candidates.add(resolvePath(configured));
        }
        String runDir = stringValue(run.get("runDir"));
        if (!runDir.isBlank()) {
            candidates.add(resolvePath(runDir).resolve(fileName).toAbsolutePath().normalize());
        }
        candidates.add(publishRoot.resolve(safePath(workspaceId)).resolve(runId).resolve(fileName).toAbsolutePath().normalize());

        for (Path candidate : candidates) {
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        return candidates.get(candidates.size() - 1);
    }

    private List<Map<String, Object>> readRuns() {
        if (!Files.exists(publishRunsPath)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(Files.readString(publishRunsPath, StandardCharsets.UTF_8),
                    new TypeReference<List<Map<String, Object>>>() {
                    });
        } catch (Exception exc) {
            throw new IllegalStateException("读取发布运行记录失败: " + exc.getMessage(), exc);
        }
    }

    private void ensurePublishedOrDefaultPath(Path path, String label) {
        if (path.startsWith(publishRoot) || path.equals(defaultOntologyPath) || path.equals(defaultInstancesPath)) {
            return;
        }
        throw new IllegalArgumentException(label + " 必须来自发布目录或默认图谱文件。");
    }

    private void ensurePublishedPath(Path path, String label) {
        if (!path.startsWith(publishRoot)) {
            throw new IllegalArgumentException(label + " 必须来自受控发布目录。");
        }
    }

    private void validateGraphFiles(Path ontologyPath, Path instancesPath) {
        ensureReadableFile(ontologyPath, "ontologyPath");
        ensureReadableFile(instancesPath, "instancesPath");
        if (!ontologyPath.getFileName().toString().endsWith(".owl")) {
            throw new IllegalArgumentException("ontologyPath 必须指向 .owl 文件。");
        }
        if (!instancesPath.getFileName().toString().endsWith(".ttl")) {
            throw new IllegalArgumentException("instancesPath 必须指向 .ttl 文件。");
        }
    }

    private void ensureReadableFile(Path path, String label) {
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            throw new IllegalArgumentException(label + " 不存在或不可读取: " + path);
        }
    }

    private Path resolvePath(String value) {
        Path path = Path.of(value);
        if (!path.isAbsolute()) {
            path = projectRoot.resolve(path);
        }
        return path.toAbsolutePath().normalize();
    }

    private Path normalizePath(Path path) {
        if (path.isAbsolute()) {
            return path.toAbsolutePath().normalize();
        }
        return projectRoot.resolve(path).toAbsolutePath().normalize();
    }

    private String safePath(String value) {
        String safe = stringValue(value).toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
        return safe.isBlank() ? "workspace" : safe;
    }

    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (var entry : map.entrySet()) {
                result.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return result;
        }
        return new LinkedHashMap<>();
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private Map<String, Object> graphInfo(String workspaceId, String versionId, Path ontologyPath, Path instancesPath, String status) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("workspaceId", workspaceId);
        row.put("versionId", versionId);
        row.put("ontologyPath", ontologyPath.toString());
        row.put("instancesPath", instancesPath.toString());
        row.put("status", status);
        row.put("loadedAt", OffsetDateTime.now().toString());
        return row;
    }

    private record PublishedGraph(String workspaceId, String runId, Path ontologyPath, Path instancesPath) {
    }
}
