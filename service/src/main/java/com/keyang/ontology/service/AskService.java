package com.keyang.ontology.service;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.keyang.ontology.dto.AskResponse;
import com.keyang.ontology.dto.SparqlResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.Yaml;

@Service
public class AskService {
    private static final List<ExampleQuestion> EXAMPLE_QUESTIONS = List.of(
            new ExampleQuestion(
                    "contract_file_chain",
                    "合同文件链与有效条款",
                    "列出当前合同档案的主合同、补充协议和售后协议关系，并说明当前有效金额、交付日期和质保期来自哪份文件。",
                    "合同管理",
                    List.of("合同", "协议", "档案", "文件", "关系", "补充", "条款", "有效", "链")),
            new ExampleQuestion(
                    "payment_collection_risk",
                    "付款与回款风险",
                    "结合合同约定的付款触发条件和实际开票回款数据，找出付款节点存在的履约或回款风险。",
                    "风险治理",
                    List.of("付款", "回款", "开票", "合同", "项目", "cim")),
            new ExampleQuestion(
                    "contract_module_runtime",
                    "合同模块与运行状态",
                    "结合合同中约定的产品模块和实际模块运行快照，哪些模块已经上线、哪些还有风险？",
                    "交付管理",
                    List.of("模块", "产品", "合同", "约定", "明细", "运行", "风险")),
            new ExampleQuestion(
                    "module_health",
                    "产品模块健康状态",
                    "查看产品模块当前上线状态、运行指标、健康状态和说明。",
                    "交付管理",
                    List.of("模块", "产品", "状态", "健康", "运行")),
            new ExampleQuestion(
                    "acceptance_status",
                    "验收记录与遗留问题",
                    "列出项目或合同相关验收记录、验收结果、签署日期和遗留问题数量。",
                    "验收管理",
                    List.of("验收", "项目", "合同", "cim")),
            new ExampleQuestion(
                    "sla_risk",
                    "售后 SLA 风险",
                    "有哪些售后工单没有满足 SLA？列出模块、严重等级、标题和处理时长。",
                    "售后服务",
                    List.of("sla", "工单", "售后", "风险", "未满足", "超时", "服务")),
            new ExampleQuestion(
                    "overdue_delivery",
                    "合同逾期风险",
                    "当前哪些合同存在交付或付款逾期风险？列出合同号、项目、风险节点、计划日期、实际日期和风险原因。",
                    "合同履约",
                    List.of("超期", "逾期", "延期", "交付", "付款", "合同")),
            new ExampleQuestion(
                    "rule_risk_summary",
                    "规则风险汇总",
                    "按规则统计当前风险命中数量、严重等级和主要规则名称。",
                    "风险治理",
                    List.of("规则", "风险", "统计", "数量", "汇总")));

    private final OntologySchemaService ontologySchemaService;
    private final ObjectProvider<SemanticGraphService> semanticGraphService;
    private final SparqlService sparqlService;
    private final FoundryLookupService foundryLookupService;
    private final CodingModelClient codingModelClient;
    private final ObjectMapper objectMapper;
    private final Yaml yaml = new Yaml();
    private final Map<String, AskResponse> responseCache = new ConcurrentHashMap<>();

    public AskService(
            OntologySchemaService ontologySchemaService,
            ObjectProvider<SemanticGraphService> semanticGraphService,
            SparqlService sparqlService,
            FoundryLookupService foundryLookupService,
            CodingModelClient codingModelClient,
            ObjectMapper objectMapper) {
        this.ontologySchemaService = ontologySchemaService;
        this.semanticGraphService = semanticGraphService;
        this.sparqlService = sparqlService;
        this.foundryLookupService = foundryLookupService;
        this.codingModelClient = codingModelClient;
        this.objectMapper = objectMapper;
    }

    public AskResponse ask(String question, String provider, Integer limit) {
        return ask(question, provider, limit, Map.of());
    }

    public AskResponse ask(String question, String provider, Integer limit, Map<String, Object> context) {
        return ask(question, provider, limit, context, false);
    }

