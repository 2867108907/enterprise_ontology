package com.keyang.ontology.service;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.keyang.ontology.dto.OntologySchemaResponse;
import org.eclipse.rdf4j.query.QueryLanguage;
import org.eclipse.rdf4j.repository.Repository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.Yaml;

@Service
public class BusinessGraphService {
    private final Repository repository;
    private final WorkspaceService workspaceService;
    private final OntologySchemaService ontologySchemaService;
    private final SemanticGraphService semanticGraphService;
    private final String namespace;
    private final Yaml yaml = new Yaml();

    public BusinessGraphService(
            Repository repository,
            WorkspaceService workspaceService,
            OntologySchemaService ontologySchemaService,
            SemanticGraphService semanticGraphService,
            @Value("${semantic.namespace}") String namespace) {
        this.repository = repository;
        this.workspaceService = workspaceService;
        this.ontologySchemaService = ontologySchemaService;
        this.semanticGraphService = semanticGraphService;
        this.namespace = namespace;
    }

    public Map<String, Object> graph() {
        Map<String, Object> workspace = workspaceService.activeWorkspace();
        Map<String, Object> currentGraph = semanticGraphService.currentGraph();
        Map<String, Object> publishedMapping = publishedMapping(currentGraph);
        OntologySchemaResponse schema = ontologySchemaService.schema();
        Map<String, NodeDraft> nodes = new LinkedHashMap<>();
        Map<String, EdgeDraft> edges = new LinkedHashMap<>();

        boolean publishedMappingMissing = publishedMapping.isEmpty();
        if (!publishedMappingMissing) {
            ingestPublishedModel(publishedMapping, nodes, edges);
        }
        Set<String> modelNodeIds = new LinkedHashSet<>(nodes.keySet());
        Set<String> modelEdgeIds = new LinkedHashSet<>(edges.keySet());
        RuntimeOverlay runtimeOverlay = publishedMappingMissing
                ? RuntimeOverlay.empty()
                : ingestRuntime(modelNodeIds, modelEdgeIds, nodes, edges);
        ingestSchema(schema, new LinkedHashSet<>(nodes.keySet()), new LinkedHashSet<>(edges.keySet()), nodes, edges);

        List<EdgeDraft> visibleEdges = edges.values().stream()
                .map(EdgeDraft::finalizeStatus)
                .filter(edge -> nodes.containsKey(edge.source) && nodes.containsKey(edge.target))
                .sorted(Comparator.comparingInt((EdgeDraft edge) -> edgeStatusOrder(edge.status))
                        .thenComparing(edge -> edge.source)
                        .thenComparing(edge -> edge.target)
                        .thenComparing(edge -> edge.property))
                .toList();
        Set<String> connectedNodeIds = new LinkedHashSet<>();
        for (EdgeDraft edge : visibleEdges) {
            connectedNodeIds.add(edge.source);
            connectedNodeIds.add(edge.target);
        }
        List<NodeDraft> visibleNodes = nodes.values().stream()
                .map(NodeDraft::finalizeStatus)
                .filter(node -> connectedNodeIds.contains(node.id))
                .sorted(Comparator.comparingInt((NodeDraft node) -> groupOrder(node.group)).thenComparing(node -> node.id))
                .toList();
        List<Map<String, Object>> nodeRows = visibleNodes.stream()
                .map(NodeDraft::toMap)
                .toList();
        List<Map<String, Object>> edgeRows = visibleEdges.stream()
                .map(EdgeDraft::toMap)
                .toList();

        List<Map<String, Object>> diagnostics = diagnostics(nodes, edges, runtimeOverlay, connectedNodeIds, publishedMappingMissing);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("classCount", nodeRows.size());
        summary.put("relationCount", edgeRows.size());
        summary.put("runtimeClassCount", visibleNodes.stream().filter(node -> node.instanceCount > 0).count());
        summary.put("runtimeRelationCount", visibleEdges.stream().filter(edge -> edge.runtimeCount > 0).count());
        summary.put("modelClassCount", nodes.values().stream().filter(node -> node.configured).count());
        summary.put("modelRelationCount", edges.values().stream().filter(edge -> edge.configured).count());
        summary.put("isolatedModelClassCount", nodes.values().stream().filter(node -> node.configured && !connectedNodeIds.contains(node.id)).count());
        summary.put("attentionCount", diagnostics.size());
        summary.put("issueCount", diagnostics.stream().filter(row -> !"info".equals(row.get("severity"))).count());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("workspaceId", workspace.getOrDefault("id", ""));
        response.put("workspaceName", workspace.getOrDefault("displayName", ""));
        response.put("runId", currentGraph.getOrDefault("versionId", currentGraph.getOrDefault("runId", "")));
        response.put("graphStatus", currentGraph.getOrDefault("status", ""));
        response.put("generatedAt", OffsetDateTime.now().toString());
        response.put("mode", "published_model_topology");
        response.put("modelSource", publishedMappingMissing ? "published-run-mapping-missing" : "published-run-mapping");
        response.put("summary", summary);
        response.put("groups", groupsFor(nodeRows));
        response.put("nodes", nodeRows);
        response.put("edges", edgeRows);
        response.put("diagnostics", diagnostics);
        response.put("warnings", diagnostics.stream().filter(row -> !"info".equals(row.get("severity"))).toList());
        response.put("graph", currentGraph);
        return response;
    }

