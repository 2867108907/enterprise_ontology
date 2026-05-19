package com.keyang.ontology.service;

import java.io.InputStream;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

@Service
public class AdminConfigService {
    private final Path ontologyMappingPath;
    private final Path decisionModelsPath;
    private final Yaml yaml;

    public AdminConfigService(
            @Value("${admin.ontologyMappingPath}") String ontologyMappingPath,
            @Value("${admin.decisionModelsPath}") String decisionModelsPath) {
        this.ontologyMappingPath = Path.of(ontologyMappingPath);
        this.decisionModelsPath = Path.of(decisionModelsPath);
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setIndent(2);
        options.setWidth(120);
        this.yaml = new Yaml(options);
    }

    public synchronized Map<String, Object> ontologyConfig() {
        Map<String, Object> root = readYaml(ontologyMappingPath);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("version", root.get("version"));
        response.put("domain", root.get("domain"));
        response.put("namespace", root.get("namespace"));
        response.put("objects", root.getOrDefault("objects", Map.of()));
        response.put("enums", root.getOrDefault("enums", Map.of()));
        response.put("rules", root.getOrDefault("rules", List.of()));
        return response;
    }

    public synchronized Map<String, Object> decisionModels() {
        return readYaml(decisionModelsPath);
    }

    public synchronized Map<String, Object> updateOntologyObject(String objectType, Map<String, Object> updates) {
        Map<String, Object> root = readYaml(ontologyMappingPath);
        Map<String, Object> objects = objectMap(root);
        Map<String, Object> object = objectConfig(objects, objectType);
        copyIfPresent(updates, object, "label");
        copyIfPresent(updates, object, "table");
        copyIfPresent(updates, object, "pk");
        copyIfPresent(updates, object, "rdf_class");
        copyMapIfPresent(updates, object, "properties");
        copyMapIfPresent(updates, object, "relations");
        root.put("objects", objects);
        writeYaml(ontologyMappingPath, root);
        return object;
    }

    public synchronized Map<String, Object> updateOntologyEnum(String enumName, Map<String, Object> payload) {
        if (enumName == null || enumName.isBlank()) {
            throw new IllegalArgumentException("枚举名称不能为空。");
        }
        Map<String, Object> root = readYaml(ontologyMappingPath);
        Map<String, Object> enums = enumMap(root);
        Object values = payload.getOrDefault("values", payload);
        if (!(values instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("业务字典值必须是对象映射。");
        }
        Map<String, Object> next = new LinkedHashMap<>();
        for (var entry : map.entrySet()) {
            String label = stringValue(entry.getKey());
            String code = stringValue(entry.getValue());
            if (!label.isBlank() && !code.isBlank()) {
                next.put(label, code);
            }
        }
        enums.put(enumName, next);
        root.put("enums", enums);
        writeYaml(ontologyMappingPath, root);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("name", enumName);
        response.put("values", next);
        return response;
    }

    public synchronized Map<String, Object> updateRule(String code, Map<String, Object> updates) {
        Map<String, Object> root = readYaml(decisionModelsPath);
        List<Map<String, Object>> rules = rules(root);
        root.put("rules", rules);
        Map<String, Object> rule = rules.stream()
                .filter(row -> code.equals(String.valueOf(row.get("code"))))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("规则不存在: " + code));

        copyIfPresent(updates, rule, "name");
        copyIfPresent(updates, rule, "domain");
        copyIfPresent(updates, rule, "targetType");
        copyIfPresent(updates, rule, "severity");
        copyIfPresent(updates, rule, "status");
        copyIfPresent(updates, rule, "version");
        copyIfPresent(updates, rule, "condition");
        copyIfPresent(updates, rule, "recommendation");
        copyRawIfPresent(updates, rule, "conditionModel");
        if (updates.containsKey("evidenceFields")) {
            Object value = updates.get("evidenceFields");
            if (value instanceof List<?> list) {
                rule.put("evidenceFields", list.stream().map(String::valueOf).toList());
            } else {
                rule.put("evidenceFields", parseLines(String.valueOf(value)));
            }
        }

        writeYaml(decisionModelsPath, root);
        return rule;
    }

