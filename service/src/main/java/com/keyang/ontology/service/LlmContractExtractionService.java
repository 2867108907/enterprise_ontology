package com.keyang.ontology.service;

import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

@Service
public class LlmContractExtractionService {
    private static final int MAX_TEXT_CHARS = 60_000;

    private final CodingModelClient modelClient;
    private final ObjectMapper objectMapper;

    public LlmContractExtractionService(CodingModelClient modelClient, ObjectMapper objectMapper) {
        this.modelClient = modelClient;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> extract(
            String fileName,
            String text,
            Map<String, Object> ruleDraft,
            List<Map<String, Object>> knownDocuments) {
        return extract(fileName, text, ruleDraft, knownDocuments, 60);
    }

    public Map<String, Object> extract(
            String fileName,
            String text,
            Map<String, Object> ruleDraft,
            List<Map<String, Object>> knownDocuments,
            int timeoutSeconds) {
        String provider = modelClient.normalizedProvider("");
        Map<String, Object> result = baseResult(provider);
        if (text == null || text.isBlank()) {
            result.put("status", "Skipped");
            result.put("reviewWarnings", List.of(warning("empty_text", "文件文本为空，LLM 未执行。", "")));
            return result;
        }

        long start = System.nanoTime();
        try {
            String response = modelClient.chat(provider, systemPrompt(), userPrompt(fileName, text, ruleDraft, knownDocuments), 12000, true, timeoutSeconds);
            Map<String, Object> parsed = normalize(parseJsonObject(response));
            parsed.put("status", "Succeeded");
            parsed.put("provider", modelClient.providerName(provider));
            parsed.put("model", modelClient.model(provider));
            parsed.put("generatedAt", now());
            parsed.put("elapsedMs", elapsedMs(start));
            return parsed;
        } catch (Exception exc) {
            if (Thread.currentThread().isInterrupted() || interrupted(exc)) {
                result.put("status", "Cancelled");
                result.put("elapsedMs", elapsedMs(start));
                result.put("reviewWarnings", List.of(warning(
                        "llm_cancelled",
                        "LLM 智能解析已终止，当前结果保留规则抽取草稿。",
                        exc.getMessage())));
                return result;
            }
            result.put("status", "Failed");
            result.put("error", exc.getMessage());
            result.put("elapsedMs", elapsedMs(start));
            result.put("reviewWarnings", List.of(warning(
                    "llm_failed",
                    "LLM 智能解析失败，当前结果仅使用规则抽取。",
                    exc.getMessage())));
            return result;
        }
    }

    public Map<String, Object> skipped(String reason) {
        String provider = modelClient.normalizedProvider("");
        Map<String, Object> result = baseResult(provider);
        result.put("status", "Skipped");
        result.put("reviewWarnings", List.of(warning(
                "llm_skipped",
                reason == null || reason.isBlank() ? "LLM 智能解析未执行。" : reason,
                "")));
        return result;
    }

    public Map<String, Object> cancelled(String reason) {
        String provider = modelClient.normalizedProvider("");
        Map<String, Object> result = baseResult(provider);
        result.put("status", "Cancelled");
        result.put("reviewWarnings", List.of(warning(
                "llm_cancelled",
                reason == null || reason.isBlank() ? "LLM 智能解析已终止。" : reason,
                "")));
        return result;
    }

    private String systemPrompt() {
        return """
                你是企业合同接入系统中的合同理解引擎。你的任务不是简单按关键词抽字段，而是理解合同文件的业务含义，
                尤其要识别主合同、补充协议、变更协议、验收单、技术协议、服务/维保协议之间的关系。

                严格要求：
                1. 只输出一个合法 JSON 对象，不要 Markdown，不要解释。
                2. 每个重要结论必须给 evidence，evidence 必须来自原文，尽量短但足够定位。
                3. 不确定就写 requiresReview=true，并在 reviewWarnings 里说明，不要编造。
                4. 金额、日期、百分比、月数要给 normalizedValue；日期统一 yyyy-MM-dd；金额去掉逗号和货币符号。
                5. documentType 只能是 MainContract、SupplementalAgreement、ChangeAgreement、TechnicalAgreement、AcceptanceDocument、ServiceAgreement、Other。
                6. relationType 只能是 amends、accepts、extendsServiceOf、definesTechnicalScopeOf、none。
                7. coreFields 只放稳定字段；无法预定义的新内容放 clauseFacts；补充/变更内容放 changeEvents。
                8. confidence 使用 0 到 1 的数字。
                9. 控制输出规模：coreFields 最多 15 条，changeEvents 最多 12 条，clauseFacts 最多 15 条，
                   lineItems 最多 20 条，paymentMilestones 最多 10 条，risks 最多 8 条，reviewWarnings 最多 8 条。

                输出 JSON 结构：
                {
                  "document": {
                    "documentType": "",
                    "documentName": "",
                    "summary": "",
                    "businessIntent": "",
                    "contractNo": "",
                    "relatedContractNo": "",
                    "relationType": "",
                    "confidence": 0,
                    "evidence": ""
                  },
                  "coreFields": [
                    {
                      "field": "contractId|originalContractNo|contractName|projectName|buyerName|supplierName|signingDate|totalTaxIncludedAmount|totalUntaxedAmount|taxRate|promisedDeliveryDate|warrantyMonths|supplierBankAccount|supplierBankName",
                      "label": "",
                      "value": "",
                      "normalizedValue": "",
                      "confidence": 0,
                      "evidence": "",
                      "requiresReview": false
                    }
                  ],
                  "changeEvents": [
                    {
                      "changeType": "amount|delivery|warranty|scope|payment|liability|security|acceptance|service|other",
                      "title": "",
                      "affectedClause": "",
                      "beforeValue": "",
                      "afterValue": "",
                      "impact": "",
                      "confidence": 0,
                      "evidence": "",
                      "requiresReview": false
                    }
                  ],
                  "clauseFacts": [
                    {
                      "factType": "scope|payment|delivery|warranty|liability|security|acceptance|service|risk|other",
                      "title": "",
                      "value": "",
                      "party": "",
                      "deadline": "",
                      "amount": "",
                      "confidence": 0,
                      "evidence": "",
                      "requiresReview": false
                    }
                  ],
                  "lineItems": [
                    {
                      "moduleName": "",
                      "description": "",
                      "quantity": "",
                      "amountTaxIncluded": "",
                      "taxRate": "",
                      "phase": "",
                      "confidence": 0,
                      "evidence": ""
                    }
                  ],
                  "paymentMilestones": [
                    {
                      "sequence": 1,
                      "triggerCondition": "",
                      "percentage": "",
                      "amountTaxIncluded": "",
                      "paymentMethod": "",
                      "confidence": 0,
                      "evidence": ""
                    }
                  ],
                  "risks": [
                    {
                      "riskType": "",
                      "title": "",
                      "severity": "low|medium|high",
                      "reason": "",
                      "evidence": "",
                      "recommendation": ""
                    }
                  ],
                  "reviewWarnings": [
                    {
                      "code": "",
                      "message": "",
                      "evidence": ""
                    }
                  ]
                }
                """;
    }

    private String userPrompt(
            String fileName,
            String text,
            Map<String, Object> ruleDraft,
            List<Map<String, Object>> knownDocuments) throws Exception {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("fileName", fileName);
        context.put("knownContractDocuments", knownDocuments);
        context.put("ruleDraft", ruleDraft);
        context.put("documentText", modelText(text));
        return "请解析以下合同文件，返回严格 JSON：\n" + objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(context);
    }

    private String modelText(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        if (normalized.length() <= MAX_TEXT_CHARS) {
            return normalized;
        }
        String head = normalized.substring(0, MAX_TEXT_CHARS * 2 / 3);
        String tail = normalized.substring(normalized.length() - MAX_TEXT_CHARS / 3);
        return head + "\n\n[中间文本因长度限制省略]\n\n" + tail;
    }

    private Map<String, Object> parseJsonObject(String raw) throws Exception {
        String cleaned = raw == null ? "" : raw.trim();
        if (cleaned.startsWith("```")) {
            cleaned = cleaned.replaceFirst("^```(?:json)?\\s*", "").replaceFirst("\\s*```$", "");
        }
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("模型未返回 JSON 对象: " + abbreviate(cleaned));
        }
        String json = cleaned.substring(start, end + 1);
        return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
        });
    }

    private Map<String, Object> normalize(Map<String, Object> root) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("document", mapValue(root.get("document")));
        result.put("coreFields", listOfMaps(root.get("coreFields")));
        result.put("changeEvents", listOfMaps(root.get("changeEvents")));
        result.put("clauseFacts", listOfMaps(root.get("clauseFacts")));
        result.put("lineItems", listOfMaps(root.get("lineItems")));
        result.put("paymentMilestones", listOfMaps(root.get("paymentMilestones")));
        result.put("risks", listOfMaps(root.get("risks")));
        result.put("reviewWarnings", listOfMaps(root.get("reviewWarnings")));
        return result;
    }

    private Map<String, Object> baseResult(String provider) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "Pending");
        result.put("provider", modelClient.providerName(provider));
        result.put("model", modelClient.model(provider));
        result.put("generatedAt", now());
        result.put("document", new LinkedHashMap<>());
        result.put("coreFields", new ArrayList<>());
        result.put("changeEvents", new ArrayList<>());
        result.put("clauseFacts", new ArrayList<>());
        result.put("lineItems", new ArrayList<>());
        result.put("paymentMilestones", new ArrayList<>());
        result.put("risks", new ArrayList<>());
        result.put("reviewWarnings", new ArrayList<>());
        return result;
    }

    private boolean interrupted(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private Map<String, Object> warning(String code, String message, String evidence) {
        Map<String, Object> warning = new LinkedHashMap<>();
        warning.put("code", code);
        warning.put("message", message);
        warning.put("evidence", evidence == null ? "" : evidence);
        return warning;
    }

    private long elapsedMs(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    private String now() {
        return OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    private String abbreviate(String value) {
        if (value == null) {
            return "";
        }
        return value.length() > 300 ? value.substring(0, 300) : value;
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

    private List<Map<String, Object>> listOfMaps(Object value) {
        if (!(value instanceof List<?> list)) {
            return new ArrayList<>();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : list) {
            result.add(mapValue(item));
        }
        return result;
    }
}
