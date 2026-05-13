package com.keyang.ontology.service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.rdf4j.query.QueryLanguage;
import org.eclipse.rdf4j.repository.Repository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class GovernanceService {
    private static final String PREFIX = "PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>\n";

    private final Repository repository;
    private final AdminConfigService adminConfigService;
    private final AuditLogService auditLogService;
    private final DashboardService dashboardService;
    private final ObjectMapper objectMapper;
    private final Path findingStatusPath;
    private final Path releasesPath;

    public GovernanceService(
            Repository repository,
            AdminConfigService adminConfigService,
            AuditLogService auditLogService,
            DashboardService dashboardService,
            ObjectMapper objectMapper,
            @Value("${governance.findingStatusPath:/Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp/config/rule_finding_status.json}") String findingStatusPath,
            @Value("${governance.releasesPath:/Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp/config/governance_releases.json}") String releasesPath) {
        this.repository = repository;
        this.adminConfigService = adminConfigService;
        this.auditLogService = auditLogService;
        this.dashboardService = dashboardService;
        this.objectMapper = objectMapper;
        this.findingStatusPath = Path.of(findingStatusPath);
        this.releasesPath = Path.of(releasesPath);
    }

    public Map<String, Object> ontologyGraph() {
        Map<String, Object> ontology = adminConfigService.ontologyConfig();
        Map<String, Object> objects = mapValue(ontology.get("objects"));
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Map<String, Object>> edges = new ArrayList<>();

        for (var entry : objects.entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("id", entry.getKey());
            node.put("label", config.getOrDefault("label", entry.getKey()));
            node.put("table", config.getOrDefault("table", "-"));
            node.put("properties", mapValue(config.get("properties")).size());
            node.put("relations", mapValue(config.get("relations")).size());
            nodes.add(node);

            Map<String, Object> relations = mapValue(config.get("relations"));
            for (var relationEntry : relations.entrySet()) {
                Map<String, Object> relation = mapValue(relationEntry.getValue());
                Object targetType = relation.get("target_type");
                if (targetType == null || String.valueOf(targetType).isBlank()) {
                    continue;
                }
                Map<String, Object> edge = new LinkedHashMap<>();
                edge.put("source", entry.getKey());
                edge.put("target", String.valueOf(targetType));
                edge.put("relation", relationEntry.getKey());
                edge.put("rdfProperty", relation.getOrDefault("rdf_property", "-"));
                edge.put("cardinality", relation.getOrDefault("cardinality", "-"));
                edges.add(edge);
            }
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("nodes", nodes);
        response.put("edges", edges);
        return response;
    }

    public Map<String, Object> ontologyImpact(String objectType) {
        Map<String, Object> ontology = adminConfigService.ontologyConfig();
        Map<String, Object> decisionModels = adminConfigService.decisionModels();
        Map<String, Object> objects = mapValue(ontology.get("objects"));
        Map<String, Object> config = mapValue(objects.get(objectType));
        if (config.isEmpty()) {
            throw new IllegalArgumentException("本体类不存在: " + objectType);
        }

        Map<String, Object> properties = mapValue(config.get("properties"));
        Map<String, Object> relations = mapValue(config.get("relations"));
        List<Map<String, Object>> inbound = new ArrayList<>();
        for (var objectEntry : objects.entrySet()) {
            Map<String, Object> other = mapValue(objectEntry.getValue());
            Map<String, Object> otherRelations = mapValue(other.get("relations"));
            for (var relationEntry : otherRelations.entrySet()) {
                Map<String, Object> relation = mapValue(relationEntry.getValue());
                if (objectType.equals(String.valueOf(relation.get("target_type")))) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("source", objectEntry.getKey());
                    row.put("relation", relationEntry.getKey());
                    row.put("rdfProperty", relation.getOrDefault("rdf_property", "-"));
                    inbound.add(row);
                }
            }
        }

        List<Map<String, Object>> affectedRules = new ArrayList<>();
        for (Object item : listValue(decisionModels.get("rules"))) {
            Map<String, Object> rule = mapValue(item);
            if (ruleMatchesObject(rule, objectType, String.valueOf(config.getOrDefault("label", "")))) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("code", rule.getOrDefault("code", "-"));
                row.put("name", rule.getOrDefault("name", "-"));
                row.put("severity", rule.getOrDefault("severity", "-"));
                row.put("targetType", rule.getOrDefault("targetType", "-"));
                affectedRules.add(row);
            }
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("objectType", objectType);
        response.put("label", config.getOrDefault("label", objectType));
        response.put("properties", properties.size());
        response.put("relations", relations.size());
        response.put("inboundRelations", inbound);
        response.put("outboundRelations", relationRows(objectType, relations));
        response.put("affectedRules", affectedRules);
        response.put("riskLevel", affectedRules.stream().anyMatch(row -> "blocking".equals(row.get("severity"))) ? "high" : "normal");
        return response;
    }

    public List<Map<String, Object>> ruleFindings(String severity, String status, int limit) {
        int effectiveLimit = limit <= 0 ? 50 : Math.min(limit, 200);
        String query = PREFIX + """
                SELECT ?findingId ?ruleCode ?ruleName ?severity ?rdfStatus ?targetKey ?evidence ?recommendation ?detectedAt
                WHERE {
                  ?finding a bm:RuleFinding ;
                           bm:triggeredRule ?rule ;
                           bm:affectsObject ?target ;
                           bm:hasSeverity ?severity ;
                           bm:hasRecommendation ?recommendation .
                  ?rule bm:hasRuleCode ?ruleCode ;
                        bm:hasRuleName ?ruleName .
                  OPTIONAL { ?finding bm:hasFindingStatus ?rdfStatus . }
                  OPTIONAL { ?finding bm:hasEvidence ?evidence . }
                  OPTIONAL { ?finding bm:hasDetectedAt ?detectedAt . }
                  BIND(REPLACE(STR(?finding), STR(bm:), "") AS ?findingId)
                  BIND(REPLACE(STR(?target), STR(bm:), "") AS ?targetKey)
                }
                ORDER BY ?severity ?ruleCode ?targetKey
                LIMIT 300
                """;

        Map<String, Object> statuses = readJsonMap(findingStatusPath);
        List<Map<String, Object>> rows = new ArrayList<>();
        try (var connection = repository.getConnection()) {
            var tupleQuery = connection.prepareTupleQuery(QueryLanguage.SPARQL, query);
            try (var result = tupleQuery.evaluate()) {
                while (result.hasNext()) {
                    var bindingSet = result.next();
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (String name : result.getBindingNames()) {
                        var value = bindingSet.getValue(name);
                        row.put(name, value == null ? "" : value.stringValue());
                    }
                    String findingId = String.valueOf(row.get("findingId"));
                    Map<String, Object> overlay = mapValue(statuses.get(findingId));
                    String effectiveStatus = stringValue(overlay.getOrDefault("status", row.getOrDefault("rdfStatus", "open")));
                    row.put("status", effectiveStatus.isBlank() ? "open" : effectiveStatus);
                    row.put("owner", stringValue(overlay.getOrDefault("owner", "")));
                    row.put("closeReason", stringValue(overlay.getOrDefault("closeReason", "")));
                    row.put("updatedAt", stringValue(overlay.getOrDefault("updatedAt", "")));
                    row.put("updatedBy", stringValue(overlay.getOrDefault("updatedBy", "")));
                    if (matchesFilter(row, severity, status)) {
                        rows.add(row);
                    }
                    if (rows.size() >= effectiveLimit) {
                        break;
                    }
                }
            }
        }
        return rows;
    }

    public synchronized Map<String, Object> updateFinding(String findingId, Map<String, Object> payload) {
        if (findingId == null || findingId.isBlank()) {
            throw new IllegalArgumentException("findingId 不能为空。");
        }
        String status = stringValue(payload.get("status"));
        if (!List.of("open", "in_progress", "closed").contains(status)) {
            throw new IllegalArgumentException("处置状态必须是 open / in_progress / closed。");
        }
        Map<String, Object> all = readJsonMap(findingStatusPath);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("status", status);
        row.put("owner", stringValue(payload.get("owner")));
        row.put("closeReason", stringValue(payload.get("closeReason")));
        row.put("updatedAt", OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        row.put("updatedBy", "local-admin");
        all.put(findingId, row);
        writeJson(findingStatusPath, all);
        auditLogService.record("update_finding_status", "RuleFinding", findingId, row);
        Map<String, Object> response = new LinkedHashMap<>(row);
        response.put("findingId", findingId);
        return response;
    }

    public List<Map<String, Object>> auditLog(int limit) {
        return auditLogService.recent(limit);
    }

    public Map<String, Object> localOperations() {
        Map<String, Object> dashboard = dashboardService.summary();
        Map<String, Object> counts = mapValue(dashboard.get("counts"));
        Map<String, Object> system = mapValue(dashboard.get("system"));
        List<Map<String, Object>> alerts = new ArrayList<>();
        addAlert(alerts, "blocking-risk", "Blocking 风险待处理", intValue(counts.get("blockingFindings")) > 0,
                "当前存在 " + counts.getOrDefault("blockingFindings", 0) + " 条 blocking RuleFinding。");
        addAlert(alerts, "overdue-delivery", "超期交付需要跟进", intValue(counts.get("overdueDeliveries")) > 0,
                "当前存在 " + counts.getOrDefault("overdueDeliveries", 0) + " 条超期交付记录。");
        addAlert(alerts, "settlement-risk", "结算前置异常", intValue(counts.get("settlementRisks")) > 0,
                "当前存在 " + counts.getOrDefault("settlementRisks", 0) + " 条 R008 结算风险。");

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("mode", "local-mvp");
        response.put("lastRefresh", system.getOrDefault("lastRefresh", "-"));
        response.put("refreshPolicy", "手动复跑数据链路，后续再接入企业调度系统。");
        response.put("commands", List.of(
                ".venv/bin/python scripts/foundry_object_etl.py --as-of 2026-05-11",
                ".venv/bin/python scripts/rule_engine.py --as-of 2026-05-11",
                ".venv/bin/python scripts/generate_ontology_v2.py",
                ".venv/bin/python scripts/rdf_export.py --as-of 2026-05-11"));
        response.put("alerts", alerts);
        return response;
    }

    public synchronized Map<String, Object> createRelease(Map<String, Object> payload) {
        List<Map<String, Object>> releases = releases();
        Map<String, Object> release = new LinkedHashMap<>();
        release.put("id", "REL-" + DateTimeFormatter.ofPattern("yyyyMMddHHmmss").format(OffsetDateTime.now()));
        release.put("createdAt", OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        release.put("actor", "local-admin");
        release.put("status", "Draft");
        release.put("note", stringValue(payload.getOrDefault("note", "本地 MVP 发布快照")));
        release.put("dashboard", dashboardService.summary().get("counts"));
        release.put("graph", ontologyGraph());
        releases.add(0, release);
        writeJson(releasesPath, releases);
        auditLogService.record("create_release_snapshot", "GovernanceRelease", String.valueOf(release.get("id")), release);
        return release;
    }

    private void addAlert(List<Map<String, Object>> alerts, String code, String title, boolean active, String message) {
        Map<String, Object> alert = new LinkedHashMap<>();
        alert.put("code", code);
        alert.put("title", title);
        alert.put("active", active);
        alert.put("level", active ? "warning" : "ok");
        alert.put("message", message);
        alerts.add(alert);
    }

    public synchronized List<Map<String, Object>> releases() {
        if (!Files.exists(releasesPath)) {
            return new ArrayList<>();
        }
        try {
            return objectMapper.readValue(Files.readString(releasesPath, StandardCharsets.UTF_8),
                    new TypeReference<List<Map<String, Object>>>() {
                    });
        } catch (Exception exc) {
            return new ArrayList<>();
        }
    }

    private boolean matchesFilter(Map<String, Object> row, String severity, String status) {
        if (severity != null && !severity.isBlank()
                && !severity.equalsIgnoreCase(String.valueOf(row.get("severity")))) {
            return false;
        }
        return status == null || status.isBlank() || status.equalsIgnoreCase(String.valueOf(row.get("status")));
    }

    private List<Map<String, Object>> relationRows(String source, Map<String, Object> relations) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var entry : relations.entrySet()) {
            Map<String, Object> relation = mapValue(entry.getValue());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("source", source);
            row.put("relation", entry.getKey());
            row.put("target", relation.getOrDefault("target_type", "-"));
            row.put("rdfProperty", relation.getOrDefault("rdf_property", "-"));
            row.put("cardinality", relation.getOrDefault("cardinality", "-"));
            rows.add(row);
        }
        return rows;
    }

    private boolean ruleMatchesObject(Map<String, Object> rule, String objectType, String label) {
        String targetType = stringValue(rule.get("targetType"));
        if (objectType.equals(targetType)) {
            return true;
        }
        String haystack = (stringValue(rule.get("condition")) + " " + stringValue(rule.get("name")) + " " + label)
                .toLowerCase(Locale.ROOT);
        if (!label.isBlank() && haystack.contains(label.toLowerCase(Locale.ROOT))) {
            return true;
        }
        for (Object field : listValue(rule.get("evidenceFields"))) {
            if (String.valueOf(field).startsWith(objectType + ".")) {
                return true;
            }
        }
        return false;
    }

    private Map<String, Object> readJsonMap(Path path) {
        if (!Files.exists(path)) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(Files.readString(path, StandardCharsets.UTF_8),
                    new TypeReference<Map<String, Object>>() {
                    });
        } catch (Exception exc) {
            return new LinkedHashMap<>();
        }
    }

    private void writeJson(Path path, Object payload) {
        try {
            Files.createDirectories(path.getParent());
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), payload);
        } catch (Exception exc) {
            throw new IllegalStateException("写入治理文件失败: " + path + " - " + exc.getMessage(), exc);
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

    private List<Object> listValue(Object value) {
        if (value instanceof List<?> list) {
            return new ArrayList<>(list);
        }
        return List.of();
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private int intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(String.valueOf(value));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }
}
