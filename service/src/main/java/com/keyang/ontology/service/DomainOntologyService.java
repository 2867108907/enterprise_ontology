package com.keyang.ontology.service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

@Service
public class DomainOntologyService {
    private static final String ACTIVE_WORKSPACE_ID = "ocap_mvp_ontology";
    private static final Pattern CLASS_ID_PATTERN = Pattern.compile("[A-Z][A-Za-z0-9_]*");
    private static final Pattern PROPERTY_ID_PATTERN = Pattern.compile("[a-z][A-Za-z0-9_]*");
    private static final Set<String> DATA_RANGES = Set.of("string", "text", "integer", "decimal", "boolean", "date");

    private final Path domainModelPath;
    private final OntologyGenerationService ontologyGenerationService;

    public DomainOntologyService(
            @Value("${ontology.domainModelPath}") String domainModelPath,
            OntologyGenerationService ontologyGenerationService) {
        this.domainModelPath = Path.of(domainModelPath).toAbsolutePath().normalize();
        this.ontologyGenerationService = ontologyGenerationService;
    }

    public Path domainModelPath() {
        return domainModelPath;
    }

    public Map<String, Object> workspace() {
        Map<String, Object> root = readRoot();
        List<Map<String, Object>> classes = classes(root);
        List<Map<String, Object>> objectProperties = objectProperties(root);
        List<Map<String, Object>> datatypeProperties = datatypeProperties(root);
        List<Map<String, Object>> modelObjects = modelObjects(classes, objectProperties, datatypeProperties);
        List<Map<String, Object>> valueSets = valueSets(root);

        Map<String, Object> workspace = new LinkedHashMap<>();
        workspace.put("id", ACTIVE_WORKSPACE_ID);
        workspace.put("displayName", stringValue(root.getOrDefault("label", "领域本体模型")));
        workspace.put("domainCode", stringValue(root.getOrDefault("id", "domain_ontology")));
        workspace.put("status", "本体模型");
        workspace.put("description", stringValue(root.getOrDefault("description", "")));
        workspace.put("templateRole", "domain_yaml_ontology");
        workspace.put("runtimeStatus", "ontology_model");
        workspace.put("canOpen", true);
        workspace.put("editable", true);
        workspace.put("current", true);
        workspace.put("version", stringValue(root.getOrDefault("version", "")));
        workspace.put("domain", stringValue(root.getOrDefault("label", "")));
        workspace.put("namespace", namespace(root));
        workspace.put("sourceOfTruth", "domain-yaml");
        workspace.put("sourcePath", domainModelPath.toString());
        workspace.put("authoringMode", "yaml-edit-validate-generate-load");
        workspace.put("layers", layerLabels(classes));
        workspace.put("modelObjects", modelObjects);
        workspace.put("valueSets", valueSets);
        workspace.put("objectTypes", modelObjects.stream().map(row -> row.get("id")).toList());
        workspace.put("objectTypeCount", modelObjects.size());
        workspace.put("valueSetCount", valueSets.size());
        workspace.put("individualCount", valueSets.stream().mapToInt(this::valueSetValueCount).sum());
        workspace.put("metaModelVersion", stringValue(root.getOrDefault("version", "domain-ontology")));
        workspace.put("metaModel", metaModelSummary(root, modelObjects, objectProperties, datatypeProperties));
        workspace.put("updatedAt", OffsetDateTime.now().toString());
        return workspace;
    }

    public Map<String, Object> root() {
        return readRoot();
    }

    public List<Map<String, Object>> classes() {
        return classes(readRoot());
    }

    public List<Map<String, Object>> objectProperties() {
        return objectProperties(readRoot());
    }

    public List<Map<String, Object>> datatypeProperties() {
        return datatypeProperties(readRoot());
    }

    public List<Map<String, Object>> diagnostics() {
        return diagnostics(readRoot());
    }

    public synchronized Map<String, Object> upsertObject(String objectId, Map<String, Object> payload) {
        Map<String, Object> root = readRoot();
        Map<String, Object> beforeRoot = normalizeMap(root);
        String classId = applyObjectPayload(root, objectId, payload);
        Map<String, Object> changeSet = changeSet(beforeRoot, root, classId);
        validateRootForWrite(root);
        Path backup = backupDomainModel();
        writeRoot(root);
        Map<String, Object> generation = generateOrRestore(backup);
        return mutationResponse("saved", classId, generation, changeSet);
    }

    public synchronized Map<String, Object> validateObjectDraft(String objectId, Map<String, Object> payload) {
        Map<String, Object> root = readRoot();
        Map<String, Object> beforeRoot = normalizeMap(root);
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Object> changeSet = unavailableChangeSet("草稿尚未成功应用。");
        String classId = firstNonBlank(stringValue(payload.get("id")), stringValue(objectId));
        try {
            classId = applyObjectPayload(root, objectId, payload);
            changeSet = changeSet(beforeRoot, root, classId);
            rows.addAll(diagnostics(root));
            List<String> cycles = classHierarchyCycles(section(root, "classes"));
            addDiagnostic(rows, "class_hierarchy_cycle", "error", "类层级存在继承环", cycles, "调整 subClassOf，保持类层级为 DAG。");
        } catch (IllegalArgumentException exc) {
            addDiagnostic(rows, "draft_payload", "error", "草稿无法应用到领域 YAML", List.of(exc.getMessage()), "修正草稿字段后再校验。");
        }
        return validationResponse(classId, rows, changeSet);
    }