    public synchronized Map<String, Object> createRule(Map<String, Object> payload) {
        String code = stringValue(payload.get("code"));
        if (code.isBlank()) {
            throw new IllegalArgumentException("规则 code 不能为空。");
        }
        Map<String, Object> root = readYaml(decisionModelsPath);
        List<Map<String, Object>> rules = rules(root);
        boolean exists = rules.stream().anyMatch(row -> code.equals(String.valueOf(row.get("code"))));
        if (exists) {
            throw new IllegalArgumentException("规则已存在: " + code);
        }

        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("code", code);
        rule.put("name", stringValue(payload.getOrDefault("name", code)));
        rule.put("domain", stringValue(payload.getOrDefault("domain", "General")));
        rule.put("targetType", stringValue(payload.getOrDefault("targetType", "PurchaseOrder")));
        rule.put("severity", stringValue(payload.getOrDefault("severity", "warning")));
        rule.put("status", stringValue(payload.getOrDefault("status", "Draft")));
        rule.put("version", stringValue(payload.getOrDefault("version", "v1.0")));
        rule.put("condition", stringValue(payload.getOrDefault("condition", "")));
        if (payload.containsKey("conditionModel")) {
            rule.put("conditionModel", payload.get("conditionModel"));
        }
        rule.put("evidenceFields", evidenceFields(payload.get("evidenceFields")));
        rule.put("recommendation", stringValue(payload.getOrDefault("recommendation", "")));
        rules.add(rule);
        root.put("rules", rules);
        writeYaml(decisionModelsPath, root);
        return rule;
    }

    private Map<String, Object> readYaml(Path path) {
        try (InputStream input = Files.newInputStream(path)) {
            Object loaded = yaml.load(input);
            if (loaded instanceof Map<?, ?> map) {
                Map<String, Object> result = new LinkedHashMap<>();
                for (var entry : map.entrySet()) {
                    result.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                return result;
            }
            return new LinkedHashMap<>();
        } catch (Exception exc) {
            throw new IllegalStateException("读取配置失败: " + path + " - " + exc.getMessage(), exc);
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> rules(Map<String, Object> root) {
        Object raw = root.get("rules");
        if (raw instanceof List<?> list) {
            List<Map<String, Object>> result = new ArrayList<>();
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (var entry : map.entrySet()) {
                        row.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                    result.add(row);
                }
            }
            return result;
        }
        List<Map<String, Object>> empty = new ArrayList<>();
        root.put("rules", empty);
        return empty;
    }

    private void writeYaml(Path path, Map<String, Object> root) {
        try (Writer writer = Files.newBufferedWriter(path)) {
            yaml.dump(root, writer);
        } catch (Exception exc) {
            throw new IllegalStateException("写入配置失败: " + path + " - " + exc.getMessage(), exc);
        }
    }

    private Map<String, Object> objectMap(Map<String, Object> root) {
        Object raw = root.get("objects");
        if (!(raw instanceof Map<?, ?> map)) {
            Map<String, Object> empty = new LinkedHashMap<>();
            root.put("objects", empty);
            return empty;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    private Map<String, Object> objectConfig(Map<String, Object> objects, String objectType) {
        Object raw = objects.get(objectType);
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("本体类不存在: " + objectType);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        objects.put(objectType, result);
        return result;
    }

    private Map<String, Object> enumMap(Map<String, Object> root) {
        Object raw = root.get("enums");
        if (!(raw instanceof Map<?, ?> map)) {
            Map<String, Object> empty = new LinkedHashMap<>();
            root.put("enums", empty);
            return empty;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    private void copyIfPresent(Map<String, Object> source, Map<String, Object> target, String key) {
        if (source.containsKey(key)) {
            target.put(key, stringValue(source.get(key)));
        }
    }

    private void copyMapIfPresent(Map<String, Object> source, Map<String, Object> target, String key) {
        if (!source.containsKey(key)) {
            return;
        }
        Object raw = source.get(key);
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(key + " 必须是对象映射。");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        target.put(key, result);
    }

    private void copyRawIfPresent(Map<String, Object> source, Map<String, Object> target, String key) {
        if (source.containsKey(key)) {
            target.put(key, source.get(key));
        }
    }

    private List<String> parseLines(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return value.lines()
                .map(String::trim)
                .filter(line -> !line.isBlank())
                .toList();
    }

    private List<String> evidenceFields(Object value) {
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(String::valueOf)
                    .map(String::trim)
                    .filter(item -> !item.isBlank())
                    .toList();
        }
        return parseLines(String.valueOf(value == null ? "" : value));
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