    private void ingestPublishedModel(Map<String, Object> mapping, Map<String, NodeDraft> nodes, Map<String, EdgeDraft> edges) {
        for (var entry : mapValue(mapping.get("objects")).entrySet()) {
            String id = stringValue(entry.getKey());
            Map<String, Object> object = mapValue(entry.getValue());
            if (id.isBlank()) {
                continue;
            }
            NodeDraft node = nodes.computeIfAbsent(id, NodeDraft::new);
            node.configured = true;
            node.label = firstNonBlank(stringValue(object.get("label")), node.label, id);
            node.sourceTable = stringValue(object.get("table"));
            node.sources.add("published-model");

            for (var relationEntry : mapValue(object.get("relations")).entrySet()) {
                Map<String, Object> relation = mapValue(relationEntry.getValue());
                String target = stringValue(relation.get("target_type"));
                String property = firstNonBlank(stringValue(relation.get("rdf_property")), "has" + pascalName(stringValue(relationEntry.getKey())));
                if (target.isBlank() || property.isBlank()) {
                    continue;
                }
                nodes.computeIfAbsent(target, NodeDraft::new).sources.add("published-model");
                nodes.get(target).configured = true;
                EdgeDraft edge = edges.computeIfAbsent(edgeId(id, property, target), ignored -> new EdgeDraft(id, property, target));
                edge.configured = true;
                edge.sourceColumn = stringValue(relation.get("column"));
                edge.relationName = stringValue(relationEntry.getKey());
                edge.sources.add("published-model");
            }
        }
    }

    private void ingestSchema(OntologySchemaResponse schema, Set<String> modelNodeIds, Set<String> modelEdgeIds, Map<String, NodeDraft> nodes, Map<String, EdgeDraft> edges) {
        for (Map<String, String> row : schema.classes()) {
            String id = stringValue(row.get("name"));
            if (id.isBlank() || !modelNodeIds.contains(id)) {
                continue;
            }
            NodeDraft node = nodes.get(id);
            node.declared = true;
            node.label = preferredLabel(node.label, row.get("label"), id);
            node.sources.add("schema");
        }

        for (Map<String, String> row : schema.objectProperties()) {
            String source = stringValue(row.get("domain"));
            String target = stringValue(row.get("range"));
            String property = stringValue(row.get("name"));
            String id = edgeId(source, property, target);
            if (source.isBlank() || target.isBlank() || property.isBlank() || !modelEdgeIds.contains(id)) {
                continue;
            }
            nodes.get(source).sources.add("schema");
            nodes.get(target).sources.add("schema");
            EdgeDraft edge = edges.get(id);
            edge.declared = true;
            edge.sources.add("schema");
        }
    }