    private String applyObjectPayload(Map<String, Object> root, String objectId, Map<String, Object> payload) {
        String classId = sanitizeClassId(firstNonBlank(stringValue(payload.get("id")), objectId));
        String existingId = sanitizeClassId(stringValue(objectId));
        if (classId.isBlank()) {
            throw new IllegalArgumentException("概念 ID 不能为空。");
        }
        if (!CLASS_ID_PATTERN.matcher(classId).matches()) {
            throw new IllegalArgumentException("概念 ID 必须是 UpperCamelCase，例如 MESDeploymentInstance。");
        }
        if (!existingId.isBlank() && !existingId.equals(classId)) {
            throw new IllegalArgumentException("暂不支持从前端重命名概念；请先删除旧概念后新增。");
        }

        Map<String, Object> classes = section(root, "classes");
        Map<String, Object> classConfig = mapValue(classes.get(classId));
        String parent = sanitizeClassId(firstNonBlank(stringValue(payload.get("subClassOf")), stringValue(classConfig.get("subClassOf"))));
        if (classId.equals(parent)) {
            throw new IllegalArgumentException("概念不能把自己作为上位类。");
        }
        if (!parent.isBlank() && !classes.containsKey(parent)) {
            throw new IllegalArgumentException("上位类不存在: " + parent);
        }

        classConfig.put("label", firstNonBlank(stringValue(payload.get("displayName")), stringValue(classConfig.get("label")), classId));
        classConfig.put("layer", normalizeLayer(firstNonBlank(stringValue(payload.get("ontologyLayerId")), stringValue(payload.get("ontologyLayer")), stringValue(classConfig.get("layer")), "context")));
        putOrRemove(classConfig, "subClassOf", parent);
        putOrRemove(classConfig, "notes", firstNonBlank(stringValue(payload.get("definition")), stringValue(classConfig.get("notes"))));
        if (Boolean.TRUE.equals(payload.get("abstractConcept")) || "abstract-class".equals(stringValue(payload.get("conceptKind")))) {
            classConfig.put("abstract", true);
        } else if (!"upper".equals(stringValue(classConfig.get("layer")))) {
            classConfig.remove("abstract");
        }
        Object synonyms = payload.get("synonyms");
        if (synonyms instanceof List<?> list) {
            List<String> values = list.stream().map(this::stringValue).filter(item -> !item.isBlank()).toList();
            if (values.isEmpty()) {
                classConfig.remove("synonyms");
            } else {
                classConfig.put("synonyms", values);
            }
        }
        classes.put(classId, classConfig);
        root.put("classes", classes);

        replaceDatatypeProperties(root, classId, listOfMaps(payload.get("propertyTypes")));
        replaceObjectProperties(root, classId, listOfMaps(payload.get("relationTypes")), classes);
        return classId;
    }

    public synchronized Map<String, Object> deleteObject(String objectId) {
        Map<String, Object> root = readRoot();
        String classId = sanitizeClassId(objectId);
        if (classId.isBlank()) {
            throw new IllegalArgumentException("概念 ID 不能为空。");
        }
        Map<String, Object> classes = section(root, "classes");
        if (!classes.containsKey(classId)) {
            throw new IllegalArgumentException("概念不存在: " + classId);
        }
        Map<String, Object> beforeRoot = normalizeMap(root);
        List<String> references = referencesToClass(root, classId);
        if (!references.isEmpty()) {
            throw new IllegalArgumentException("概念仍被引用，不能删除: " + String.join(", ", references));
        }
        classes.remove(classId);
        root.put("classes", classes);
        removePropertiesForDomain(root, "datatypeProperties", classId);
        removePropertiesForDomain(root, "objectProperties", classId);
        validateRootForWrite(root);
        Map<String, Object> changeSet = changeSet(beforeRoot, root, classId);
        Path backup = backupDomainModel();
        writeRoot(root);
        Map<String, Object> generation = generateOrRestore(backup);
        return mutationResponse("deleted", classId, generation, changeSet);
    }

