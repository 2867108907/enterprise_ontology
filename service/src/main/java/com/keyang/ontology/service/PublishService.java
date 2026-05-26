package com.keyang.ontology.service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

@Service
public class PublishService {
    private static final String DEFAULT_NAMESPACE = "http://www.semanticweb.org/business-mock/ontology#";

    private final WorkspaceService workspaceService;
    private final PlatformDataSourceService dataSourceService;
    private final ContractIntakeService contractIntakeService;
    private final SemanticGraphService semanticGraphService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final Yaml yaml;
    private final Path projectRoot;
    private final Path baseMappingPath;
    private final Path publishRunsPath;

    public PublishService(
            WorkspaceService workspaceService,
            PlatformDataSourceService dataSourceService,
            ContractIntakeService contractIntakeService,
            SemanticGraphService semanticGraphService,
            AuditLogService auditLogService,
            ObjectMapper objectMapper,
            @Value("${platform.projectRoot}") String projectRoot,
            @Value("${admin.ontologyMappingPath}") String baseMappingPath,
            @Value("${platform.publishRunsPath}") String publishRunsPath) {
        this.workspaceService = workspaceService;
        this.dataSourceService = dataSourceService;
        this.contractIntakeService = contractIntakeService;
        this.semanticGraphService = semanticGraphService;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
        this.projectRoot = Path.of(projectRoot).toAbsolutePath().normalize();
        this.baseMappingPath = resolvePath(baseMappingPath);
        this.publishRunsPath = resolvePath(publishRunsPath);
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setIndent(2);
        options.setWidth(120);
        this.yaml = new Yaml(options);
    }

    public Map<String, Object> draft(String workspaceId, Map<String, Object> payload) {
        Map<String, Object> request = payload == null ? Map.of() : payload;
        DraftBuild build = buildDraft(workspaceId, request);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("workspace", build.workspace());
        response.put("dataSource", publicDataSource(build.dataSource()));
        response.put("objectCount", build.objectSummaries().size());
        response.put("objects", build.objectSummaries());
        response.put("errors", build.errors());
        response.put("warnings", build.warnings());
        response.put("valid", build.errors().isEmpty());
        response.put("valueSetCount", mapValue(build.mapping().get("enums")).size());
        response.put("modelDraft", modelDraftPreview(build));
        response.put("foundryPreview", foundryPreview(build, request));
        return response;
    }

    public Map<String, Object> validateDraft(String workspaceId, Map<String, Object> payload) {
        Map<String, Object> response = draft(workspaceId, payload);
        response.put("checkedAt", OffsetDateTime.now().toString());
        return response;
    }

    public Map<String, Object> previewDraft(String workspaceId, Map<String, Object> payload) {
        Map<String, Object> request = payload == null ? Map.of() : payload;
        Map<String, Object> previewRequest = new LinkedHashMap<>(request);
        previewRequest.putIfAbsent("runId", "RUN_PREVIEW_NEXT");
        DraftBuild build = buildDraft(workspaceId, previewRequest);
        Map<String, Object> contractPreview = contractIntakeService.publishPreview();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("workspaceId", workspaceId);
        response.put("dataSource", publicDataSource(build.dataSource()));
        response.put("valid", build.errors().isEmpty());
        response.put("errors", build.errors());
        response.put("warnings", build.warnings());
        response.put("objectCount", build.objectSummaries().size());
        response.put("objects", build.objectSummaries());
        response.put("valueSetCount", mapValue(build.mapping().get("enums")).size());
        response.put("modelDraft", modelDraftPreview(build));
        response.put("foundryPreview", foundryPreview(build, previewRequest));
        response.put("contractPreview", contractPreview);
        response.put("rdfPreview", rdfPreview(contractPreview));
        response.put("publishPlan", publishPlan());
        response.put("willGenerate", List.of("版本化对象模型配置", "提取数据层对象", "规则命中", "关系图谱结构", "关系图谱实例", "合同实例图谱快照（如存在）", "运行关系图谱"));
        return response;
    }

