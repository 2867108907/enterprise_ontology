package com.keyang.ontology.service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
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
    private static final String PREFIX = """
            PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>
            PREFIX xsd: <http://www.w3.org/2001/XMLSchema#>
            """;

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
        int contracts = intValue(objectsByType.get("Contract"), (int) countClass("Contract"));
        int contractDocuments = intValue(objectsByType.get("ContractDocument"), (int) countClass("ContractDocument"));
        int paymentMilestones = intValue(objectsByType.get("PaymentMilestone"), (int) countClass("PaymentMilestone"));
        int deliveryMilestones = intValue(objectsByType.get("DeliveryMilestone"), (int) countClass("DeliveryMilestone"));
        int serviceTickets = intValue(objectsByType.get("ServiceTicket"), (int) countClass("ServiceTicket"));
        int ruleFindings = intValue(ruleSummary.get("findingCount"), (int) countClass("RuleFinding"));
        int blockingFindings = intValue(bySeverity.get("blocking"), (int) count("""
                ?finding a bm:RuleFinding ;
                         bm:hasSeverity "blocking" .
                """));
        String today = LocalDate.now().toString();
        int overdueRisks = (int) count("""
                {
                  ?milestone a bm:DeliveryMilestone ;
                             bm:hasPlannedDate ?plannedDate ;
                             bm:hasMilestoneStatus ?status .
                  OPTIONAL { ?milestone bm:hasActualDate ?actualDate . }
                  FILTER(
                    (BOUND(?actualDate) && ?actualDate > ?plannedDate)
                    || (!BOUND(?actualDate)
                        && ?plannedDate < "%s"^^xsd:date
                        && STR(?status) != "completed"
                        && STR(?status) != "conditional_accepted")
                  )
                }
                UNION
                {
                  ?payment a bm:PaymentMilestone ;
                           bm:hasDueDate ?plannedDate ;
                           bm:hasPaymentStatus ?status .
                  FILTER(
                    ?plannedDate < "%s"^^xsd:date
                    && STR(?status) != "collected"
                    && STR(?status) != "paid"
                    && STR(?status) != "closed"
                    && STR(?status) != "not_due"
                  )
                }
                """.formatted(today, today));

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("foundryObjects", foundryObjects);
        counts.put("rdfTriples", rdfTriples);
        counts.put("contracts", contracts);
        counts.put("contractDocuments", contractDocuments);
        counts.put("paymentMilestones", paymentMilestones);
        counts.put("deliveryMilestones", deliveryMilestones);
        counts.put("serviceTickets", serviceTickets);
        counts.put("ruleFindings", ruleFindings);
        counts.put("blockingFindings", blockingFindings);
        counts.put("overdueRisks", overdueRisks);
        counts.put("ontologyClasses", activeWorkspaceObjectCount(workspace, ontology));
        counts.put("decisionRules", activeWorkspaceRuleCount(workspace, decisionModels));

        Map<String, Object> system = new LinkedHashMap<>();
        system.put("repository", "关系图谱内存仓库");
        system.put("workspaceId", workspace.getOrDefault("id", WorkspaceService.ACTIVE_WORKSPACE_ID));
        system.put("workspaceName", workspace.getOrDefault("displayName", ontology.getOrDefault("domain", "-")));
        system.put("workspaceStatus", workspace.getOrDefault("runtimeStatus", "-"));
        system.put("objectModelVersion", ontology.getOrDefault("version", "-"));
        system.put("domain", ontology.getOrDefault("domain", "-"));
        system.put("configStatus", decisionModels.getOrDefault("status", "Published"));
        system.put("lastRefresh", foundry.getOrDefault("generatedAt", "-"));
        system.put("foundrySummaryPath", activeFoundrySummaryPath.toString());
        system.put("ruleSummaryPath", activeRuleSummaryPath.toString());
        system.put("rdfReportPath", activeRdfReportPath.toString());

        List<Map<String, Object>> metrics = List.of(
                metric("foundryObjects", "业务对象", foundryObjects, "提取数据层规模", "normal"),
                metric("rdfTriples", "关系图谱事实", rdfTriples, "实例图谱", "normal"),
                metric("contracts", "业务合同", contracts, "Contract", "normal"),
                metric("contractDocuments", "合同文件", contractDocuments, "ContractDocument", "normal"),
                metric("paymentMilestones", "付款节点", paymentMilestones, "PaymentMilestone", "normal"),
                metric("deliveryMilestones", "交付节点", deliveryMilestones, "DeliveryMilestone", "normal"),
                metric("serviceTickets", "售后工单", serviceTickets, "ServiceTicket", "warn"),
                metric("ruleFindings", "风险发现", ruleFindings, "规则命中事实", "warn"),
                metric("blockingFindings", "Blocking 风险", blockingFindings, "需优先处理", "risk"),
                metric("overdueRisks", "合同逾期风险", overdueRisks, "交付/付款节点", "risk"));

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
