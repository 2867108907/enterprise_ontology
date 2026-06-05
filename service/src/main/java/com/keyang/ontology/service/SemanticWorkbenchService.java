package com.keyang.ontology.service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.eclipse.rdf4j.query.QueryLanguage;
import org.eclipse.rdf4j.repository.Repository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

@Service
public class SemanticWorkbenchService {
    private static final Pattern CONFIG_ID = Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");

    private final Repository repository;
    private final DomainOntologyService domainOntologyService;
    private final OntologyQualityService ontologyQualityService;
    private final SemanticGraphService semanticGraphService;
    private final Path projectRoot;
    private final Path workbenchPath;
    private final Path instancesPath;
    private final String namespace;

    public SemanticWorkbenchService(
            Repository repository,
            DomainOntologyService domainOntologyService,
            OntologyQualityService ontologyQualityService,
            SemanticGraphService semanticGraphService,
            @Value("${platform.projectRoot}") String projectRoot,
            @Value("${semantic.workbenchPath:${platform.projectRoot}/ontology/workbench/ocap-semantic-workbench-v1.yaml}") String workbenchPath,
            @Value("${semantic.instancesPath}") String instancesPath,
            @Value("${semantic.namespace}") String namespace) {
        this.repository = repository;
        this.domainOntologyService = domainOntologyService;
        this.ontologyQualityService = ontologyQualityService;
        this.semanticGraphService = semanticGraphService;
        this.projectRoot = Path.of(projectRoot).toAbsolutePath().normalize();
        this.workbenchPath = Path.of(workbenchPath).toAbsolutePath().normalize();
        this.instancesPath = Path.of(instancesPath).toAbsolutePath().normalize();
        this.namespace = namespace;
    }

    public Map<String, Object> overview() {
        Map<String, Object> config = config();
        Map<String, Object> root = domainOntologyService.root();
        Map<String, Object> quality = ontologyQualityService.quality();
        MaterializationPlan plan = materializationPlan(config);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("ontologyVersion", stringValue(root.get("version")));
        summary.put("businessScenario", "AbnormalEvent -> OCAPTriggerRule -> OCAPPlan");
        summary.put("method", mapValue(config.get("method")).getOrDefault("name", "materialized-first semantic layer"));
        summary.put("classCount", mapValue(root.get("classes")).size());
        summary.put("dataSourceCount", listValue(config.get("dataSources")).size());
        summary.put("mappingRuleCount", listValue(config.get("mappingRules")).size());
        summary.put("reasoningRuleCount", listValue(config.get("reasoningRules")).size());
        summary.put("queryPlanCount", listValue(config.get("queryPlans")).size());
        summary.put("graphScopeCount", listValue(config.get("graphScopes")).size());
        summary.put("qualityStatus", mapValue(quality.get("summary")).getOrDefault("status", ""));
        summary.put("workbenchSource", workbenchPath.toString());

        Map<String, Object> response = baseResponse("overview", config);
        response.put("summary", summary);
        response.put("modules", listValue(config.get("modules")));
        response.put("method", config.getOrDefault("method", Map.of()));
        response.put("graphScopes", listValue(config.get("graphScopes")));
        response.put("defaultChain", defaultChain(plan));
        response.put("chainCases", chainCases(plan));
        response.put("dataFlow", List.of(
                "OCAP source facts",
                "Mapping DSL",
                "RDF materialization",
                "OCAP relation-chain reasoning",
                "chain-scoped graph query",
                "explanation boundary"));
        response.put("artifacts", ontologyQualityService.activeOntology().getOrDefault("artifacts", List.of()));
        response.put("quality", quality.getOrDefault("summary", Map.of()));
        return response;
    }

    public Map<String, Object> dataSources() {
        Map<String, Object> config = config();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : listValue(config.get("dataSources"))) {
            Map<String, Object> source = enrichedDataSource(row);
            source.put("mappingReferences", mappingReferencesForSource(config, stringValue(source.get("id"))));
            rows.add(source);
        }