    public synchronized Map<String, Object> publish(String workspaceId, Map<String, Object> payload) {
        Map<String, Object> request = payload == null ? Map.of() : payload;
        String runId = newRunId(workspaceId);
        Map<String, Object> publishRequest = new LinkedHashMap<>(request);
        publishRequest.put("runId", runId);
        DraftBuild build = buildDraft(workspaceId, publishRequest);
        if (!build.errors().isEmpty()) {
            throw new IllegalArgumentException("草稿校验未通过: " + String.join("; ", build.errors()));
        }

        Path runDir = projectRoot.resolve("output").resolve("publish").resolve(safePath(workspaceId)).resolve(runId);
        Path docsDir = runDir.resolve("docs");
        Path mappingPath = runDir.resolve("ontology_mapping.yaml");
        Path rulesPath = runDir.resolve("decision_models.yaml");
        Path owlPath = runDir.resolve("ontology.owl");
        Path ontologyTtlPath = runDir.resolve("ontology.ttl");
        Path instancesPath = runDir.resolve("business-instances.ttl");
        Path validationReportPath = runDir.resolve("rdf_validation_report.md");

        Map<String, Object> run = baseRun(runId, workspaceId, runDir, request);
        run.put("status", "Running");
        saveRun(run);

        try {
            Files.createDirectories(runDir);
            Files.createDirectories(docsDir);
            writeYaml(mappingPath, build.mapping());
            writeYaml(rulesPath, rulesConfig(build.workspace()));

            List<Map<String, Object>> steps = new ArrayList<>();
            steps.add(runStep(".venv/bin/python", "scripts/foundry_object_etl.py",
                    "--config", mappingPath.toString(),
                    "--as-of", businessDate(request),
                    "--output-dir", runDir.toString(),
                    "--docs-dir", docsDir.toString()));
            steps.add(runStep(".venv/bin/python", "scripts/rule_engine.py",
                    "--mapping", mappingPath.toString(),
                    "--rules", rulesPath.toString(),
                    "--as-of", businessDate(request),
                    "--output-dir", runDir.toString(),
                    "--docs-dir", docsDir.toString()));
            steps.add(runStep(".venv/bin/python", "scripts/generate_ontology_v2.py",
                    "--config", mappingPath.toString(),
                    "--owl", owlPath.toString(),
                    "--ttl", ontologyTtlPath.toString()));
            steps.add(runStep(".venv/bin/python", "scripts/rdf_export.py",
                    "--config", mappingPath.toString(),
                    "--ttl", instancesPath.toString(),
                    "--report", validationReportPath.toString(),
                    "--ontology-ttl", ontologyTtlPath.toString(),
                    "--as-of", businessDate(request)));

            Path contractInstancesPath = runDir.resolve("contract-instances.ttl");
            Map<String, Object> contractGraph = contractIntakeService.writeConfirmedContractInstances(contractInstancesPath, runId);
            Map<String, Object> graph = semanticGraphService.reload(workspaceId, runId, owlPath, instancesPath);
            run.put("status", "Succeeded");
            run.put("finishedAt", OffsetDateTime.now().toString());
            run.put("steps", steps);
            run.put("graph", graph);
            run.put("artifacts", artifacts(mappingPath, rulesPath, owlPath, ontologyTtlPath, instancesPath, contractInstancesPath, validationReportPath));
            run.put("contractGraph", contractGraph);
            run.put("mongoCollections", build.mongoCollections());
            run.put("workspace", workspaceService.markPublished(workspaceId, run));
            saveRun(run);
            auditLogService.record("publish_workspace", "Workspace", workspaceId, run);
            return run;
        } catch (Exception exc) {
            run.put("status", "Failed");
            run.put("finishedAt", OffsetDateTime.now().toString());
            run.put("error", exc.getMessage());
            saveRun(run);
            throw new IllegalStateException("发布失败: " + exc.getMessage(), exc);
        }
    }

    public synchronized List<Map<String, Object>> publishRuns(String workspaceId) {
        return readRuns().stream()
                .filter(run -> workspaceId == null || workspaceId.isBlank() || workspaceId.equals(run.get("workspaceId")))
                .sorted(Comparator.comparing(row -> String.valueOf(row.getOrDefault("createdAt", "")), Comparator.reverseOrder()))
                .toList();
    }

