package com.keyang.ontology.service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.rdf4j.query.QueryLanguage;
import org.eclipse.rdf4j.repository.Repository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class DashboardService {
    private static final String PREFIX = "PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>\n";

    private final Repository repository;
    private final AdminConfigService adminConfigService;
    private final WorkspaceService workspaceService;
    private final ObjectMapper objectMapper;
    private final Path projectRoot;
    private final Path foundrySummaryPath;
    private final Path ruleSummaryPath;
    private final Path rdfReportPath;

    public DashboardService(
            Repository repository,
            AdminConfigService adminConfigService,
            WorkspaceService workspaceService,
            ObjectMapper objectMapper,
            @Value("${platform.projectRoot}") String projectRoot,
            @Value("${governance.foundrySummaryPath}") String foundrySummaryPath,
            @Value("${governance.ruleSummaryPath}") String ruleSummaryPath,
            @Value("${governance.rdfReportPath}") String rdfReportPath) {
        this.repository = repository;
        this.adminConfigService = adminConfigService;
        this.workspaceService = workspaceService;
        this.objectMapper = objectMapper;
        this.projectRoot = Path.of(projectRoot).toAbsolutePath().normalize();
        this.foundrySummaryPath = resolvePath(foundrySummaryPath);
        this.ruleSummaryPath = resolvePath(ruleSummaryPath);
        this.rdfReportPath = resolvePath(rdfReportPath);
    }

    public Map<String, Object> summary() {
        Map<String, Object> ontology = adminConfigService.ontologyConfig();
        Map<String, Object> decisionModels = adminConfigService.decisionModels();
        Map<String, Object> workspace = workspaceService.activeWorkspace();
        Path activeFoundrySummaryPath = activeRunPath(workspace, "foundry_v2_summary.json", foundrySummaryPath);
        Path activeRuleSummaryPath = activeRunPath(workspace, "rule_findings_summary.json", ruleSummaryPath);
        Path activeRdfReportPath = activeRunPath(workspace, "rdf_validation_report.md", rdfReportPath);
        Map<String, Object> foundry = readJson(activeFoundrySummaryPath);
        Map<String, Object> ruleSummary = readJson(activeRuleSummaryPath);

        Map<String, Object> objectsByType = mapValue(foundry.get("objectsByType"));
        Map<String, Object> byRule = mapValue(ruleSummary.get("byRule"));
        Map<String, Object> bySeverity = mapValue(ruleSummary.get("bySeverity"));

        int foundryObjects = intValue(foundry.get("objectCount"), sumValues(objectsByType));
        int rdfTriples = parseReportNumber(activeRdfReportPath, "实例三元组数", (int) count("?s ?p ?o"));
        int purchaseOrders = intValue(objectsByType.get("PurchaseOrder"), (int) countClass("PurchaseOrder"));
        int suppliers = intValue(objectsByType.get("Supplier"), (int) countClass("Supplier"));
        int ruleFindings = intValue(ruleSummary.get("findingCount"), (int) countClass("RuleFinding"));
        int blockingFindings = intValue(bySeverity.get("blocking"), (int) count("""
                ?finding a bm:RuleFinding ;
                         bm:hasSeverity "blocking" .
                """));
        int overdueDeliveries = (int) count("""
                ?delivery a bm:Delivery ;
                          bm:hasIsOverdue true .
                """);
        int settlementRisks = intValue(byRule.get("R008"), (int) count("""
                ?finding a bm:RuleFinding ;
                         bm:triggeredRule ?rule .
                ?rule bm:hasRuleCode ?ruleCode .
                FILTER(STR(?ruleCode) = "R008")
                """));

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("foundryObjects", foundryObjects);
        counts.put("rdfTriples", rdfTriples);
        counts.put("purchaseOrders", purchaseOrders);
        counts.put("suppliers", suppliers);
        counts.put("ruleFindings", ruleFindings);
        counts.put("blockingFindings", blockingFindings);
        counts.put("overdueDeliveries", overdueDeliveries);
        counts.put("settlementRisks", settlementRisks);
        counts.put("ontologyClasses", activeWorkspaceObjectCount(workspace, ontology));
        counts.put("decisionRules", activeWorkspaceRuleCount(workspace, decisionModels));

        Map<String, Object> system = new LinkedHashMap<>();
        system.put("repository", "rdf4j-memory");
        system.put("workspaceId", workspace.getOrDefault("id", WorkspaceService.ACTIVE_WORKSPACE_ID));
        system.put("workspaceName", workspace.getOrDefault("displayName", ontology.getOrDefault("domain", "-")));
        system.put("workspaceStatus", workspace.getOrDefault("runtimeStatus", "-"));
        system.put("ontologyVersion", ontology.getOrDefault("version", "-"));
        system.put("domain", ontology.getOrDefault("domain", "-"));
        system.put("configStatus", decisionModels.getOrDefault("status", "Published"));
        system.put("lastRefresh", foundry.getOrDefault("generatedAt", "-"));
        system.put("foundrySummaryPath", activeFoundrySummaryPath.toString());
        system.put("ruleSummaryPath", activeRuleSummaryPath.toString());
        system.put("rdfReportPath", activeRdfReportPath.toString());

        List<Map<String, Object>> metrics = List.of(
                metric("foundryObjects", "业务对象", foundryObjects, "对象层治理规模", "normal"),
                metric("rdfTriples", "RDF 三元组", rdfTriples, "实例图谱", "normal"),
                metric("purchaseOrders", "采购订单", purchaseOrders, "PurchaseOrder", "normal"),
                metric("suppliers", "供应商", suppliers, "Supplier", "normal"),
                metric("ruleFindings", "风险发现", ruleFindings, "规则命中事实", "warn"),
                metric("blockingFindings", "Blocking 风险", blockingFindings, "需优先处理", "risk"),
                metric("overdueDeliveries", "超期交付", overdueDeliveries, "Delivery overdue", "warn"),
                metric("settlementRisks", "结算前置异常", settlementRisks, "R008", "risk"));

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("businessDate", "2026-05-11");
        response.put("workspace", workspace);
        response.put("counts", counts);
        response.put("system", system);
        response.put("objectsByType", objectsByType);
        response.put("findingsByRule", byRule);
        response.put("findingsBySeverity", bySeverity);
        response.put("metrics", metrics);
        return response;
    }

    private Path activeRunPath(Map<String, Object> workspace, String fileName, Path fallback) {
        if (!"custom_workspace".equals(workspace.get("templateRole"))) {
            return fallback;
        }
        String runId = stringValue(workspace.get("lastPublishRunId"));
        if (runId.isBlank()) {
            return fallback;
        }

        Map<String, Object> backingResources = mapValue(workspace.get("backingResources"));
        Path runDir = resolveOptionalPath(backingResources.get("runDir"));
        if (runDir != null && Files.exists(runDir.resolve(fileName))) {
            return runDir.resolve(fileName).toAbsolutePath().normalize();
        }

        Path migrated = projectRoot.resolve("output")
                .resolve("publish")
                .resolve(safePath(stringValue(workspace.get("id"))))
                .resolve(runId)
                .resolve(fileName)
                .toAbsolutePath()
                .normalize();
        return Files.exists(migrated) ? migrated : fallback;
    }

    private int activeWorkspaceObjectCount(Map<String, Object> workspace, Map<String, Object> ontology) {
        if ("custom_workspace".equals(workspace.get("templateRole"))) {
            return listValue(workspace.get("modelObjects")).size();
        }
        return mapValue(ontology.get("objects")).size();
    }

    private int activeWorkspaceRuleCount(Map<String, Object> workspace, Map<String, Object> decisionModels) {
        if ("custom_workspace".equals(workspace.get("templateRole"))) {
            return listValue(workspace.get("ruleBlueprints")).size();
        }
        return listValue(decisionModels.get("rules")).size();
    }

    private Map<String, Object> metric(String id, String label, int value, String foot, String tone) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("label", label);
        row.put("value", value);
        row.put("foot", foot);
        row.put("tone", tone);
        return row;
    }

    private long countClass(String className) {
        return count("?x a bm:" + className + " .");
    }

    private long count(String whereClause) {
        String query = PREFIX + "SELECT (COUNT(*) AS ?count) WHERE {\n" + whereClause + "\n}";
        try (var connection = repository.getConnection()) {
            var tupleQuery = connection.prepareTupleQuery(QueryLanguage.SPARQL, query);
            try (var result = tupleQuery.evaluate()) {
                if (!result.hasNext()) {
                    return 0L;
                }
                var value = result.next().getValue("count");
                return value == null ? 0L : Long.parseLong(value.stringValue());
            }
        }
    }

    private Map<String, Object> readJson(Path path) {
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

    @SuppressWarnings("unchecked")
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

    @SuppressWarnings("unchecked")
    private List<Object> listValue(Object value) {
        if (value instanceof List<?> list) {
            return (List<Object>) list;
        }
        return List.of();
    }

    private int intValue(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(String.valueOf(value));
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private int sumValues(Map<String, Object> values) {
        return values.values().stream().mapToInt(value -> intValue(value, 0)).sum();
    }

    private int parseReportNumber(Path reportPath, String label, int fallback) {
        if (!Files.exists(reportPath)) {
            return fallback;
        }
        try {
            String report = Files.readString(reportPath, StandardCharsets.UTF_8);
            Matcher matcher = Pattern.compile(label + "：([0-9]+)").matcher(report);
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(1));
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private Path resolveOptionalPath(Object value) {
        String text = stringValue(value);
        if (text.isBlank()) {
            return null;
        }
        return resolvePath(text);
    }

    private Path resolvePath(String value) {
        Path path = Path.of(value);
        if (!path.isAbsolute()) {
            path = projectRoot.resolve(path);
        }
        return path.toAbsolutePath().normalize();
    }

    private String safePath(String value) {
        String safe = value.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
        return safe.isBlank() ? "workspace" : safe;
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