    private List<Map<String, Object>> diagnostics(Map<String, Object> root) {
        Map<String, Object> classes = section(root, "classes");
        List<String> missingDefinition = new ArrayList<>();
        List<String> missingEndpoint = new ArrayList<>();
        List<String> missingInverse = new ArrayList<>();
        List<String> invalidInverse = new ArrayList<>();
        List<String> invalidPropertyChain = new ArrayList<>();
        List<String> missingCardinality = new ArrayList<>();
        List<String> invalidDatatypeProperty = new ArrayList<>();

        for (Map.Entry<String, Object> entry : classes.entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            if (stringValue(config.get("notes")).isBlank()) {
                missingDefinition.add(entry.getKey());
            }
            String parent = stringValue(config.get("subClassOf"));
            if (!parent.isBlank() && !classes.containsKey(parent)) {
                missingEndpoint.add(entry.getKey() + ".subClassOf -> " + parent);
            }
        }

        for (Map.Entry<String, Object> entry : section(root, "objectProperties").entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            String domain = stringValue(config.get("domain"));
            String range = stringValue(config.get("range"));
            if (!classes.containsKey(domain) || !classes.containsKey(range)) {
                missingEndpoint.add(entry.getKey() + " " + domain + " -> " + range);
            }
            if (stringValue(config.get("inverseOf")).isBlank()) {
                missingInverse.add(entry.getKey());
            }
            if (cardinalityText(config).isBlank()) {
                missingCardinality.add(entry.getKey());
            }
        }
        invalidInverse.addAll(invalidInverseFindings(section(root, "objectProperties")));
        invalidPropertyChain.addAll(invalidPropertyChainFindings(section(root, "objectProperties")));

        for (Map.Entry<String, Object> entry : section(root, "datatypeProperties").entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            String domain = stringValue(config.get("domain"));
            if (!classes.containsKey(domain)) {
                missingEndpoint.add(entry.getKey() + " " + domain);
            }
            String range = firstNonBlank(stringValue(config.get("range")), "string");
            if (!DATA_RANGES.contains(range)) {
                invalidDatatypeProperty.add("datatypeProperties." + entry.getKey() + ".range must be one of " + String.join(", ", DATA_RANGES));
            }
            String valueSet = stringValue(config.get("valueSet"));
            if (!valueSet.isBlank() && !section(root, "valueSets").containsKey(valueSet)) {
                invalidDatatypeProperty.add("datatypeProperties." + entry.getKey() + ".valueSet references missing valueSet " + valueSet);
            }
            if (cardinalityText(config).isBlank()) {
                missingCardinality.add(entry.getKey());
            }
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        addDiagnostic(rows, "missing_definition", "warning", "概念缺少语义定义", missingDefinition, "在领域 YAML 的 notes 中补充稳定定义。");
        addDiagnostic(rows, "missing_endpoint", "error", "关系引用了不存在的概念", missingEndpoint, "修正 domain/range/subClassOf，使其指向已声明类。");
        addDiagnostic(rows, "missing_inverse", "warning", "对象关系缺少 inverseOf", missingInverse, "为对象关系补充反向关系，方便审查方向是否正确。");
        addDiagnostic(rows, "invalid_inverse", "error", "对象关系 inverseOf 不合法", invalidInverse, "修正 inverseOf 命名、自引用、重复目标或显式反向关系闭合。");
        addDiagnostic(rows, "invalid_property_chain", "error", "Property chain 不合法", invalidPropertyChain, "确保 propertyChain 至少包含两个对象属性，并引用已声明或可生成的 inverseOf。");
        addDiagnostic(rows, "invalid_datatype_property", "error", "数据属性 range/valueSet 不合法", invalidDatatypeProperty, "使用受支持的 XSD range，并确保 enum 属性引用已声明 valueSet。");
        addDiagnostic(rows, "missing_cardinality", "warning", "属性或关系缺少基数约束", missingCardinality, "补充 cardinality、minCardinality 或 maxCardinality。");
        return rows;
    }

    private List<String> invalidInverseFindings(Map<String, Object> objectProperties) {
        List<String> findings = new ArrayList<>();
        Map<String, List<String>> inverseOwners = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : objectProperties.entrySet()) {
            String propertyId = entry.getKey();
            Map<String, Object> config = mapValue(entry.getValue());
            String inverse = stringValue(config.get("inverseOf"));
            if (inverse.isBlank()) {
                continue;
            }
            inverseOwners.computeIfAbsent(inverse, key -> new ArrayList<>()).add(propertyId);
            if (propertyId.equals(inverse)) {
                findings.add("objectProperties." + propertyId + ".inverseOf must not point to itself");
            }
            if (!PROPERTY_ID_PATTERN.matcher(inverse).matches()) {
                findings.add("objectProperties." + propertyId + ".inverseOf must be lowerCamelCase: " + inverse);
            }
            if (objectProperties.containsKey(inverse)) {
                Map<String, Object> inverseConfig = mapValue(objectProperties.get(inverse));
                String reciprocal = stringValue(inverseConfig.get("inverseOf"));
                if (!propertyId.equals(reciprocal)) {
                    findings.add("objectProperties." + propertyId + ".inverseOf -> " + inverse + " is not reciprocal");
                }
                String domain = stringValue(config.get("domain"));
                String range = stringValue(config.get("range"));
                String inverseDomain = stringValue(inverseConfig.get("domain"));
                String inverseRange = stringValue(inverseConfig.get("range"));
                if (!domain.isBlank() && !range.isBlank() && (!range.equals(inverseDomain) || !domain.equals(inverseRange))) {
                    findings.add("objectProperties." + propertyId + ".inverseOf -> " + inverse + " does not swap domain/range");
                }
            }
        }
        inverseOwners.entrySet().stream()
                .filter(entry -> entry.getValue().size() > 1)
                .forEach(entry -> findings.add("inverseOf target " + entry.getKey() + " is reused by " + String.join(", ", entry.getValue())));
        return findings.stream().sorted().toList();
    }

    private List<String> invalidPropertyChainFindings(Map<String, Object> objectProperties) {
        Set<String> knownProperties = generatedObjectPropertyNames(objectProperties);
        List<String> findings = new ArrayList<>();
        for (Map.Entry<String, Object> entry : objectProperties.entrySet()) {
            List<String> propertyChain = stringList(mapValue(entry.getValue()).get("propertyChain"));
            if (propertyChain.isEmpty()) {
                continue;
            }
            if (propertyChain.size() < 2) {
                findings.add("objectProperties." + entry.getKey() + ".propertyChain must contain at least two properties");
            }
            for (String propertyId : propertyChain) {
                if (!knownProperties.contains(propertyId)) {
                    findings.add("objectProperties." + entry.getKey() + ".propertyChain references missing " + propertyId);
                }
            }
        }
        return findings.stream().sorted().toList();
    }

    private Set<String> generatedObjectPropertyNames(Map<String, Object> objectProperties) {
        Set<String> names = new LinkedHashSet<>(objectProperties.keySet());
        for (Object value : objectProperties.values()) {
            String inverse = stringValue(mapValue(value).get("inverseOf"));
            if (!inverse.isBlank()) {
                names.add(inverse);
            }
        }
        return names;
    }

    public String activeWorkspaceId() {
        return ACTIVE_WORKSPACE_ID;
    }