    public synchronized Map<String, Object> publishRun(String runId) {
        return readRuns().stream()
                .filter(run -> runId.equals(run.get("runId")))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("发布运行不存在: " + runId));
    }

    private DraftBuild buildDraft(String workspaceId, Map<String, Object> request) {
        Map<String, Object> workspace = workspaceService.workspace(workspaceId);
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (!"custom_workspace".equals(workspace.get("templateRole"))) {
            errors.add("只有用户创建的草稿业务域可以发布。当前业务域是 " + workspace.getOrDefault("templateRole", "-") + "。");
        }

        String requestedDataSourceId = stringValue(request.get("dataSourceId"));
        Map<String, Object> dataSource = dataSourceService.dataSourceForPublish(workspaceId, requestedDataSourceId);
        String dataSourceId = stringValue(dataSource.get("id"));
        if (dataSourceId.isBlank()) {
            errors.add("未找到可用数据源。");
        }

        List<Map<String, Object>> objects = listOfMaps(workspace.get("modelObjects"));
        if (objects.isEmpty()) {
            errors.add("至少需要配置一个对象类型。");
        }

        Map<String, Object> base = loadBaseMapping();
        Map<String, Object> mapping = new LinkedHashMap<>();
        mapping.put("version", "draft-" + workspaceId);
        mapping.put("domain", stringValue(workspace.getOrDefault("displayName", workspaceId)));
        mapping.put("namespace", stringValue(base.getOrDefault("namespace", DEFAULT_NAMESPACE)));
        mapping.put("mysql", mysqlConfig(dataSource));
        mapping.put("mongodb", mongoConfig(base, workspaceId, stringValue(request.get("runId"))));
        mapping.put("enums", valueSets(workspace));

        Map<String, Object> objectConfigs = new LinkedHashMap<>();
        List<Map<String, Object>> objectSummaries = new ArrayList<>();
        Map<String, String> objectTables = new LinkedHashMap<>();
        for (Map<String, Object> object : objects) {
            String objectType = normalizeObjectType(stringValue(object.get("id")));
            String table = stringValue(object.get("source"));
            if (objectType.isBlank()) {
                errors.add("对象类型 ID 不能为空。");
                continue;
            }
            if (table.isBlank()) {
                errors.add(objectType + " 未配置来源表。");
                continue;
            }
            objectTables.put(objectType, table);
        }

        for (Map<String, Object> object : objects) {
            String objectType = normalizeObjectType(stringValue(object.get("id")));
            String table = stringValue(object.get("source"));
            if (objectType.isBlank() || table.isBlank()) {
                continue;
            }
            Map<String, Object> schema = readSchema(dataSourceId, table, errors);
            List<Map<String, Object>> columns = listOfMaps(schema.get("columns"));
            if (columns.isEmpty()) {
                continue;
            }
            Map<String, Map<String, Object>> columnsByName = columns.stream()
                    .collect(Collectors.toMap(row -> stringValue(row.get("name")).toLowerCase(Locale.ROOT), row -> row, (a, b) -> a, LinkedHashMap::new));
            String configuredPk = stringValue(object.get("primaryKey"));
            String pk = configuredPk.isBlank() ? primaryKey(columns) : configuredPk;
            if (!pk.isBlank() && !columnsByName.containsKey(pk.toLowerCase(Locale.ROOT))) {
                errors.add(objectType + " 配置的主键字段不存在: " + pk);
                continue;
            }
            if (pk.isBlank()) {
                errors.add(objectType + " 无法识别主键字段。");
                continue;
            }

            Map<String, Object> properties = new LinkedHashMap<>();
            List<String> propertyNames = stringList(object.get("properties"));
            if (propertyNames.isEmpty()) {
                errors.add(objectType + " 至少需要配置一个字段映射。");
            }
            for (String field : propertyNames) {
                FieldSpec spec = fieldSpec(field);
                String column = inferColumn(spec.column(), spec.name(), columnsByName);
                if (column.isBlank()) {
                    errors.add(objectType + "." + spec.name() + " 找不到源字段: " + field);
                    continue;
                }
                Map<String, Object> columnInfo = columnsByName.get(column.toLowerCase(Locale.ROOT));
                String type = spec.type().isBlank() ? propertyType(columnInfo) : spec.type();
                Map<String, Object> prop = new LinkedHashMap<>();
                prop.put("column", column);
                prop.put("rdf_property", firstNonBlank(normalizePropertyName(spec.rdfProperty()), rdfProperty(spec.name())));
                prop.put("type", type);
                if ("enum".equals(type) && !spec.enumName().isBlank()) {
                    prop.put("enum", spec.enumName());
                }
                properties.put(normalizePropertyName(spec.name()), prop);
            }

            Map<String, Object> relations = relationConfigs(object, objectTables, columnsByName, warnings);
            Map<String, Object> objectConfig = new LinkedHashMap<>();
            objectConfig.put("label", stringValue(object.getOrDefault("displayName", objectType)));
            objectConfig.put("table", table);
            objectConfig.put("pk", pk);
            objectConfig.put("rdf_class", objectType);
            objectConfig.put("properties", properties);
            objectConfig.put("relations", relations);
            objectConfigs.put(objectType, objectConfig);

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("objectType", objectType);
            summary.put("table", table);
            summary.put("primaryKey", pk);
            summary.put("mappedFields", properties.size());
            summary.put("relations", relations.size());
            summary.put("estimatedRows", estimatedRows(dataSourceId, table));
            objectSummaries.add(summary);
        }
        mapping.put("objects", objectConfigs);
        mapping.put("rules", List.of());
        return new DraftBuild(workspace, dataSource, mapping, objectSummaries, errors, warnings, mapValue(mapValue(mapping.get("mongodb")).get("collections")));
    }

    private Map<String, Object> modelDraftPreview(DraftBuild build) {
        Map<String, Object> workspace = build.workspace();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", build.errors().isEmpty() ? "DraftValid" : "DraftBlocked");
        response.put("workspaceId", workspace.getOrDefault("id", ""));
        response.put("workspaceName", workspace.getOrDefault("displayName", ""));
        response.put("objectCount", build.objectSummaries().size());
        response.put("valueSetCount", mapValue(build.mapping().get("enums")).size());
        response.put("ruleCount", listOfMaps(workspace.get("ruleBlueprints")).size());
        response.put("objects", build.objectSummaries());
        response.put("errors", build.errors());
        response.put("warnings", build.warnings());
        return response;
    }

    private Map<String, Object> foundryPreview(DraftBuild build, Map<String, Object> request) {
        long estimatedObjects = build.objectSummaries().stream()
                .mapToLong(row -> longValue(row.get("estimatedRows")))
                .sum();
        Map<String, Object> objectsByType = new LinkedHashMap<>();
        for (Map<String, Object> row : build.objectSummaries()) {
            objectsByType.put(stringValue(row.get("objectType")), row.getOrDefault("estimatedRows", "-"));
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", build.errors().isEmpty() ? "Ready" : "Blocked");
        response.put("mode", "full_run_snapshot");
        response.put("asOf", businessDate(request));
        response.put("dataSource", publicDataSource(build.dataSource()));
        response.put("estimatedObjects", estimatedObjects);
        response.put("estimatedRawSnapshots", estimatedObjects);
        response.put("objectsByType", objectsByType);
        response.put("targetCollections", build.mongoCollections());
        response.put("collectionNote", "预览使用占位 runId 展示集合命名；正式发布会替换为真实 runId。");
        response.put("updateStrategy", "发布时创建 run 专属 collection，并全量写入本次快照；当前业务域指针切换到本次 run。");
        response.put("objects", build.objectSummaries());
        return response;
    }

    private Map<String, Object> rdfPreview(Map<String, Object> contractPreview) {
        long includedContracts = longValue(contractPreview.get("includedContracts"));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("loadMode", "run_scoped");
        response.put("graphRefresh", "发布成功后刷新 RDF4J 当前运行图谱。");
        response.put("businessInstances", "business-instances.ttl");
        response.put("contractInstances", includedContracts > 0 ? "contract-instances.ttl" : "");
        response.put("contractIncluded", includedContracts > 0);
        response.put("artifacts", List.of(
                Map.of("name", "ontology.owl", "layer", "本体结构"),
                Map.of("name", "business-instances.ttl", "layer", "业务实例"),
                Map.of("name", "contract-instances.ttl", "layer", "合同事实"),
                Map.of("name", "rdf_validation_report.md", "layer", "校验报告")));
        return response;
    }

    private Map<String, Object> publishPlan() {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("steps", List.of(
                "写入版本化对象模型配置",
                "全量重建本次 run 的 Foundry 提取层快照",
                "执行规则并生成规则发现",
                "导出业务 RDF 实例",
                "导出合同 RDF 快照",
                "加载当前 run 到 RDF4J 正式运行图谱"));
        response.put("activation", "发布成功后 active 业务域指向新 run；回滚时应重新激活目标 run。");
        return response;
    }

    private Map<String, Object> relationConfigs(
            Map<String, Object> object,
            Map<String, String> objectTables,
            Map<String, Map<String, Object>> columnsByName,
            List<String> warnings) {
        Map<String, Object> relations = new LinkedHashMap<>();
        String sourceObject = normalizeObjectType(stringValue(object.get("id")));
        for (String raw : stringList(object.get("relations"))) {
            RelationSpec spec = relationSpec(raw);
            if (spec.name().isBlank()) {
                continue;
            }
            if (spec.column().isBlank() || spec.targetType().isBlank()) {
                warnings.add(sourceObject + "." + spec.name() + " 关系缺少 column->TargetObject，已跳过。格式示例：project=project_id->Project");
                continue;
            }
            if (!objectTables.containsKey(spec.targetType())) {
                warnings.add(sourceObject + "." + spec.name() + " 的目标对象不存在，已跳过: " + spec.targetType());
                continue;
            }
            if (!columnsByName.containsKey(spec.column().toLowerCase(Locale.ROOT))) {
                warnings.add(sourceObject + "." + spec.name() + " 的源字段不存在，已跳过: " + spec.column());
                continue;
            }
            Map<String, Object> relation = new LinkedHashMap<>();
            relation.put("column", spec.column());
            relation.put("target_type", spec.targetType());
            relation.put("rdf_property", firstNonBlank(normalizePropertyName(spec.rdfProperty()), rdfRelation(spec.name())));
            relation.put("cardinality", "one");
            relations.put(spec.name(), relation);
        }
        return relations;
    }

    private Map<String, Object> mysqlConfig(Map<String, Object> dataSource) {
        Map<String, Object> mysql = new LinkedHashMap<>();
        mysql.put("host", stringValue(dataSource.getOrDefault("host", "localhost")));
        mysql.put("port", intValue(dataSource.get("port"), 3306));
        mysql.put("user", stringValue(dataSource.getOrDefault("user", "root")));
        mysql.put("password", stringValue(dataSource.get("password")));
        mysql.put("database", stringValue(dataSource.get("database")));
        mysql.put("charset", "utf8mb4");
        return mysql;
    }

    private Map<String, Object> mongoConfig(Map<String, Object> base, String workspaceId, String requestedRunId) {
        Map<String, Object> baseMongo = mapValue(base.get("mongodb"));
        String runToken = requestedRunId.isBlank()
                ? "draft_" + DateTimeFormatter.ofPattern("yyyyMMddHHmmss").format(OffsetDateTime.now())
                : requestedRunId;
        String suffix = safeCollection(workspaceId + "_" + runToken);
        Map<String, Object> collections = new LinkedHashMap<>();
        collections.put("objects", "objects_" + suffix);
        collections.put("raw", "raw_snapshots_" + suffix);
        collections.put("quality", "quality_findings_" + suffix);
        collections.put("runs", "etl_runs_" + suffix);
        collections.put("rule_findings", "rule_findings_" + suffix);

        Map<String, Object> mongo = new LinkedHashMap<>();
        mongo.put("uri", stringValue(baseMongo.getOrDefault("uri", "mongodb://localhost:27017")));
        mongo.put("database", stringValue(baseMongo.getOrDefault("database", "foundry_v2")));
        mongo.put("collections", collections);
        return mongo;
    }

    private Map<String, Object> valueSets(Map<String, Object> workspace) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map<String, Object> valueSet : listOfMaps(workspace.get("valueSets"))) {
            String id = stringValue(valueSet.get("id"));
            if (!id.isBlank()) {
                result.put(id, mapValue(valueSet.get("values")));
            }
        }
        return result;
    }

    private Map<String, Object> rulesConfig(Map<String, Object> workspace) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", "draft");
        root.put("domain", workspace.getOrDefault("displayName", workspace.getOrDefault("id", "custom")));
        root.put("status", "Published");
        List<Map<String, Object>> rules = new ArrayList<>();
        for (Map<String, Object> rule : listOfMaps(workspace.get("ruleBlueprints"))) {
            if ("template".equalsIgnoreCase(stringValue(rule.get("status")))) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>(rule);
            if (stringValue(row.get("status")).isBlank() || "Draft".equalsIgnoreCase(stringValue(row.get("status")))) {
                row.put("status", "Published");
            }
            row.putIfAbsent("version", "draft");
            row.putIfAbsent("domain", workspace.getOrDefault("domainCode", "custom"));
            row.putIfAbsent("evidenceFields", List.of());
            row.putIfAbsent("recommendation", "");
            rules.add(row);
        }
        root.put("rules", rules);
        return root;
    }

    private Map<String, Object> readSchema(String dataSourceId, String table, List<String> errors) {
        try {
            return dataSourceService.tableSchema(dataSourceId, table);
        } catch (Exception exc) {
            errors.add("读取源表结构失败 " + table + ": " + exc.getMessage());
            return Map.of();
        }
    }

    private Object estimatedRows(String dataSourceId, String table) {
        try {
            for (Map<String, Object> row : listOfMaps(dataSourceService.tables(dataSourceId).get("tables"))) {
                if (table.equals(row.get("name"))) {
                    return row.getOrDefault("estimatedRows", "-");
                }
            }
        } catch (Exception ignored) {
        }
        return "-";
    }

    private String primaryKey(List<Map<String, Object>> columns) {
        for (Map<String, Object> column : columns) {
            if ("PRI".equalsIgnoreCase(stringValue(column.get("key")))) {
                return stringValue(column.get("name"));
            }
        }
        return columns.stream()
                .map(row -> stringValue(row.get("name")))
                .filter(name -> "id".equalsIgnoreCase(name) || name.toLowerCase(Locale.ROOT).endsWith("_id"))
                .findFirst()
                .orElse(columns.isEmpty() ? "" : stringValue(columns.get(0).get("name")));
    }

    private String inferColumn(String explicitColumn, String propertyName, Map<String, Map<String, Object>> columnsByName) {
        List<String> candidates = new ArrayList<>();
        candidates.add(explicitColumn);
        candidates.add(propertyName);
        candidates.add(snakeCase(propertyName));
        candidates.add(propertyName.toLowerCase(Locale.ROOT));
        for (String candidate : candidates) {
            if (candidate != null && columnsByName.containsKey(candidate.toLowerCase(Locale.ROOT))) {
                return stringValue(columnsByName.get(candidate.toLowerCase(Locale.ROOT)).get("name"));
            }
        }
        return "";
    }

    private String propertyType(Map<String, Object> columnInfo) {
        String dataType = stringValue(columnInfo.get("dataType")).toLowerCase(Locale.ROOT);
        String columnType = stringValue(columnInfo.get("columnType")).toLowerCase(Locale.ROOT);
        if (dataType.contains("date") || dataType.contains("time")) {
            return "date";
        }
        if (dataType.contains("int")) {
            return "tinyint(1)".equals(columnType) ? "boolean" : "integer";
        }
        if (dataType.contains("decimal") || dataType.contains("double") || dataType.contains("float")) {
            return "decimal";
        }
        if (dataType.contains("bool")) {
            return "boolean";
        }
        return "string";
    }

    private FieldSpec fieldSpec(String raw) {
        String text = stringValue(raw);
        if (text.contains("=")) {
            String[] parts = text.split("=", 2);
            String name = parts[0].trim();
            String[] right = parts[1].split(":");
            if (right.length >= 3) {
                return new FieldSpec(
                        name,
                        right[1].trim(),
                        right[2].trim(),
                        right.length >= 4 ? right[3].trim() : "",
                        right[0].trim());
            }
            FieldSpec legacy = fieldSpec(name + ":" + parts[1]);
            return new FieldSpec(legacy.name(), legacy.column(), legacy.type(), legacy.enumName(), "");
        }
        String[] parts = text.split(":");
        if (parts.length >= 5) {
            return new FieldSpec(parts[0].trim(), parts[1].trim(), parts[2].trim(), parts[3].trim(), parts[4].trim());
        }
        if (parts.length == 4 && !"enum".equalsIgnoreCase(parts[2].trim()) && parts[3].trim().startsWith("has")) {
            return new FieldSpec(parts[0].trim(), parts[1].trim(), parts[2].trim(), "", parts[3].trim());
        }
        if (parts.length >= 4) {
            return new FieldSpec(parts[0].trim(), parts[1].trim(), parts[2].trim(), parts[3].trim(), "");
        }
        if (parts.length == 3) {
            return new FieldSpec(parts[0].trim(), parts[1].trim(), parts[2].trim(), "", "");
        }
        if (parts.length == 2 && isType(parts[1].trim())) {
            return new FieldSpec(parts[0].trim(), "", parts[1].trim(), "", "");
        }
        if (parts.length == 2) {
            return new FieldSpec(parts[0].trim(), parts[1].trim(), "", "", "");
        }
        return new FieldSpec(text.trim(), "", "", "", "");
    }

    private RelationSpec relationSpec(String raw) {
        String text = stringValue(raw);
        String[] nameAndRest = text.split("=", 2);
        if (nameAndRest.length != 2 || !nameAndRest[1].contains("->")) {
            return new RelationSpec(text, "", "", "");
        }
        String[] rest = nameAndRest[1].split("->", 2);
        String relationName = normalizePropertyName(nameAndRest[0]);
        String left = rest[0].trim();
        String rdfProperty = "";
        String column = left;
        if (left.contains(":")) {
            String[] relationParts = left.split(":", 2);
            rdfProperty = relationParts[0].trim();
            column = relationParts[1].trim();
        }
        return new RelationSpec(relationName, column, normalizeObjectType(rest[1]), rdfProperty);
    }

    private boolean isType(String value) {
        return List.of("string", "text", "integer", "decimal", "boolean", "date", "enum").contains(value);
    }

    private String rdfProperty(String name) {
        return "has" + capitalize(normalizeObjectType(name));
    }

    private String rdfRelation(String name) {
        return "has" + capitalize(normalizeObjectType(name));
    }

    private String normalizeObjectType(String value) {
        String raw = stringValue(value).replaceAll("[^A-Za-z0-9_]+", "");
        if (raw.isBlank()) {
            return "";
        }
        return capitalize(raw);
    }

    private String normalizePropertyName(String value) {
        String raw = stringValue(value).replaceAll("[^A-Za-z0-9_]+", "");
        if (raw.isBlank()) {
            return "";
        }
        return Character.toLowerCase(raw.charAt(0)) + raw.substring(1);
    }

    private String snakeCase(String value) {
        String text = stringValue(value);
        return text.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    private String capitalize(String value) {
        String raw = stringValue(value);
        if (raw.isBlank()) {
            return "";
        }
        return Character.toUpperCase(raw.charAt(0)) + raw.substring(1);
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            String text = stringValue(value);
            if (!text.isBlank()) {
                return text;
            }
        }
        return "";
    }

    private String safePath(String value) {
        String safe = safeCollection(value);
        return safe.isBlank() ? "workspace" : safe;
    }

    private Path resolvePath(String value) {
        Path path = Path.of(value);
        if (!path.isAbsolute()) {
            path = projectRoot.resolve(path);
        }
        return path.toAbsolutePath().normalize();
    }

    private String safeCollection(String value) {
        return stringValue(value).toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
    }

    private String businessDate(Map<String, Object> request) {
        String value = stringValue(request.get("asOf"));
        return value.isBlank() ? LocalDate.now().toString() : value;
    }

    private String newRunId(String workspaceId) {
        String base = "RUN-" + DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS").format(OffsetDateTime.now());
        List<String> existingRunIds = readRuns().stream()
                .map(row -> stringValue(row.get("runId")))
                .toList();
        for (int index = 0; index < 1000; index++) {
            String candidate = index == 0 ? base : base + "-" + index;
            Path candidateDir = projectRoot.resolve("output").resolve("publish").resolve(safePath(workspaceId)).resolve(candidate);
            if (!existingRunIds.contains(candidate) && !Files.exists(candidateDir)) {
                return candidate;
            }
        }
        throw new IllegalStateException("无法生成唯一发布运行 ID。");
    }

    private Map<String, Object> loadBaseMapping() {
        if (!Files.exists(baseMappingPath)) {
            return new LinkedHashMap<>();
        }
        try (var input = Files.newInputStream(baseMappingPath)) {
            Object loaded = yaml.load(input);
            return loaded instanceof Map<?, ?> map ? stringMap(map) : new LinkedHashMap<>();
        } catch (Exception exc) {
            throw new IllegalStateException("读取基础映射失败: " + exc.getMessage(), exc);
        }
    }

    private void writeYaml(Path path, Object payload) {
        try {
            Files.createDirectories(path.getParent());
            try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                yaml.dump(payload, writer);
            }
        } catch (Exception exc) {
            throw new IllegalStateException("写入 YAML 失败: " + path + " - " + exc.getMessage(), exc);
        }
    }

    private Map<String, Object> runStep(String... command) throws Exception {
        List<String> args = new ArrayList<>(List.of(command));
        if (".venv/bin/python".equals(args.get(0))) {
            Path venvPython = projectRoot.resolve(".venv/bin/python");
            args.set(0, Files.exists(venvPython) ? venvPython.toString() : "python3");
        }
        ProcessBuilder builder = new ProcessBuilder(args);
        builder.directory(projectRoot.toFile());
        builder.redirectErrorStream(true);
        Process process = builder.start();
        String output;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            output = reader.lines().collect(Collectors.joining("\n"));
        }
        int code = process.waitFor();
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("command", String.join(" ", args));
        step.put("exitCode", code);
        step.put("output", output);
        if (code != 0) {
            throw new IllegalStateException("命令执行失败: " + step.get("command") + "\n" + output);
        }
        return step;
    }

    private Map<String, Object> baseRun(String runId, String workspaceId, Path runDir, Map<String, Object> request) {
        Map<String, Object> run = new LinkedHashMap<>();
        run.put("runId", runId);
        run.put("workspaceId", workspaceId);
        run.put("createdAt", OffsetDateTime.now().toString());
        run.put("asOf", businessDate(request));
        run.put("runDir", runDir.toString());
        return run;
    }

    private Map<String, Object> artifacts(Path... paths) {
        Map<String, Object> artifacts = new LinkedHashMap<>();
        for (Path path : paths) {
            if (path == null) {
                continue;
            }
            artifacts.put(path.getFileName().toString(), path.toString());
        }
        return artifacts;
    }

    private synchronized void saveRun(Map<String, Object> run) {
        List<Map<String, Object>> runs = new ArrayList<>(readRuns());
        runs.removeIf(row -> Objects.equals(row.get("runId"), run.get("runId")));
        runs.add(0, new LinkedHashMap<>(run));
        try {
            Files.createDirectories(publishRunsPath.getParent());
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(publishRunsPath.toFile(), runs);
        } catch (Exception exc) {
            throw new IllegalStateException("写入发布运行记录失败: " + exc.getMessage(), exc);
        }
    }

    private synchronized List<Map<String, Object>> readRuns() {
        if (!Files.exists(publishRunsPath)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(Files.readString(publishRunsPath, StandardCharsets.UTF_8),
                    new TypeReference<List<Map<String, Object>>>() {
                    });
        } catch (Exception exc) {
            return List.of();
        }
    }

    private Map<String, Object> publicDataSource(Map<String, Object> source) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", source.get("id"));
        row.put("displayName", source.getOrDefault("displayName", source.get("id")));
        row.put("type", source.getOrDefault("type", "mysql"));
        row.put("host", source.getOrDefault("host", ""));
        row.put("port", source.getOrDefault("port", 3306));
        row.put("database", source.getOrDefault("database", ""));
        row.put("workspaceId", source.getOrDefault("workspaceId", ""));
        return row;
    }

    private Map<String, Object> stringMap(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return stringMap(map);
        }
        return new LinkedHashMap<>();
    }

    private List<Map<String, Object>> listOfMaps(Object value) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    result.add(stringMap(map));
                }
            }
        }
        return result;
    }

    private List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).map(String::trim).filter(item -> !item.isBlank()).toList();
        }
        if (value == null) {
            return List.of();
        }
        return Pattern.compile("\\r?\\n|,").splitAsStream(String.valueOf(value))
                .map(String::trim)
                .filter(item -> !item.isBlank())
                .toList();
    }

    private int intValue(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? fallback : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException exc) {
            return fallback;
        }
    }

    private long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        String raw = stringValue(value).replaceAll("[^0-9-]", "");
        if (raw.isBlank()) {
            return 0L;
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException exc) {
            return 0L;
        }
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private record FieldSpec(String name, String column, String type, String enumName, String rdfProperty) {
    }

    private record RelationSpec(String name, String column, String targetType, String rdfProperty) {
    }

    private record DraftBuild(
            Map<String, Object> workspace,
            Map<String, Object> dataSource,
            Map<String, Object> mapping,
            List<Map<String, Object>> objectSummaries,
            List<String> errors,
            List<String> warnings,
            Map<String, Object> mongoCollections) {
    }
}
