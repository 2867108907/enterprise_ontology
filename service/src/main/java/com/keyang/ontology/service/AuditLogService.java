package com.keyang.ontology.service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class AuditLogService {
    private final Path auditLogPath;
    private final ObjectMapper objectMapper;

    public AuditLogService(
            ObjectMapper objectMapper,
            @Value("${governance.auditLogPath:/Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp/config/governance_audit.jsonl}") String auditLogPath) {
        this.objectMapper = objectMapper;
        this.auditLogPath = Path.of(auditLogPath);
    }

    public synchronized Map<String, Object> record(String action, String targetType, String targetId, Object payload) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("timestamp", OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        row.put("actor", "local-admin");
        row.put("action", action);
        row.put("targetType", targetType);
        row.put("targetId", targetId);
        row.put("payload", payload == null ? Map.of() : payload);
        try {
            Files.createDirectories(auditLogPath.getParent());
            String line = objectMapper.writeValueAsString(row) + "\n";
            Files.writeString(auditLogPath, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return row;
        } catch (Exception exc) {
            throw new IllegalStateException("写入审计日志失败: " + exc.getMessage(), exc);
        }
    }

    public synchronized List<Map<String, Object>> recent(int limit) {
        if (!Files.exists(auditLogPath)) {
            return List.of();
        }
        int effectiveLimit = limit <= 0 ? 20 : Math.min(limit, 200);
        try {
            List<String> lines = Files.readAllLines(auditLogPath, StandardCharsets.UTF_8);
            Collections.reverse(lines);
            List<Map<String, Object>> result = new ArrayList<>();
            for (String line : lines) {
                if (line.isBlank()) {
                    continue;
                }
                result.add(objectMapper.readValue(line, new TypeReference<Map<String, Object>>() {
                }));
                if (result.size() >= effectiveLimit) {
                    break;
                }
            }
            return result;
        } catch (Exception exc) {
            throw new IllegalStateException("读取审计日志失败: " + exc.getMessage(), exc);
        }
    }
}
