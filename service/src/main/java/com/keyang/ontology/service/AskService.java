package com.keyang.ontology.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.keyang.ontology.dto.AskResponse;
import com.keyang.ontology.dto.SparqlResponse;
import org.springframework.stereotype.Service;

@Service
public class AskService {
    private final OntologySchemaService ontologySchemaService;
    private final SparqlService sparqlService;
    private final CodingModelClient codingModelClient;
    private final ObjectMapper objectMapper;
    private final Map<String, AskResponse> responseCache = new ConcurrentHashMap<>();

    public AskService(
            OntologySchemaService ontologySchemaService,
            SparqlService sparqlService,
            CodingModelClient codingModelClient,
            ObjectMapper objectMapper) {
        this.ontologySchemaService = ontologySchemaService;
        this.sparqlService = sparqlService;
        this.codingModelClient = codingModelClient;
        this.objectMapper = objectMapper;
    }

    public AskResponse ask(String question, String provider, Integer limit) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("问题不能为空。");
        }

        int effectiveLimit = limit == null || limit <= 0 ? 50 : Math.min(limit, 100);
        String normalizedProvider = codingModelClient.normalizedProvider(provider);
        long start = System.nanoTime();
        String cacheKey = normalizedProvider + "\n" + effectiveLimit + "\n" + question.trim();
        AskResponse cached = responseCache.get(cacheKey);
        if (cached != null) {
            long cacheEnd = System.nanoTime();
            return cachedResponse(cached, elapsedMs(start, cacheEnd));
        }

        String sparql = generateSparql(question, normalizedProvider, effectiveLimit);
        long afterSparql = System.nanoTime();
        SparqlResponse result = sparqlService.query(sparql, effectiveLimit);
        long afterQuery = System.nanoTime();
        QueryCoverage coverage = resolveCoverage(sparql, result, effectiveLimit);
        long afterCount = System.nanoTime();
        String answer = summarize(question, normalizedProvider, sparql, result, coverage);
        long afterSummary = System.nanoTime();
        Map<String, Long> timings = new LinkedHashMap<>();
        timings.put("generateSparql", elapsedMs(start, afterSparql));
        timings.put("rdfQuery", elapsedMs(afterSparql, afterQuery));
        if (coverage.countSparql() != null) {
            timings.put("countQuery", elapsedMs(afterQuery, afterCount));
        }
        timings.put("summarize", elapsedMs(afterCount, afterSummary));
        timings.put("total", elapsedMs(start, afterSummary));
        AskResponse response = new AskResponse(
                question,
                codingModelClient.providerName(normalizedProvider),
                codingModelClient.model(normalizedProvider),
                sparql,
                answer,
                reasoningSteps(),
                timings,
                result,
                coverage.countSparql(),
                coverage.totalMatches(),
                coverage.partialResult());
        responseCache.put(cacheKey, response);
        return response;
    }

    public void clearCache() {
        responseCache.clear();
    }

    private long elapsedMs(long start, long end) {
        return (end - start) / 1_000_000;
    }

    private AskResponse cachedResponse(AskResponse cached, long elapsedMs) {
        List<String> cachedSteps = new ArrayList<>(cached.reasoningSteps());
        cachedSteps.add("命中后端问答缓存：复用上次生成的 SPARQL、RDF4J 结果与中文总结。");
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
                cached.partialResult());
    }

    private List<String> reasoningSteps() {
        return List.of(
                "读取 Ontology v2 本体白名单：类、对象属性、数据属性、枚举个体。",
                "优先匹配高频业务查询模板；未命中时再交给选定 Coding 模型生成 SELECT 型 SPARQL。",
                "后端校验 SPARQL：禁止写入语句、限制命名空间、校验 bm: 术语必须存在于本体/RDF 白名单。",
                "RDF4J 在已加载的 OWL 本体和 Foundry v2 导出的 RDF 实例三元组上执行查询。",
                "明细查询自动补总数查询，区分“当前页样例”和“全量命中”。",
                "将压缩后的总数、洞察和少量样例交给选定模型生成中文业务总结。");
    }

    private String generateSparql(String question, String provider, int limit) {
        String templated = templateSparql(question, limit);
        if (templated != null) {
            return templated;
        }

        String systemPrompt = """
                你是企业本体论语义检索助手。你的任务是把中文业务问题转换为 SPARQL SELECT 查询。
                严格要求：
                1. 只输出 SPARQL，不要解释，不要 Markdown。
                2. 只能使用给定本体 schema 中的类、属性、枚举和 bm: 命名空间。
                3. 只能生成 SELECT 查询，禁止 INSERT/DELETE/CONSTRUCT/DESCRIBE/ASK/SERVICE。
                4. 枚举值必须使用 bm: 枚举个体，例如 bm:status_settled、bm:qc_pass。
                5. 业务编号使用字面量字段过滤，例如 ?o bm:hasOrderId "PO000001"。
                6. 对 hasRuleCode、hasSeverity、hasRuleDomain 等字符串字段过滤时，优先写成 ?x bm:hasRuleCode ?ruleCode . FILTER(STR(?ruleCode) = "R008")。
                7. 查询必须包含 LIMIT，最大 LIMIT 为 %d。
                8. 明细查询必须包含稳定 ORDER BY，优先按业务编号或日期排序。
                9. 输出必须以 PREFIX bm: 开头。

                本体 schema：
                %s

                规则查询补充：
                - 规则领域 hasRuleDomain 使用英文标准码：Supplier、Procurement、Quality、Delivery、Material、Settlement。
                - 中文“结算风险”“结算前置条件”“已结算但无质检通过”通常对应规则 bm:hasRuleCode = "R008"，或 hasRuleDomain = "Settlement"。
                - 中文“供应商认证过期”对应规则 bm:hasRuleCode = "Q_CERT_EXPIRED"。
                - 中文“A类物料供应商资质”对应规则 bm:hasRuleCode = "R001"。
                - 中文“交付短缺索赔”对应规则 bm:hasRuleCode = "R005"。
                - 中文“质检时序”对应规则 bm:hasRuleCode = "R002"。
                """.formatted(limit, ontologySchemaService.compactPromptContext());

        String userPrompt = "业务问题：" + question + "\n请生成 SPARQL。";
        return extractSparql(codingModelClient.chat(provider, systemPrompt, userPrompt), limit);
    }

    private String templateSparql(String question, int limit) {
        String normalized = question == null ? "" : question.toLowerCase();
        if (normalized.contains("超期") || normalized.contains("逾期") || normalized.contains("延期")) {
            return """
                    PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>
                    SELECT ?orderId ?supplierName ?materialName ?promisedDate ?actualDate
                    WHERE {
                      ?delivery a bm:Delivery ;
                                bm:hasIsOverdue true ;
                                bm:belongsToOrder ?po ;
                                bm:hasMaterial ?material ;
                                bm:hasDeliveryPromisedDate ?promisedDate ;
                                bm:hasActualDate ?actualDate .
                      ?po a bm:PurchaseOrder ;
                          bm:hasOrderId ?orderId ;
                          bm:hasSupplier ?supplier .
                      ?supplier a bm:Supplier ;
                                bm:hasSupplierName ?supplierName .
                      ?material a bm:Material ;
                                bm:hasMaterialName ?materialName .
                    }
                    ORDER BY ?orderId
                    LIMIT %d
                    """.formatted(limit);
        }
        if ((normalized.contains("规则") || normalized.contains("风险")) && (normalized.contains("统计") || normalized.contains("数量") || normalized.contains("汇总"))) {
            return """
                    PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>
                    SELECT ?ruleCode ?ruleName ?severity (COUNT(?finding) AS ?hits)
                    WHERE {
                      ?finding a bm:RuleFinding ;
                               bm:triggeredRule ?rule ;
                               bm:hasSeverity ?severity .
                      ?rule bm:hasRuleCode ?ruleCode ;
                            bm:hasRuleName ?ruleName .
                    }
                    GROUP BY ?ruleCode ?ruleName ?severity
                    ORDER BY DESC(?hits)
                    LIMIT %d
                    """.formatted(limit);
        }
        if (normalized.contains("结算风险") || normalized.contains("r008")) {
            return """
                    PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>
                    SELECT ?orderId ?supplierName ?materialName ?severity ?evidence ?recommendation
                    WHERE {
                      ?finding a bm:RuleFinding ;
                               bm:triggeredRule ?rule ;
                               bm:affectsObject ?order ;
                               bm:hasSeverity ?severity ;
                               bm:hasEvidence ?evidence ;
                               bm:hasRecommendation ?recommendation .
                      ?rule bm:hasRuleCode ?ruleCode .
                      FILTER(STR(?ruleCode) = "R008")
                      ?order bm:hasOrderId ?orderId ;
                             bm:hasSupplier ?supplier ;
                             bm:hasMaterial ?material .
                      ?supplier bm:hasSupplierName ?supplierName .
                      ?material bm:hasMaterialName ?materialName .
                    }
                    ORDER BY ?orderId
                    LIMIT %d
                    """.formatted(limit);
        }
        if (normalized.contains("认证过期") || normalized.contains("资质过期") || normalized.contains("q_cert_expired")) {
            return """
                    PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>
                    SELECT ?supplierName ?ruleName ?severity ?evidence ?recommendation
                    WHERE {
                      ?finding a bm:RuleFinding ;
                               bm:triggeredRule ?rule ;
                               bm:affectsObject ?supplier ;
                               bm:hasSeverity ?severity ;
                               bm:hasEvidence ?evidence ;
                               bm:hasRecommendation ?recommendation .
                      ?rule bm:hasRuleCode ?ruleCode ;
                            bm:hasRuleName ?ruleName .
                      FILTER(STR(?ruleCode) = "Q_CERT_EXPIRED")
                      ?supplier bm:hasSupplierName ?supplierName .
                    }
                    ORDER BY ?supplierName
                    LIMIT %d
                    """.formatted(limit);
        }
        if (normalized.contains("订单号") && (normalized.contains("列出") || normalized.contains("前"))) {
            return """
                    PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>
                    SELECT ?orderId
                    WHERE {
                      ?order a bm:PurchaseOrder ;
                             bm:hasOrderId ?orderId .
                    }
                    ORDER BY ?orderId
                    LIMIT %d
                    """.formatted(limit);
        }
        return null;
    }

    private String summarize(String question, String provider, String sparql, SparqlResponse result, QueryCoverage coverage) {
        try {
            List<Map<String, String>> sampleRows = result.rows().size() > 5 ? result.rows().subList(0, 5) : result.rows();
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("variables", result.variables());
            payload.put("currentRows", result.rowCount());
            payload.put("totalMatches", coverage.totalMatches());
            payload.put("partialResult", coverage.partialResult());
            payload.put("coverageNote", coverageNote(result, coverage));
            payload.put("insightNotes", buildInsightNotes(result));
            payload.put("sampleRows", sampleRows);
            String resultJson = objectMapper.writeValueAsString(payload);
            String systemPrompt = """
                    你是企业本体论语义检索的业务分析助手。请用自然、简洁的中文解释查询结果。
                    要求：
                    1. 可以有业务判断口吻，但只能基于输入中的事实，不要编造。
                    2. 如果 partialResult=true，必须明确“当前只是分页/样例明细”，不能暗示已经列完全部。
                    3. 如果 totalMatches 有值，应说清总命中数和当前显示数。
                    4. 不要逐行复读表格；最多点出 3 个代表性样例。
                    5. 不要输出 Markdown 标记，例如 **加粗**、```代码块``` 或 Markdown 表格。
                    6. 控制在 120 字以内。
                    """;
            String userPrompt = """
                    用户问题：%s

                    SPARQL：
                    %s

                    查询事实 JSON：
                    %s
                    """.formatted(question, sparql, resultJson);
            return codingModelClient.chat(provider, systemPrompt, userPrompt);
        } catch (Exception exc) {
            return fallbackSummary(result, coverage);
        }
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

    private String fallbackSummary(SparqlResponse result, QueryCoverage coverage) {
        String sample = sampleSummary(result);
        StringBuilder sb = new StringBuilder(coverageNote(result, coverage));
        if (!sample.isBlank()) {
            sb.append(" 代表性样例：").append(sample).append("。");
        }
        sb.append("完整明细请查看下方结果表格。");
        return sb.toString();
    }

    private String sampleSummary(SparqlResponse result) {
        if (result.rows().isEmpty() || result.variables().isEmpty()) {
            return "";
        }
        List<String> preferred = List.of("orderId", "supplierName", "materialName", "ruleCode", "severity", "deliveryId");
        List<String> fields = preferred.stream()
                .filter(result.variables()::contains)
                .limit(3)
                .toList();
        if (fields.isEmpty()) {
            fields = result.variables().stream().limit(2).toList();
        }
        List<String> finalFields = fields;
        return result.rows().stream()
                .limit(3)
                .map(row -> finalFields.stream()
                        .map(field -> row.get(field))
                        .filter(Objects::nonNull)
                        .filter(value -> !value.isBlank())
                        .collect(Collectors.joining(" / ")))
                .filter(value -> !value.isBlank())
                .collect(Collectors.joining("；"));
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
        appendDistinct(sb, result, "supplierName", "涉及供应商");
        appendDistinct(sb, result, "materialName", "涉及物料");
        appendTopValues(sb, result, "supplierName", "出现次数较多的供应商");
        appendDateRange(sb, result, "promisedDate", "承诺日期范围");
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

    private record QueryCoverage(String countSparql, Integer totalMatches, boolean partialResult) {
    }
}