        Map<String, Object> response = baseResponse("data_sources", config);
        response.put("dataSources", rows);
        response.put("supportedAdapters", List.of("MySQL JDBC production facts", "R2RML-ready SQL mapping", "REST/CDC profile placeholder"));
        response.put("reportRequirement", "当前接入本机 MySQL ocap_mock 原始生产事实库；旧 CSV 源已从工作台配置移除。");
        return response;
    }

    private List<Map<String, Object>> mappingReferencesForSource(Map<String, Object> config, String dataSourceId) {
        List<Map<String, Object>> references = new ArrayList<>();
        for (Map<String, Object> rule : listValue(config.get("mappingRules"))) {
            if (!dataSourceId.equals(stringValue(rule.get("dataSourceId")))) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", stringValue(rule.get("id")));
            item.put("label", stringValue(rule.get("label")));
            item.put("type", stringValue(rule.get("type")));
            item.put("sourceEntity", stringValue(rule.get("sourceEntity")));
            item.put("iriTemplate", stringValue(rule.get("iriTemplate")));
            item.put("targetPattern", stringValue(rule.get("targetPattern")));
            item.put("joinCondition", stringValue(rule.get("joinCondition")));
            item.put("dictionaryConversionCount", stringList(rule.get("dictionaryConversions")).size());
            item.put("unitConversionCount", stringList(rule.get("unitConversions")).size());
            references.add(item);
        }
        return references;
    }

    public synchronized Map<String, Object> upsertDataSource(String sourceId, Map<String, Object> payload) {
        Map<String, Object> config = config();
        String id = requiredId(firstNonBlank(stringValue(payload.get("id")), sourceId), "数据源 ID");
        List<Map<String, Object>> rows = listValue(config.get("dataSources"));
        Map<String, Object> next = existingOrDefault(rows, id);
        next.put("id", id);
        putOrDefault(next, "individualId", firstNonBlank(stringValue(payload.get("individualId")), dataSourceInstanceId(id)));
        putRequired(next, "label", payload, "数据源名称");
        putRequired(next, "type", payload, "数据源类型");
        putOrDefault(next, "samplePath", firstNonBlank(stringValue(payload.get("samplePath")), stringValue(next.get("samplePath"))));
        putOrDefault(next, "jdbcUrl", firstNonBlank(stringValue(payload.get("jdbcUrl")), stringValue(next.get("jdbcUrl"))));
        putOrDefault(next, "username", firstNonBlank(stringValue(payload.get("username")), stringValue(next.get("username"))));
        putOrDefault(next, "password", firstNonBlank(stringValue(payload.get("password")), stringValue(next.get("password"))));
        putOrDefault(next, "productionProfile", firstNonBlank(stringValue(payload.get("productionProfile")), stringValue(next.get("productionProfile"))));
        putOrDefault(next, "sourceQuery", firstNonBlank(stringValue(payload.get("sourceQuery")), stringValue(next.get("sourceQuery"))));
        putOrDefault(next, "status", firstNonBlank(stringValue(payload.get("status")), "configured"));
        next.put("columns", stringList(payload.get("columns")).isEmpty() ? stringList(next.get("columns")) : stringList(payload.get("columns")));
        validateDataSource(next);
        upsertById(config, "dataSources", next);
        return writeMutationResponse(config, "data_source_saved", id);
    }

    public synchronized Map<String, Object> deleteDataSource(String sourceId) {
        Map<String, Object> config = config();
        String id = requiredId(sourceId, "数据源 ID");
        List<String> references = listValue(config.get("mappingRules")).stream()
                .filter(row -> id.equals(stringValue(row.get("dataSourceId"))))
                .map(row -> stringValue(row.get("id")))
                .sorted()
                .toList();
        if (!references.isEmpty()) {
            throw new IllegalArgumentException("数据源仍被 Mapping 规则引用，不能删除: " + String.join(", ", references));
        }
        deleteById(config, "dataSources", id);
        return writeMutationResponse(config, "data_source_deleted", id);
    }

    public Map<String, Object> mappings() {
        Map<String, Object> config = config();
        Map<String, Object> response = baseResponse("mapping", config);
        response.put("mappingProject", config.getOrDefault("mappingProject", Map.of()));
        response.put("dataSources", listValue(config.get("dataSources")).stream()
                .map(this::enrichedDataSource)
                .toList());
        response.put("mappingRules", listValue(config.get("mappingRules")));
        response.put("rdfPreview", rdfPreview(config));
        response.put("validation", mappingValidation(config));
        response.put("exportProfiles", List.of("internal DSL", "R2RML-ready", "RML-ready"));
        response.put("jobActions", Map.of(
                "preview", "/api/workbench/jobs/rdf/preview",
                "run", "/api/workbench/jobs/rdf/run"));
        return response;
    }

    public synchronized Map<String, Object> upsertMappingRule(String ruleId, Map<String, Object> payload) {
        Map<String, Object> config = config();
        String id = requiredId(firstNonBlank(stringValue(payload.get("id")), ruleId), "Mapping 规则 ID");
        List<Map<String, Object>> rows = listValue(config.get("mappingRules"));
        Map<String, Object> next = existingOrDefault(rows, id);
        next.put("id", id);
        putRequired(next, "label", payload, "Mapping 规则名称");
        putRequired(next, "type", payload, "Mapping 类型");
        putRequired(next, "dataSourceId", payload, "数据源 ID");
        putRequired(next, "sourceEntity", payload, "源实体");
        putRequired(next, "sourceQuery", payload, "源查询");
        putRequired(next, "iriTemplate", payload, "IRI 模板");
        putRequired(next, "targetPattern", payload, "目标模式");
        putOrDefault(next, "joinCondition", firstNonBlank(stringValue(payload.get("joinCondition")), stringValue(next.get("joinCondition"))));
        List<String> transforms = stringList(payload.get("transforms"));
        next.put("transforms", transforms.isEmpty() ? stringList(next.get("transforms")) : transforms);
        List<String> dictionaryConversions = stringList(payload.get("dictionaryConversions"));
        next.put("dictionaryConversions", dictionaryConversions.isEmpty() ? stringList(next.get("dictionaryConversions")) : dictionaryConversions);
        List<String> unitConversions = stringList(payload.get("unitConversions"));
        next.put("unitConversions", unitConversions.isEmpty() ? stringList(next.get("unitConversions")) : unitConversions);
        validateMappingRule(config, next);
        upsertById(config, "mappingRules", next);
        return writeMutationResponse(config, "mapping_rule_saved", id);
    }

    public synchronized Map<String, Object> deleteMappingRule(String ruleId) {
        Map<String, Object> config = config();
        String id = requiredId(ruleId, "Mapping 规则 ID");
        deleteById(config, "mappingRules", id);
        return writeMutationResponse(config, "mapping_rule_deleted", id);
    }

    public Map<String, Object> reasoning() {
        Map<String, Object> config = config();
        Map<String, Object> rule = activeReasoningRule(config);
        MaterializationPlan plan = materializationPlan(config);
        RuleChain chain = ruleChain(rule);
        Map<String, Object> response = baseResponse("reasoning", config);
        response.put("reasoningRules", listValue(config.get("reasoningRules")));
        response.put("jobs", config.getOrDefault("jobs", Map.of()));
        response.put("previewFacts", inferenceEvidenceRows(plan, rule, "inferred-preview"));
        response.put("traceability", traceability(config, rule, "reasoning-view"));
        response.put("materializedFacts", impactRows("", "", rule));
        response.put("chainCases", chainCases(plan));
        response.put("queryTimeAudit", Map.of(
                "method", "SPARQL property path",
                "path", firstNonBlank(stringValue(rule.get("sparqlPath")), chain.auditPath()),
                "purpose", "不重新定义事实，只用于验证物化结论和展示路径证据"));
        response.put("engineRoadmap", List.of("MVP configurable relation-chain", "Jena/SHACL Rules", "GraphDB/Stardog/RDFox adapter"));
        response.put("jobActions", Map.of(
                "preview", "/api/workbench/jobs/inference/preview",
                "run", "/api/workbench/jobs/inference/run",
                "mode", "materialize " + chain.inferredPredicate() + " into ABox Turtle, then reload RDF4J"));
        return response;
    }

    public Map<String, Object> reasoningChains(String material, String workOrder, String product) {
        Map<String, Object> config = config();
        MaterializationPlan plan = materializationPlan(config);
        Map<String, Object> rule = activeReasoningRule(config);
        RuleChain chain = ruleChain(rule);
        String materialId = normalizedInstanceId(material, chain.sourceClass());
        String workOrderId = normalizedInstanceId(workOrder, chain.bridgeClass());
        String productId = normalizedInstanceId(product, chain.targetClass());
        List<Map<String, Object>> proofs = chainProofRows(plan, rule, materialId, workOrderId, productId);

        Map<String, Object> response = baseResponse("reasoning_chains", config);
        response.put("filters", Map.of(
                "material", materialId,
                "workOrder", workOrderId,
                "product", productId));
        response.put("summary", Map.of(
                "sourceObjectCount", plan.objects().size(),
                "explicitRelationCount", plan.explicitRelations().size(),
                "inferredImpactCount", plan.impacts().size(),
                "matchedProofCount", proofs.size(),
                "ruleId", stringValue(rule.get("id"))));
        response.put("proofs", proofs);
        response.put("ruleEvidence", ruleEvidence(rule));
        response.put("traceability", traceability(config, rule, "live-chain-proof"));
        response.put("explanation", proofs.isEmpty()
                ? Map.of(
                        "answer", "当前源数据和规则没有推出这条 OCAP 链路。",
                        "factPolicy", "只有当 source-bridge 与 bridge-target 两条显式事实同时存在，规则才会推出 source-target。")
                : chainExplanation(proofs.get(0)));
        return response;
    }

    public synchronized Map<String, Object> upsertReasoningRule(String ruleId, Map<String, Object> payload) {
        Map<String, Object> config = config();
        String id = requiredId(firstNonBlank(stringValue(payload.get("id")), ruleId), "推理规则 ID");
        List<Map<String, Object>> rows = listValue(config.get("reasoningRules"));
        Map<String, Object> next = existingOrDefault(rows, id);
        next.put("id", id);
        putRequired(next, "label", payload, "推理规则名称");
        putRequired(next, "type", payload, "推理规则类型");
        putOrDefault(next, "status", firstNonBlank(stringValue(payload.get("status")), "enabled"));
        putOrDefault(next, "version", firstNonBlank(stringValue(payload.get("version")), "v1"));
        List<String> premise = stringList(payload.get("premise"));
        next.put("premise", premise.isEmpty() ? stringList(next.get("premise")) : premise);
        List<String> conditions = stringList(payload.get("conditions"));
        next.put("conditions", conditions.isEmpty() ? stringList(next.get("conditions")) : conditions);
        putOrDefault(next, "timeWindow", firstNonBlank(stringValue(payload.get("timeWindow")), stringValue(next.get("timeWindow"))));
        List<String> testCases = stringList(payload.get("testCases"));
        next.put("testCases", testCases.isEmpty() ? stringList(next.get("testCases")) : testCases);
        putRequired(next, "conclusion", payload, "规则结论");
        next.put("materialization", booleanValue(payload.get("materialization"), booleanValue(next.get("materialization"), true)));
        putOrDefault(next, "sparqlPath", firstNonBlank(stringValue(payload.get("sparqlPath")), stringValue(next.get("sparqlPath"))));
        validateReasoningRule(next);
        upsertById(config, "reasoningRules", next);
        return writeMutationResponse(config, "reasoning_rule_saved", id);
    }

    public synchronized Map<String, Object> deleteReasoningRule(String ruleId) {
        Map<String, Object> config = config();
        String id = requiredId(ruleId, "推理规则 ID");
        String jobRuleId = stringValue(mapValue(mapValue(config.get("jobs")).get("inference")).get("ruleId"));
        if (id.equals(jobRuleId)) {
            throw new IllegalArgumentException("推理规则仍被 inference job 引用，不能删除: " + id);
        }
        deleteById(config, "reasoningRules", id);
        return writeMutationResponse(config, "reasoning_rule_deleted", id);
    }

    public Map<String, Object> rdfJobPreview() {
        Map<String, Object> config = config();
        MaterializationPlan plan = materializationPlan(config);
        Map<String, Object> response = baseResponse("rdf_job_preview", config);
        response.put("mappingProject", config.getOrDefault("mappingProject", Map.of()));
        response.put("explicitFacts", plan.explicitPreview());
        response.put("summary", Map.of(
                "businessObjectCount", plan.objects().size(),
                "explicitRelationCount", plan.explicitRelations().size(),
                "explicitTripleCount", plan.explicitTripleCount()));
        response.put("outputPath", instancesPath.toString());
        return response;
    }

    public synchronized Map<String, Object> runRdfJob() {
        Map<String, Object> config = config();
        MaterializationPlan plan = materializationPlan(config);
        writeAbox(config, plan, false);
        Map<String, Object> graph = semanticGraphService.reloadDefault();
        Map<String, Object> response = baseResponse("rdf_job_run", config);
        response.put("status", "completed");
        response.put("outputPath", instancesPath.toString());
        response.put("summary", Map.of(
                "businessObjectCount", plan.objects().size(),
                "explicitRelationCount", plan.explicitRelations().size(),
                "explicitTripleCount", plan.explicitTripleCount(),
                "inferenceIncluded", false));
        response.put("graph", graph);
        return response;
    }

    public Map<String, Object> inferenceJobPreview() {
        Map<String, Object> config = config();
        MaterializationPlan plan = materializationPlan(config);
        Map<String, Object> rule = activeReasoningRule(config);
        Map<String, Object> response = baseResponse("inference_job_preview", config);
        response.put("status", "preview");
        response.put("writePolicy", "no ABox write; no repository reload");
        response.put("rule", rule);
        response.put("traceability", traceability(config, rule, "preview-no-write"));
        response.put("evidenceRows", inferenceEvidenceRows(plan, rule, "inferred-preview"));
        response.put("summary", Map.of(
                "businessObjectCount", plan.objects().size(),
                "explicitRelationCount", plan.explicitRelations().size(),
                "inferredImpactCount", plan.impacts().size(),
                "evidenceCount", plan.impacts().size(),
                "materialization", false));
        return response;
    }

    public synchronized Map<String, Object> runInferenceJob() {
        Map<String, Object> config = config();
        MaterializationPlan plan = materializationPlan(config);
        Map<String, Object> rule = activeReasoningRule(config);
        writeAbox(config, plan, true);
        Map<String, Object> graph = semanticGraphService.reloadDefault();
        Map<String, Object> response = baseResponse("inference_job_run", config);
        response.put("status", "completed");
        response.put("outputPath", instancesPath.toString());
        response.put("summary", Map.of(
                "businessObjectCount", plan.objects().size(),
                "explicitRelationCount", plan.explicitRelations().size(),
                "inferredImpactCount", plan.impacts().size(),
                "evidenceCount", plan.impacts().size()));
        response.put("traceability", traceability(config, rule, "materialize-write-abox"));
        response.put("evidenceRows", inferenceEvidenceRows(plan, rule, "inferred-materialized"));
        response.put("materializedFacts", impactRows("", "", rule));
        response.put("graph", graph);
        return response;
    }

    public Map<String, Object> queryExplanation(String question) {
        Map<String, Object> config = config();
        Map<String, Object> rule = activeReasoningRule(config);
        MaterializationPlan plan = materializationPlan(config);
        RuleChain chain = ruleChain(rule);
        String normalizedQuestion = firstNonBlank(question, queryPlanValue(config, "sampleQuestion"));
        String materialId = instanceIdMentionedInQuestion(plan, chain.sourceClass(), normalizedQuestion);
        String productId = instanceIdMentionedInQuestion(plan, chain.targetClass(), normalizedQuestion);
        String generatedSparql = generatedSparql(materialId, productId, rule);
        List<Map<String, Object>> results = new ArrayList<>(impactRows(materialId, productId, rule));

        Map<String, Object> response = baseResponse("query_explanation", config);
        response.put("question", normalizedQuestion);
        response.put("recognizedIntent", firstNonBlank(queryPlanValue(config, "intent"), "ocap-chain-explanation"));
        response.put("recognizedEntities", Map.of(
                "source", firstNonBlank(materialId, "any"),
                "bridge", "any",
                "target", firstNonBlank(productId, "any")));
        response.put("llmBoundary", queryPlanValue(config, "llmBoundary"));
        response.put("toolCalls", List.of(
                "ontology.schema",
                "query.generate-sparql",
                "rdf4j.execute-sparql",
                "reasoning.evidence-lookup",
                "llm.compose-explanation"));
        response.put("generatedSparql", generatedSparql);
        response.put("queryPlan", queryPlan(config, normalizedQuestion, materialId, productId, generatedSparql));
        response.put("results", results);
        response.put("defaultChain", defaultChain(plan));
        response.put("chainCases", chainCases(plan));
        response.put("factBreakdown", factBreakdown(results, rule));
        response.put("evidencePath", queryEvidencePath(results, rule));
        response.put("ruleEvidence", ruleEvidence(rule));
        response.put("explanation", explanation(results, rule));
        response.put("traceability", traceability(config, rule, "query-explanation"));
        response.put("provenance", Map.of(
                "mappingProject", mapValue(config.get("mappingProject")).getOrDefault("id", ""),
                "rdfJob", mapValue(mapValue(config.get("jobs")).get("rdf")).getOrDefault("id", ""),
                "inferenceJob", mapValue(mapValue(config.get("jobs")).get("inference")).getOrDefault("id", ""),
                "rule", stringValue(rule.get("id"))));
        return response;
    }

    public Map<String, Object> exports() {
        Map<String, Object> response = baseResponse("exports", config());
        response.put("artifacts", ontologyQualityService.activeOntology().getOrDefault("artifacts", List.of()));
        response.put("mappingArtifacts", mappingExportArtifacts());
        response.put("standardTargets", List.of("OWL/RDFXML", "Turtle", "SHACL", "ABox Turtle", "internal Mapping DSL", "R2RML", "RML"));
        response.put("protegeCompatibility", "OWL/RDFXML and Turtle artifacts can be opened by Protege for expert review.");
        return response;
    }

    public MappingExportArtifact mappingExport(String artifactId) {
        Map<String, Object> config = config();
        return switch (stringValue(artifactId).toLowerCase()) {
            case "mapping-dsl" -> new MappingExportArtifact(
                    "mapping-dsl",
                    "OCAP Mapping DSL",
                    "ocap-mapping-dsl.yaml",
                    "application/yaml",
                    mappingDsl(config));
            case "r2rml" -> new MappingExportArtifact(
                    "r2rml",
                    "R2RML Turtle",
                    "ocap-r2rml.ttl",
                    "text/turtle",
                    r2rmlTurtle(config));
            case "rml" -> new MappingExportArtifact(
                    "rml",
                    "RML Turtle",
                    "ocap-rml.ttl",
                    "text/turtle",
                    rmlTurtle(config));
            default -> throw new IllegalArgumentException("不支持的 Mapping 导出物: " + artifactId);
        };
    }

    private List<Map<String, Object>> mappingExportArtifacts() {
        return List.of(
                mappingArtifact("mapping-dsl", "OCAP Mapping DSL", "YAML", "内部 Mapping 配置，可被 RDF 生成作业直接使用。"),
                mappingArtifact("r2rml", "R2RML Turtle", "Turtle", "面向关系数据库的 W3C R2RML 映射草案。"),
                mappingArtifact("rml", "RML Turtle", "Turtle", "面向 CSV/文件源的 RML 映射草案。"));
    }

    private Map<String, Object> mappingArtifact(String id, String label, String format, String description) {
        String url = "/api/workbench/exports/" + id;
        return Map.of(
                "id", id,
                "label", label,
                "format", format,
                "description", description,
                "previewUrl", url,
                "downloadUrl", url + "?download=true");
    }

    private String mappingDsl(Map<String, Object> config) {
        Map<String, Object> dsl = new LinkedHashMap<>();
        dsl.put("version", config.getOrDefault("version", "ocap-semantic-workbench-v1"));
        dsl.put("sourceReport", config.getOrDefault("sourceReport", "docs/mes-ontology-llm-design-report.md"));
        dsl.put("namespace", namespace);
        dsl.put("method", config.getOrDefault("method", Map.of()));
        dsl.put("mappingProject", config.getOrDefault("mappingProject", Map.of()));
        dsl.put("dataSources", listValue(config.get("dataSources")));
        dsl.put("mappingRules", listValue(config.get("mappingRules")));
        dsl.put("rdfJob", mapValue(mapValue(config.get("jobs")).get("rdf")));
        dsl.put("factBoundary", "Mapping DSL only generates explicit RDF facts; inferred facts are produced by reasoning jobs.");
        return yamlDump(dsl);
    }

    private String r2rmlTurtle(Map<String, Object> config) {
        Map<String, Map<String, Object>> dataSources = dataSourcesById(config);
        StringBuilder ttl = mappingPrefixes();
        ttl.append("# Generated from ontology/workbench/ocap-semantic-workbench-v1.yaml\n");
        ttl.append("# Internal Mapping DSL -> R2RML export profile.\n\n");
        for (Map<String, Object> rule : listValue(config.get("mappingRules"))) {
            appendR2rmlRule(ttl, rule, dataSources.get(stringValue(rule.get("dataSourceId"))));
        }
        return ttl.toString();
    }

    private String rmlTurtle(Map<String, Object> config) {
        Map<String, Map<String, Object>> dataSources = dataSourcesById(config);
        StringBuilder ttl = mappingPrefixes();
        ttl.append("@prefix rml: <http://semweb.mmlab.be/ns/rml#> .\n");
        ttl.append("@prefix ql: <http://semweb.mmlab.be/ns/ql#> .\n");
        ttl.append("# Generated from ontology/workbench/ocap-semantic-workbench-v1.yaml\n");
        ttl.append("# Internal Mapping DSL -> RML export profile for configured source facts.\n\n");
        for (Map<String, Object> rule : listValue(config.get("mappingRules"))) {
            appendRmlRule(ttl, rule, dataSources.get(stringValue(rule.get("dataSourceId"))));
        }
        return ttl.toString();
    }

    private StringBuilder mappingPrefixes() {
        StringBuilder ttl = new StringBuilder();
        ttl.append("@prefix rr: <http://www.w3.org/ns/r2rml#> .\n");
        ttl.append("@prefix bm: <").append(namespace).append("> .\n");
        ttl.append("@prefix map: <urn:keyang:mapping:> .\n");
        ttl.append("@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .\n");
        ttl.append("@prefix xsd: <http://www.w3.org/2001/XMLSchema#> .\n\n");
        return ttl;
    }

    private void appendR2rmlRule(StringBuilder ttl, Map<String, Object> rule, Map<String, Object> dataSource) {
        String id = stringValue(rule.get("id"));
        MappingShape shape = mappingShape(rule);
        ttl.append("map:").append(id).append(" a rr:TriplesMap ;\n");
        ttl.append("  rdfs:label \"").append(escape(stringValue(rule.get("label")))).append("\"@zh ;\n");
        ttl.append("  rr:logicalTable [ rr:sqlQuery \"")
                .append(escape(firstNonBlank(stringValue(mapValue(dataSource).get("sourceQuery")), stringValue(rule.get("sourceQuery")))))
                .append("\" ] ;\n");
        ttl.append("  rr:subjectMap [\n");
        ttl.append("    rr:template \"").append(escape(absoluteTemplate(shape.subjectTemplate()))).append("\" ;\n");
        ttl.append("    rr:class bm:").append(shape.subjectClass()).append("\n");
        ttl.append("  ]");
        if (shape.relation()) {
            ttl.append(" ;\n");
            ttl.append("  rr:predicateObjectMap [\n");
            ttl.append("    rr:predicate bm:").append(shape.predicate()).append(" ;\n");
            ttl.append("    rr:objectMap [ rr:template \"").append(escape(absoluteTemplate(shape.objectTemplate()))).append("\" ]\n");
            ttl.append("  ]");
        } else if (!shape.identifierColumn().isBlank()) {
            ttl.append(" ;\n");
            ttl.append("  rr:predicateObjectMap [\n");
            ttl.append("    rr:predicate bm:hasOcapIdentifier ;\n");
            ttl.append("    rr:objectMap [ rr:column \"").append(escape(shape.identifierColumn())).append("\" ]\n");
            ttl.append("  ]");
        }
        ttl.append(" .\n");
        appendMappingComment(ttl, rule, dataSource);
    }

    private void appendRmlRule(StringBuilder ttl, Map<String, Object> rule, Map<String, Object> dataSource) {
        String id = stringValue(rule.get("id"));
        MappingShape shape = mappingShape(rule);
        ttl.append("map:").append(id).append(" a rr:TriplesMap ;\n");
        ttl.append("  rdfs:label \"").append(escape(stringValue(rule.get("label")))).append("\"@zh ;\n");
        Map<String, Object> source = mapValue(dataSource);
        ttl.append("  rml:logicalSource [\n");
        ttl.append("    rml:source \"")
                .append(escape(firstNonBlank(
                        stringValue(source.get("samplePath")),
                        stringValue(source.get("jdbcUrl")),
                        stringValue(source.get("productionProfile")))))
                .append("\" ;\n");
        ttl.append("    rml:referenceFormulation ql:CSV\n");
        ttl.append("  ] ;\n");
        ttl.append("  rr:subjectMap [\n");
        ttl.append("    rr:template \"").append(escape(absoluteTemplate(shape.subjectTemplate()))).append("\" ;\n");
        ttl.append("    rr:class bm:").append(shape.subjectClass()).append("\n");
        ttl.append("  ]");
        if (shape.relation()) {
            ttl.append(" ;\n");
            ttl.append("  rr:predicateObjectMap [\n");
            ttl.append("    rr:predicate bm:").append(shape.predicate()).append(" ;\n");
            ttl.append("    rr:objectMap [ rr:template \"").append(escape(absoluteTemplate(shape.objectTemplate()))).append("\" ]\n");
            ttl.append("  ]");
        } else if (!shape.identifierColumn().isBlank()) {
            ttl.append(" ;\n");
            ttl.append("  rr:predicateObjectMap [\n");
            ttl.append("    rr:predicate bm:hasOcapIdentifier ;\n");
            ttl.append("    rr:objectMap [ rml:reference \"").append(escape(shape.identifierColumn())).append("\" ]\n");
            ttl.append("  ]");
        }
        ttl.append(" .\n");
        appendMappingComment(ttl, rule, dataSource);
    }

    private void appendMappingComment(StringBuilder ttl, Map<String, Object> rule, Map<String, Object> dataSource) {
        ttl.append("# sourceEntity: ").append(stringValue(rule.get("sourceEntity"))).append("\n");
        ttl.append("# dataSource: ").append(stringValue(rule.get("dataSourceId")));
        String profile = stringValue(mapValue(dataSource).get("productionProfile"));
        if (!profile.isBlank()) {
            ttl.append(" / ").append(profile);
        }
        ttl.append("\n");
        String joinCondition = stringValue(rule.get("joinCondition"));
        if (!joinCondition.isBlank()) {
            ttl.append("# joinCondition: ").append(joinCondition).append("\n");
        }
        for (Object transform : scalarList(rule.get("transforms"))) {
            ttl.append("# transform: ").append(stringValue(transform)).append("\n");
        }
        for (Object conversion : scalarList(rule.get("dictionaryConversions"))) {
            ttl.append("# dictionaryConversion: ").append(stringValue(conversion)).append("\n");
        }
        for (Object conversion : scalarList(rule.get("unitConversions"))) {
            ttl.append("# unitConversion: ").append(stringValue(conversion)).append("\n");
        }
        ttl.append("\n");
    }

    private MappingShape mappingShape(Map<String, Object> rule) {
        String type = stringValue(rule.get("type"));
        String iriTemplate = stringValue(rule.get("iriTemplate"));
        String targetPattern = stringValue(rule.get("targetPattern"));
        if (type.contains("relation")) {
            String subjectTemplate = firstNonBlank(before(iriTemplate, "->"), patternPart(targetPattern, 0));
            String objectTemplate = firstNonBlank(after(iriTemplate, "->"), patternPart(targetPattern, 2));
            String predicate = firstNonBlank(patternPart(targetPattern, 1), "relatedTo");
            String subjectClass = classFromPattern(patternPart(targetPattern, 0), "OCAPObject");
            String objectClass = classFromPattern(patternPart(targetPattern, 2), "OCAPObject");
            return new MappingShape(subjectTemplate.trim(), subjectClass, true, predicate, objectTemplate.trim(), objectClass, "");
        }

        String subjectTemplate = firstNonBlank(iriTemplate, patternPart(targetPattern, 0));
        String subjectClass = classMappingClass(targetPattern);
        String identifierColumn = firstNonBlank(targetAfter(targetPattern, "hasOcapIdentifier"), targetAfter(targetPattern, "hasObjectIdentifier"));
        return new MappingShape(subjectTemplate.trim(), subjectClass, false, "", "", "", identifierColumn);
    }

    private String classMappingClass(String targetPattern) {
        String explicitClass = targetAfter(targetPattern, "rdf:type");
        if (!explicitClass.isBlank()) {
            return safeToken(explicitClass);
        }
        return classFromPattern(patternPart(targetPattern, 0), "OCAPObject");
    }

    private String targetAfter(String targetPattern, String marker) {
        String[] clauses = stringValue(targetPattern).split(";");
        for (String clause : clauses) {
            String[] tokens = clause.trim().split("\\s+");
            for (int i = 0; i < tokens.length - 1; i++) {
                if (marker.equals(tokens[i])) {
                    return tokens[i + 1].replaceAll("[^A-Za-z0-9_\\-]", "");
                }
            }
        }
        return "";
    }

    private String patternPart(String targetPattern, int index) {
        String[] tokens = stringValue(targetPattern).split("\\s+");
        if (index < 0 || index >= tokens.length) {
            return "";
        }
        return tokens[index];
    }

    private String classFromPattern(String value, String fallback) {
        String token = stringValue(value).split("/", 2)[0];
        token = token.replaceAll("[^A-Za-z0-9_\\-]", "");
        return token.isBlank() ? fallback : token;
    }

    private String before(String value, String delimiter) {
        int index = stringValue(value).indexOf(delimiter);
        return index < 0 ? "" : value.substring(0, index).trim();
    }

    private String after(String value, String delimiter) {
        int index = stringValue(value).indexOf(delimiter);
        return index < 0 ? "" : value.substring(index + delimiter.length()).trim();
    }

    private String absoluteTemplate(String template) {
        String value = stringValue(template).trim();
        if (value.startsWith("http://") || value.startsWith("https://")) {
            return value;
        }
        String base = namespace.replaceAll("[#/]+$", "") + "/resource";
        return base + (value.startsWith("/") ? value : "/" + value);
    }

    private Map<String, Map<String, Object>> dataSourcesById(Map<String, Object> config) {
        Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        for (Map<String, Object> source : listValue(config.get("dataSources"))) {
            rows.put(stringValue(source.get("id")), source);
        }
        return rows;
    }

    private Map<String, Object> writeMutationResponse(Map<String, Object> config, String action, String id) {
        Path backup = backupWorkbench();
        writeConfig(config);
        Map<String, Object> response = baseResponse(action, config);
        response.put("action", action);
        response.put("id", id);
        response.put("sourcePath", workbenchPath.toString());
        response.put("backupPath", backup.toString());
        response.put("summary", Map.of(
                "dataSourceCount", listValue(config.get("dataSources")).size(),
                "mappingRuleCount", listValue(config.get("mappingRules")).size(),
                "reasoningRuleCount", listValue(config.get("reasoningRules")).size()));
        return response;
    }

    private Path backupWorkbench() {
        try {
            Path backupDir = workbenchPath.resolveSibling("backups");
            Files.createDirectories(backupDir);
            String timestamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").format(java.time.LocalDateTime.now());
            Path backupPath = backupDir.resolve(workbenchPath.getFileName() + "." + timestamp + ".bak");
            Files.copy(workbenchPath, backupPath, StandardCopyOption.REPLACE_EXISTING);
            return backupPath;
        } catch (Exception exc) {
            throw new IllegalStateException("备份工作台配置失败: " + exc.getMessage(), exc);
        }
    }

    private void writeConfig(Map<String, Object> config) {
        try {
            Files.writeString(workbenchPath, yamlDump(config), StandardCharsets.UTF_8);
        } catch (Exception exc) {
            throw new IllegalStateException("写入工作台配置失败: " + exc.getMessage(), exc);
        }
    }

    private String yamlDump(Map<String, Object> value) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setIndent(2);
        options.setIndicatorIndent(1);
        options.setWidth(160);
        return new Yaml(options).dump(value);
    }

    private Map<String, Object> existingOrDefault(List<Map<String, Object>> rows, String id) {
        return rows.stream()
                .filter(row -> id.equals(stringValue(row.get("id"))))
                .findFirst()
                .map(LinkedHashMap::new)
                .orElseGet(LinkedHashMap::new);
    }

    private void upsertById(Map<String, Object> config, String section, Map<String, Object> row) {
        String id = stringValue(row.get("id"));
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean replaced = false;
        for (Map<String, Object> existing : listValue(config.get(section))) {
            if (id.equals(stringValue(existing.get("id")))) {
                rows.add(row);
                replaced = true;
            } else {
                rows.add(existing);
            }
        }
        if (!replaced) {
            rows.add(row);
        }
        config.put(section, rows);
    }

    private void deleteById(Map<String, Object> config, String section, String id) {
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean removed = false;
        for (Map<String, Object> existing : listValue(config.get(section))) {
            if (id.equals(stringValue(existing.get("id")))) {
                removed = true;
            } else {
                rows.add(existing);
            }
        }
        if (!removed) {
            throw new IllegalArgumentException("配置不存在，无法删除: " + id);
        }
        config.put(section, rows);
    }

    private void validateDataSource(Map<String, Object> row) {
        requiredId(stringValue(row.get("id")), "数据源 ID");
        if (stringValue(row.get("label")).isBlank()) {
            throw new IllegalArgumentException("数据源名称不能为空。");
        }
        if (stringValue(row.get("type")).isBlank()) {
            throw new IllegalArgumentException("数据源类型不能为空。");
        }
        if (stringValue(row.get("samplePath")).isBlank()
                && stringValue(row.get("jdbcUrl")).isBlank()
                && stringValue(row.get("productionProfile")).isBlank()) {
            throw new IllegalArgumentException("数据源必须配置 samplePath、jdbcUrl 或 productionProfile。");
        }
    }

    private void validateMappingRule(Map<String, Object> config, Map<String, Object> row) {
        requiredId(stringValue(row.get("id")), "Mapping 规则 ID");
        Set<String> dataSourceIds = new LinkedHashSet<>();
        for (Map<String, Object> source : listValue(config.get("dataSources"))) {
            dataSourceIds.add(stringValue(source.get("id")));
        }
        String dataSourceId = stringValue(row.get("dataSourceId"));
        if (!dataSourceIds.contains(dataSourceId)) {
            throw new IllegalArgumentException("Mapping 规则引用了不存在的数据源: " + dataSourceId);
        }
        for (String key : List.of("label", "type", "sourceEntity", "sourceQuery", "iriTemplate", "targetPattern")) {
            if (stringValue(row.get(key)).isBlank()) {
                throw new IllegalArgumentException("Mapping 规则缺少必填字段: " + key);
            }
        }
        if (stringList(row.get("dictionaryConversions")).isEmpty()) {
            throw new IllegalArgumentException("Mapping 规则 dictionaryConversions 不能为空。");
        }
        if (stringList(row.get("unitConversions")).isEmpty()) {
            throw new IllegalArgumentException("Mapping 规则 unitConversions 不能为空。");
        }
    }

    private void validateReasoningRule(Map<String, Object> row) {
        requiredId(stringValue(row.get("id")), "推理规则 ID");
        for (String key : List.of("label", "type", "status", "version", "conclusion")) {
            if (stringValue(row.get(key)).isBlank()) {
                throw new IllegalArgumentException("推理规则缺少必填字段: " + key);
            }
        }
        if (stringList(row.get("premise")).isEmpty()) {
            throw new IllegalArgumentException("推理规则 premise 不能为空。");
        }
        if (stringList(row.get("conditions")).isEmpty()) {
            throw new IllegalArgumentException("推理规则 conditions 不能为空。");
        }
        if (stringValue(row.get("timeWindow")).isBlank()) {
            throw new IllegalArgumentException("推理规则 timeWindow 不能为空。");
        }
        if (stringList(row.get("testCases")).isEmpty()) {
            throw new IllegalArgumentException("推理规则 testCases 不能为空。");
        }
    }

    private String requiredId(String value, String label) {
        String id = stringValue(value).trim();
        if (id.isBlank()) {
            throw new IllegalArgumentException(label + " 不能为空。");
        }
        if (!CONFIG_ID.matcher(id).matches()) {
            throw new IllegalArgumentException(label + " 只能包含字母、数字、下划线或短横线，且必须以字母开头: " + id);
        }
        return id;
    }

    private void putRequired(Map<String, Object> target, String key, Map<String, Object> payload, String label) {
        String value = firstNonBlank(stringValue(payload.get(key)), stringValue(target.get(key)));
        if (value.isBlank()) {
            throw new IllegalArgumentException(label + " 不能为空。");
        }
        target.put(key, value);
    }

    private void putOrDefault(Map<String, Object> target, String key, Object value) {
        String text = stringValue(value);
        if (!text.isBlank()) {
            target.put(key, value);
        }
    }

    private Map<String, Object> baseResponse(String mode, Map<String, Object> config) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("mode", mode);
        response.put("label", config.getOrDefault("label", "MES语义工作台"));
        response.put("version", config.getOrDefault("version", ""));
        response.put("sourceReport", projectRoot.resolve(stringValue(config.getOrDefault("sourceReport", ""))).normalize().toString());
        response.put("generatedAt", OffsetDateTime.now().toString());
        return response;
    }

    private Map<String, Object> enrichedDataSource(Map<String, Object> row) {
        Map<String, Object> enriched = new LinkedHashMap<>(row);
        if (isJdbcDataSource(row)) {
            String sourceQuery = stringValue(row.get("sourceQuery"));
            int rowCount = jdbcRowCount(sourceQuery, row);
            List<Map<String, Object>> sampleRows = readJdbc(sourceQuery, row, 3);
            enriched.put("samplePathAbsolute", stringValue(row.get("jdbcUrl")));
            enriched.put("connectionTarget", firstNonBlank(stringValue(row.get("jdbcUrl")), stringValue(row.get("productionProfile"))));
            enriched.put("columns", sampleRows.isEmpty() ? stringList(row.get("columns")) : new ArrayList<>(sampleRows.get(0).keySet()));
            enriched.put("rowCount", rowCount);
            enriched.put("sampleRows", sampleRows);
            enriched.put("connectionStatus", rowCount > 0 ? "connected" : "query-ready");
            return enriched;
        }
        Path samplePath = projectRoot.resolve(stringValue(row.get("samplePath"))).normalize();
        List<Map<String, Object>> sampleRows = readCsv(samplePath);
        enriched.put("samplePathAbsolute", samplePath.toString());
        enriched.put("rowCount", sampleRows.size());
        enriched.put("sampleRows", sampleRows.stream().limit(3).toList());
        return enriched;
    }

    private List<Map<String, Object>> rdfPreview(Map<String, Object> config) {
        return materializationPlan(config).explicitPreview();
    }

    private Map<String, Object> triple(String subject, String predicate, String object, String origin) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("subject", subject);
        row.put("predicate", predicate);
        row.put("object", object);
        row.put("origin", origin);
        return row;
    }

    private List<Map<String, Object>> mappingValidation(Map<String, Object> config) {
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Map<String, Object>> dataSourcesById = new LinkedHashMap<>();
        for (Map<String, Object> dataSource : listValue(config.get("dataSources"))) {
            dataSourcesById.put(stringValue(dataSource.get("id")), dataSource);
        }
        for (Map<String, Object> rule : listValue(config.get("mappingRules"))) {
            String ruleId = stringValue(rule.get("id"));
            String dataSourceId = stringValue(rule.get("dataSourceId"));
            boolean hasSource = dataSourcesById.containsKey(dataSourceId);
            boolean hasIriTemplate = !stringValue(rule.get("iriTemplate")).isBlank();
            boolean hasTarget = !stringValue(rule.get("targetPattern")).isBlank();
            boolean hasDictionary = !stringList(rule.get("dictionaryConversions")).isEmpty();
            boolean hasUnit = !stringList(rule.get("unitConversions")).isEmpty();
            boolean conversionReady = hasDictionary && hasUnit;
            rows.add(Map.of(
                    "ruleId", ruleId,
                    "status", hasSource && hasIriTemplate && hasTarget && conversionReady ? "pass" : "fail",
                    "checks", List.of(
                            "dataSource=" + (hasSource ? "pass" : "missing"),
                            "iriTemplate=" + (hasIriTemplate ? "pass" : "missing"),
                            "targetPattern=" + (hasTarget ? "pass" : "missing"),
                            "dictionaryConversion=" + (hasDictionary ? "pass" : "missing"),
                            "unitConversion=" + (hasUnit ? "pass" : "missing"))));
        }
        return rows;
    }

    private MaterializationPlan materializationPlan(Map<String, Object> config) {
        Map<String, Map<String, Object>> sourceById = new LinkedHashMap<>();
        for (Map<String, Object> dataSource : listValue(config.get("dataSources"))) {
            sourceById.put(stringValue(dataSource.get("id")), dataSource);
        }

        Map<String, BusinessObject> objects = new LinkedHashMap<>();
        List<RelationFact> explicitRelations = new ArrayList<>();

        for (Map<String, Object> rule : listValue(config.get("mappingRules"))) {
            MappingShape shape = mappingShape(rule);
            Map<String, Object> dataSource = sourceById.get(stringValue(rule.get("dataSourceId")));
            List<Map<String, Object>> rows = readDataSourceRows(dataSource, rule);
            if (rows.isEmpty()) {
                continue;
            }

            for (Map<String, Object> sourceRow : rows) {
                if (shape.relation()) {
                    BusinessObject subject = objectFromTemplate(shape.subjectClass(), shape.subjectTemplate(), sourceRow);
                    BusinessObject object = objectFromTemplate(shape.objectClass(), shape.objectTemplate(), sourceRow);
                    if (subject.id().isBlank() || object.id().isBlank() || shape.predicate().isBlank()) {
                        continue;
                    }
                    addObject(objects, subject);
                    addObject(objects, object);
                    explicitRelations.add(new RelationFact(
                            subject.id(),
                            subject.type(),
                            shape.predicate(),
                            object.id(),
                            object.type(),
                            stringValue(rule.get("id")),
                            firstNonBlank(stringValue(rule.get("label")), stringValue(rule.get("id"))),
                            stringValue(rule.get("dataSourceId"))));
                } else {
                    BusinessObject object = objectFromTemplate(shape.subjectClass(), shape.subjectTemplate(), sourceRow);
                    if (!object.id().isBlank()) {
                        addObject(objects, object);
                    }
                }
            }
        }

        Map<String, Object> activeRule = activeReasoningRule(config);
        RuleChain chain = ruleChain(activeRule);
        List<ImpactFact> impacts = "enabled".equalsIgnoreCase(firstNonBlank(stringValue(activeRule.get("status")), "enabled"))
                ? inferImpacts(explicitRelations, chain)
                : List.of();
        return new MaterializationPlan(objects, explicitRelations, impacts, chain);
    }

    private BusinessObject objectFromTemplate(String className, String template, Map<String, Object> row) {
        String normalizedClass = safeToken(className);
        if (normalizedClass.isBlank() || "Unknown".equals(normalizedClass)) {
            return new BusinessObject("", "", "", "", Map.of());
        }
        String identifier = templateIdentifier(template, row);
        if (identifier.isBlank()) {
            return new BusinessObject("", "", "", "", Map.of());
        }
        String label = firstNonBlank(classLabel(normalizedClass), normalizedClass) + " " + identifier;
        return new BusinessObject(normalizedClass + safeToken(identifier), normalizedClass, label, identifier, literalsForClass(normalizedClass, row));
    }

    private String templateIdentifier(String template, Map<String, Object> row) {
        List<String> fields = templateFields(template);
        if (!fields.isEmpty()) {
            for (String field : fields) {
                if (stringValue(row.get(field)).trim().isBlank()) {
                    return "";
                }
            }
            for (int index = fields.size() - 1; index >= 0; index--) {
                String value = stringValue(row.get(fields.get(index))).trim();
                if (!value.isBlank()) {
                    return value;
                }
            }
        }
        String rendered = renderTemplate(template, row)
                .replaceAll("^[/#]+", "")
                .replaceAll("[/#]+$", "");
        int lastSlash = Math.max(rendered.lastIndexOf('/'), rendered.lastIndexOf('#'));
        return lastSlash >= 0 ? rendered.substring(lastSlash + 1) : rendered;
    }

    private List<String> templateFields(String template) {
        List<String> fields = new ArrayList<>();
        var matcher = Pattern.compile("\\{([^}]+)}").matcher(stringValue(template));
        while (matcher.find()) {
            String field = matcher.group(1).trim();
            if (!field.isBlank()) {
                fields.add(field);
            }
        }
        return fields;
    }

    private String renderTemplate(String template, Map<String, Object> row) {
        String rendered = stringValue(template);
        for (String field : templateFields(template)) {
            rendered = rendered.replace("{" + field + "}", stringValue(row.get(field)).trim());
        }
        return rendered;
    }

    private Map<String, String> literalsForClass(String className, Map<String, Object> row) {
        Map<String, String> literals = new LinkedHashMap<>();
        switch (className) {
            case "Lot" -> putLiteral(literals, "hasLotIdentifier", row, "lot_id");
            case "Equipment" -> putLiteral(literals, "hasEquipmentIdentifier", row, "equipment_id");
            case "ProcessStep" -> putLiteral(literals, "hasProcessStepCode", row, "process_step");
            case "AbnormalEvent" -> {
                putLiteral(literals, "hasTimestamp", row, "opened_at");
                putLiteral(literals, "hasEventCode", row, "event_id");
                putLiteralValue(literals, "hasEventType", normalizedEventType(stringValue(row.get("event_type"))));
                putLiteral(literals, "hasSeverity", row, "severity");
            }
            case "OCAPCase" -> {
                putLiteral(literals, "hasOpenedAt", row, "opened_at");
                putLiteral(literals, "hasClosedAt", row, "closed_at");
                putLiteral(literals, "hasCaseStatus", row, "case_status");
                putLiteral(literals, "hasComment", row, "task_description");
            }
            case "MeasurementParameter" -> putLiteral(literals, "hasParameterName", row, "parameter_name");
            case "MeasurementResult" -> putLiteral(literals, "hasMeasuredValue", row, "measured_value");
            case "ControlLimit" -> {
                String limitName = stringValue(row.get("limit_name")).toUpperCase();
                if (limitName.contains("UCL") || limitName.contains("USL") || limitName.contains("UPPER")) {
                    putLiteral(literals, "hasUpperControlLimit", row, "limit_value");
                } else if (limitName.contains("LCL") || limitName.contains("LSL") || limitName.contains("LOWER")) {
                    putLiteral(literals, "hasLowerControlLimit", row, "limit_value");
                } else {
                    putLiteral(literals, "hasTargetValue", row, "limit_value");
                }
            }
            case "OCAPTriggerRule" -> {
                putLiteral(literals, "hasRuleCode", row, "rule_id");
                putLiteralValue(literals, "hasRuleExpression", firstNonBlank(stringValue(row.get("task_description")), stringValue(row.get("scenario_code"))));
            }
            case "OCAPPlan" -> {
                putLiteral(literals, "hasPlanCode", row, "plan_id");
                putLiteral(literals, "hasComment", row, "task_description");
            }
            case "OCAPAction" -> {
                putLiteral(literals, "hasActionCode", row, "action_id");
                putLiteral(literals, "hasActionType", row, "action_type");
            }
            case "ActionExecution" -> {
                putLiteral(literals, "hasActionStatus", row, "action_status");
                putLiteral(literals, "hasDueAt", row, "due_at");
            }
            case "DispositionDecision" -> {
                putLiteralValue(literals, "hasDispositionCode", normalizedDispositionCode(stringValue(row.get("disposition_code"))));
                putLiteral(literals, "hasComment", row, "comment_text");
            }
            default -> {
            }
        }
        return literals;
    }

    private void putLiteral(Map<String, String> literals, String predicate, Map<String, Object> row, String column) {
        putLiteralValue(literals, predicate, stringValue(row.get(column)));
    }

    private void putLiteralValue(Map<String, String> literals, String predicate, String value) {
        String text = stringValue(value).trim();
        if (!text.isBlank()) {
            literals.putIfAbsent(predicate, text);
        }
    }

    private String normalizedEventType(String value) {
        String raw = stringValue(value).toUpperCase();
        if (raw.contains("ALARM")) {
            return "EQUIPMENT_ALARM";
        }
        if (raw.contains("OOS")) {
            return "OOS";
        }
        if (raw.contains("RECIPE") || raw.contains("GOF") || raw.contains("TOOL") || raw.contains("GOLDEN")) {
            return "RECIPE_MISMATCH";
        }
        return "SPC_OOC";
    }

    private String normalizedDispositionCode(String value) {
        String raw = stringValue(value).toUpperCase();
        if (raw.contains("RELEASE")) {
            return "RELEASE";
        }
        if (raw.contains("REMEASURE") || raw.contains("MEAS")) {
            return "REMEASURE";
        }
        if (raw.contains("REWORK")) {
            return "REWORK";
        }
        if (raw.contains("SCRAP")) {
            return "SCRAP";
        }
        if (raw.contains("SPLIT")) {
            return "SPLIT";
        }
        return "CONTINUE_HOLD";
    }

    private boolean decimalProperty(String predicate) {
        return Set.of("hasMeasuredValue", "hasTargetValue", "hasUpperControlLimit", "hasLowerControlLimit").contains(predicate);
    }

    private boolean numericValue(String value) {
        return stringValue(value).matches("-?\\d+(\\.\\d+)?");
    }

    private String classLabel(String className) {
        Map<String, Object> root = domainOntologyService.root();
        Map<String, Object> classConfig = mapValue(mapValue(root.get("classes")).get(className));
        return stringValue(classConfig.get("label"));
    }

    private RuleChain ruleChain(Map<String, Object> rule) {
        List<String> premises = stringList(rule.get("premise"));
        RelationPattern first = premises.isEmpty() ? RelationPattern.empty() : relationPattern(premises.get(0));
        RelationPattern second = premises.size() < 2 ? RelationPattern.empty() : relationPattern(premises.get(1));
        RelationPattern conclusion = relationPattern(stringValue(rule.get("conclusion")));
        return new RuleChain(first, second, conclusion);
    }

    private RelationPattern relationPattern(String expression) {
        String[] tokens = stringValue(expression).trim().replaceAll("\\s+", " ").split(" ");
        if (tokens.length < 3) {
            return RelationPattern.empty();
        }
        return new RelationPattern(safeToken(tokens[0]), safeToken(tokens[1]), safeToken(tokens[2]));
    }

    private List<ImpactFact> inferImpacts(List<RelationFact> explicitRelations, RuleChain chain) {
        if (!chain.valid()) {
            return List.of();
        }
        List<ImpactFact> impacts = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (RelationFact first : explicitRelations) {
            if (!matchesPattern(first, chain.first())) {
                continue;
            }
            for (RelationFact second : explicitRelations) {
                if (!matchesPattern(second, chain.second())) {
                    continue;
                }
                String source = firstNonBlank(endpointForClass(first, chain.sourceClass()), endpointForClass(second, chain.sourceClass()));
                String target = firstNonBlank(endpointForClass(second, chain.targetClass()), endpointForClass(first, chain.targetClass()));
                String bridge = sharedEndpoint(first, second, source, target);
                if (source.isBlank() || target.isBlank() || bridge.isBlank()) {
                    continue;
                }
                String key = source + "__" + chain.inferredPredicate() + "__" + target + "__" + bridge;
                if (!seen.add(key)) {
                    continue;
                }
                impacts.add(new ImpactFact(
                        source,
                        bridge,
                        target,
                        chain.sourceClass(),
                        chain.bridgeClass(),
                        chain.targetClass(),
                        chain.inferredPredicate(),
                        first,
                        second));
            }
        }
        return impacts;
    }

    private boolean matchesPattern(RelationFact fact, RelationPattern pattern) {
        return pattern.valid()
                && pattern.predicate().equals(fact.predicate())
                && pattern.sourceClass().equals(fact.sourceType())
                && pattern.targetClass().equals(fact.targetType());
    }

    private String endpointForClass(RelationFact fact, String className) {
        if (className.equals(fact.sourceType())) {
            return fact.source();
        }
        if (className.equals(fact.targetType())) {
            return fact.target();
        }
        return "";
    }

    private String sharedEndpoint(RelationFact first, RelationFact second, String source, String target) {
        for (String candidate : List.of(first.source(), first.target())) {
            if (candidate.isBlank() || candidate.equals(source) || candidate.equals(target)) {
                continue;
            }
            if (candidate.equals(second.source()) || candidate.equals(second.target())) {
                return candidate;
            }
        }
        return "";
    }

    private Map<String, Object> defaultChain(MaterializationPlan plan) {
        if (plan.impacts().isEmpty()) {
            return Map.of();
        }
        ImpactFact impact = plan.impacts().get(0);
        return chainCase(plan, impact, "默认链路");
    }

    private List<Map<String, Object>> chainCases(MaterializationPlan plan) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ImpactFact impact : plan.impacts()) {
            rows.add(chainCase(plan, impact, rows.isEmpty() ? "有效链路" : "有效链路 " + (rows.size() + 1)));
        }
        return rows;
    }

    private Map<String, Object> chainCase(MaterializationPlan plan, ImpactFact impact, String label) {
        return Map.ofEntries(
                Map.entry("label", label),
                Map.entry("source", objectIdentifier(plan, impact.material())),
                Map.entry("bridge", objectIdentifier(plan, impact.workOrder())),
                Map.entry("target", objectIdentifier(plan, impact.product())),
                Map.entry("sourceId", impact.material()),
                Map.entry("bridgeId", impact.workOrder()),
                Map.entry("targetId", impact.product()),
                Map.entry("sourceLabel", objectLabel(plan, impact.material())),
                Map.entry("bridgeLabel", objectLabel(plan, impact.workOrder())),
                Map.entry("targetLabel", objectLabel(plan, impact.product())),
                Map.entry("sourceClass", impact.materialClass()),
                Map.entry("bridgeClass", impact.workOrderClass()),
                Map.entry("targetClass", impact.productClass()),
                Map.entry("material", objectIdentifier(plan, impact.material())),
                Map.entry("workOrder", objectIdentifier(plan, impact.workOrder())),
                Map.entry("product", objectIdentifier(plan, impact.product())),
                Map.entry("materialId", impact.material()),
                Map.entry("workOrderId", impact.workOrder()),
                Map.entry("productId", impact.product()),
                Map.entry("materialLabel", objectLabel(plan, impact.material())),
                Map.entry("workOrderLabel", objectLabel(plan, impact.workOrder())),
                Map.entry("productLabel", objectLabel(plan, impact.product())),
                Map.entry("firstPredicate", impact.firstFact().predicate()),
                Map.entry("secondPredicate", impact.secondFact().predicate()),
                Map.entry("predicate", impact.inferredPredicate()));
    }

    private Map<String, Object> activeReasoningRule(Map<String, Object> config) {
        String ruleId = stringValue(mapValue(mapValue(config.get("jobs")).get("inference")).get("ruleId"));
        for (Map<String, Object> rule : listValue(config.get("reasoningRules"))) {
            if (ruleId.equals(stringValue(rule.get("id")))) {
                return rule;
            }
        }
        List<Map<String, Object>> rules = listValue(config.get("reasoningRules"));
        return rules.isEmpty() ? Map.of() : rules.get(0);
    }

    private List<Map<String, Object>> inferenceEvidenceRows(MaterializationPlan plan, Map<String, Object> rule, String factOrigin) {
        String ruleId = stringValue(rule.get("id"));
        String ruleLabel = firstNonBlank(stringValue(rule.get("label")), ruleId);
        String ruleVersion = firstNonBlank(stringValue(rule.get("version")), "v1");
        String conclusion = stringValue(rule.get("conclusion"));
        List<String> conditions = stringList(rule.get("conditions"));
        List<String> testCases = stringList(rule.get("testCases"));
        String timeWindow = stringValue(rule.get("timeWindow"));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ImpactFact impact : plan.impacts()) {
            String materialLabel = objectLabel(plan, impact.material());
            String workOrderLabel = objectLabel(plan, impact.workOrder());
            String productLabel = objectLabel(plan, impact.product());
            rows.add(Map.ofEntries(
                    Map.entry("source", impact.material()),
                    Map.entry("sourceLabel", materialLabel),
                    Map.entry("bridge", impact.workOrder()),
                    Map.entry("bridgeLabel", workOrderLabel),
                    Map.entry("target", impact.product()),
                    Map.entry("targetLabel", productLabel),
                    Map.entry("sourceClass", impact.materialClass()),
                    Map.entry("bridgeClass", impact.workOrderClass()),
                    Map.entry("targetClass", impact.productClass()),
                    Map.entry("inferredPredicate", impact.inferredPredicate()),
                    Map.entry("material", impact.material()),
                    Map.entry("materialLabel", materialLabel),
                    Map.entry("workOrder", impact.workOrder()),
                    Map.entry("workOrderLabel", workOrderLabel),
                    Map.entry("product", impact.product()),
                    Map.entry("productLabel", productLabel),
                    Map.entry("ruleId", ruleId),
                    Map.entry("ruleLabel", ruleLabel),
                    Map.entry("ruleVersion", ruleVersion),
                    Map.entry("conclusion", conclusion),
                    Map.entry("conditions", conditions),
                    Map.entry("timeWindow", timeWindow),
                    Map.entry("testCases", testCases),
                    Map.entry("factOrigin", factOrigin),
                    Map.entry("evidencePath", impact.material() + " -" + impact.firstFact().predicate() + "-> " + impact.workOrder()
                            + " -" + impact.secondFact().predicate() + "-> " + impact.product()),
                    Map.entry("explicitFacts", List.of(
                            impact.firstFact().source() + " " + impact.firstFact().predicate() + " " + impact.firstFact().target(),
                            impact.secondFact().source() + " " + impact.secondFact().predicate() + " " + impact.secondFact().target()))));
        }
        return rows;
    }

    private List<Map<String, Object>> chainProofRows(
            MaterializationPlan plan,
            Map<String, Object> rule,
            String materialFilter,
            String workOrderFilter,
            String productFilter) {
        String ruleId = stringValue(rule.get("id"));
        String ruleLabel = firstNonBlank(stringValue(rule.get("label")), ruleId);
        String ruleVersion = firstNonBlank(stringValue(rule.get("version")), "v1");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ImpactFact impact : plan.impacts()) {
            if (!materialFilter.isBlank() && !materialFilter.equals(impact.material())) {
                continue;
            }
            if (!workOrderFilter.isBlank() && !workOrderFilter.equals(impact.workOrder())) {
                continue;
            }
            if (!productFilter.isBlank() && !productFilter.equals(impact.product())) {
                continue;
            }
            String materialLabel = objectLabel(plan, impact.material());
            String workOrderLabel = objectLabel(plan, impact.workOrder());
            String productLabel = objectLabel(plan, impact.product());
            Map<String, Object> consumesFact = Map.ofEntries(
                    Map.entry("origin", "explicit"),
                    Map.entry("subject", objectLabel(plan, impact.firstFact().source())),
                    Map.entry("predicate", impact.firstFact().predicate()),
                    Map.entry("object", objectLabel(plan, impact.firstFact().target())),
                    Map.entry("triple", objectLabel(plan, impact.firstFact().source()) + " " + impact.firstFact().predicate() + " " + objectLabel(plan, impact.firstFact().target())),
                    Map.entry("mappingRule", impact.firstFact().origin()),
                    Map.entry("source", firstNonBlank(impact.firstFact().originLabel(), impact.firstFact().origin())));
            Map<String, Object> producesFact = Map.ofEntries(
                    Map.entry("origin", "explicit"),
                    Map.entry("subject", objectLabel(plan, impact.secondFact().source())),
                    Map.entry("predicate", impact.secondFact().predicate()),
                    Map.entry("object", objectLabel(plan, impact.secondFact().target())),
                    Map.entry("triple", objectLabel(plan, impact.secondFact().source()) + " " + impact.secondFact().predicate() + " " + objectLabel(plan, impact.secondFact().target())),
                    Map.entry("mappingRule", impact.secondFact().origin()),
                    Map.entry("source", firstNonBlank(impact.secondFact().originLabel(), impact.secondFact().origin())));
            Map<String, Object> inferredFact = Map.ofEntries(
                    Map.entry("origin", "inferred"),
                    Map.entry("subject", materialLabel),
                    Map.entry("predicate", impact.inferredPredicate()),
                    Map.entry("object", productLabel),
                    Map.entry("triple", materialLabel + " " + impact.inferredPredicate() + " " + productLabel),
                    Map.entry("ruleId", ruleId),
                    Map.entry("ruleLabel", ruleLabel),
                    Map.entry("source", ruleLabel));
            rows.add(Map.ofEntries(
                    Map.entry("chainExpression", "source -> bridge + bridge -> target => source -> target"),
                    Map.entry("source", impact.material()),
                    Map.entry("sourceLabel", materialLabel),
                    Map.entry("sourceCode", objectIdentifier(plan, impact.material())),
                    Map.entry("sourceClass", impact.materialClass()),
                    Map.entry("bridge", impact.workOrder()),
                    Map.entry("bridgeLabel", workOrderLabel),
                    Map.entry("bridgeCode", objectIdentifier(plan, impact.workOrder())),
                    Map.entry("bridgeClass", impact.workOrderClass()),
                    Map.entry("target", impact.product()),
                    Map.entry("targetLabel", productLabel),
                    Map.entry("targetCode", objectIdentifier(plan, impact.product())),
                    Map.entry("targetClass", impact.productClass()),
                    Map.entry("inferredPredicate", impact.inferredPredicate()),
                    Map.entry("a", impact.material()),
                    Map.entry("b", impact.workOrder()),
                    Map.entry("c", impact.product()),
                    Map.entry("material", impact.material()),
                    Map.entry("materialLabel", materialLabel),
                    Map.entry("materialCode", objectIdentifier(plan, impact.material())),
                    Map.entry("workOrder", impact.workOrder()),
                    Map.entry("workOrderLabel", workOrderLabel),
                    Map.entry("workOrderCode", objectIdentifier(plan, impact.workOrder())),
                    Map.entry("product", impact.product()),
                    Map.entry("productLabel", productLabel),
                    Map.entry("productCode", objectIdentifier(plan, impact.product())),
                    Map.entry("explicitFacts", List.of(consumesFact, producesFact)),
                    Map.entry("inferredFact", inferredFact),
                    Map.entry("rule", Map.of(
                            "id", ruleId,
                            "label", ruleLabel,
                            "version", ruleVersion,
                            "conclusion", stringValue(rule.get("conclusion")),
                            "premise", stringList(rule.get("premise")),
                            "conditions", stringList(rule.get("conditions")),
                            "timeWindow", stringValue(rule.get("timeWindow")))),
                    Map.entry("evidencePath", List.of(
                            Map.of("kind", "explicit", "label", materialLabel, "edge", impact.materialClass()),
                            Map.of("kind", "explicit", "label", workOrderLabel, "edge", impact.firstFact().predicate()),
                            Map.of("kind", "explicit", "label", productLabel, "edge", impact.secondFact().predicate()),
                            Map.of("kind", "inferred", "label", materialLabel + " -> " + productLabel, "edge", impact.inferredPredicate())))));
        }
        return rows;
    }

    private Map<String, Object> chainExplanation(Map<String, Object> proof) {
        String material = firstNonBlank(stringValue(proof.get("sourceLabel")), stringValue(proof.get("materialLabel")));
        String workOrder = firstNonBlank(stringValue(proof.get("bridgeLabel")), stringValue(proof.get("workOrderLabel")));
        String product = firstNonBlank(stringValue(proof.get("targetLabel")), stringValue(proof.get("productLabel")));
        Map<String, Object> rule = mapValue(proof.get("rule"));
        return Map.of(
                "answer", material + " 通过 " + workOrder + " 触发 " + product + "。系统先确认两条显式关系，再由规则 "
                        + firstNonBlank(stringValue(rule.get("label")), stringValue(rule.get("id")), "OCAP链路规则") + " 推出结论。",
                "factPolicy", "source-bridge 与 bridge-target 是显式OCAP事实；source-target 是规则推理出的事实，不由LLM猜测。");
    }

    private Map<String, Object> traceability(Map<String, Object> config, Map<String, Object> rule, String executionMode) {
        Map<String, Object> project = mapValue(config.get("mappingProject"));
        Map<String, Object> jobs = mapValue(config.get("jobs"));
        Map<String, Object> rdfJob = mapValue(jobs.get("rdf"));
        Map<String, Object> inferenceJob = mapValue(jobs.get("inference"));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("ontologyVersion", firstNonBlank(stringValue(project.get("ontologyVersion")), stringValue(config.get("version"))));
        row.put("workbenchVersion", stringValue(config.get("version")));
        row.put("mappingProjectId", stringValue(project.get("id")));
        row.put("mappingVersion", firstNonBlank(stringValue(project.get("version")), stringValue(project.get("id"))));
        row.put("ruleId", firstNonBlank(stringValue(rule.get("id")), stringValue(inferenceJob.get("ruleId"))));
        row.put("ruleStatus", stringValue(rule.get("status")));
        row.put("ruleVersion", stringValue(rule.get("version")));
        row.put("ruleConditions", stringList(rule.get("conditions")));
        row.put("ruleTimeWindow", stringValue(rule.get("timeWindow")));
        row.put("ruleTestCases", stringList(rule.get("testCases")));
        row.put("rdfJobId", stringValue(rdfJob.get("id")));
        row.put("inferenceJobId", stringValue(inferenceJob.get("id")));
        row.put("dataRange", stringValue(rdfJob.get("input")));
        row.put("inputGraph", stringValue(inferenceJob.get("input")));
        row.put("outputGraph", stringValue(inferenceJob.get("output")));
        row.put("executionMode", executionMode);
        row.put("generatedAt", OffsetDateTime.now().toString());
        return row;
    }

    private void addObject(Map<String, BusinessObject> objects, BusinessObject object) {
        BusinessObject existing = objects.get(object.id());
        if (existing == null) {
            objects.put(object.id(), object);
            return;
        }
        Map<String, String> literals = new LinkedHashMap<>(existing.literals());
        object.literals().forEach(literals::putIfAbsent);
        objects.put(object.id(), new BusinessObject(
                existing.id(),
                existing.type(),
                existing.label(),
                existing.identifier(),
                literals));
    }

    private List<Map<String, Object>> readDataSourceRows(Map<String, Object> dataSource, Map<String, Object> rule) {
        if (dataSource == null || dataSource.isEmpty()) {
            return List.of();
        }
        if (isJdbcDataSource(dataSource)) {
            String sourceQuery = firstNonBlank(stringValue(dataSource.get("sourceQuery")), stringValue(rule.get("sourceQuery")));
            return readJdbc(sourceQuery, dataSource, 0);
        }
        Path samplePath = projectRoot.resolve(stringValue(dataSource.get("samplePath"))).normalize();
        return readCsv(samplePath);
    }

    private boolean isJdbcDataSource(Map<String, Object> dataSource) {
        return !stringValue(dataSource.get("jdbcUrl")).isBlank()
                || stringValue(dataSource.get("type")).toUpperCase().contains("JDBC")
                || stringValue(dataSource.get("productionProfile")).startsWith("jdbc:");
    }

    private List<Map<String, Object>> readJdbc(String rawQuery, Map<String, Object> dataSource, int limit) {
        String query = selectQuery(rawQuery);
        if (query.isBlank()) {
            return List.of();
        }
        String limitedQuery = limit > 0 ? "SELECT * FROM (" + query + ") source_rows LIMIT " + limit : query;
        List<Map<String, Object>> rows = new ArrayList<>();
        try (Connection connection = jdbcConnection(dataSource);
                Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery(limitedQuery)) {
            ResultSetMetaData metaData = resultSet.getMetaData();
            int columnCount = metaData.getColumnCount();
            while (resultSet.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int index = 1; index <= columnCount; index++) {
                    String label = firstNonBlank(metaData.getColumnLabel(index), metaData.getColumnName(index));
                    Object value = resultSet.getObject(index);
                    row.put(label, value == null ? "" : value);
                }
                rows.add(row);
            }
        } catch (Exception ignored) {
            return List.of();
        }
        return rows;
    }

    private int jdbcRowCount(String rawQuery, Map<String, Object> dataSource) {
        String query = selectQuery(rawQuery);
        if (query.isBlank()) {
            return 0;
        }
        try (Connection connection = jdbcConnection(dataSource);
                Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) AS row_count FROM (" + query + ") source_count")) {
            return resultSet.next() ? resultSet.getInt(1) : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private Connection jdbcConnection(Map<String, Object> dataSource) throws Exception {
        String url = firstNonBlank(
                stringValue(dataSource.get("jdbcUrl")),
                stringValue(dataSource.get("productionProfile")));
        String username = firstNonBlank(stringValue(dataSource.get("username")), "root");
        String password = stringValue(dataSource.get("password"));
        return DriverManager.getConnection(url, username, password);
    }

    private String selectQuery(String rawQuery) {
        String query = stringValue(rawQuery).trim();
        while (query.endsWith(";")) {
            query = query.substring(0, query.length() - 1).trim();
        }
        return query.regionMatches(true, 0, "SELECT", 0, 6) ? query : "";
    }

    private void writeAbox(Map<String, Object> config, MaterializationPlan plan, boolean includeInference) {
        try {
            Files.createDirectories(instancesPath.getParent());
            Files.writeString(instancesPath, aboxTurtle(config, plan, includeInference), StandardCharsets.UTF_8);
        } catch (Exception exc) {
            throw new IllegalStateException("写入 ABox Turtle 失败: " + exc.getMessage(), exc);
        }
    }

    private String aboxTurtle(Map<String, Object> config, MaterializationPlan plan, boolean includeInference) {
        StringBuilder ttl = new StringBuilder();
        ttl.append("@prefix bm: <").append(namespace).append("> .\n");
        ttl.append("@prefix owl: <http://www.w3.org/2002/07/owl#> .\n");
        ttl.append("@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .\n\n");
        ttl.append("@prefix xsd: <http://www.w3.org/2001/XMLSchema#> .\n\n");
        ttl.append("# Generated by /api/workbench/jobs/rdf/run and /api/workbench/jobs/inference/run.\n");
        ttl.append("# Source data -> Mapping DSL -> OCAP RDF explicit facts -> materialized OCAP reasoning facts.\n");
        ttl.append("# Platform configuration objects are intentionally not written into the OCAP ABox.\n\n");

        for (BusinessObject object : plan.objects().values().stream().sorted(Comparator.comparing(BusinessObject::id)).toList()) {
            ttl.append(typeTriple(object.id(), object.type()));
            ttl.append(labelTriple(object.id(), object.label()));
            ttl.append(literalTriple(object.id(), "hasOcapIdentifier", object.identifier()));
            for (Map.Entry<String, String> literal : object.literals().entrySet()) {
                ttl.append(literalTriple(object.id(), literal.getKey(), literal.getValue()));
            }
            ttl.append("\n");
        }
        for (RelationFact relation : plan.explicitRelations()) {
            ttl.append(iriTriple(relation.source(), relation.predicate(), relation.target()));
        }
        ttl.append("\n");

        if (includeInference) {
            for (ImpactFact impact : plan.impacts()) {
                ttl.append(iriTriple(impact.material(), impact.inferredPredicate(), impact.product()));
            }
            ttl.append("\n");
        }
        return ttl.toString();
    }

    private String typeTriple(String subject, String className) {
        return "bm:%s a owl:NamedIndividual .\nbm:%s a bm:%s .\n".formatted(subject, subject, className);
    }

    private String labelTriple(String subject, String label) {
        return "bm:%s rdfs:label \"%s\"@zh .\n".formatted(subject, escape(label));
    }

    private String iriTriple(String subject, String predicate, String object) {
        if (subject.isBlank() || predicate.isBlank() || object.isBlank()) {
            return "";
        }
        return "bm:%s bm:%s bm:%s .\n".formatted(subject, predicate, object);
    }

    private String literalTriple(String subject, String predicate, String value) {
        if (subject.isBlank() || predicate.isBlank() || value == null || value.isBlank()) {
            return "";
        }
        if (decimalProperty(predicate) && numericValue(value)) {
            return "bm:%s bm:%s \"%s\"^^xsd:decimal .\n".formatted(subject, predicate, escape(value));
        }
        return "bm:%s bm:%s \"%s\" .\n".formatted(subject, predicate, escape(value));
    }

    private String escape(String value) {
        return stringValue(value).replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    private String normalizedInstanceId(String value, String prefix) {
        String token = safeToken(value);
        if (token.equals("Unknown")) {
            return "";
        }
        return token.startsWith(prefix) ? token : prefix + token;
    }

    private String dataSourceInstanceId(String id) {
        return "DataSource" + pascal(id);
    }

    private String dataSourceInstanceId(Map<String, Object> source) {
        return firstNonBlank(stringValue(source.get("individualId")), dataSourceInstanceId(stringValue(source.get("id"))));
    }

    private String pascal(String value) {
        StringBuilder result = new StringBuilder();
        for (String part : stringValue(value).split("[^A-Za-z0-9]+")) {
            if (part.isBlank()) {
                continue;
            }
            result.append(part.substring(0, 1).toUpperCase()).append(part.length() > 1 ? part.substring(1) : "");
        }
        return result.length() == 0 ? "Generated" : result.toString();
    }

    private String safeToken(String value) {
        String safe = stringValue(value).replaceAll("[^A-Za-z0-9]", "");
        return safe.isBlank() ? "Unknown" : safe;
    }

    private String objectLabel(MaterializationPlan plan, String id) {
        BusinessObject object = plan.objects().get(id);
        return object == null ? id : object.label();
    }

    private String objectIdentifier(MaterializationPlan plan, String id) {
        BusinessObject object = plan.objects().get(id);
        return object == null ? id : object.identifier();
    }

    private String instanceIdMentionedInQuestion(MaterializationPlan plan, String className, String question) {
        String normalizedQuestion = stringValue(question).toUpperCase();
        for (BusinessObject object : plan.objects().values()) {
            if (!className.equals(object.type())) {
                continue;
            }
            String id = object.id().toUpperCase();
            String identifier = object.identifier().toUpperCase();
            if ((!id.isBlank() && normalizedQuestion.contains(id))
                    || (!identifier.isBlank() && normalizedQuestion.contains(identifier))) {
                return object.id();
            }
        }
        return "";
    }

    private List<Map<String, Object>> impactRows(String materialId, String productId, Map<String, Object> rule) {
        RuleChain chain = ruleChain(rule);
        String materialFilter = materialId.isBlank() ? "" : "FILTER(?source = bm:" + materialId + ")";
        String productFilter = productId.isBlank() ? "" : "FILTER(?target = bm:" + productId + ")";
        String query = prefixes() + """
                SELECT DISTINCT ?source ?sourceLabel ?bridge ?bridgeLabel ?target ?targetLabel
                WHERE {
                  ?source bm:%s ?bridge .
                  ?bridge bm:%s ?target .
                  ?source bm:%s ?target .
                  OPTIONAL { ?source rdfs:label ?sourceLabel . }
                  OPTIONAL { ?bridge rdfs:label ?bridgeLabel . }
                  OPTIONAL { ?target rdfs:label ?targetLabel . }
                  %s
                  %s
                }
                ORDER BY ?source ?target
                """.formatted(chain.firstPredicate(), chain.secondPredicate(), chain.inferredPredicate(), materialFilter, productFilter);
        List<Map<String, Object>> rows = new ArrayList<>(queryRows(query));
        for (Map<String, Object> row : rows) {
            row.put("material", row.getOrDefault("source", ""));
            row.put("materialLabel", row.getOrDefault("sourceLabel", ""));
            row.put("workOrder", row.getOrDefault("bridge", ""));
            row.put("workOrderLabel", row.getOrDefault("bridgeLabel", ""));
            row.put("product", row.getOrDefault("target", ""));
            row.put("productLabel", row.getOrDefault("targetLabel", ""));
            row.put("rule", stringValue(rule.get("id")));
            row.put("ruleLabel", firstNonBlank(stringValue(rule.get("label")), stringValue(rule.get("id"))));
            row.put("evidencePath", row.getOrDefault("source", "") + " -" + chain.firstPredicate() + "-> " + row.getOrDefault("bridge", "")
                    + " -" + chain.secondPredicate() + "-> " + row.getOrDefault("target", ""));
        }
        return rows;
    }

    private String generatedSparql(String materialId, String productId, Map<String, Object> rule) {
        RuleChain chain = ruleChain(rule);
        String materialFilter = materialId.isBlank() ? "" : "\n  FILTER(?source = bm:" + materialId + ")";
        String productFilter = productId.isBlank() ? "" : "\n  FILTER(?target = bm:" + productId + ")";
        return """
                PREFIX bm: <%s>
                PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                SELECT DISTINCT ?source ?bridge ?target ?sourceLabel ?bridgeLabel ?targetLabel
                WHERE {
                  ?source bm:%s ?bridge .
                  ?bridge bm:%s ?target .
                  ?source bm:%s ?target .
                  OPTIONAL { ?source rdfs:label ?sourceLabel . }
                  OPTIONAL { ?bridge rdfs:label ?bridgeLabel . }
                  OPTIONAL { ?target rdfs:label ?targetLabel . }%s%s
                }
                """.formatted(namespace, chain.firstPredicate(), chain.secondPredicate(), chain.inferredPredicate(), materialFilter, productFilter).trim();
    }

    private Map<String, Object> explanation(List<Map<String, Object>> results, Map<String, Object> ruleConfig) {
        if (results.isEmpty()) {
            return Map.of(
                    "answer", "没有在当前 RDF 图中找到可证明的 OCAP 链路。",
                    "factPolicy", "LLM 不补充事实；没有查询结果就不生成肯定结论。",
                    "steps", List.of());
        }
        Map<String, Object> first = results.get(0);
        String material = label(first, "sourceLabel", "source");
        String workOrder = label(first, "bridgeLabel", "bridge");
        String product = label(first, "targetLabel", "target");
        String ruleLabel = label(first, "ruleLabel", "rule");
        String evidencePath = stringValue(first.get("evidencePath"));
        RuleChain chain = ruleChain(ruleConfig);
        return Map.of(
                "answer", material + " 通过 " + workOrder + " 触发 " + product + "。",
                "factPolicy", "显式事实来自OCAP RDF；" + chain.inferredPredicate() + " 是本体关系链或物化规则事实；LLM只解释查询结果。",
                "steps", List.of(
                        "显式事实: " + material + " " + chain.firstPredicate() + " " + workOrder,
                        "显式事实: " + workOrder + " " + chain.secondPredicate() + " " + product,
                        "推理事实: " + material + " " + chain.inferredPredicate() + " " + product,
                        "规则: " + ruleLabel,
                        "证据路径: " + evidencePath));
    }

    private Map<String, Object> queryPlan(Map<String, Object> config, String question, String materialId, String productId, String generatedSparql) {
        RuleChain chain = ruleChain(activeReasoningRule(config));
        return Map.ofEntries(
                Map.entry("question", question),
                Map.entry("intent", queryPlanValue(config, "intent")),
                Map.entry("sampleQuestion", queryPlanValue(config, "sampleQuestion")),
                Map.entry("source", firstNonBlank(materialId, "any")),
                Map.entry("target", firstNonBlank(productId, "any")),
                Map.entry("sourceClass", chain.sourceClass()),
                Map.entry("bridgeClass", chain.bridgeClass()),
                Map.entry("targetClass", chain.targetClass()),
                Map.entry("generatedSparql", generatedSparql),
                Map.entry("executionTarget", "RDF4J repository with materialized " + chain.inferredPredicate() + " facts"),
                Map.entry("editablePolicy", "SPARQL 可查看和编辑草稿；事实结论仍以 RDF 查询和推理证据为准"));
    }

    private Map<String, Object> factBreakdown(List<Map<String, Object>> results, Map<String, Object> rule) {
        if (results.isEmpty()) {
            return Map.of("explicitFacts", List.of(), "inferredFacts", List.of());
        }
        RuleChain chain = ruleChain(rule);
        List<Map<String, Object>> explicitFacts = new ArrayList<>();
        List<Map<String, Object>> inferredFacts = new ArrayList<>();
        for (Map<String, Object> row : results) {
            String material = label(row, "sourceLabel", "source");
            String workOrder = label(row, "bridgeLabel", "bridge");
            String product = label(row, "targetLabel", "target");
            explicitFacts.add(Map.of(
                    "origin", "explicit",
                    "source", "OCAP RDF explicit fact",
                    "triple", material + " " + chain.firstPredicate() + " " + workOrder));
            explicitFacts.add(Map.of(
                    "origin", "explicit",
                    "source", "OCAP RDF explicit fact",
                    "triple", workOrder + " " + chain.secondPredicate() + " " + product));
            inferredFacts.add(Map.of(
                    "origin", "inferred",
                    "source", firstNonBlank(stringValue(row.get("ruleLabel")), stringValue(row.get("rule"))),
                    "triple", material + " " + chain.inferredPredicate() + " " + product));
        }
        return Map.of("explicitFacts", explicitFacts, "inferredFacts", inferredFacts);
    }

    private List<Map<String, Object>> queryEvidencePath(List<Map<String, Object>> results, Map<String, Object> rule) {
        if (results.isEmpty()) {
            return List.of();
        }
        RuleChain chain = ruleChain(rule);
        Map<String, Object> first = results.get(0);
        String material = label(first, "sourceLabel", "source");
        String workOrder = label(first, "bridgeLabel", "bridge");
        String product = label(first, "targetLabel", "target");
        return List.of(
                Map.of("kind", "explicit", "label", material, "edge", chain.sourceClass()),
                Map.of("kind", "explicit", "label", workOrder, "edge", chain.bridgeClass()),
                Map.of("kind", "explicit", "label", product, "edge", chain.targetClass()),
                Map.of("kind", "inferred", "label", material + " -> " + product, "edge", chain.inferredPredicate()));
    }

    private Map<String, Object> ruleEvidence(Map<String, Object> rule) {
        return Map.ofEntries(
                Map.entry("ruleId", stringValue(rule.get("id"))),
                Map.entry("ruleLabel", firstNonBlank(stringValue(rule.get("label")), stringValue(rule.get("id")))),
                Map.entry("ruleVersion", firstNonBlank(stringValue(rule.get("version")), "v1")),
                Map.entry("ruleStatus", firstNonBlank(stringValue(rule.get("status")), "enabled")),
                Map.entry("premise", stringList(rule.get("premise"))),
                Map.entry("conditions", stringList(rule.get("conditions"))),
                Map.entry("timeWindow", stringValue(rule.get("timeWindow"))),
                Map.entry("conclusion", stringValue(rule.get("conclusion"))));
    }

    private List<Map<String, Object>> queryRows(String query) {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (var connection = repository.getConnection()) {
            var tupleQuery = connection.prepareTupleQuery(QueryLanguage.SPARQL, query);
            try (var result = tupleQuery.evaluate()) {
                var names = result.getBindingNames();
                while (result.hasNext()) {
                    var bindingSet = result.next();
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (String name : names) {
                        var value = bindingSet.getValue(name);
                        row.put(name, value == null ? "" : localName(value.stringValue()));
                    }
                    rows.add(row);
                }
            }
        }
        return rows;
    }

    private List<Map<String, Object>> readCsv(Path path) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (!Files.isRegularFile(path)) {
            return rows;
        }
        try {
            List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
            if (lines.isEmpty()) {
                return rows;
            }
            String[] headers = lines.get(0).split(",", -1);
            for (int i = 1; i < lines.size(); i++) {
                String[] values = lines.get(i).split(",", -1);
                Map<String, Object> row = new LinkedHashMap<>();
                for (int col = 0; col < headers.length; col++) {
                    row.put(headers[col], col < values.length ? values[col] : "");
                }
                rows.add(row);
            }
        } catch (Exception ignored) {
            return List.of();
        }
        return rows;
    }

    private List<Object> scalarList(Object value) {
        if (value instanceof List<?> list) {
            return new ArrayList<>(list);
        }
        if (value == null) {
            return List.of();
        }
        return List.of(value);
    }

    private List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(this::stringValue)
                    .map(String::trim)
                    .filter(item -> !item.isBlank())
                    .toList();
        }
        String text = stringValue(value);
        if (text.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(text.split("[,\\n]"))
                .map(String::trim)
                .filter(item -> !item.isBlank())
                .toList();
    }

    private boolean booleanValue(Object value, boolean fallback) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        String text = stringValue(value).trim();
        if (text.isBlank()) {
            return fallback;
        }
        return "true".equalsIgnoreCase(text) || "yes".equalsIgnoreCase(text) || "1".equals(text);
    }

    private Map<String, Object> config() {
        if (!Files.isRegularFile(workbenchPath)) {
            throw new IllegalStateException("语义工作台配置不存在: " + workbenchPath);
        }
        try (var reader = Files.newBufferedReader(workbenchPath, StandardCharsets.UTF_8)) {
            Object loaded = new Yaml().load(reader);
            return mapValue(loaded);
        } catch (Exception exc) {
            throw new IllegalStateException("语义工作台配置读取失败: " + exc.getMessage(), exc);
        }
    }

    private String queryPlanValue(Map<String, Object> config, String key) {
        List<Map<String, Object>> plans = listValue(config.get("queryPlans"));
        if (plans.isEmpty()) {
            return "";
        }
        return stringValue(plans.get(0).get(key));
    }

    private String token(Pattern pattern, String value) {
        var matcher = pattern.matcher(value);
        return matcher.find() ? matcher.group() : "";
    }

    private String prefixes() {
        return """
                PREFIX bm: <%s>
                PREFIX owl: <http://www.w3.org/2002/07/owl#>
                PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                """.formatted(namespace);
    }

    private String label(Map<String, Object> row, String labelKey, String idKey) {
        return firstNonBlank(stringValue(row.get(labelKey)), stringValue(row.get(idKey)));
    }

    private String localName(String value) {
        if (value.startsWith(namespace)) {
            return value.substring(namespace.length());
        }
        return value;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((key, item) -> result.put(stringValue(key), item));
            return result;
        }
        return new LinkedHashMap<>();
    }

    private List<Map<String, Object>> listValue(Object value) {
        if (value instanceof List<?> list) {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Object item : list) {
                rows.add(mapValue(item));
            }
            return rows;
        }
        return List.of();
    }

    private String stringValue(Object value) {
        if (value == null) {
            return "";
        }
        return String.valueOf(value);
    }

    public record MappingExportArtifact(String id, String label, String fileName, String mediaType, String content) {
    }

    private record BusinessObject(String id, String type, String label, String identifier, Map<String, String> literals) {
    }

    private record RelationFact(
            String source,
            String sourceType,
            String predicate,
            String target,
            String targetType,
            String origin,
            String originLabel,
            String dataSourceId) {
    }

    private record ImpactFact(
            String material,
            String workOrder,
            String product,
            String materialClass,
            String workOrderClass,
            String productClass,
            String inferredPredicate,
            RelationFact firstFact,
            RelationFact secondFact) {
    }

    private record MappingShape(
            String subjectTemplate,
            String subjectClass,
            boolean relation,
            String predicate,
            String objectTemplate,
            String objectClass,
            String identifierColumn) {
    }

    private record MaterializationPlan(
            Map<String, BusinessObject> objects,
            List<RelationFact> explicitRelations,
            List<ImpactFact> impacts,
            RuleChain ruleChain) {
        private List<Map<String, Object>> explicitPreview() {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (BusinessObject object : objects.values()) {
                rows.add(triple(object.id(), "rdf:type", object.type(), "class-mapping"));
                rows.add(triple(object.id(), "hasOcapIdentifier", object.identifier(), "property-mapping"));
                for (Map.Entry<String, String> literal : object.literals().entrySet()) {
                    rows.add(triple(object.id(), literal.getKey(), literal.getValue(), "property-mapping"));
                }
            }
            for (RelationFact relation : explicitRelations) {
                rows.add(triple(relation.source(), relation.predicate(), relation.target(), relation.origin()));
            }
            return rows;
        }

        private int explicitTripleCount() {
            return objects.size() * 2 + explicitRelations.size();
        }

        private Map<String, Object> triple(String subject, String predicate, String object, String origin) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("subject", subject);
            row.put("predicate", predicate);
            row.put("object", object);
            row.put("origin", origin);
            return row;
        }
    }

    private record RelationPattern(String sourceClass, String predicate, String targetClass) {
        private static RelationPattern empty() {
            return new RelationPattern("", "", "");
        }

        private boolean valid() {
            return !sourceClass.isBlank() && !predicate.isBlank() && !targetClass.isBlank();
        }
    }

    private record RuleChain(RelationPattern first, RelationPattern second, RelationPattern conclusion) {
        private boolean valid() {
            return first.valid() && second.valid() && conclusion.valid();
        }

        private String sourceClass() {
            return conclusion.sourceClass();
        }

        private String targetClass() {
            return conclusion.targetClass();
        }

        private String inferredPredicate() {
            return firstNonBlankStatic(conclusion.predicate(), "inferredRelation");
        }

        private String firstPredicate() {
            return firstNonBlankStatic(first.predicate(), "relatedTo");
        }

        private String secondPredicate() {
            return firstNonBlankStatic(second.predicate(), "relatedTo");
        }

        private String bridgeClass() {
            if (first.sourceClass().equals(second.sourceClass())) return first.sourceClass();
            if (first.sourceClass().equals(second.targetClass())) return first.sourceClass();
            if (first.targetClass().equals(second.sourceClass())) return first.targetClass();
            if (first.targetClass().equals(second.targetClass())) return first.targetClass();
            return "";
        }

        private String auditPath() {
            if (!valid()) {
                return "";
            }
            return sourceClass() + " <-" + firstPredicate() + "- " + bridgeClass() + " -" + secondPredicate() + "-> " + targetClass();
        }

        private String ruleIdFallback() {
            return firstNonBlankStatic(inferredPredicate(), "ReasoningRule");
        }

        private static String firstNonBlankStatic(String... values) {
            for (String value : values) {
                if (value != null && !value.isBlank()) {
                    return value;
                }
            }
            return "";
        }
    }
}