    public AskResponse ask(String question, String provider, Integer limit, Map<String, Object> context, Boolean thinking) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("问题不能为空。");
        }

        boolean enableThinking = Boolean.TRUE.equals(thinking);
        Map<String, Object> normalizedContext = normalizeContext(context);
        int effectiveLimit = limit == null || limit <= 0 ? 50 : Math.min(limit, 100);
        String normalizedProvider = codingModelClient.normalizedProvider(provider);
        long start = System.nanoTime();
        String cacheKey = normalizedProvider + "\n" + effectiveLimit + "\nthinking=" + enableThinking + "\n" + contextCacheKey(normalizedContext) + "\n" + question.trim();
        AskResponse cached = responseCache.get(cacheKey);
        if (cached != null) {
            long cacheEnd = System.nanoTime();
            return cachedResponse(cached, elapsedMs(start, cacheEnd));
        }

        QueryPlan plan = generateQueryPlan(question, normalizedProvider, effectiveLimit, normalizedContext, enableThinking);
        String sparql = plan.sparql();
        long afterSparql = System.nanoTime();
        SparqlResponse result;
        try {
            result = sparqlService.query(sparql, effectiveLimit);
        } catch (Exception firstFailure) {
            plan = repairQueryPlan(question, normalizedProvider, effectiveLimit, normalizedContext, sparql, firstFailure, enableThinking);
            sparql = plan.sparql();
            try {
                result = sparqlService.query(sparql, effectiveLimit);
            } catch (Exception secondFailure) {
                throw new IllegalArgumentException("模型生成的查询没有通过当前对象模型校验：" + cleanError(secondFailure)
                        + "。请先确认对象模型已经覆盖该问题涉及的对象类和关系。", secondFailure);
            }
        }
        long afterQuery = System.nanoTime();
        QueryCoverage coverage = resolveCoverage(sparql, result, effectiveLimit);
        long afterCount = System.nanoTime();
        Map<String, Object> foundryEvidence = foundryLookupService.enrich(result, normalizedContext);
        long afterFoundry = System.nanoTime();
        SummaryResult summary = summarize(question, normalizedProvider, sparql, result, coverage, normalizedContext, plan, foundryEvidence);
        long afterSummary = System.nanoTime();
        Map<String, Long> timings = new LinkedHashMap<>();
        timings.put("generateSparql", elapsedMs(start, afterSparql));
        timings.put("rdfQuery", elapsedMs(afterSparql, afterQuery));
        if (coverage.countSparql() != null) {
            timings.put("countQuery", elapsedMs(afterQuery, afterCount));
        }
        timings.put("foundryLookup", elapsedMs(afterCount, afterFoundry));
        timings.put("summarize", elapsedMs(afterFoundry, afterSummary));
        timings.put("total", elapsedMs(start, afterSummary));
        AskResponse response = new AskResponse(
                question,
                codingModelClient.providerName(normalizedProvider),
                codingModelClient.model(normalizedProvider),
                sparql,
                summary.answer(),
                reasoningSteps(normalizedContext, plan, enableThinking, summary.timedOut()),
                timings,
                result,
                coverage.countSparql(),
                coverage.totalMatches(),
                coverage.partialResult(),
                plan.mode(),
                plan.thinkingEnabled(),
                plan.thinkingFallback(),
                summary.timedOut(),
                plan.matchedCode(),
                plan.matchedTitle(),
                foundryEvidence);
        responseCache.put(cacheKey, response);
        return response;
    }

    public List<Map<String, Object>> exampleQuestions() {
        return EXAMPLE_QUESTIONS.stream()
                .map(question -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("code", question.code());
                    row.put("title", question.title());
                    row.put("question", question.question());
                    row.put("domain", question.domain());
                    row.put("keywords", question.keywords());
                    return row;
                })
                .toList();
    }

    public void clearCache() {
        responseCache.clear();
    }

    private long elapsedMs(long start, long end) {
        return (end - start) / 1_000_000;
    }

    private AskResponse cachedResponse(AskResponse cached, long elapsedMs) {
        List<String> cachedSteps = new ArrayList<>(cached.reasoningSteps());
        cachedSteps.add("本次问题与近期查询一致，沿用已核验的查询口径并返回结果。");
        Map<String, Long> timings = new LinkedHashMap<>();
        timings.put("cacheLookup", elapsedMs);
        timings.put("total", elapsedMs);
        return new AskResponse(
                cached.question(),
                cached.provider(),
                cached.model(),
                cached.sparql(),
                cached.answer(),
                cachedSteps,
                timings,
                cached.result(),
                cached.countSparql(),
                cached.totalMatches(),
                cached.partialResult(),
                cached.queryMode(),
                cached.thinkingEnabled(),
                cached.thinkingFallback(),
                cached.answerTimedOut(),
                cached.matchedQuestionCode(),
                cached.matchedQuestionTitle(),
                cached.foundryEvidence());
    }

    private List<String> reasoningSteps(Map<String, Object> context, QueryPlan plan, boolean enableThinking, boolean answerTimedOut) {
        List<String> steps = new ArrayList<>(List.of(
                "识别问题中涉及的业务对象、风险诉求和需要返回的字段。",
                "根据当前业务域和上下文限定客户、项目或合同档案范围。",
                queryPlanStep(plan),
                "在已发布的业务知识库中检索相关对象、关系和事实明细。",
                "按关系图谱命中的对象、业务主键和规则码回查提取数据层对象、来源快照和规则证据。",
                "补充统计总数，区分当前展示明细和全量命中范围。",
                "基于关系图谱结果与提取数据层来源证据生成综合回答，并保留明细用于人工复核。"));
        if (!context.isEmpty()) {
            steps.add(1, "应用当前业务上下文：" + contextLabel(context) + "。");
        }
        if (plan.thinkingFallback()) {
            steps.add(2, "Thinking 模式调用超时，已自动切换快速生成查询。");
        } else if (enableThinking) {
            steps.add(2, "已启用 Thinking 模式生成查询。");
        }
        if (answerTimedOut) {
            steps.add("综合回答生成超时；查询结果、SPARQL 和证据已返回，未使用结构化摘要兜底。");
        }
        return steps;
    }

    private String queryPlanStep(QueryPlan plan) {
        if (plan.thinkingFallback() && plan.mode().contains("repaired")) {
            return "Thinking 模式修复查询超时，已自动切换快速模式修复并执行。";
        }
        if (plan.thinkingFallback()) {
            return "Thinking 模式生成查询超时，已自动切换快速模式生成并执行。";
        }
        if ("llm_repaired".equals(plan.mode())) {
            return "基于当前对象模型生成查询；首次结果未通过模型校验，已按错误信息自动修复后执行。";
        }
        return "基于当前对象模型生成查询口径，并检查对象、属性和关系是否在模型中存在。";
    }

    private QueryPlan generateQueryPlan(String question, String provider, int limit, Map<String, Object> context, boolean enableThinking) {
        String objectModelContext = objectModelPromptContext();
        String systemPrompt = """
                你是企业对象查询助手。你的任务是把中文业务问题转换为 SPARQL SELECT 查询。
                严格要求：
                1. 只输出 SPARQL，不要解释，不要 Markdown。
                2. 只能使用给定对象模型 schema 中的类、属性、枚举和 bm: 命名空间。
                3. 只能生成 SELECT 查询，禁止 INSERT/DELETE/CONSTRUCT/DESCRIBE/ASK/SERVICE。
                4. 不要使用对象模型 schema 中没有出现的类或属性；只允许使用下方 schema 明确列出的 bm: 术语。
                5. 枚举值、状态值和规则码必须来自 schema 或以字符串字面量过滤，不要臆造 bm: 枚举个体。
                6. 对 hasRuleCode、hasSeverity、hasRuleDomain、状态字段等字符串字段过滤时，优先写成 ?x bm:hasRuleCode ?ruleCode . FILTER(STR(?ruleCode) = "...")。
                7. 查询必须包含 LIMIT，最大 LIMIT 为 %d。
                8. 明细查询必须包含稳定 ORDER BY，优先按业务编号或日期排序。
                9. 输出必须以 PREFIX bm: 开头。
                10. 如果提供了当前业务上下文，必须把查询限定在对应客户、项目、合同档案或主合同号下。
                11. 当前日期是 %s；判断逾期/超期时，优先使用对象模型中的计划日期、实际日期、状态和风险说明字段。
                12. 风险/逾期/异常类问题必须返回可解释字段，SELECT 中至少包含 ?riskType 和 ?riskReason 或 ?evidence；如果没有现成原因字段，要用 BIND/CONCAT 基于状态、计划日期、实际日期、差异说明生成原因。

                对象模型 schema：
                %s

                当前业务上下文：
                %s

                模型边界提示：
                - 下方 schema 是当前发布对象模型边界；不要把 RDF 里的抽取中间结果、变更识别、复核校验、风险发现当作业务主模型。
                - 如果问题涉及分析/治理结果，只能在 schema 明确列出相应类和关系时查询；否则围绕 canonical 业务对象查询，并由提取数据层和治理视图提供证据。
                - 合同交付/逾期问题优先围绕发布模型中的 Contract、Project、DeliveryMilestone、PaymentMilestone 组织查询。
                - 付款/回款问题优先围绕发布模型中的 PaymentMilestone、Invoice、Contract 组织查询。
                - 模块运行问题优先围绕发布模型中的 ContractLine、ProductModule、ModuleRunSnapshot 组织查询。
                - 售后服务问题优先围绕发布模型中的 ServiceTicket、ProductModule、Project 组织查询。
                """.formatted(limit, LocalDate.now(), objectModelContext, contextPrompt(context));

        String userPrompt = "业务问题：" + question + "\n" + queryIntentHint(question) + "\n请生成 SPARQL。";
        return generateWithThinkingFallback(
                provider,
                systemPrompt,
                userPrompt,
                1100,
                limit,
                enableThinking,
                "llm",
                "llm_thinking_fallback");
    }

    private QueryPlan generateWithThinkingFallback(
            String provider,
            String systemPrompt,
            String userPrompt,
            int maxTokens,
            int limit,
            boolean enableThinking,
            String mode,
            String fallbackMode) {
        try {
            String sparql = extractSparql(codingModelClient.chat(provider, systemPrompt, userPrompt, maxTokens, false, thinkingTimeoutSeconds(enableThinking), enableThinking), limit);
            return new QueryPlan(sparql, mode, "", "", enableThinking, false);
        } catch (RuntimeException exception) {
            if (!enableThinking || !isTimeout(exception)) {
                throw exception;
            }
            String sparql = extractSparql(codingModelClient.chat(provider, systemPrompt, userPrompt, maxTokens, false, 90, false), limit);
            return new QueryPlan(sparql, fallbackMode, "", "Thinking timeout fallback", false, true);
        }
    }

    private int thinkingTimeoutSeconds(boolean enableThinking) {
        return enableThinking ? 180 : 90;
    }

    private boolean isTimeout(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            String name = current.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase(Locale.ROOT);
            if (name.contains("timeout") || message.contains("timed out") || message.contains("timeout")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private String queryIntentHint(String question) {
        String normalized = question == null ? "" : question.toLowerCase(Locale.ROOT);
        if (containsAny(normalized, "风险", "逾期", "超期", "延期", "异常", "未满足", "阻断", "overdue", "risk", "sla")) {
            return """
                    查询意图提示：
                    - 这是风险解释类查询，不要只返回对象列表。
                    - SELECT 必须包含 ?riskType 和 ?riskReason 或 ?evidence。
                    - 逾期原因优先来自 bm:hasSlippageReason、bm:hasMismatchNote、状态字段；如果原因字段为空，要基于 plannedDate/dueDate 与 actualDate 或当前日期的差异生成说明。
                    - 不能仅因为计划/应付日期早于当前日期就判为风险；已完成、已回款、已关闭、已通过的对象应排除，除非 actualDate 晚于 plannedDate 或存在明确差异/延期原因。
                    - 付款逾期应满足 dueDate 已过且 paymentStatus 不是 collected/paid/closed/已回款/已付款，或存在 mismatchNote。
                    - 交付逾期应满足 actualDate 晚于 plannedDate、plannedDate 已过但未完成，或存在 slippageReason/延期状态。
                    """;
        }
        return "";
    }

    private boolean containsAny(String text, String... tokens) {
        for (String token : tokens) {
            if (text.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private QueryPlan repairQueryPlan(
            String question,
            String provider,
            int limit,
            Map<String, Object> context,
            String failedSparql,
            Exception failure,
            boolean enableThinking) {
        String objectModelContext = objectModelPromptContext();
        String systemPrompt = """
                你是企业对象查询助手，负责修复未通过当前对象模型校验的 SPARQL。
                严格要求：
                1. 只输出修复后的 SPARQL，不要解释，不要 Markdown。
                2. 只能使用给定对象模型 schema 中出现的 bm: 类、属性和枚举。
                3. 不要使用 schema 外的旧术语或臆造术语；只允许使用下方 schema 明确列出的 bm: 术语。
                4. 保持用户问题的语义目标，不要改成无关查询。
                5. 查询必须是 SELECT，必须包含 LIMIT，最大 LIMIT 为 %d。
                6. 当前日期是 %s。
                7. 如果用户问题是风险/逾期/异常类，修复后 SELECT 必须包含 ?riskType 和 ?riskReason 或 ?evidence，保证结果可以解释原因。

                对象模型 schema：
                %s

                当前业务上下文：
                %s
                """.formatted(limit, LocalDate.now(), objectModelContext, contextPrompt(context));
        String userPrompt = """
                用户问题：
                %s

                %s

                未通过校验的 SPARQL：
                %s

                校验错误：
                %s

                请修复为当前对象模型可执行的 SPARQL。
                """.formatted(question, queryIntentHint(question), failedSparql, cleanError(failure));
        return generateWithThinkingFallback(
                provider,
                systemPrompt,
                userPrompt,
                1200,
                limit,
                enableThinking,
                "llm_repaired",
                "llm_repaired_thinking_fallback");
    }

    private String cleanError(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return exception.getClass().getSimpleName();
        }
        return message.replaceAll("\\s+", " ").trim();
    }

    private String objectModelPromptContext() {
        Map<String, Object> mapping = publishedObjectMapping();
        Map<String, Object> objects = mapValue(mapping.get("objects"));
        if (objects.isEmpty()) {
            return ontologySchemaService.compactPromptContext();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>\n");
        sb.append("Classes: ");
        sb.append(objects.entrySet().stream()
                .map(entry -> "bm:" + stringValue(entry.getKey()) + labelSuffix(stringValue(mapValue(entry.getValue()).get("label"))))
                .sorted()
                .collect(Collectors.joining(", ")));

        List<String> objectProperties = new ArrayList<>();
        List<String> datatypeProperties = new ArrayList<>();
        for (var objectEntry : objects.entrySet()) {
            String source = stringValue(objectEntry.getKey());
            Map<String, Object> object = mapValue(objectEntry.getValue());
            for (var relationEntry : mapValue(object.get("relations")).entrySet()) {
                Map<String, Object> relation = mapValue(relationEntry.getValue());
                String property = firstNonBlank(
                        stringValue(relation.get("rdf_property")),
                        stringValue(relationEntry.getKey()));
                String target = stringValue(relation.get("target_type"));
                if (!property.isBlank() && !target.isBlank()) {
                    objectProperties.add("bm:" + property + "[" + source + "->" + target + "]");
                }
            }
            for (var propertyEntry : mapValue(object.get("properties")).entrySet()) {
                Map<String, Object> property = mapValue(propertyEntry.getValue());
                String rdfProperty = stringValue(property.get("rdf_property"));
                String type = stringValue(property.get("type"));
                if (!rdfProperty.isBlank()) {
                    datatypeProperties.add("bm:" + rdfProperty + "[" + source + "->" + firstNonBlank(type, "literal") + "]");
                }
            }
        }

        sb.append("\nObject properties: ");
        sb.append(objectProperties.stream().distinct().sorted().collect(Collectors.joining(", ")));
        sb.append("\nDatatype properties: ");
        sb.append(datatypeProperties.stream().distinct().sorted().collect(Collectors.joining(", ")));
        return sb.toString();
    }

    private Map<String, Object> publishedObjectMapping() {
        Map<String, Object> currentGraph = semanticGraphService.getObject().currentGraph();
        String businessInstancesPath = firstNonBlank(
                stringValue(currentGraph.get("businessInstancesPath")),
                stringValue(currentGraph.get("instancesPath")));
        if (businessInstancesPath.isBlank()) {
            return Map.of();
        }
        Path parent = Path.of(businessInstancesPath).toAbsolutePath().normalize().getParent();
        Path mappingPath = parent == null ? null : parent.resolve("ontology_mapping.yaml");
        if (mappingPath == null || !Files.isRegularFile(mappingPath)) {
            return Map.of();
        }
        try (InputStream input = Files.newInputStream(mappingPath)) {
            return mapValue(yaml.load(input));
        } catch (Exception exc) {
            return Map.of();
        }
    }

    private String labelSuffix(String label) {
        return label == null || label.isBlank() ? "" : "(" + label + ")";
    }

    private Map<String, Object> normalizeContext(Map<String, Object> context) {
        if (context == null || context.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (String key : List.of("scope", "workspaceId", "workspaceName", "customerId", "customerName",
                "projectId", "projectName", "bundleId", "bundleName", "primaryContractNo")) {
            String value = stringValue(context.get(key));
            if (!value.isBlank()) {
                result.put(key, value);
            }
        }
        return result;
    }

    private String contextCacheKey(Map<String, Object> context) {
        if (context == null || context.isEmpty()) {
            return "";
        }
        try {
            return objectMapper.writeValueAsString(context);
        } catch (Exception exc) {
            return context.toString();
        }
    }

    private String contextPrompt(Map<String, Object> context) {
        if (context == null || context.isEmpty()) {
            return "未绑定业务上下文。";
        }
        return context.entrySet().stream()
                .map(entry -> "- " + entry.getKey() + ": " + entry.getValue())
                .collect(Collectors.joining("\n"));
    }

    private String contextLabel(Map<String, Object> context) {
        return List.of(
                        stringValue(context.get("customerName")),
                        stringValue(context.get("projectName")),
                        stringValue(context.get("bundleName")),
                        stringValue(context.get("primaryContractNo")))
                .stream()
                .filter(value -> !value.isBlank())
                .collect(Collectors.joining(" / "));
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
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

    private SummaryResult summarize(
            String question,
            String provider,
            String sparql,
            SparqlResponse result,
            QueryCoverage coverage,
            Map<String, Object> context,
            QueryPlan plan,
            Map<String, Object> foundryEvidence) {
        try {
            List<Map<String, String>> sampleRows = result.rows().size() > 5 ? result.rows().subList(0, 5) : result.rows();
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("context", context);
            payload.put("queryMode", plan.mode());
            payload.put("matchedQuestion", plan.matchedTitle());
            payload.put("variables", result.variables());
            payload.put("currentRows", result.rowCount());
            payload.put("totalMatches", coverage.totalMatches());
            payload.put("partialResult", coverage.partialResult());
            payload.put("coverageNote", coverageNote(result, coverage));
            payload.put("insightNotes", buildInsightNotes(result));
            payload.put("sampleRows", sampleRows);
            payload.put("foundryEvidence", foundrySummaryPayload(foundryEvidence));
            String resultJson = objectMapper.writeValueAsString(payload);
            String systemPrompt = """
                    你是企业综合查询的业务摘要助手。请把关系图谱结果与提取数据层对象/原始快照证据合并成一个可信回答。
                    要求：
                    1. 只输出一段中文摘要，不要分多段。
                    2. 只能基于输入事实，不要编造不存在的合同、金额、状态或风险。
                    3. 开头用“结论：”，随后概括总命中数、核心对象、关键风险或状态。
                    4. 如果 partialResult=true，必须说明当前只是分页明细。
                    5. 如果提取数据层证据 status=ok，必须说明事实已回查提取数据层；可点出来源表或规则证据，但不要堆技术细节。
                    6. 如果提取数据层证据没有命中，要明确回答来自关系图谱结果，不能假装已核验源数据。
                    7. 字数控制在 90 到 150 个中文字符。
                    8. 不要输出 Markdown 标记、列表、表格。
                    """;
            String userPrompt = """
                    用户问题：%s

                    SPARQL：
                    %s

                    查询事实 JSON：
                    %s
                    """.formatted(question, sparql, resultJson);
            return new SummaryResult(codingModelClient.chat(provider, systemPrompt, userPrompt, 240, false, 25), false);
        } catch (Exception exc) {
            return new SummaryResult("", true);
        }
    }

    private Map<String, Object> foundrySummaryPayload(Map<String, Object> foundryEvidence) {
        if (foundryEvidence == null || foundryEvidence.isEmpty()) {
            return Map.of("status", "skipped", "reason", "未执行提取数据层回查。");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", foundryEvidence.getOrDefault("status", "skipped"));
        payload.put("publishRun", foundryEvidence.getOrDefault("publishRun", ""));
        payload.put("objectCount", foundryEvidence.getOrDefault("objectCount", 0));
        payload.put("rawSnapshotCount", foundryEvidence.getOrDefault("rawSnapshotCount", 0));
        payload.put("ruleFindingCount", foundryEvidence.getOrDefault("ruleFindingCount", 0));
        payload.put("warnings", foundryEvidence.getOrDefault("warnings", List.of()));
        payload.put("objects", sampleList(foundryEvidence.get("objects"), 8));
        payload.put("rawSnapshots", sampleList(foundryEvidence.get("rawSnapshots"), 5));
        payload.put("ruleFindings", sampleList(foundryEvidence.get("ruleFindings"), 8));
        return payload;
    }

    private List<?> sampleList(Object value, int limit) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.size() <= limit ? list : list.subList(0, limit);
    }

    private QueryCoverage resolveCoverage(String sparql, SparqlResponse result, int limit) {
        if (isAggregateQuery(sparql)) {
            return new QueryCoverage(null, null, false);
        }

        String countSparql = buildCountSparql(sparql);
        if (countSparql == null) {
            return new QueryCoverage(null, null, result.rowCount() >= limit);
        }

        try {
            SparqlResponse countResult = sparqlService.query(countSparql, 1);
            Integer total = countResult.rows().stream()
                    .findFirst()
                    .map(row -> row.get("total"))
                    .map(this::parseInteger)
                    .orElse(null);
            return new QueryCoverage(countSparql, total, total != null && total > result.rowCount());
        } catch (Exception exc) {
            return new QueryCoverage(countSparql, null, result.rowCount() >= limit);
        }
    }

    private String buildCountSparql(String sparql) {
        String query = stripTrailingOrderLimitOffset(sparql).trim();
        if (!query.toLowerCase().contains("where")) {
            return null;
        }

        StringBuilder prefixes = new StringBuilder();
        Matcher prefixMatcher = Pattern.compile("(?im)^\\s*prefix\\s+[^\\n]+\\n?").matcher(query);
        while (prefixMatcher.find()) {
            prefixes.append(prefixMatcher.group());
        }
        String body = prefixMatcher.replaceAll("").trim();
        if (!body.toLowerCase().startsWith("select")) {
            return null;
        }

        return prefixes + "\nSELECT (COUNT(*) AS ?total)\nWHERE {\n  {\n"
                + indent(body, "    ")
                + "\n  }\n}";
    }

    private String stripTrailingOrderLimitOffset(String sparql) {
        String query = sparql.trim();
        query = query.replaceAll("(?is)\\s+offset\\s+\\d+\\s*$", "");
        query = query.replaceAll("(?is)\\s+limit\\s+\\d+\\s*$", "");
        query = query.replaceAll("(?is)\\s+order\\s+by\\s+.+$", "");
        return query;
    }

    private String indent(String text, String prefix) {
        return text.lines()
                .map(line -> prefix + line)
                .collect(Collectors.joining("\n"));
    }

    private boolean isAggregateQuery(String sparql) {
        String normalized = sparql.toLowerCase();
        return normalized.contains("count(")
                || normalized.contains("sum(")
                || normalized.contains("avg(")
                || normalized.contains("min(")
                || normalized.contains("max(")
                || normalized.contains("group by");
    }

    private String coverageNote(SparqlResponse result, QueryCoverage coverage) {
        if (coverage.totalMatches() == null) {
            return "当前返回 " + result.rowCount() + " 行。";
        }
        if (coverage.partialResult()) {
            return "总命中 " + coverage.totalMatches() + " 条，当前显示 " + result.rowCount() + " 条分页明细。";
        }
        return "总命中 " + coverage.totalMatches() + " 条，当前显示 " + result.rowCount() + " 条，已覆盖全部命中。";
    }

    private String buildInsightNotes(SparqlResponse result) {
        if (result.rows().isEmpty()) {
            return "当前返回 0 行。";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("当前返回 ").append(result.rowCount()).append(" 行。");
        appendSum(sb, result, "hits", "规则命中累计");
        appendSum(sb, result, "hitCount", "规则命中累计");
        appendDistinct(sb, result, "ruleCode", "涉及规则");
        appendTopValues(sb, result, "ruleName", "出现次数较多的规则");
        appendTopValues(sb, result, "severity", "严重等级分布");
        appendTopValues(sb, result, "recommendation", "主要建议动作");
        appendDistinct(sb, result, "contractNo", "涉及合同");
        appendDistinct(sb, result, "projectName", "涉及项目");
        appendDistinct(sb, result, "moduleCode", "涉及模块");
        appendTopValues(sb, result, "riskType", "风险类型分布");
        appendTopValues(sb, result, "riskReason", "风险原因");
        appendTopValues(sb, result, "evidence", "风险证据");
        appendTopValues(sb, result, "status", "状态分布");
        appendDateRange(sb, result, "plannedDate", "计划日期范围");
        appendDateRange(sb, result, "actualDate", "实际日期范围");
        appendDelayStats(sb, result);
        return sb.toString();
    }

    private void appendDistinct(StringBuilder sb, SparqlResponse result, String field, String label) {
        long count = result.rows().stream()
                .map(row -> row.get(field))
                .filter(Objects::nonNull)
                .distinct()
                .count();
        if (count > 0) {
            sb.append("\n").append(label).append("：").append(count).append(" 个。");
        }
    }

    private void appendTopValues(StringBuilder sb, SparqlResponse result, String field, String label) {
        Map<String, Long> counts = result.rows().stream()
                .map(row -> row.get(field))
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(value -> value, Collectors.counting()));
        if (counts.isEmpty()) {
            return;
        }
        String top = counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()))
                .limit(3)
                .map(entry -> entry.getKey() + "(" + entry.getValue() + ")")
                .collect(Collectors.joining("、"));
        sb.append("\n").append(label).append("：").append(top).append("。");
    }

    private void appendSum(StringBuilder sb, SparqlResponse result, String field, String label) {
        long sum = result.rows().stream()
                .map(row -> row.get(field))
                .filter(Objects::nonNull)
                .mapToLong(this::parseLong)
                .sum();
        if (sum > 0) {
            sb.append("\n").append(label).append("：").append(sum).append(" 条。");
        }
    }

    private void appendDateRange(StringBuilder sb, SparqlResponse result, String field, String label) {
        List<LocalDate> dates = result.rows().stream()
                .map(row -> parseDate(row.get(field)))
                .filter(Objects::nonNull)
                .sorted()
                .toList();
        if (!dates.isEmpty()) {
            sb.append("\n").append(label).append("：")
                    .append(dates.get(0)).append(" 至 ").append(dates.get(dates.size() - 1)).append("。");
        }
    }

    private void appendDelayStats(StringBuilder sb, SparqlResponse result) {
        List<Long> delays = result.rows().stream()
                .map(row -> {
                    LocalDate promised = parseDate(row.get("promisedDate"));
                    LocalDate actual = parseDate(row.get("actualDate"));
                    if (promised == null || actual == null) {
                        return null;
                    }
                    return ChronoUnit.DAYS.between(promised, actual);
                })
                .filter(Objects::nonNull)
                .sorted()
                .toList();
        if (!delays.isEmpty()) {
            sb.append("\n").append("延迟天数范围：")
                    .append(delays.get(0)).append(" 至 ").append(delays.get(delays.size() - 1)).append(" 天。");
        }
    }

    private LocalDate parseDate(String value) {
        if (value == null || value.length() < 10) {
            return null;
        }
        try {
            return LocalDate.parse(value.substring(0, 10));
        } catch (Exception exc) {
            return null;
        }
    }

    private long parseLong(String value) {
        try {
            return Long.parseLong(value);
        } catch (Exception exc) {
            return 0L;
        }
    }

    private Integer parseInteger(String value) {
        try {
            return value == null ? null : Integer.parseInt(value);
        } catch (Exception exc) {
            return null;
        }
    }

    private int intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? 0 : Integer.parseInt(String.valueOf(value));
        } catch (Exception exc) {
            return 0;
        }
    }

    private String extractSparql(String content, int limit) {
        String trimmed = content.trim();
        if (trimmed.contains("```")) {
            trimmed = trimmed.replaceAll("(?s).*?```(?:sparql)?\\s*", "");
            trimmed = trimmed.replaceAll("(?s)```.*", "").trim();
        }
        int prefixIndex = indexOfIgnoreCase(trimmed, "PREFIX");
        int selectIndex = indexOfIgnoreCase(trimmed, "SELECT");
        if (prefixIndex >= 0) {
            trimmed = trimmed.substring(prefixIndex).trim();
        } else if (selectIndex >= 0) {
            trimmed = "PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>\n" + trimmed.substring(selectIndex).trim();
        }
        trimmed = ensureStableOrder(trimmed);
        if (!trimmed.toLowerCase().matches("(?s).*\\blimit\\s+\\d+\\s*$")) {
            trimmed = trimmed + "\nLIMIT " + limit;
        }
        return trimmed;
    }

    private String ensureStableOrder(String sparql) {
        String normalized = sparql.toLowerCase();
        if (isAggregateQuery(sparql) || normalized.contains("order by")) {
            return sparql;
        }

        Matcher selectMatcher = Pattern.compile("(?is)select\\s+(?:distinct\\s+)?(.+?)\\s+where").matcher(sparql);
        if (!selectMatcher.find()) {
            return sparql;
        }
        Matcher variableMatcher = Pattern.compile("\\?(\\w+)").matcher(selectMatcher.group(1));
        if (!variableMatcher.find()) {
            return sparql;
        }
        String orderVariable = "?" + variableMatcher.group(1);
        Matcher limitMatcher = Pattern.compile("(?is)\\s+limit\\s+\\d+\\s*$").matcher(sparql);
        if (limitMatcher.find()) {
            return sparql.substring(0, limitMatcher.start()).trim()
                    + "\nORDER BY " + orderVariable
                    + sparql.substring(limitMatcher.start());
        }
        return sparql + "\nORDER BY " + orderVariable;
    }

    private int indexOfIgnoreCase(String text, String token) {
        return text.toLowerCase().indexOf(token.toLowerCase());
    }

    private record ExampleQuestion(String code, String title, String question, String domain, List<String> keywords) {
    }

    private record QueryPlan(
            String sparql,
            String mode,
            String matchedCode,
            String matchedTitle,
            boolean thinkingEnabled,
            boolean thinkingFallback) {
    }

    private record SummaryResult(String answer, boolean timedOut) {
    }

    private record QueryCoverage(String countSparql, Integer totalMatches, boolean partialResult) {
    }
}