    private RuntimeOverlay ingestRuntime(Set<String> modelNodeIds, Set<String> modelEdgeIds, Map<String, NodeDraft> nodes, Map<String, EdgeDraft> edges) {
        List<String> classesOutsideModel = new ArrayList<>();
        List<String> relationsOutsideModel = new ArrayList<>();
        for (Map<String, String> row : queryRows(classCountQuery())) {
            String id = localName(row.get("class"));
            if (id.isBlank()) {
                continue;
            }
            if (!modelNodeIds.contains(id)) {
                classesOutsideModel.add(id + " (" + longValue(row.get("count")) + ")");
                continue;
            }
            NodeDraft node = nodes.get(id);
            node.instanceCount = longValue(row.get("count"));
            node.sources.add("runtime");
        }

        for (Map<String, String> row : queryRows(relationCountQuery())) {
            String source = localName(row.get("sourceClass"));
            String target = localName(row.get("targetClass"));
            String property = localName(row.get("property"));
            if (source.isBlank() || target.isBlank() || property.isBlank()) {
                continue;
            }
            String id = edgeId(source, property, target);
            if (!modelEdgeIds.contains(id)) {
                relationsOutsideModel.add(source + " -" + property + "-> " + target + " (" + longValue(row.get("edgeCount")) + ")");
                continue;
            }
            nodes.get(source).sources.add("runtime");
            nodes.get(target).sources.add("runtime");
            EdgeDraft edge = edges.get(id);
            edge.runtimeCount = longValue(row.get("edgeCount"));
            edge.sources.add("runtime");
        }
        return new RuntimeOverlay(classesOutsideModel.stream().sorted().toList(), relationsOutsideModel.stream().sorted().toList());
    }

    private List<Map<String, Object>> diagnostics(Map<String, NodeDraft> nodes, Map<String, EdgeDraft> edges, RuntimeOverlay runtimeOverlay, Set<String> connectedNodeIds, boolean publishedMappingMissing) {
        List<Map<String, Object>> rows = new ArrayList<>();
        addDiagnostic(rows, "PUBLISHED_MAPPING_MISSING", "warning", "当前发布 run 缺少对象映射快照", publishedMappingMissing ? List.of("ontology_mapping.yaml") : List.of(),
                "关系图谱不会读取未发布草稿；请重新发布业务域，生成 run-local ontology_mapping.yaml 后再查看。");

        List<String> isolatedModelObjects = nodes.values().stream()
                .filter(node -> node.configured && !connectedNodeIds.contains(node.id))
                .map(node -> node.id)
                .sorted()
                .toList();
        addDiagnostic(rows, "PUBLISHED_MODEL_OBJECT_WITHOUT_RELATION", "info", "发布对象未参与关系拓扑", isolatedModelObjects,
                "这些对象属于当前发布模型，但没有入边或出边；关系图谱画布已隐藏它们，避免把孤立对象误认为业务关系。");

        List<String> runtimeClassesWithoutDeclaration = nodes.values().stream()
                .filter(node -> node.instanceCount > 0 && !node.declared)
                .map(node -> node.id)
                .sorted()
                .toList();
        addDiagnostic(rows, "PUBLISHED_CLASS_WITHOUT_SCHEMA_DECLARATION", "info", "发布图谱对象缺少本体类声明", runtimeClassesWithoutDeclaration,
                "这些对象已经属于当前发布图谱并已展示；建议后续把稳定合同知识类补齐到本体声明中。");

        List<String> modelRelationsWithoutRuntime = edges.values().stream()
                .filter(edge -> edge.configured && edge.runtimeCount == 0)
                .map(edge -> edge.source + " -" + edge.property + "-> " + edge.target)
                .sorted()
                .toList();
        addDiagnostic(rows, "PUBLISHED_RELATION_WITHOUT_RUNTIME", "info", "发布模型关系当前没有实例边", modelRelationsWithoutRuntime,
                "检查数据源外键、字段映射或发布数据范围；没有实例不一定是错误。");

        List<String> runtimeRelationsWithoutDeclaration = edges.values().stream()
                .filter(edge -> edge.runtimeCount > 0 && !edge.declared)
                .map(edge -> edge.source + " -" + edge.property + "-> " + edge.target + " (" + edge.runtimeCount + ")")
                .sorted()
                .toList();
        addDiagnostic(rows, "PUBLISHED_RELATION_WITHOUT_SCHEMA_DECLARATION", "info", "发布图谱关系缺少本体关系声明", runtimeRelationsWithoutDeclaration,
                "这些关系已经属于当前发布图谱并已展示；建议后续把稳定合同关系补齐为本体 ObjectProperty。");

        addDiagnostic(rows, "RUNTIME_FACT_NOT_IN_MODEL_TOPOLOGY", "info", "运行图谱事实未进入发布对象模型", runtimeOverlay.classesOutsideModel(),
                "这些类存在于当前发布 run 的 RDF 中，但不属于已发布对象模型；抽取中间结果、变更识别、复核/校验和风险发现应进入分析或治理视图，不进入主模型关系图。");
        addDiagnostic(rows, "RUNTIME_RELATION_NOT_IN_MODEL_TOPOLOGY", "info", "运行图谱关系未进入发布对象模型", runtimeOverlay.relationsOutsideModel(),
                "这些关系存在于当前发布 run 的 RDF 中，但不是已发布对象模型关系；主画布只展示对象模型定义，分析/治理关系留在诊断、规则风险或合同分析视图。");

        return rows;
    }

