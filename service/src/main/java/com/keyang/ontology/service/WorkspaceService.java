package com.keyang.ontology.service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class WorkspaceService {
    public static final String ACTIVE_WORKSPACE_ID = "procurement_supply_chain";

    private final AdminConfigService adminConfigService;
    private final PlatformDataSourceService dataSourceService;
    private final ObjectMapper objectMapper;
    private final Path workspaceStatePath;

    public WorkspaceService(
            AdminConfigService adminConfigService,
            PlatformDataSourceService dataSourceService,
            ObjectMapper objectMapper,
            @Value("${platform.workspacesPath}") String workspaceStatePath) {
        this.adminConfigService = adminConfigService;
        this.dataSourceService = dataSourceService;
        this.objectMapper = objectMapper;
        this.workspaceStatePath = Path.of(workspaceStatePath);
    }

    public Map<String, Object> catalog() {
        List<Map<String, Object>> workspaces = workspaces();
        String activeWorkspaceId = activeWorkspaceId();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("mode", "multi_business_platform");
        response.put("activeWorkspaceId", activeWorkspaceId);
        response.put("workspaces", workspaces);
        response.put("runtimeContract", runtimeContract());
        return response;
    }

    public Map<String, Object> activeWorkspace() {
        return workspace(activeWorkspaceId());
    }

    public Map<String, Object> workspace(String workspaceId) {
        String id = workspaceId == null || workspaceId.isBlank() ? ACTIVE_WORKSPACE_ID : workspaceId;
        return workspaces().stream()
                .filter(workspace -> id.equals(workspace.get("id")))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("业务域不存在: " + id));
    }

    public synchronized Map<String, Object> markPublished(String workspaceId, Map<String, Object> run) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        state.put("activeWorkspaceId", workspaceId);

        String runId = stringValue(run.get("runId"));
        workspace.put("status", "已发布运行域");
        workspace.put("runtimeStatus", "published_current");
        workspace.put("canOpen", true);
        workspace.put("editable", true);
        workspace.put("current", true);
        workspace.put("version", runId.isBlank() ? "published" : runId);
        workspace.put("publishedAt", run.getOrDefault("finishedAt", now()));
        workspace.put("lastPublishRunId", runId);
        workspace.put("lastAsOf", run.getOrDefault("asOf", ""));
        workspace.put("lastPublishedGraph", mapValue(run.get("graph")));
        workspace.put("backingResources", backingResources(run));
        workspace.put("capabilities", Map.of(
                "sourceInput", true,
                "modelConfig", true,
                "frontendRuleConfig", true,
                "structuredRuleCondition", true,
                "objectMaterialization", true,
                "ruleFindings", true,
                "semanticGraph", true));
        workspace.put("nextStep", "当前业务域已发布为运行图谱，可继续编辑草稿并再次发布新版本。");
        workspace.put("updatedAt", now());
        List<Map<String, Object>> objects = objectList(workspace);
        List<Map<String, Object>> valueSets = valueSetList(workspace);
        List<Map<String, Object>> rules = ruleList(workspace);
        markRowsPublished(objects);
        markRowsPublished(valueSets);
        markRulesPublished(rules);
        workspace.put("modelObjects", objects);
        workspace.put("valueSets", valueSets);
        workspace.put("ruleBlueprints", rules);
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    public synchronized Map<String, Object> createWorkspace(Map<String, Object> payload) {
        String templateId = stringValue(payload.get("templateId"));
        Map<String, Object> source = templateId.isBlank() ? blankWorkspace() : workspace(templateId);
        String displayName = stringValue(payload.getOrDefault("displayName", source.getOrDefault("displayName", "新业务域")));
        String id = normalizeId(stringValue(payload.getOrDefault("id", "")));
        if (id.isBlank()) {
            id = normalizeId(displayName);
        }
        if (id.isBlank()) {
            id = "workspace_" + System.currentTimeMillis();
        }
        ensureWorkspaceAvailable(id);

        Map<String, Object> workspace = new LinkedHashMap<>(source);
        workspace.put("id", id);
        workspace.put("displayName", displayName);
        workspace.put("domainCode", stringValue(payload.getOrDefault("domainCode", source.getOrDefault("domainCode", "custom"))));
        workspace.put("status", "草稿业务域");
        workspace.put("description", stringValue(payload.getOrDefault("description", source.getOrDefault("description", ""))));
        workspace.put("templateRole", "custom_workspace");
        workspace.put("runtimeStatus", "draft_model");
        workspace.put("canOpen", true);
        workspace.put("editable", true);
        workspace.put("current", false);
        workspace.put("version", "draft");
        workspace.put("domain", displayName);
        workspace.put("backingResources", Map.of());
        workspace.put("capabilities", Map.of(
                "sourceInput", false,
                "structuredRuleCondition", true,
                "modelConfig", true,
                "frontendRuleConfig", true,
                "objectMaterialization", false,
                "ruleFindings", false,
                "semanticGraph", false));
        workspace.put("createdAt", now());
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);

        Map<String, Object> state = readState();
        List<Map<String, Object>> custom = customList(state);
        custom.add(workspace);
        state.put("workspaces", custom);
        writeState(state);
        return workspace;
    }

    public synchronized Map<String, Object> updateWorkspace(String workspaceId, Map<String, Object> payload) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        copyString(payload, workspace, "displayName");
        copyString(payload, workspace, "description");
        copyString(payload, workspace, "domainCode");
        workspace.put("domain", workspace.getOrDefault("displayName", workspaceId));
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    public synchronized Map<String, Object> deleteWorkspace(String workspaceId, String confirmation) {
        String id = stringValue(workspaceId);
        if (id.isBlank()) {
            throw new IllegalArgumentException("业务域 ID 不能为空。");
        }
        if (!id.equals(stringValue(confirmation))) {
            throw new IllegalArgumentException("删除确认不匹配。请确认输入业务域 ID: " + id);
        }
        if (id.equals(activeWorkspaceId())) {
            throw new IllegalArgumentException("当前运行业务域不能删除，请先发布或切换到其他业务域。");
        }

        Map<String, Object> state = readState();
        List<Map<String, Object>> custom = customList(state);
        Map<String, Object> target = custom.stream()
                .filter(workspace -> id.equals(workspace.get("id")))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("业务域不存在或不是可删除草稿: " + id));

        if (!"custom_workspace".equals(target.get("templateRole"))) {
            throw new IllegalArgumentException("只能删除用户创建的草稿业务域。");
        }
        if (!"draft_model".equals(target.get("runtimeStatus"))) {
            throw new IllegalArgumentException("只能删除尚未发布的草稿业务域。");
        }

        custom.removeIf(workspace -> id.equals(workspace.get("id")));
        state.put("workspaces", custom);
        writeState(state);
        return Map.of(
                "deleted", true,
                "workspaceId", id,
                "activeWorkspaceId", activeWorkspaceId());
    }

    public synchronized Map<String, Object> upsertObject(String workspaceId, String objectId, Map<String, Object> payload) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        String id = normalizeObjectId(objectId == null || objectId.isBlank() ? stringValue(payload.get("id")) : objectId);
        if (id.isBlank()) {
            throw new IllegalArgumentException("对象类型 ID 不能为空。");
        }
        Map<String, Object> object = objectBlueprint(
                id,
                stringValue(payload.getOrDefault("displayName", id)),
                stringValue(payload.getOrDefault("source", "")),
                stringList(payload.get("properties")),
                stringList(payload.get("relations")));
        object.put("primaryKey", stringValue(payload.getOrDefault("primaryKey", "")));
        object.put("status", "draft");

        List<Map<String, Object>> objects = objectList(workspace);
        boolean replaced = false;
        for (int i = 0; i < objects.size(); i++) {
            if (id.equals(objects.get(i).get("id"))) {
                objects.set(i, object);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            objects.add(object);
        }
        workspace.put("modelObjects", objects);
        workspace.put("objectTypes", objects.stream().map(row -> String.valueOf(row.get("id"))).toList());
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    public synchronized Map<String, Object> deleteObject(String workspaceId, String objectId) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        String id = normalizeObjectId(objectId);
        if (id.isBlank()) {
            throw new IllegalArgumentException("对象类型 ID 不能为空。");
        }
        List<Map<String, Object>> objects = objectList(workspace);
        boolean removed = objects.removeIf(object -> id.equals(object.get("id")));
        if (!removed) {
            throw new IllegalArgumentException("对象类型不存在: " + id);
        }
        for (Map<String, Object> object : objects) {
            List<String> relations = stringList(object.get("relations")).stream()
                    .filter(relation -> !id.equals(relationTargetType(relation)))
                    .toList();
            object.put("relations", relations);
        }
        workspace.put("modelObjects", objects);
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    public synchronized Map<String, Object> resetDraft(String workspaceId) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        workspace.put("modelObjects", List.of());
        workspace.put("objectTypes", List.of());
        workspace.put("valueSets", List.of());
        workspace.put("ruleBlueprints", List.of());
        workspace.put("datasets", List.of());
        workspace.put("runtimeStatus", "draft_model");
        workspace.put("status", "草稿业务域");
        workspace.put("version", "draft");
        workspace.put("backingResources", Map.of());
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    public synchronized Map<String, Object> upsertDataset(String workspaceId, Map<String, Object> payload) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        String datasetId = normalizeId(stringValue(payload.getOrDefault("id", payload.getOrDefault("name", ""))));
        if (datasetId.isBlank()) {
            datasetId = "dataset_" + System.currentTimeMillis();
        }
        String sampleText = stringValue(payload.get("sampleText"));
        List<Map<String, Object>> fields = inferFields(sampleText);
        if (payload.get("fields") instanceof List<?> list && !list.isEmpty()) {
            fields = fieldRows(list);
        }

        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("id", datasetId);
        dataset.put("name", stringValue(payload.getOrDefault("name", datasetId)));
        dataset.put("sourceType", stringValue(payload.getOrDefault("sourceType", "sample")));
        dataset.put("status", "draft");
        dataset.put("sampleText", sampleText);
        dataset.put("fields", fields);
        dataset.put("fieldCount", fields.size());
        dataset.put("updatedAt", now());

        List<Map<String, Object>> datasets = datasetList(workspace);
        boolean replaced = false;
        for (int i = 0; i < datasets.size(); i++) {
            if (datasetId.equals(datasets.get(i).get("id"))) {
                datasets.set(i, dataset);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            datasets.add(dataset);
        }
        workspace.put("datasets", datasets);
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    public synchronized Map<String, Object> deleteValueSet(String workspaceId, String valueSetId) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        String id = normalizeId(valueSetId);
        if (id.isBlank()) {
            throw new IllegalArgumentException("业务字典 ID 不能为空。");
        }
        List<Map<String, Object>> valueSets = valueSetList(workspace);
        boolean removed = valueSets.removeIf(valueSet -> id.equals(valueSet.get("id")));
        if (!removed) {
            throw new IllegalArgumentException("业务字典不存在: " + id);
        }
        workspace.put("valueSets", valueSets);
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    public synchronized Map<String, Object> upsertValueSet(String workspaceId, String valueSetId, Map<String, Object> payload) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        String id = normalizeId(valueSetId == null || valueSetId.isBlank()
                ? stringValue(payload.getOrDefault("id", payload.getOrDefault("name", "")))
                : valueSetId);
        if (id.isBlank()) {
            id = "valueset_" + System.currentTimeMillis();
        }

        Map<String, Object> valueSet = new LinkedHashMap<>();
        valueSet.put("id", id);
        valueSet.put("name", stringValue(payload.getOrDefault("name", id)));
        valueSet.put("values", valueMap(payload.get("values")));
        valueSet.put("status", stringValue(payload.getOrDefault("status", "draft")));
        valueSet.put("updatedAt", now());

        List<Map<String, Object>> valueSets = valueSetList(workspace);
        boolean replaced = false;
        for (int i = 0; i < valueSets.size(); i++) {
            if (id.equals(valueSets.get(i).get("id"))) {
                valueSets.set(i, valueSet);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            valueSets.add(valueSet);
        }
        workspace.put("valueSets", valueSets);
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    public synchronized Map<String, Object> deleteRule(String workspaceId, String ruleCode) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        String code = normalizeRuleCode(ruleCode);
        if (code.isBlank()) {
            throw new IllegalArgumentException("规则 code 不能为空。");
        }
        List<Map<String, Object>> rules = ruleList(workspace);
        boolean removed = rules.removeIf(rule -> code.equals(rule.get("code")));
        if (!removed) {
            throw new IllegalArgumentException("业务规则不存在: " + code);
        }
        workspace.put("ruleBlueprints", rules);
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    public synchronized Map<String, Object> createObjectFromTable(String workspaceId, Map<String, Object> payload) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        String dataSourceId = stringValue(payload.get("dataSourceId"));
        String table = stringValue(payload.get("table"));
        if (table.isBlank()) {
            throw new IllegalArgumentException("源表名不能为空。");
        }
        Map<String, Object> schema = dataSourceService.tableSchema(dataSourceId, table);
        List<Map<String, Object>> columns = listOfMaps(schema.get("columns"));
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("源表没有可用字段: " + table);
        }

        List<String> requestedColumns = stringList(payload.get("columns"));
        List<Map<String, Object>> selectedColumns = requestedColumns.isEmpty()
                ? columns
                : columns.stream()
                        .filter(column -> requestedColumns.stream().anyMatch(name -> name.equalsIgnoreCase(stringValue(column.get("name")))))
                        .toList();
        if (selectedColumns.isEmpty()) {
            throw new IllegalArgumentException("没有匹配到可生成的字段。");
        }

        String objectId = normalizeObjectId(firstNonBlank(stringValue(payload.get("objectId")), objectTypeFromTable(table)));
        if (objectId.isBlank()) {
            throw new IllegalArgumentException("无法从源表生成对象类型 ID。");
        }
        String displayName = firstNonBlank(stringValue(payload.get("displayName")), objectId);
        String requestedPrimaryKey = stringValue(payload.get("primaryKey"));
        String primaryKey = requestedPrimaryKey.isBlank() ? primaryKey(columns) : requestedPrimaryKey;
        if (!primaryKey.isBlank() && columns.stream().noneMatch(column -> primaryKey.equalsIgnoreCase(stringValue(column.get("name"))))) {
            throw new IllegalArgumentException("主键字段不存在: " + primaryKey);
        }

        List<String> properties = selectedColumns.stream()
                .map(column -> propertyMappingLine(column))
                .toList();
        Map<String, Object> object = objectBlueprint(objectId, displayName, table, properties, List.of());
        object.put("primaryKey", primaryKey);
        object.put("status", "draft");
        object.put("generatedFrom", Map.of(
                "dataSourceId", dataSourceId,
                "table", table,
                "generatedAt", now()));

        List<Map<String, Object>> objects = objectList(workspace);
        objects.removeIf(row -> objectId.equals(row.get("id")));
        objects.add(object);
        workspace.put("modelObjects", objects);
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    public Map<String, Object> suggestOntology(String workspaceId, Map<String, Object> payload) {
        Map<String, Object> workspace = workspace(workspaceId);
        String dataSourceId = stringValue(payload.get("dataSourceId"));
        List<String> requestedTables = stringList(payload.get("tables"));
        List<Map<String, Object>> sourceTables = listOfMaps(dataSourceService.tables(dataSourceId).get("tables"));
        if (!requestedTables.isEmpty()) {
            sourceTables = sourceTables.stream()
                    .filter(table -> requestedTables.stream().anyMatch(name -> name.equalsIgnoreCase(stringValue(table.get("name")))))
                    .toList();
        }
        if (sourceTables.isEmpty()) {
            throw new IllegalArgumentException("没有可用于生成对象候选的源表。");
        }

        Map<String, Map<String, Object>> candidateByTable = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> columnsByTable = new LinkedHashMap<>();
        List<Map<String, Object>> existingObjects = objectList(workspace);
        for (Map<String, Object> tableRow : sourceTables) {
            String table = stringValue(tableRow.get("name"));
            Map<String, Object> schema = dataSourceService.tableSchema(dataSourceId, table);
            List<Map<String, Object>> columns = listOfMaps(schema.get("columns"));
            if (columns.isEmpty()) {
                continue;
            }
            String objectId = normalizeObjectId(objectTypeFromTable(table));
            String primaryKey = primaryKey(columns);
            List<String> properties = columns.stream()
                    .map(column -> propertyMappingLine(column))
                    .toList();
            boolean existing = existingObjects.stream().anyMatch(object -> objectId.equals(object.get("id")));

            Map<String, Object> candidate = new LinkedHashMap<>();
            candidate.put("objectId", objectId);
            candidate.put("displayName", objectId);
            candidate.put("sourceTable", table);
            candidate.put("primaryKey", primaryKey);
            candidate.put("properties", properties);
            candidate.put("relations", new ArrayList<String>());
            candidate.put("propertyCount", properties.size());
            candidate.put("status", existing ? "replace_existing" : "new");
            candidate.put("confidence", 0.86);
            candidate.put("method", "schema_rule");
            candidate.put("evidence", "表名生成对象，字段名和数据库类型生成数据属性。");
            candidateByTable.put(table, candidate);
            columnsByTable.put(table, columns);
        }

        List<Map<String, Object>> relationCandidates = new ArrayList<>();
        Map<String, Boolean> relationIndex = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        try {
            for (Map<String, Object> foreignKey : listOfMaps(dataSourceService.foreignKeys(dataSourceId).get("foreignKeys"))) {
                addRelationCandidate(
                        candidateByTable,
                        relationCandidates,
                        relationIndex,
                        stringValue(foreignKey.get("sourceTable")),
                        stringValue(foreignKey.get("sourceColumn")),
                        stringValue(foreignKey.get("targetTable")),
                        stringValue(foreignKey.get("targetColumn")),
                        "foreign_key",
                        0.98,
                        "数据库外键 " + stringValue(foreignKey.get("constraintName")));
            }
        } catch (Exception exc) {
            warnings.add("读取数据库外键失败，仅使用字段命名规则识别关系: " + exc.getMessage());
        }

        for (var sourceEntry : candidateByTable.entrySet()) {
            String sourceTable = sourceEntry.getKey();
            String sourcePrimaryKey = stringValue(sourceEntry.getValue().get("primaryKey"));
            for (Map<String, Object> column : columnsByTable.getOrDefault(sourceTable, List.of())) {
                String columnName = stringValue(column.get("name"));
                String lowerColumn = columnName.toLowerCase(Locale.ROOT);
                if (!lowerColumn.endsWith("_id") || lowerColumn.equalsIgnoreCase(sourcePrimaryKey)) {
                    continue;
                }
                String prefix = lowerColumn.substring(0, lowerColumn.length() - 3);
                for (var targetEntry : candidateByTable.entrySet()) {
                    String targetTable = targetEntry.getKey();
                    if (sourceTable.equals(targetTable)) {
                        continue;
                    }
                    String targetObject = stringValue(targetEntry.getValue().get("objectId"));
                    String targetPk = stringValue(targetEntry.getValue().get("primaryKey")).toLowerCase(Locale.ROOT);
                    boolean primaryKeyMatch = lowerColumn.equals(targetPk);
                    boolean nameMatch = normalizeId(prefix).equals(normalizeId(targetObject))
                            || normalizeId(prefix).equals(normalizeId(objectTypeFromTable(targetTable)));
                    if (primaryKeyMatch || nameMatch) {
                        addRelationCandidate(
                                candidateByTable,
                                relationCandidates,
                                relationIndex,
                                sourceTable,
                                columnName,
                                targetTable,
                                stringValue(targetEntry.getValue().get("primaryKey")),
                                primaryKeyMatch ? "foreign_key_name" : "field_name_match",
                                primaryKeyMatch ? 0.84 : 0.72,
                                primaryKeyMatch
                                        ? "字段名与目标表主键一致。"
                                        : "字段前缀与目标对象/表名一致。");
                        break;
                    }
                }
            }
        }

        List<Map<String, Object>> objectCandidates = new ArrayList<>(candidateByTable.values());
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("objectCandidates", objectCandidates.size());
        summary.put("relationCandidates", relationCandidates.size());
        summary.put("propertyCandidates", objectCandidates.stream().mapToInt(row -> intValue(row.get("propertyCount"))).sum());
        summary.put("llmUsed", false);
        summary.put("method", "数据库元信息 + 命名规则 + 外键/字段名关系识别");

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("workspaceId", workspace.get("id"));
        response.put("dataSourceId", dataSourceId);
        response.put("generatedAt", now());
        response.put("objectCandidates", objectCandidates);
        response.put("relationCandidates", relationCandidates);
        response.put("summary", summary);
        response.put("warnings", warnings);
        response.put("recognitionNotes", List.of(
                "当前版本未调用 LLM；结果来自数据库元信息、字段命名、外键和简单统计规则。",
                "LLM 后续只应生成候选建议，不能绕过人工确认直接落库。",
                "点击应用后才会写入对象模型，随后业务关系网络从 relations 自动生成。"));
        return response;
    }

    public synchronized Map<String, Object> applyOntologySuggestions(String workspaceId, Map<String, Object> payload) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        List<Map<String, Object>> candidates = listOfMaps(payload.get("objects"));
        if (candidates.isEmpty()) {
            throw new IllegalArgumentException("没有可应用的对象候选。");
        }
        String dataSourceId = stringValue(payload.get("dataSourceId"));
        List<Map<String, Object>> objects = objectList(workspace);
        for (Map<String, Object> candidate : candidates) {
            String id = normalizeObjectId(firstNonBlank(stringValue(candidate.get("id")), stringValue(candidate.get("objectId"))));
            if (id.isBlank()) {
                continue;
            }
            Map<String, Object> object = objectBlueprint(
                    id,
                    firstNonBlank(stringValue(candidate.get("displayName")), id),
                    stringValue(candidate.get("sourceTable")),
                    stringList(candidate.get("properties")),
                    stringList(candidate.get("relations")));
            object.put("primaryKey", stringValue(candidate.getOrDefault("primaryKey", "")));
            object.put("status", "draft");
            object.put("generatedFrom", Map.of(
                    "dataSourceId", dataSourceId,
                    "table", stringValue(candidate.get("sourceTable")),
                    "method", "ontology_suggestion_review",
                    "reviewedAt", now()));
            objects.removeIf(row -> id.equals(row.get("id")));
            objects.add(object);
        }
        workspace.put("modelObjects", objects);
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    public synchronized Map<String, Object> upsertRule(String workspaceId, String ruleCode, Map<String, Object> payload) {
        Map<String, Object> state = readState();
        Map<String, Object> workspace = mutableWorkspace(state, workspaceId);
        String code = normalizeRuleCode(ruleCode == null || ruleCode.isBlank()
                ? stringValue(payload.get("code"))
                : ruleCode);
        if (code.isBlank()) {
            code = nextRuleCode(workspace);
        }

        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("code", code);
        rule.put("name", stringValue(payload.getOrDefault("name", code)));
        rule.put("domain", stringValue(payload.getOrDefault("domain", workspace.getOrDefault("domainCode", "custom"))));
        rule.put("targetType", stringValue(payload.getOrDefault("targetType", "")));
        rule.put("severity", stringValue(payload.getOrDefault("severity", "warning")));
        rule.put("status", stringValue(payload.getOrDefault("status", "Draft")));
        rule.put("version", stringValue(payload.getOrDefault("version", "draft")));
        rule.put("condition", stringValue(payload.getOrDefault("condition", "")));
        rule.put("conditionModel", payload.getOrDefault("conditionModel", Map.of("all", List.of())));
        rule.put("evidenceFields", stringList(payload.get("evidenceFields")));
        rule.put("recommendation", stringValue(payload.getOrDefault("recommendation", "")));
        rule.put("updatedAt", now());

        List<Map<String, Object>> rules = ruleList(workspace);
        boolean replaced = false;
        for (int i = 0; i < rules.size(); i++) {
            if (code.equals(rules.get(i).get("code"))) {
                rules.set(i, rule);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            rules.add(rule);
        }
        workspace.put("ruleBlueprints", rules);
        workspace.put("updatedAt", now());
        refreshWorkspaceCounts(workspace);
        writeState(state);
        return workspace;
    }

    private List<Map<String, Object>> workspaces() {
        String activeWorkspaceId = activeWorkspaceId();
        List<Map<String, Object>> result = new ArrayList<>();
        result.add(runtimeWorkspace(activeWorkspaceId));
        result.addAll(customWorkspaces(activeWorkspaceId));
        result.addAll(templateWorkspaces());
        return result;
    }

    private List<Map<String, Object>> templateWorkspaces() {
        return List.of();
    }

    private Map<String, Object> runtimeWorkspace(String activeWorkspaceId) {
        Map<String, Object> ontology = adminConfigService.ontologyConfig();
        Map<String, Object> decisionModels = adminConfigService.decisionModels();
        Map<String, Object> objects = mapValue(ontology.get("objects"));
        List<Object> rules = listValue(decisionModels.get("rules"));

        Map<String, Object> workspace = baseWorkspace(
                ACTIVE_WORKSPACE_ID,
                "CIM合同与业务知识融合",
                "cim_knowledge",
                "已发布运行域",
                "当前运行中的合同业务知识域，用对象模型贯通合同档案、项目交付、付款回款、验收、售后与风险治理。");
        workspace.put("templateRole", "default_runtime_template");
        workspace.put("runtimeStatus", ACTIVE_WORKSPACE_ID.equals(activeWorkspaceId) ? "published_current" : "published_available");
        workspace.put("canOpen", true);
        workspace.put("editable", true);
        workspace.put("current", ACTIVE_WORKSPACE_ID.equals(activeWorkspaceId));
        workspace.put("version", ontology.getOrDefault("version", "-"));
        workspace.put("domain", ontology.getOrDefault("domain", "CIM合同与业务知识融合"));
        workspace.put("objectTypes", new ArrayList<>(objects.keySet()));
        workspace.put("modelObjects", runtimeModelObjects(objects));
        workspace.put("objectTypeCount", objects.size());
        workspace.put("ruleBlueprints", runtimeRuleBlueprints(rules));
        workspace.put("ruleCount", rules.size());
        workspace.put("valueSets", runtimeValueSets(mapValue(ontology.get("enums"))));
        workspace.put("valueSetCount", mapValue(ontology.get("enums")).size());
        workspace.put("backingResources", Map.of(
                "objectModel", "config/ontology_mapping.yaml",
                "ruleModels", "config/decision_models.yaml",
                "objectCurrent", "foundry_v2.objects",
                "ruleFindings", "foundry_v2.rule_findings",
                "semanticGraph", "output/business-instances.ttl"));
        workspace.put("capabilities", Map.of(
                "sourceInput", true,
                "modelConfig", true,
                "frontendRuleConfig", true,
                "structuredRuleCondition", true,
                "objectMaterialization", true,
                "ruleFindings", true,
                "semanticGraph", true));
        workspace.put("nextStep", "继续围绕当前对象模型扩展合同事实、业务规则和智能查询能力。");
        return workspace;
    }

    private Map<String, Object> templateWorkspace(
            String id,
            String displayName,
            String domainCode,
            String description,
            List<String> objectTypes,
            List<String> ruleExamples) {
        Map<String, Object> workspace = baseWorkspace(id, displayName, domainCode, "模板待启用", description);
        workspace.put("templateRole", "business_template");
        workspace.put("runtimeStatus", "template_blueprint");
        workspace.put("canOpen", true);
        workspace.put("editable", false);
        workspace.put("current", false);
        workspace.put("version", "template-draft");
        workspace.put("domain", displayName);
        workspace.put("objectTypes", objectTypes);
        workspace.put("modelObjects", templateModelObjects(id));
        workspace.put("objectTypeCount", objectTypes.size());
        workspace.put("ruleExamples", ruleExamples);
        workspace.put("ruleBlueprints", ruleBlueprints(id, ruleExamples));
        workspace.put("ruleCount", ruleExamples.size());
        workspace.put("valueSetCount", 0);
        workspace.put("backingResources", Map.of());
        workspace.put("capabilities", Map.of(
                "sourceInput", false,
                "modelConfig", true,
                "frontendRuleConfig", true,
                "structuredRuleCondition", true,
                "objectMaterialization", false,
                "ruleFindings", false,
                "semanticGraph", false));
        workspace.put("nextStep", "复制为工作空间后配置数据源、对象模型、映射和发布运行。");
        return workspace;
    }

    private List<Map<String, Object>> runtimeModelObjects(Map<String, Object> objects) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var entry : objects.entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", entry.getKey());
            row.put("displayName", config.getOrDefault("label", entry.getKey()));
            row.put("source", config.getOrDefault("table", "-"));
            row.put("properties", new ArrayList<>(mapValue(config.get("properties")).keySet()));
            row.put("relations", new ArrayList<>(mapValue(config.get("relations")).keySet()));
            row.put("status", "published");
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> runtimeRuleBlueprints(List<Object> rules) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : rules) {
            Map<String, Object> rule = mapValue(item);
            if (!rule.isEmpty()) {
                rows.add(rule);
            }
        }
        return rows;
    }

    private List<Map<String, Object>> runtimeValueSets(Map<String, Object> enums) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var entry : enums.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", normalizeId(entry.getKey()));
            row.put("name", entry.getKey());
            row.put("values", mapValue(entry.getValue()));
            row.put("status", "published");
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> templateModelObjects(String workspaceId) {
        return switch (workspaceId) {
            case "finance_voucher" -> List.of(
                    objectBlueprint("FinanceVoucher", "会计凭证", "erp_vouchers",
                            List.of("voucherNo", "postingDate", "amount", "currency", "accountSubject", "costCenter", "status"),
                            List.of("invoice", "payment", "approval", "costCenter")),
                    objectBlueprint("AccountSubject", "会计科目", "erp_accounts",
                            List.of("subjectCode", "subjectName", "subjectType", "enabled"),
                            List.of("parentSubject")),
                    objectBlueprint("CostCenter", "成本中心", "erp_cost_centers",
                            List.of("costCenterCode", "costCenterName", "department", "owner"),
                            List.of()),
                    objectBlueprint("Invoice", "发票", "erp_invoices",
                            List.of("invoiceNo", "vendor", "amount", "taxAmount", "issueDate", "status"),
                            List.of("supplier", "voucher")),
                    objectBlueprint("Payment", "付款单", "erp_payments",
                            List.of("paymentNo", "amount", "paidAt", "paymentMethod", "status"),
                            List.of("invoice", "voucher")),
                    objectBlueprint("Approval", "审批单", "workflow_approvals",
                            List.of("approvalNo", "approver", "result", "approvedAt"),
                            List.of("voucher")));
            case "mes_work_order" -> List.of(
                    objectBlueprint("WorkOrder", "生产工单", "mes_work_orders",
                            List.of("workOrderNo", "productCode", "plannedQty", "actualQty", "status", "plannedStart", "plannedEnd"),
                            List.of("equipment", "batch", "operations", "defects")),
                    objectBlueprint("Operation", "工序", "mes_operations",
                            List.of("operationCode", "operationName", "sequence", "status", "operator"),
                            List.of("workOrder", "equipment")),
                    objectBlueprint("Equipment", "设备", "mes_equipment",
                            List.of("equipmentCode", "equipmentName", "line", "status", "criticality"),
                            List.of()),
                    objectBlueprint("Batch", "生产批次", "mes_batches",
                            List.of("batchNo", "productCode", "qty", "startedAt", "finishedAt"),
                            List.of("workOrder")),
                    objectBlueprint("Defect", "缺陷记录", "mes_defects",
                            List.of("defectCode", "severity", "qty", "detectedAt", "status"),
                            List.of("workOrder", "operation", "batch")),
                    objectBlueprint("Review", "复核记录", "mes_reviews",
                            List.of("reviewNo", "reviewer", "result", "reviewedAt"),
                            List.of("workOrder", "defect")));
            case "equipment_maintenance" -> List.of(
                    objectBlueprint("Equipment", "设备台账", "eam_equipment",
                            List.of("equipmentCode", "equipmentName", "location", "criticality", "status"),
                            List.of("maintenancePlans", "failures", "repairOrders")),
                    objectBlueprint("Inspection", "点检记录", "eam_inspections",
                            List.of("inspectionNo", "checkedAt", "result", "inspector"),
                            List.of("equipment")),
                    objectBlueprint("MaintenancePlan", "保养计划", "eam_maintenance_plans",
                            List.of("planNo", "cycle", "dueDate", "status"),
                            List.of("equipment")),
                    objectBlueprint("Failure", "故障记录", "eam_failures",
                            List.of("failureNo", "severity", "occurredAt", "durationHours", "rootCause"),
                            List.of("equipment", "repairOrder")),
                    objectBlueprint("SparePart", "备件", "eam_spare_parts",
                            List.of("partNo", "partName", "stockQty", "safeStock", "leadTimeDays"),
                            List.of("equipment")),
                    objectBlueprint("RepairOrder", "维修工单", "eam_repair_orders",
                            List.of("repairNo", "status", "startedAt", "finishedAt", "owner"),
                            List.of("equipment", "failure", "spareParts")));
            case "inventory_turnover" -> List.of(
                    objectBlueprint("InventoryItem", "库存项", "wms_inventory",
                            List.of("itemNo", "materialCode", "stockQty", "availableQty", "ageDays", "status"),
                            List.of("warehouse", "material", "batch")),
                    objectBlueprint("Warehouse", "仓库", "wms_warehouses",
                            List.of("warehouseCode", "warehouseName", "location", "type"),
                            List.of()),
                    objectBlueprint("Material", "物料", "wms_materials",
                            List.of("materialCode", "materialName", "category", "unit", "safeStock"),
                            List.of("primarySupplier")),
                    objectBlueprint("Inbound", "入库记录", "wms_inbounds",
                            List.of("inboundNo", "qty", "receivedAt", "sourceType"),
                            List.of("material", "warehouse", "batch")),
                    objectBlueprint("Outbound", "出库记录", "wms_outbounds",
                            List.of("outboundNo", "qty", "shippedAt", "usageType"),
                            List.of("material", "warehouse", "batch")),
                    objectBlueprint("Batch", "库存批次", "wms_batches",
                            List.of("batchNo", "producedAt", "expiresAt", "qualityStatus"),
                            List.of("material")));
            default -> List.of();
        };
    }

    private Map<String, Object> objectBlueprint(String id, String displayName, String source, List<String> properties, List<String> relations) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("displayName", displayName);
        row.put("source", source);
        row.put("properties", properties);
        row.put("relations", relations);
        row.put("status", "template");
        return row;
    }

    private List<Map<String, Object>> ruleBlueprints(String workspaceId, List<String> ruleExamples) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int index = 0; index < ruleExamples.size(); index++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", workspaceId.toUpperCase().replace("-", "_") + "_R" + String.format("%03d", index + 1));
            row.put("name", ruleExamples.get(index));
            row.put("status", "template");
            row.put("conditionModel", Map.of("all", List.of()));
            rows.add(row);
        }
        return rows;
    }

    private Map<String, Object> baseWorkspace(String id, String displayName, String domainCode, String status, String description) {
        Map<String, Object> workspace = new LinkedHashMap<>();
        workspace.put("id", id);
        workspace.put("displayName", displayName);
        workspace.put("domainCode", domainCode);
        workspace.put("status", status);
        workspace.put("description", description);
        workspace.put("layers", List.of(
                "数据源输入",
                "对象模型",
                "业务字典",
                "字段映射",
                "对象关系",
                "规则模型",
                "对象物化",
                "风险发现",
                "关系图谱"));
        return workspace;
    }

    private Map<String, Object> blankWorkspace() {
        Map<String, Object> workspace = baseWorkspace(
                "blank_workspace",
                "空白业务域",
                "custom",
                "空白模板",
                "从空白对象模型开始配置业务域。");
        workspace.put("templateRole", "blank_template");
        workspace.put("runtimeStatus", "template_blueprint");
        workspace.put("canOpen", true);
        workspace.put("editable", false);
        workspace.put("current", false);
        workspace.put("version", "template-draft");
        workspace.put("domain", "空白业务域");
        workspace.put("objectTypes", List.of());
        workspace.put("modelObjects", List.of());
        workspace.put("objectTypeCount", 0);
        workspace.put("ruleBlueprints", List.of());
        workspace.put("ruleCount", 0);
        workspace.put("valueSets", List.of());
        workspace.put("valueSetCount", 0);
        workspace.put("datasets", List.of());
        return workspace;
    }

    private Map<String, Object> runtimeContract() {
        Map<String, Object> contract = new LinkedHashMap<>();
        contract.put("workspaceId", "所有对象、规则、发布和图谱结果都必须绑定业务域。");
        contract.put("publishVersionId", "发布后生成当前业务对象层和关系图谱。");
        contract.put("sourceReadRunId", "记录本次只读源数据输入，当前不承诺不可变历史快照。");
        contract.put("ruleCondition", "规则配置支持文本条件和结构化 conditionModel，结构化条件可被通用规则执行器解释。");
        return contract;
    }

    private void ensureWorkspaceAvailable(String id) {
        boolean exists = workspaces().stream().anyMatch(workspace -> id.equals(workspace.get("id")));
        if (exists) {
            throw new IllegalArgumentException("业务域 ID 已存在: " + id);
        }
    }

    private Map<String, Object> readState() {
        if (!Files.exists(workspaceStatePath)) {
            return new LinkedHashMap<>(Map.of("workspaces", new ArrayList<>()));
        }
        try {
            return objectMapper.readValue(Files.readString(workspaceStatePath, StandardCharsets.UTF_8),
                    new TypeReference<Map<String, Object>>() {
                    });
        } catch (Exception exc) {
            throw new IllegalStateException("读取业务域状态失败: " + exc.getMessage(), exc);
        }
    }

    private void writeState(Map<String, Object> state) {
        try {
            Files.createDirectories(workspaceStatePath.getParent());
            Files.writeString(workspaceStatePath, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(state), StandardCharsets.UTF_8);
        } catch (Exception exc) {
            throw new IllegalStateException("写入业务域状态失败: " + exc.getMessage(), exc);
        }
    }

    private String activeWorkspaceId() {
        String id = stringValue(readState().getOrDefault("activeWorkspaceId", ACTIVE_WORKSPACE_ID));
        return id.isBlank() ? ACTIVE_WORKSPACE_ID : id;
    }

    private List<Map<String, Object>> customWorkspaces(String activeWorkspaceId) {
        List<Map<String, Object>> rows = customList(readState());
        for (Map<String, Object> workspace : rows) {
            boolean current = activeWorkspaceId.equals(workspace.get("id"));
            workspace.put("current", current);
            if (current && "custom_workspace".equals(workspace.get("templateRole"))) {
                workspace.put("runtimeStatus", "published_current");
                workspace.put("status", "已发布运行域");
                workspace.put("canOpen", true);
            } else if ("published_current".equals(workspace.get("runtimeStatus"))) {
                workspace.put("runtimeStatus", "published_available");
            }
        }
        return rows;
    }

    private List<Map<String, Object>> customList(Map<String, Object> state) {
        List<Map<String, Object>> result = new ArrayList<>();
        Object raw = state.get("workspaces");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> workspace = new LinkedHashMap<>();
                    for (var entry : map.entrySet()) {
                        workspace.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                    refreshWorkspaceCounts(workspace);
                    result.add(workspace);
                }
            }
        }
        return result;
    }

    private Map<String, Object> mutableWorkspace(Map<String, Object> state, String workspaceId) {
        List<Map<String, Object>> custom = customList(state);
        for (Map<String, Object> workspace : custom) {
            if (workspaceId.equals(workspace.get("id"))) {
                state.put("workspaces", custom);
                return workspace;
            }
        }
        throw new IllegalArgumentException("只有复制/新建的草稿业务域可以直接编辑: " + workspaceId);
    }

    private List<Map<String, Object>> objectList(Map<String, Object> workspace) {
        List<Map<String, Object>> result = new ArrayList<>();
        Object raw = workspace.get("modelObjects");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (var entry : map.entrySet()) {
                        row.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                    result.add(row);
                }
            }
        }
        return result;
    }

    private List<Map<String, Object>> datasetList(Map<String, Object> workspace) {
        List<Map<String, Object>> result = new ArrayList<>();
        Object raw = workspace.get("datasets");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (var entry : map.entrySet()) {
                        row.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                    result.add(row);
                }
            }
        }
        return result;
    }

    private List<Map<String, Object>> valueSetList(Map<String, Object> workspace) {
        List<Map<String, Object>> result = new ArrayList<>();
        Object raw = workspace.get("valueSets");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (var entry : map.entrySet()) {
                        row.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                    result.add(row);
                }
            }
        }
        return result;
    }

    private List<Map<String, Object>> ruleList(Map<String, Object> workspace) {
        List<Map<String, Object>> result = new ArrayList<>();
        Object raw = workspace.get("ruleBlueprints");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (var entry : map.entrySet()) {
                        row.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                    result.add(row);
                }
            }
        }
        return result;
    }

    private void refreshWorkspaceCounts(Map<String, Object> workspace) {
        List<Map<String, Object>> objects = objectList(workspace);
        workspace.put("modelObjects", objects);
        workspace.put("datasets", datasetList(workspace));
        workspace.put("valueSets", valueSetList(workspace));
        workspace.put("objectTypes", objects.stream().map(row -> String.valueOf(row.get("id"))).toList());
        workspace.put("objectTypeCount", objects.size());
        workspace.put("ruleBlueprints", ruleList(workspace));
        workspace.put("ruleCount", ruleList(workspace).size());
        workspace.put("valueSetCount", valueSetList(workspace).size());
    }

    private Map<String, Object> backingResources(Map<String, Object> run) {
        Map<String, Object> resources = new LinkedHashMap<>();
        Map<String, Object> artifacts = mapValue(run.get("artifacts"));
        Map<String, Object> mongoCollections = mapValue(run.get("mongoCollections"));
        resources.put("publishRun", run.getOrDefault("runId", ""));
        resources.put("runDir", run.getOrDefault("runDir", ""));
        resources.put("objectModel", artifacts.getOrDefault("ontology_mapping.yaml", ""));
        resources.put("ruleModels", artifacts.getOrDefault("decision_models.yaml", ""));
        resources.put("ontology", artifacts.getOrDefault("ontology.owl", ""));
        resources.put("semanticGraph", artifacts.getOrDefault("business-instances.ttl", ""));
        resources.put("rdfValidationReport", artifacts.getOrDefault("rdf_validation_report.md", ""));
        resources.put("mongoCollections", mongoCollections);
        return resources;
    }

    private void markRowsPublished(List<Map<String, Object>> rows) {
        for (Map<String, Object> row : rows) {
            row.put("status", "published");
        }
    }

    private void markRulesPublished(List<Map<String, Object>> rules) {
        for (Map<String, Object> rule : rules) {
            String status = stringValue(rule.getOrDefault("status", "Draft"));
            if (!"Paused".equalsIgnoreCase(status) && !"template".equalsIgnoreCase(status)) {
                rule.put("status", "Published");
            }
        }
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

    private Map<String, Object> valueMap(Object value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                String key = stringValue(entry.getKey());
                String code = stringValue(entry.getValue());
                if (!key.isBlank() && !code.isBlank()) {
                    result.put(key, code);
                }
            }
        } else if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    String label = stringValue(firstMapValue(map, "label", "name", "source"));
                    String code = stringValue(firstMapValue(map, "code", "value", "standard"));
                    if (!label.isBlank() && !code.isBlank()) {
                        result.put(label, code);
                    }
                }
            }
        }
        return result;
    }

    private Object firstMapValue(Map<?, ?> map, String... keys) {
        for (String key : keys) {
            if (map.containsKey(key)) {
                return map.get(key);
            }
        }
        return "";
    }

    private int intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        return 0;
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private void copyString(Map<String, Object> source, Map<String, Object> target, String key) {
        if (source.containsKey(key)) {
            target.put(key, stringValue(source.get(key)));
        }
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

    private List<Map<String, Object>> inferFields(String sampleText) {
        if (sampleText == null || sampleText.isBlank()) {
            return List.of();
        }
        String trimmed = sampleText.trim();
        try {
            if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
                Object parsed = objectMapper.readValue(trimmed, Object.class);
                Object row = parsed instanceof List<?> list && !list.isEmpty() ? list.get(0) : parsed;
                if (row instanceof Map<?, ?> map) {
                    List<Map<String, Object>> fields = new ArrayList<>();
                    for (var entry : map.entrySet()) {
                        fields.add(fieldRow(String.valueOf(entry.getKey()), inferType(entry.getValue())));
                    }
                    return fields;
                }
            }
        } catch (Exception ignored) {
        }
        String firstLine = trimmed.lines().findFirst().orElse("");
        if (!firstLine.isBlank()) {
            return Pattern.compile(",|\\t").splitAsStream(firstLine)
                    .map(String::trim)
                    .filter(item -> !item.isBlank())
                    .map(name -> fieldRow(name, "string"))
                    .toList();
        }
        return List.of();
    }

    private List<Map<String, Object>> fieldRows(List<?> values) {
        List<Map<String, Object>> fields = new ArrayList<>();
        for (Object value : values) {
            if (value instanceof Map<?, ?> map) {
                Object name = map.containsKey("name") ? map.get("name") : "";
                Object type = map.containsKey("type") ? map.get("type") : "string";
                fields.add(fieldRow(String.valueOf(name), String.valueOf(type)));
            } else {
                fields.add(fieldRow(String.valueOf(value), "string"));
            }
        }
        return fields.stream().filter(row -> !String.valueOf(row.get("name")).isBlank()).toList();
    }

    private Map<String, Object> fieldRow(String name, String type) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("name", name);
        row.put("type", type == null || type.isBlank() ? "string" : type);
        return row;
    }

    private String inferType(Object value) {
        if (value instanceof Number) {
            return "decimal";
        }
        if (value instanceof Boolean) {
            return "boolean";
        }
        String text = value == null ? "" : String.valueOf(value);
        if (text.matches("\\d{4}-\\d{2}-\\d{2}.*")) {
            return "date";
        }
        return "string";
    }

    private String normalizeId(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_\\-]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
        return normalized;
    }

    private String normalizeObjectId(String value) {
        String raw = value == null ? "" : value.trim();
        if (raw.isBlank()) {
            return "";
        }
        String ascii = raw.replaceAll("[^A-Za-z0-9_]+", "");
        if (ascii.isBlank()) {
            return raw;
        }
        return Character.toUpperCase(ascii.charAt(0)) + ascii.substring(1);
    }

    private String normalizeRuleCode(String value) {
        String normalized = value == null ? "" : value.trim().toUpperCase(Locale.ROOT)
                .replaceAll("[^A-Z0-9_\\-]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
        return normalized;
    }

    private String relationTargetType(String relation) {
        String text = stringValue(relation);
        if (!text.contains("->")) {
            return "";
        }
        String target = text.substring(text.indexOf("->") + 2).trim();
        return normalizeObjectId(target);
    }

    private String objectTypeFromTable(String table) {
        return pascalName(stringValue(table), true);
    }

    private String pascalName(String value, boolean singularizeLastPart) {
        String[] parts = Pattern.compile("[^A-Za-z0-9]+|_").split(value);
        StringBuilder builder = new StringBuilder();
        for (int index = 0; index < parts.length; index++) {
            String part = parts[index];
            if (part.isBlank()) {
                continue;
            }
            String normalized = part.toLowerCase(Locale.ROOT);
            if (singularizeLastPart && index == parts.length - 1 && normalized.length() > 3 && normalized.endsWith("s") && !normalized.endsWith("ss")) {
                normalized = normalized.substring(0, normalized.length() - 1);
            }
            builder.append(Character.toUpperCase(normalized.charAt(0))).append(normalized.substring(1));
        }
        return builder.toString();
    }

    private String propertyMappingLine(Map<String, Object> column) {
        String columnName = stringValue(column.get("name"));
        String propertyName = propertyNameFromColumn(columnName);
        return propertyName + "=" + rdfPropertyName(propertyName) + ":" + columnName + ":" + propertyType(column);
    }

    private String propertyNameFromColumn(String columnName) {
        String objectType = pascalName(stringValue(columnName), false);
        if (objectType.isBlank()) {
            return "";
        }
        return Character.toLowerCase(objectType.charAt(0)) + objectType.substring(1);
    }

    @SuppressWarnings("unchecked")
    private void addRelationCandidate(
            Map<String, Map<String, Object>> candidateByTable,
            List<Map<String, Object>> relationCandidates,
            Map<String, Boolean> relationIndex,
            String sourceTable,
            String sourceColumn,
            String targetTable,
            String targetColumn,
            String method,
            double confidence,
            String evidence) {
        Map<String, Object> source = candidateByTable.get(sourceTable);
        Map<String, Object> target = candidateByTable.get(targetTable);
        if (source == null || target == null || sourceColumn.isBlank()) {
            return;
        }
        String sourceObject = stringValue(source.get("objectId"));
        String targetObject = stringValue(target.get("objectId"));
        String relationName = relationNameFromColumn(sourceColumn, targetObject);
        String raw = relationName + "=" + rdfPropertyName(relationName) + ":" + sourceColumn + "->" + targetObject;
        String key = sourceObject + "|" + sourceColumn + "|" + targetObject;
        if (relationIndex.containsKey(key)) {
            return;
        }
        relationIndex.put(key, true);
        List<String> relations = (List<String>) source.get("relations");
        relations.add(raw);

        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("relationId", key);
        candidate.put("sourceObject", sourceObject);
        candidate.put("sourceTable", sourceTable);
        candidate.put("sourceColumn", sourceColumn);
        candidate.put("relationName", relationName);
        candidate.put("rdfProperty", rdfPropertyName(relationName));
        candidate.put("targetObject", targetObject);
        candidate.put("targetTable", targetTable);
        candidate.put("targetColumn", targetColumn);
        candidate.put("raw", raw);
        candidate.put("method", method);
        candidate.put("confidence", confidence);
        candidate.put("evidence", evidence);
        relationCandidates.add(candidate);
    }

    private String relationNameFromColumn(String sourceColumn, String targetObject) {
        String name = stringValue(sourceColumn);
        if (name.toLowerCase(Locale.ROOT).endsWith("_id") && name.length() > 3) {
            name = name.substring(0, name.length() - 3);
        }
        String relationName = propertyNameFromColumn(name);
        if (!relationName.isBlank()) {
            return relationName;
        }
        String fallback = normalizeObjectId(targetObject);
        if (fallback.isBlank()) {
            return "relatedObject";
        }
        return Character.toLowerCase(fallback.charAt(0)) + fallback.substring(1);
    }

    private String rdfPropertyName(String name) {
        String normalized = normalizeObjectId(name);
        return normalized.isBlank() ? "" : "has" + normalized;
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

    private List<Map<String, Object>> listOfMaps(Object value) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (var entry : map.entrySet()) {
                        row.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                    result.add(row);
                }
            }
        }
        return result;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private String nextRuleCode(Map<String, Object> workspace) {
        String prefix = normalizeRuleCode(String.valueOf(workspace.getOrDefault("id", "CUSTOM")));
        int next = ruleList(workspace).stream()
                .map(row -> String.valueOf(row.get("code")))
                .map(code -> Pattern.compile(".*_R(\\d+)$").matcher(code))
                .filter(java.util.regex.Matcher::matches)
                .mapToInt(match -> Integer.parseInt(match.group(1)))
                .max()
                .orElse(0) + 1;
        return prefix + "_R" + String.format("%03d", next);
    }

    private String now() {
        return OffsetDateTime.now().toString();
    }

    @SuppressWarnings("unchecked")
    private List<Object> listValue(Object value) {
        if (value instanceof List<?> list) {
            return (List<Object>) list;
        }
        return List.of();
    }
}