    private List<Map<String, Object>> modelObjects(
            List<Map<String, Object>> classes,
            List<Map<String, Object>> objectProperties,
            List<Map<String, Object>> datatypeProperties) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> cls : classes) {
            String id = stringValue(cls.get("id"));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id);
            row.put("displayName", firstNonBlank(stringValue(cls.get("label")), id));
            row.put("ontologyLayer", stringValue(cls.get("layerLabel")));
            row.put("ontologyLayerId", stringValue(cls.get("layer")));
            row.put("subClassOf", stringValue(cls.get("subClassOf")));
            row.put("conceptKind", stringValue(cls.get("conceptKind")));
            row.put("definition", stringValue(cls.get("definition")));
            row.put("abstractConcept", Boolean.TRUE.equals(cls.get("abstractConcept")));
            row.put("status", stringValue(cls.get("status")));
            row.put("source", stringValue(cls.get("source")));
            row.put("synonyms", cls.getOrDefault("synonyms", List.of()));
            row.put("axioms", axiomsForClass(cls));
            row.put("properties", List.of());
            row.put("relations", List.of());
            row.put("propertyTypes", propertyTypesFor(id, datatypeProperties));
            row.put("relationTypes", relationTypesFor(cls, objectProperties));
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> propertyTypesFor(String classId, List<Map<String, Object>> datatypeProperties) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> property : datatypeProperties) {
            if (!classId.equals(property.get("domain"))) {
                continue;
            }
            String rdfProperty = stringValue(property.get("id"));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", propertyDisplayId(rdfProperty));
            row.put("name", propertyDisplayId(rdfProperty));
            row.put("label", firstNonBlank(stringValue(property.get("label")), propertyDisplayId(rdfProperty)));
            row.put("rdfProperty", rdfProperty);
            row.put("sourceField", propertyDisplayId(rdfProperty));
            String valueSet = stringValue(property.get("valueSet"));
            row.put("type", valueSet.isBlank() ? stringValue(property.getOrDefault("range", "string")) : "enum");
            row.put("enumName", valueSet);
            row.put("cardinality", property.getOrDefault("cardinality", ""));
            row.put("minCardinality", property.getOrDefault("minCardinality", ""));
            row.put("maxCardinality", property.getOrDefault("maxCardinality", ""));
            row.put("notes", property.getOrDefault("notes", ""));
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> relationTypesFor(Map<String, Object> cls, List<Map<String, Object>> objectProperties) {
        String classId = stringValue(cls.get("id"));
        List<Map<String, Object>> rows = new ArrayList<>();
        String parent = stringValue(cls.get("subClassOf"));
        if (!parent.isBlank()) {
            Map<String, Object> taxonomy = new LinkedHashMap<>();
            taxonomy.put("id", "subTypeOf");
            taxonomy.put("name", "subTypeOf");
            taxonomy.put("label", "属于");
            taxonomy.put("rdfProperty", "rdfs:subClassOf");
            taxonomy.put("sourceField", "subClassOf");
            taxonomy.put("targetObjectType", parent);
            taxonomy.put("cardinality", "exactly-one");
            taxonomy.put("relationKind", "taxonomy");
            rows.add(taxonomy);
        }
        for (Map<String, Object> property : objectProperties) {
            if (!classId.equals(property.get("domain"))) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            String id = stringValue(property.get("id"));
            row.put("id", id);
            row.put("name", id);
            row.put("label", firstNonBlank(stringValue(property.get("label")), id));
            row.put("rdfProperty", id);
            row.put("sourceField", id);
            row.put("targetObjectType", stringValue(property.get("range")));
            row.put("cardinality", property.getOrDefault("cardinality", ""));
            row.put("minCardinality", property.getOrDefault("minCardinality", ""));
            row.put("maxCardinality", property.getOrDefault("maxCardinality", ""));
            row.put("inverseOf", property.getOrDefault("inverseOf", ""));
            row.put("inverseLabel", property.getOrDefault("inverseLabel", ""));
            row.put("direction", property.getOrDefault("direction", ""));
            row.put("relationKind", property.getOrDefault("relationKind", ""));
            row.put("transitive", booleanValue(property.get("transitive")));
            row.put("propertyChain", stringList(property.get("propertyChain")));
            row.put("semanticMeaning", property.getOrDefault("notes", ""));
            rows.add(row);
        }
        return rows;
    }

    private List<String> axiomsForClass(Map<String, Object> cls) {
        List<String> axioms = new ArrayList<>();
        String parent = stringValue(cls.get("subClassOf"));
        if (!parent.isBlank()) {
            axioms.add("subClassOf " + parent);
        }
        if (Boolean.TRUE.equals(cls.get("abstractConcept"))) {
            axioms.add("abstract concept");
        }
        return axioms;
    }

    private Map<String, Object> metaModelSummary(
            Map<String, Object> root,
            List<Map<String, Object>> modelObjects,
            List<Map<String, Object>> objectProperties,
            List<Map<String, Object>> datatypeProperties) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("schemaVersion", stringValue(root.getOrDefault("version", "domain-ontology")));
        summary.put("ontologyModelId", stringValue(root.getOrDefault("id", "")));
        summary.put("sourceOfTruth", domainModelPath.toString());
        summary.put("objectTypeCount", modelObjects.size());
        summary.put("objectPropertyCount", objectProperties.size());
        summary.put("datatypePropertyCount", datatypeProperties.size());
        summary.put("concepts", modelObjects.stream()
                .map(row -> Map.of(
                        "id", row.getOrDefault("id", ""),
                        "displayName", row.getOrDefault("displayName", ""),
                        "ontologyLayer", row.getOrDefault("ontologyLayer", ""),
                        "conceptKind", row.getOrDefault("conceptKind", "")))
                .toList());
        return summary;
    }

    private List<Map<String, Object>> classes(Map<String, Object> root) {
        List<Map<String, Object>> rows = new ArrayList<>();
        String defaultStatus = stringValue(root.get("status"));
        String defaultSource = stringValue(root.get("source"));
        for (Map.Entry<String, Object> entry : section(root, "classes").entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            String layer = stringValue(config.get("layer"));
            boolean abstractConcept = booleanValue(config.get("abstract")) || "upper".equals(layer);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", entry.getKey());
            row.put("label", firstNonBlank(stringValue(config.get("label")), entry.getKey()));
            row.put("layer", layer);
            row.put("layerLabel", layerLabel(layer));
            row.put("group", groupForLayer(layer));
            row.put("subClassOf", stringValue(config.get("subClassOf")));
            row.put("definition", stringValue(config.get("notes")));
            row.put("abstractConcept", abstractConcept);
            row.put("conceptKind", conceptKind(layer, abstractConcept));
            row.put("status", firstNonBlank(stringValue(config.get("status")), defaultStatus));
            row.put("source", firstNonBlank(stringValue(config.get("source")), defaultSource));
            row.put("synonyms", stringList(config.get("synonyms")));
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> objectProperties(Map<String, Object> root) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map.Entry<String, Object> entry : section(root, "objectProperties").entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", entry.getKey());
            row.put("label", firstNonBlank(stringValue(config.get("label")), entry.getKey()));
            row.put("domain", stringValue(config.get("domain")));
            row.put("range", stringValue(config.get("range")));
            row.put("inverseOf", stringValue(config.get("inverseOf")));
            row.put("inverseLabel", stringValue(config.get("inverseLabel")));
            row.put("direction", stringValue(config.get("direction")));
            row.put("cardinality", cardinalityText(config));
            row.put("minCardinality", stringValue(config.get("minCardinality")));
            row.put("maxCardinality", stringValue(config.get("maxCardinality")));
            row.put("relationKind", stringValue(config.get("relationKind")));
            row.put("transitive", booleanValue(config.get("transitive")));
            row.put("propertyChain", stringList(config.get("propertyChain")));
            row.put("notes", stringValue(config.get("notes")));
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> datatypeProperties(Map<String, Object> root) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map.Entry<String, Object> entry : section(root, "datatypeProperties").entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", entry.getKey());
            row.put("label", firstNonBlank(stringValue(config.get("label")), entry.getKey()));
            row.put("domain", stringValue(config.get("domain")));
            row.put("range", firstNonBlank(stringValue(config.get("range")), "string"));
            row.put("valueSet", stringValue(config.get("valueSet")));
            row.put("cardinality", cardinalityText(config));
            row.put("minCardinality", stringValue(config.get("minCardinality")));
            row.put("maxCardinality", stringValue(config.get("maxCardinality")));
            row.put("notes", stringValue(config.get("notes")));
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> valueSets(Map<String, Object> root) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map.Entry<String, Object> entry : section(root, "valueSets").entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", entry.getKey());
            row.put("name", firstNonBlank(stringValue(config.get("label")), entry.getKey()));
            row.put("values", mapValue(config.get("values")));
            rows.add(row);
        }
        return rows;
    }

    private int valueSetValueCount(Map<String, Object> valueSet) {
        return mapValue(valueSet.get("values")).size();
    }

    private List<String> layerLabels(List<Map<String, Object>> classes) {
        Set<String> labels = new LinkedHashSet<>();
        for (Map<String, Object> cls : classes) {
            String label = stringValue(cls.get("layerLabel"));
            if (!label.isBlank()) {
                labels.add(label);
            }
        }
        return new ArrayList<>(labels);
    }

    private Map<String, Object> readRoot() {
        if (!Files.isRegularFile(domainModelPath)) {
            throw new IllegalStateException("领域本体 YAML 不存在: " + domainModelPath);
        }
        try {
            String content = Files.readString(domainModelPath);
            Object loaded = new Yaml().load(content);
            if (loaded instanceof Map<?, ?> map) {
                return normalizeMap(map);
            }
            return new LinkedHashMap<>();
        } catch (Exception exc) {
            throw new IllegalStateException("读取领域本体 YAML 失败: " + exc.getMessage(), exc);
        }
    }

    private void writeRoot(Map<String, Object> root) {
        try {
            DumperOptions options = new DumperOptions();
            options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
            options.setPrettyFlow(true);
            options.setIndent(2);
            options.setIndicatorIndent(1);
            options.setWidth(140);
            String content = new Yaml(options).dump(root);
            Files.writeString(domainModelPath, content);
        } catch (Exception exc) {
            throw new IllegalStateException("写入领域本体 YAML 失败: " + exc.getMessage(), exc);
        }
    }

    private Path backupDomainModel() {
        try {
            Path backupDir = domainModelPath.resolveSibling("backups");
            Files.createDirectories(backupDir);
            String timestamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").format(java.time.LocalDateTime.now());
            Path backupPath = backupDir.resolve(domainModelPath.getFileName() + "." + timestamp + ".bak");
            Files.copy(domainModelPath, backupPath, StandardCopyOption.REPLACE_EXISTING);
            return backupPath;
        } catch (Exception exc) {
            throw new IllegalStateException("备份领域本体 YAML 失败: " + exc.getMessage(), exc);
        }
    }

    private Map<String, Object> generateOrRestore(Path backupPath) {
        try {
            return ontologyGenerationService.generateAndReload();
        } catch (RuntimeException exc) {
            try {
                Files.copy(backupPath, domainModelPath, StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception restoreExc) {
                exc.addSuppressed(restoreExc);
            }
            throw exc;
        }
    }

    private void replaceDatatypeProperties(Map<String, Object> root, String classId, List<Map<String, Object>> propertyTypes) {
        Map<String, Object> properties = section(root, "datatypeProperties");
        Map<String, Map<String, Object>> existing = existingSectionById(properties);
        removePropertiesForDomain(root, "datatypeProperties", classId);
        properties = section(root, "datatypeProperties");
        for (Map<String, Object> row : propertyTypes) {
            String propertyId = sanitizePropertyId(firstNonBlank(
                    stringValue(row.get("rdfProperty")),
                    stringValue(row.get("id")),
                    stringValue(row.get("name"))));
            if (propertyId.isBlank() || "rdfs:subClassOf".equals(propertyId)) {
                continue;
            }
            if (!PROPERTY_ID_PATTERN.matcher(propertyId).matches()) {
                throw new IllegalArgumentException("字面量属性 ID 必须是 lowerCamelCase: " + propertyId);
            }
            Map<String, Object> config = new LinkedHashMap<>(existing.getOrDefault(propertyId, new LinkedHashMap<>()));
            config.put("label", stablePropertyLabel(row, config, propertyId, propertyDisplayId(propertyId)));
            config.put("domain", classId);
            String valueSet = firstNonBlank(stringValue(row.get("enumName")), stringValue(row.get("valueSet")));
            String range = firstNonBlank(stringValue(row.get("type")), stringValue(row.get("range")), "string");
            if ("enum".equals(range) || !valueSet.isBlank()) {
                if (valueSet.isBlank()) {
                    throw new IllegalArgumentException(propertyId + " 是 enum 类型，但缺少 valueSet。");
                }
                if (!section(root, "valueSets").containsKey(valueSet)) {
                    throw new IllegalArgumentException(propertyId + " 引用了不存在的 valueSet: " + valueSet);
                }
                config.put("range", "string");
                config.put("valueSet", valueSet);
            } else {
                if (!DATA_RANGES.contains(range)) {
                    throw new IllegalArgumentException(propertyId + " 使用了不支持的数据 range: " + range);
                }
                config.put("range", range);
                config.remove("valueSet");
            }
            putOrRemove(config, "minCardinality", stringValue(row.get("minCardinality")));
            putOrRemove(config, "maxCardinality", stringValue(row.get("maxCardinality")));
            putOrRemove(config, "cardinality", firstNonBlank(stringValue(row.get("cardinality")), inferredCardinality(config, "zero-or-one")));
            putOrRemove(config, "notes", firstNonBlank(stringValue(row.get("notes")), stringValue(config.get("notes"))));
            properties.put(propertyId, config);
        }
        root.put("datatypeProperties", properties);
    }

    private void replaceObjectProperties(
            Map<String, Object> root,
            String classId,
            List<Map<String, Object>> relationTypes,
            Map<String, Object> classes) {
        Map<String, Object> properties = section(root, "objectProperties");
        Map<String, Map<String, Object>> existing = existingSectionById(properties);
        removePropertiesForDomain(root, "objectProperties", classId);
        properties = section(root, "objectProperties");
        for (Map<String, Object> row : relationTypes) {
            String rawPropertyId = firstNonBlank(
                    stringValue(row.get("rdfProperty")),
                    stringValue(row.get("id")),
                    stringValue(row.get("name")));
            if (rawPropertyId.isBlank() || "subTypeOf".equals(rawPropertyId) || "rdfs:subClassOf".equals(rawPropertyId)) {
                continue;
            }
            String propertyId = sanitizePropertyId(rawPropertyId);
            if (!PROPERTY_ID_PATTERN.matcher(propertyId).matches()) {
                throw new IllegalArgumentException("对象属性 ID 必须是 lowerCamelCase: " + propertyId);
            }
            String range = sanitizeClassId(stringValue(row.get("targetObjectType")));
            if (range.isBlank()) {
                throw new IllegalArgumentException(propertyId + " 缺少 range。");
            }
            if (!classes.containsKey(range)) {
                throw new IllegalArgumentException(propertyId + " 指向不存在的 range: " + range);
            }
            Map<String, Object> config = new LinkedHashMap<>(existing.getOrDefault(propertyId, new LinkedHashMap<>()));
            config.put("label", stablePropertyLabel(row, config, propertyId, propertyId));
            config.put("domain", classId);
            config.put("range", range);
            putOrRemove(config, "inverseOf", stringValue(row.get("inverseOf")));
            putOrRemove(config, "inverseLabel", stringValue(row.get("inverseLabel")));
            config.put("direction", firstNonBlank(stringValue(row.get("direction")), stringValue(config.get("direction")), "subject-to-object"));
            putOrRemove(config, "minCardinality", stringValue(row.get("minCardinality")));
            putOrRemove(config, "maxCardinality", stringValue(row.get("maxCardinality")));
            putOrRemove(config, "cardinality", firstNonBlank(stringValue(row.get("cardinality")), inferredCardinality(config, "many")));
            config.put("relationKind", firstNonBlank(stringValue(row.get("relationKind")), stringValue(config.get("relationKind")), "semantic-relation"));
            if (booleanValue(row.get("transitive"))) {
                config.put("transitive", true);
            } else {
                config.remove("transitive");
            }
            List<String> propertyChain = stringList(row.get("propertyChain"));
            if (propertyChain.isEmpty()) {
                config.remove("propertyChain");
            } else {
                config.put("propertyChain", propertyChain);
            }
            putOrRemove(config, "notes", firstNonBlank(stringValue(row.get("semanticMeaning")), stringValue(row.get("notes")), stringValue(config.get("notes"))));
            properties.put(propertyId, config);
        }
        root.put("objectProperties", properties);
    }

    private String stablePropertyLabel(Map<String, Object> row, Map<String, Object> existingConfig, String propertyId, String defaultLabel) {
        String incomingLabel = stringValue(row.get("label"));
        String incomingName = stringValue(row.get("name"));
        String existingLabel = stringValue(existingConfig.get("label"));
        if (!existingLabel.isBlank()
                && (incomingLabel.isBlank()
                || incomingLabel.equals(incomingName)
                || incomingLabel.equals(propertyId)
                || incomingLabel.equals(defaultLabel))) {
            return existingLabel;
        }
        return firstNonBlank(incomingLabel, existingLabel, incomingName, defaultLabel, propertyId);
    }

    private Map<String, Map<String, Object>> existingSectionById(Map<String, Object> section) {
        Map<String, Map<String, Object>> existing = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : section.entrySet()) {
            existing.put(entry.getKey(), mapValue(entry.getValue()));
        }
        return existing;
    }

    private void removePropertiesForDomain(Map<String, Object> root, String sectionName, String classId) {
        Map<String, Object> properties = section(root, sectionName);
        Map<String, Object> kept = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : properties.entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            if (!classId.equals(stringValue(config.get("domain")))) {
                kept.put(entry.getKey(), config);
            }
        }
        root.put(sectionName, kept);
    }

    private List<Map<String, Object>> listOfMaps(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : list) {
            Map<String, Object> row = mapValue(item);
            if (!row.isEmpty()) {
                rows.add(row);
            }
        }
        return rows;
    }

    private void validateRootForWrite(Map<String, Object> root) {
        List<Map<String, Object>> errors = diagnostics(root).stream()
                .filter(row -> "error".equals(row.get("severity")))
                .toList();
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException("领域本体校验失败: " + errors);
        }
        List<String> cycles = classHierarchyCycles(section(root, "classes"));
        if (!cycles.isEmpty()) {
            throw new IllegalArgumentException("类层级存在继承环: " + String.join(", ", cycles));
        }
    }

    private List<String> classHierarchyCycles(Map<String, Object> classes) {
        Map<String, String> parents = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : classes.entrySet()) {
            parents.put(entry.getKey(), stringValue(mapValue(entry.getValue()).get("subClassOf")));
        }
        Set<String> cycles = new LinkedHashSet<>();
        for (String className : parents.keySet()) {
            detectCycle(className, parents, new ArrayList<>(), cycles);
        }
        return cycles.stream().sorted().toList();
    }

    private void detectCycle(String node, Map<String, String> parents, List<String> path, Set<String> cycles) {
        if (path.contains(node)) {
            cycles.add(String.join(" -> ", path.subList(path.indexOf(node), path.size())) + " -> " + node);
            return;
        }
        String parent = parents.getOrDefault(node, "");
        if (parent.isBlank() || !parents.containsKey(parent)) {
            return;
        }
        List<String> nextPath = new ArrayList<>(path);
        nextPath.add(node);
        detectCycle(parent, parents, nextPath, cycles);
    }

    private List<String> referencesToClass(Map<String, Object> root, String classId) {
        List<String> references = new ArrayList<>();
        for (Map.Entry<String, Object> entry : section(root, "classes").entrySet()) {
            if (!entry.getKey().equals(classId) && classId.equals(stringValue(mapValue(entry.getValue()).get("subClassOf")))) {
                references.add("classes." + entry.getKey() + ".subClassOf");
            }
        }
        for (Map.Entry<String, Object> entry : section(root, "objectProperties").entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            String domain = stringValue(config.get("domain"));
            String range = stringValue(config.get("range"));
            if (!classId.equals(domain) && classId.equals(range)) {
                references.add("objectProperties." + entry.getKey());
            }
        }
        return references;
    }

    private Map<String, Object> mutationResponse(String action, String classId, Map<String, Object> generation, Map<String, Object> changeSet) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("action", action);
        response.put("objectId", classId);
        response.put("sourcePath", domainModelPath.toString());
        response.put("changeSet", changeSet);
        response.put("generation", generation);
        response.put("diagnostics", diagnostics());
        response.put("workspace", workspace());
        return response;
    }

    private Map<String, Object> validationResponse(String classId, List<Map<String, Object>> diagnostics, Map<String, Object> changeSet) {
        long errorCount = diagnostics.stream()
                .filter(row -> "error".equals(row.get("severity")))
                .mapToLong(row -> Math.max(1, numberValue(row.get("count"))))
                .sum();
        long warningCount = diagnostics.stream()
                .filter(row -> "warning".equals(row.get("severity")))
                .mapToLong(row -> Math.max(1, numberValue(row.get("count"))))
                .sum();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("errorCount", errorCount);
        summary.put("warningCount", warningCount);
        summary.put("diagnosticCount", diagnostics.size());

        Map<String, Object> generation = new LinkedHashMap<>();
        generation.put("status", "skipped");
        generation.put("reason", "dry-run validation");

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("action", "validated");
        response.put("objectId", classId);
        response.put("status", errorCount > 0 ? "fail" : warningCount > 0 ? "warning" : "pass");
        response.put("write", false);
        response.put("generation", generation);
        response.put("sourcePath", domainModelPath.toString());
        response.put("summary", summary);
        response.put("changeSet", changeSet);
        response.put("diagnostics", diagnostics);
        return response;
    }

    private Map<String, Object> changeSet(Map<String, Object> beforeRoot, Map<String, Object> afterRoot, String classId) {
        Map<String, Object> beforeClasses = section(beforeRoot, "classes");
        Map<String, Object> afterClasses = section(afterRoot, "classes");
        boolean existedBefore = beforeClasses.containsKey(classId);
        boolean existsAfter = afterClasses.containsKey(classId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("available", true);
        result.put("classId", classId);
        result.put("classAction", !existedBefore && existsAfter ? "created" : existedBefore && !existsAfter ? "deleted" : "updated");
        result.put("sourcePath", domainModelPath.toString());
        result.put("sections", List.of("classes." + classId, "datatypeProperties", "objectProperties"));
        result.put("changedClassFields", changedClassFields(mapValue(beforeClasses.get(classId)), mapValue(afterClasses.get(classId))));
        result.put("datatypeProperties", propertySectionDiff(
                propertiesForDomain(section(beforeRoot, "datatypeProperties"), classId),
                propertiesForDomain(section(afterRoot, "datatypeProperties"), classId)));
        result.put("objectProperties", propertySectionDiff(
                propertiesForDomain(section(beforeRoot, "objectProperties"), classId),
                propertiesForDomain(section(afterRoot, "objectProperties"), classId)));
        return result;
    }

    private Map<String, Object> unavailableChangeSet(String reason) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("available", false);
        result.put("reason", reason);
        return result;
    }

    private List<String> changedClassFields(Map<String, Object> before, Map<String, Object> after) {
        Set<String> keys = new LinkedHashSet<>();
        keys.addAll(before.keySet());
        keys.addAll(after.keySet());
        return keys.stream()
                .filter(key -> !Objects.equals(before.get(key), after.get(key)))
                .sorted()
                .toList();
    }

    private Map<String, Object> propertiesForDomain(Map<String, Object> properties, String classId) {
        Map<String, Object> rows = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : properties.entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            if (classId.equals(stringValue(config.get("domain")))) {
                rows.put(entry.getKey(), config);
            }
        }
        return rows;
    }

    private Map<String, Object> propertySectionDiff(Map<String, Object> before, Map<String, Object> after) {
        Set<String> added = new LinkedHashSet<>(after.keySet());
        added.removeAll(before.keySet());

        Set<String> removed = new LinkedHashSet<>(before.keySet());
        removed.removeAll(after.keySet());

        Set<String> common = new LinkedHashSet<>(before.keySet());
        common.retainAll(after.keySet());

        List<String> changed = common.stream()
                .filter(key -> !Objects.equals(before.get(key), after.get(key)))
                .sorted()
                .toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("beforeCount", before.size());
        result.put("afterCount", after.size());
        result.put("added", added.stream().sorted().toList());
        result.put("removed", removed.stream().sorted().toList());
        result.put("changed", changed);
        result.put("unchangedCount", common.size() - changed.size());
        return result;
    }

    private String inferredCardinality(Map<String, Object> config, String fallback) {
        String direct = stringValue(config.get("cardinality"));
        if (!direct.isBlank()) {
            return direct;
        }
        return firstNonBlank(cardinalityText(config), fallback);
    }

    private void putOrRemove(Map<String, Object> target, String key, String value) {
        String text = stringValue(value);
        if (text.isBlank()) {
            target.remove(key);
        } else {
            target.put(key, text);
        }
    }

    private String sanitizeClassId(String value) {
        return stringValue(value).replaceAll("[^A-Za-z0-9_]", "");
    }

    private String sanitizePropertyId(String value) {
        String text = stringValue(value);
        if (text.startsWith("bm:")) {
            text = text.substring(3);
        }
        return text.replaceAll("[^A-Za-z0-9_]", "");
    }

    private String normalizeLayer(String value) {
        String text = stringValue(value);
        return switch (text) {
            case "抽象根类", "本体根类", "upper_domain", "upper" -> "upper";
            case "产业参与者", "业务参与者", "industry_actor", "actor" -> "actor";
            case "数据映射", "deployment_asset", "deployment-asset" -> "deployment-asset";
            case "软件系统", "语义服务", "software_system", "software-system" -> "software-system";
            case "能力", "推理规则", "capability" -> "capability";
            case "制造执行对象", "MES业务对象", "execution_object", "execution-object" -> "execution-object";
            case "需求语境", "能力问题", "requirement_context", "requirement" -> "requirement";
            case "映射与推理", "implementation_context", "context" -> "context";
            default -> text.isBlank() ? "context" : text;
        };
    }

    private Map<String, Object> section(Map<String, Object> root, String key) {
        return mapValue(root.get(key));
    }

    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return normalizeMap(map);
        }
        return new LinkedHashMap<>();
    }

    private Map<String, Object> normalizeMap(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), normalizeValue(entry.getValue()));
        }
        return result;
    }

    private Object normalizeValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return normalizeMap(map);
        }
        if (value instanceof List<?> list) {
            List<Object> result = new ArrayList<>();
            for (Object item : list) {
                result.add(normalizeValue(item));
            }
            return result;
        }
        return value;
    }

    private List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(this::stringValue).filter(item -> !item.isBlank()).toList();
        }
        String text = stringValue(value);
        return text.isBlank() ? List.of() : List.of(text);
    }

    private void addDiagnostic(
            List<Map<String, Object>> rows,
            String code,
            String severity,
            String message,
            List<String> items,
            String suggestion) {
        if (items.isEmpty()) {
            return;
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("code", code);
        row.put("severity", severity);
        row.put("message", message);
        row.put("count", items.size());
        row.put("items", items);
        row.put("suggestion", suggestion);
        rows.add(row);
    }

    private String namespace(Map<String, Object> root) {
        return stringValue(root.getOrDefault("namespace", "http://www.semanticweb.org/ocap/ontology#"));
    }

    private String layerLabel(String layer) {
        return switch (layer) {
            case "upper" -> "OCAP根类";
            case "actor" -> "责任角色";
            case "deployment-asset" -> "配置对象";
            case "software-system" -> "系统对象";
            case "capability" -> "OCAP流程对象";
            case "execution-object" -> "制造上下文";
            case "requirement" -> "能力问题";
            case "context" -> "OCAP上下文";
            default -> layer.isBlank() ? "其他对象" : layer;
        };
    }

    private String groupForLayer(String layer) {
        return switch (layer) {
            case "upper" -> "upper_domain";
            case "actor" -> "industry_actor";
            case "deployment-asset" -> "deployment_asset";
            case "software-system" -> "software_system";
            case "capability" -> "capability";
            case "execution-object" -> "execution_object";
            case "requirement" -> "requirement_context";
            case "context" -> "implementation_context";
            default -> "other";
        };
    }

    private String conceptKind(String layer, boolean abstractConcept) {
        if (abstractConcept) {
            return "abstract-class";
        }
        return switch (layer) {
            case "actor" -> "business-actor";
            case "deployment-asset" -> "mapping";
            case "capability" -> "reasoning-rule";
            case "execution-object" -> "mes-object";
            case "requirement" -> "competency-question";
            case "context" -> "semantic-context";
            default -> "class";
        };
    }

    private String propertyDisplayId(String rdfProperty) {
        String value = stringValue(rdfProperty);
        if (value.startsWith("has") && value.length() > 3 && Character.isUpperCase(value.charAt(3))) {
            String stripped = value.substring(3);
            return Character.toLowerCase(stripped.charAt(0)) + stripped.substring(1);
        }
        if (value.isBlank()) {
            return "";
        }
        return Character.toLowerCase(value.charAt(0)) + value.substring(1);
    }

    private boolean booleanValue(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        return Boolean.parseBoolean(stringValue(value));
    }

    private long numberValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(stringValue(value));
        } catch (NumberFormatException exc) {
            return 0L;
        }
    }

    private String cardinalityText(Map<String, Object> config) {
        String direct = stringValue(config.get("cardinality"));
        if (!direct.isBlank()) {
            return direct;
        }
        String min = stringValue(config.get("minCardinality"));
        String max = stringValue(config.get("maxCardinality"));
        if (!min.isBlank() && !max.isBlank()) {
            return min + ".." + max;
        }
        if (!min.isBlank()) {
            return min + "..*";
        }
        if (!max.isBlank()) {
            return "0.." + max;
        }
        return "";
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
