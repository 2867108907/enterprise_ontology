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
                null,
                "loaded_at_startup");
    }

    @PostConstruct
    public void restoreActivePublishedGraph() {
        try {
            Map<String, Object> workspace = workspaceService.activeWorkspace();
            String workspaceId = stringValue(workspace.get("id"));
            String runId = stringValue(workspace.get("lastPublishRunId"));
            if (!workspaceId.isBlank() && !runId.isBlank()) {
                activatePublishedRun(workspaceId, runId, "restored_active");
            } else {
                reloadDefault();
            }
        } catch (Exception exc) {
            currentGraph.put("restoreStatus", "failed");
            currentGraph.put("restoreError", exc.getMessage());
            try {
                reloadDefault();
                currentGraph.put("restoreStatus", "fallback_default");
                currentGraph.put("restoreError", exc.getMessage());
            } catch (Exception fallbackExc) {
                currentGraph.put("fallbackStatus", "failed");
                currentGraph.put("fallbackError", fallbackExc.getMessage());
            }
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
        Path contractInstancesPath = discoverRunScopedContractInstancesPath(workspaceId, versionId, normalizedInstancesPath);
        return reloadInternal(workspaceId, versionId, normalizedOntologyPath, normalizedInstancesPath, contractInstancesPath, "active");
    }

    public synchronized Map<String, Object> activatePublishedRun(String workspaceId, String runId) {
        return activatePublishedRun(workspaceId, runId, "active");
    }

    public synchronized Map<String, Object> reloadCurrent() {
        Map<String, Object> workspace = workspaceService.activeWorkspace();
        String workspaceId = stringValue(workspace.get("id"));
        String runId = stringValue(workspace.get("lastPublishRunId"));
        if (!workspaceId.isBlank() && !runId.isBlank()) {
            return activatePublishedRun(workspaceId, runId);
        }
        return reloadDefault();
    }

    private Map<String, Object> activatePublishedRun(String workspaceId, String runId, String status) {
        PublishedGraph graph = resolvePublishedGraph(workspaceId, runId);
        return reloadInternal(graph.workspaceId(), graph.runId(), graph.ontologyPath(), graph.instancesPath(), graph.contractInstancesPath(), status);
    }

    private Map<String, Object> reloadInternal(String workspaceId, String versionId, Path ontologyPath, Path instancesPath, Path contractInstancesPath, String status) {
        validateGraphFiles(ontologyPath, instancesPath, contractInstancesPath);
        parseGraphIntoTemporaryRepository(ontologyPath, instancesPath, contractInstancesPath);
        try (var connection = repository.getConnection()) {
            connection.clear();
            addGraphFiles(connection, ontologyPath, instancesPath, contractInstancesPath);
        } catch (Exception exc) {
            throw new IllegalStateException("刷新关系图谱失败: " + exc.getMessage(), exc);
        }
        ontologySchemaService.ifAvailable(OntologySchemaService::clearCache);
        sparqlValidator.ifAvailable(SparqlValidator::clearCache);
        askService.ifAvailable(AskService::clearCache);
        currentGraph = graphInfo(workspaceId, versionId, ontologyPath, instancesPath, contractInstancesPath, status);
        return currentGraph();
    }

    public synchronized Map<String, Object> reloadDefault() {
        return reloadInternal(WorkspaceService.ACTIVE_WORKSPACE_ID, "startup-default", defaultOntologyPath, defaultInstancesPath, null, "active");
    }

    private void parseGraphIntoTemporaryRepository(Path ontologyPath, Path instancesPath, Path contractInstancesPath) {
        Repository probe = new SailRepository(new MemoryStore());
        probe.init();
        try (var connection = probe.getConnection()) {
            addGraphFiles(connection, ontologyPath, instancesPath, contractInstancesPath);
        } catch (Exception exc) {
            throw new IllegalStateException("关系图谱文件校验失败: " + exc.getMessage(), exc);
        } finally {
            probe.shutDown();
        }
    }

    private void addGraphFiles(org.eclipse.rdf4j.repository.RepositoryConnection connection, Path ontologyPath, Path instancesPath, Path contractInstancesPath) throws Exception {
        connection.add(new File(ontologyPath.toString()), "", RDFFormat.RDFXML);
        connection.add(new File(instancesPath.toString()), "", RDFFormat.TURTLE);
        if (contractInstancesPath != null && Files.isRegularFile(contractInstancesPath)) {
            connection.add(new File(contractInstancesPath.toString()), "", RDFFormat.TURTLE);
        }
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
        Path contractInstancesPath = resolveOptionalArtifactPath(run, runWorkspaceId, normalizedRunId, "contract-instances.ttl", artifacts.get("contract-instances.ttl"));
        ensurePublishedPath(ontologyPath, "ontologyPath");
        ensurePublishedPath(instancesPath, "instancesPath");
        if (contractInstancesPath != null) {
            ensurePublishedPath(contractInstancesPath, "contractInstancesPath");
        }
        return new PublishedGraph(runWorkspaceId, normalizedRunId, ontologyPath, instancesPath, contractInstancesPath);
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

    private Path resolveOptionalArtifactPath(Map<String, Object> run, String workspaceId, String runId, String fileName, Object configuredPath) {
        String configured = stringValue(configuredPath);
        if (!configured.isBlank()) {
            Path path = resolvePath(configured);
            ensurePublishedPath(path, fileName);
            ensureReadableFile(path, fileName);
            return path;
        }

        String runDir = stringValue(run.get("runDir"));
        List<Path> candidates = new ArrayList<>();
        if (!runDir.isBlank()) {
            candidates.add(resolvePath(runDir).resolve(fileName).toAbsolutePath().normalize());
        }
        candidates.add(publishRoot.resolve(safePath(workspaceId)).resolve(runId).resolve(fileName).toAbsolutePath().normalize());

        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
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

    private void validateGraphFiles(Path ontologyPath, Path instancesPath, Path contractInstancesPath) {
        ensureReadableFile(ontologyPath, "ontologyPath");
        ensureReadableFile(instancesPath, "instancesPath");
        if (contractInstancesPath != null) {
            ensureReadableFile(contractInstancesPath, "contractInstancesPath");
        }
        if (!ontologyPath.getFileName().toString().endsWith(".owl")) {
            throw new IllegalArgumentException("ontologyPath 必须指向 .owl 文件。");
        }
        if (!instancesPath.getFileName().toString().endsWith(".ttl")) {
            throw new IllegalArgumentException("instancesPath 必须指向 .ttl 文件。");
        }
        if (contractInstancesPath != null && !contractInstancesPath.getFileName().toString().endsWith(".ttl")) {
            throw new IllegalArgumentException("contractInstancesPath 必须指向 .ttl 文件。");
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

    private Path discoverRunScopedContractInstancesPath(String workspaceId, String versionId, Path instancesPath) {
        Path parent = instancesPath.getParent();
        if (parent == null || !parent.startsWith(publishRoot)) {
            return null;
        }
        Path candidate = parent.resolve("contract-instances.ttl").toAbsolutePath().normalize();
        if (!Files.isRegularFile(candidate)) {
            return null;
        }
        ensurePublishedPath(candidate, "contractInstancesPath");
        return candidate;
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

    private Map<String, Object> graphInfo(String workspaceId, String versionId, Path ontologyPath, Path instancesPath, Path contractInstancesPath, String status) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("workspaceId", workspaceId);
        row.put("versionId", versionId);
        row.put("ontologyPath", ontologyPath.toString());
        row.put("instancesPath", instancesPath.toString());
        row.put("businessInstancesPath", instancesPath.toString());
        row.put("contractInstancesPath", contractInstancesPath == null ? null : contractInstancesPath.toString());
        row.put("contractInstancesLoaded", contractInstancesPath != null);
        row.put("loadedFiles", loadedFiles(ontologyPath, instancesPath, contractInstancesPath));
        row.put("graphManifest", graphManifest(ontologyPath, instancesPath, contractInstancesPath));
        row.put("status", status);
        row.put("loadedAt", OffsetDateTime.now().toString());
        return row;
    }

    private List<Map<String, Object>> loadedFiles(Path ontologyPath, Path instancesPath, Path contractInstancesPath) {
        List<Map<String, Object>> files = new ArrayList<>();
        files.add(Map.of("role", "ontology", "path", ontologyPath.toString(), "format", "RDFXML"));
        files.add(Map.of("role", "businessInstances", "path", instancesPath.toString(), "format", "TURTLE"));
        if (contractInstancesPath != null) {
            files.add(Map.of("role", "contractInstances", "path", contractInstancesPath.toString(), "format", "TURTLE"));
        }
        return files;
    }

    private Map<String, Object> graphManifest(Path ontologyPath, Path instancesPath, Path contractInstancesPath) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("ontologyPath", ontologyPath.toString());
        manifest.put("businessInstancesPath", instancesPath.toString());
        manifest.put("contractInstancesPath", contractInstancesPath == null ? null : contractInstancesPath.toString());
        return manifest;
    }

    private record PublishedGraph(String workspaceId, String runId, Path ontologyPath, Path instancesPath, Path contractInstancesPath) {
    }
}