    private void addDiagnostic(List<Map<String, Object>> rows, String code, String severity, String message, List<String> items, String suggestion) {
        if (items.isEmpty()) {
            return;
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("code", code);
        row.put("severity", severity);
        row.put("message", message);
        row.put("count", items.size());
        row.put("items", items.stream().limit(12).toList());
        row.put("suggestion", suggestion);
        rows.add(row);
    }

    private List<Map<String, String>> queryRows(String query) {
        List<Map<String, String>> rows = new ArrayList<>();
        try (var connection = repository.getConnection()) {
            var tupleQuery = connection.prepareTupleQuery(QueryLanguage.SPARQL, query);
            try (var result = tupleQuery.evaluate()) {
                var names = result.getBindingNames();
                while (result.hasNext()) {
                    var bindingSet = result.next();
                    Map<String, String> row = new LinkedHashMap<>();
                    for (String name : names) {
                        var value = bindingSet.getValue(name);
                        row.put(name, value == null ? "" : value.stringValue());
                    }
                    rows.add(row);
                }
            }
        }
        return rows;
    }

    private Map<String, Object> publishedMapping(Map<String, Object> currentGraph) {
        Path mappingPath = publishedMappingPath(currentGraph);
        if (mappingPath == null || !Files.isRegularFile(mappingPath)) {
            return Map.of();
        }
        try (InputStream input = Files.newInputStream(mappingPath)) {
            Object loaded = yaml.load(input);
            return mapValue(loaded);
        } catch (Exception exc) {
            return Map.of();
        }
    }

    private Path publishedMappingPath(Map<String, Object> currentGraph) {
        String businessInstancesPath = firstNonBlank(
                stringValue(currentGraph.get("businessInstancesPath")),
                stringValue(currentGraph.get("instancesPath")));
        if (businessInstancesPath.isBlank()) {
            return null;
        }
        Path parent = Path.of(businessInstancesPath).toAbsolutePath().normalize().getParent();
        return parent == null ? null : parent.resolve("ontology_mapping.yaml");
    }

    private String classCountQuery() {
        return prefixes() + """
                SELECT ?class (COUNT(?instance) AS ?count)
                WHERE {
                  ?instance a ?class .
                  FILTER(STRSTARTS(STR(?class), STR(bm:)))
                }
                GROUP BY ?class
                ORDER BY DESC(?count)
                LIMIT 500
                """;
    }

    private String relationCountQuery() {
        return prefixes() + """
                PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
                SELECT ?sourceClass ?property ?targetClass (COUNT(*) AS ?edgeCount)
                WHERE {
                  ?s a ?sourceClass ;
                     ?property ?o .
                  ?o a ?targetClass .
                  FILTER(STRSTARTS(STR(?sourceClass), STR(bm:)))
                  FILTER(STRSTARTS(STR(?targetClass), STR(bm:)))
                  FILTER(STRSTARTS(STR(?property), STR(bm:)))
                  FILTER(?property != rdf:type)
                }
                GROUP BY ?sourceClass ?property ?targetClass
                ORDER BY DESC(?edgeCount)
                LIMIT 1000
                """;
    }

    private String prefixes() {
        return "PREFIX bm: <" + namespace + ">\n";
    }

    private List<Map<String, Object>> groups() {
        return List.of(
                group("master_data", "主数据", 1),
                group("contract_knowledge", "合同知识", 2),
                group("fulfillment", "履约事实", 3),
                group("governance", "风险治理", 4),
                group("other", "其他对象", 5),
                group("schema", "本体声明", 6));
    }

    private List<Map<String, Object>> groupsFor(List<Map<String, Object>> nodeRows) {
        Set<String> visibleGroups = new LinkedHashSet<>();
        for (Map<String, Object> node : nodeRows) {
            String group = stringValue(node.get("group"));
            if (!group.isBlank()) {
                visibleGroups.add(group);
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> group : groups()) {
            if (visibleGroups.contains(stringValue(group.get("id")))) {
                rows.add(group);
            }
        }
        return rows;
    }

    private Map<String, Object> group(String id, String label, int order) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("label", label);
        row.put("order", order);
        return row;
    }

    private int groupOrder(String group) {
        return switch (group) {
            case "master_data" -> 1;
            case "contract_knowledge" -> 2;
            case "fulfillment" -> 3;
            case "governance" -> 4;
            case "other" -> 5;
            case "schema" -> 6;
            default -> 9;
        };
    }

    private int edgeStatusOrder(String status) {
        return switch (status) {
            case "published_relation" -> 1;
            case "structure_relation" -> 2;
            case "schema" -> 3;
            default -> 9;
        };
    }

    private String semanticGroup(String id) {
        return switch (id) {
            case "Customer", "ProductModule" -> "master_data";
            case "Project", "Contract", "ContractLine", "ContractBundle", "ContractDocument", "ProcurementContract" -> "contract_knowledge";
            case "DeliveryMilestone", "AcceptanceRecord", "PaymentMilestone", "Invoice", "ModuleRunSnapshot",
                    "ServiceTicket", "ServiceLevelCommitment" -> "fulfillment";
            default -> "other";
        };
    }

    private String edgeId(String source, String property, String target) {
        return source + ":" + property + ":" + target;
    }

    private String pascalName(String value) {
        StringBuilder result = new StringBuilder();
        for (String part : stringValue(value).split("[^A-Za-z0-9]+")) {
            if (part.isBlank()) {
                continue;
            }
            result.append(part.substring(0, 1).toUpperCase(Locale.ROOT)).append(part.substring(1));
        }
        return result.toString();
    }

    private String preferredLabel(String current, String candidate, String id) {
        String value = stringValue(candidate);
        if (value.isBlank() || value.equals(id)) {
            return firstNonBlank(current, id);
        }
        String existing = stringValue(current);
        return existing.isBlank() || existing.equals(id) ? value : existing;
    }

    private String localName(String value) {
        String text = stringValue(value);
        if (text.startsWith(namespace)) {
            return text.substring(namespace.length());
        }
        int hash = text.lastIndexOf('#');
        if (hash >= 0) {
            return text.substring(hash + 1);
        }
        int slash = text.lastIndexOf('/');
        return slash >= 0 ? text.substring(slash + 1) : text;
    }

    private long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return value == null ? 0L : Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException exc) {
            return 0L;
        }
    }

    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (var entry : map.entrySet()) {
                row.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return row;
        }
        return Map.of();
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

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private record RuntimeOverlay(List<String> classesOutsideModel, List<String> relationsOutsideModel) {
        private static RuntimeOverlay empty() {
            return new RuntimeOverlay(List.of(), List.of());
        }
    }

    private class NodeDraft {
        private final String id;
        private String label;
        private String group = "schema";
        private String status = "schema";
        private String sourceTable = "";
        private boolean configured;
        private boolean declared;
        private long instanceCount;
        private final Set<String> sources = new LinkedHashSet<>();

        private NodeDraft(String id) {
            this.id = id;
            this.label = id;
        }

        private NodeDraft finalizeStatus() {
            String semanticLabel = semanticLabel(id);
            if (!semanticLabel.isBlank() && (label == null || label.isBlank() || label.equals(id))) {
                label = semanticLabel;
            }
            if (configured || instanceCount > 0) {
                status = semanticGroup(id);
                group = status;
            } else {
                status = "schema";
                group = "schema";
            }
            return this;
        }

        private Map<String, Object> toMap() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id);
            row.put("label", firstNonBlank(label, id));
            row.put("group", group);
            row.put("groupLabel", groupLabel(group));
            row.put("status", status);
            row.put("kind", "class");
            row.put("instanceCount", instanceCount);
            row.put("configured", configured);
            row.put("declared", declared);
            row.put("runtime", instanceCount > 0);
            row.put("sourceTable", sourceTable);
            row.put("sources", new ArrayList<>(sources));
            return row;
        }
    }

    private class EdgeDraft {
        private final String source;
        private final String property;
        private final String target;
        private String relationName = "";
        private String sourceColumn = "";
        private String status = "schema";
        private boolean configured;
        private boolean declared;
        private long runtimeCount;
        private final Set<String> sources = new LinkedHashSet<>();

        private EdgeDraft(String source, String property, String target) {
            this.source = source;
            this.property = property;
            this.target = target;
        }

        private EdgeDraft finalizeStatus() {
            if (runtimeCount > 0) {
                status = "published_relation";
            } else if (configured || declared) {
                status = "structure_relation";
            } else {
                status = "schema";
            }
            return this;
        }

        private Map<String, Object> toMap() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", edgeId(source, property, target));
            row.put("source", source);
            row.put("target", target);
            row.put("label", firstNonBlank(relationName, property));
            row.put("property", property);
            row.put("sourceColumn", sourceColumn);
            row.put("status", status);
            row.put("runtimeCount", runtimeCount);
            row.put("configured", configured);
            row.put("declared", declared);
            row.put("runtime", runtimeCount > 0);
            row.put("sources", new ArrayList<>(sources));
            return row;
        }
    }

    private String groupLabel(String group) {
        return switch (group) {
            case "master_data" -> "主数据";
            case "contract_knowledge" -> "合同知识";
            case "fulfillment" -> "履约事实";
            case "governance" -> "风险治理";
            case "other" -> "其他对象";
            case "schema" -> "本体声明";
            default -> group;
        };
    }

    private String semanticLabel(String id) {
        return switch (id) {
            case "Customer" -> "客户";
            case "ProductModule" -> "产品模块";
            case "Project" -> "项目";
            case "Contract" -> "业务合同";
            case "ContractLine" -> "合同明细";
            case "ContractBundle" -> "合同组";
            case "ContractDocument" -> "合同文件";
            case "ProcurementContract" -> "采购合同";
            case "DeliveryMilestone" -> "交付节点";
            case "AcceptanceRecord" -> "验收记录";
            case "PaymentMilestone" -> "付款节点";
            case "Invoice" -> "发票/回款";
            case "ModuleRunSnapshot" -> "模块运行快照";
            case "ServiceTicket" -> "售后工单";
            case "ServiceLevelCommitment" -> "服务等级承诺";
            default -> "";
        };
    }
}
