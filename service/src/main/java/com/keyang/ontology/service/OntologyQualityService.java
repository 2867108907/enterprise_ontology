package com.keyang.ontology.service;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.model.Literal;
import org.eclipse.rdf4j.model.ValueFactory;
import org.eclipse.rdf4j.query.QueryLanguage;
import org.eclipse.rdf4j.repository.Repository;
import org.eclipse.rdf4j.repository.RepositoryConnection;
import org.eclipse.rdf4j.repository.sail.SailRepository;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.sail.memory.MemoryStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class OntologyQualityService {
    private static final Set<String> DATA_RANGES = Set.of("string", "text", "integer", "decimal", "boolean", "date");

    private final DomainOntologyService domainOntologyService;
    private final SemanticGraphService semanticGraphService;
    private final Repository repository;
    private final Path ontologyPath;
    private final Path instancesPath;
    private final Path shaclPath;
    private final Path qualityReportPath;
    private final String namespace;

    public OntologyQualityService(
            DomainOntologyService domainOntologyService,
            SemanticGraphService semanticGraphService,
            Repository repository,
            @Value("${semantic.ontologyPath}") String ontologyPath,
            @Value("${semantic.instancesPath}") String instancesPath,
            @Value("${ontology.shaclPath:${platform.projectRoot}/ontology/ocap-ontology-v1.shacl.ttl}") String shaclPath,
            @Value("${ontology.qualityReportPath:${platform.projectRoot}/ontology/ocap-quality-report.json}") String qualityReportPath,
            @Value("${semantic.namespace}") String namespace) {
        this.domainOntologyService = domainOntologyService;
        this.semanticGraphService = semanticGraphService;
        this.repository = repository;
        this.ontologyPath = Path.of(ontologyPath).toAbsolutePath().normalize();
        this.instancesPath = Path.of(instancesPath).toAbsolutePath().normalize();
        this.shaclPath = Path.of(shaclPath).toAbsolutePath().normalize();
        this.qualityReportPath = Path.of(qualityReportPath).toAbsolutePath().normalize();
        this.namespace = namespace;
    }

    public Map<String, Object> activeOntology() {
        Map<String, Object> root = domainOntologyService.root();
        List<Map<String, Object>> classes = domainOntologyService.classes();
        List<Map<String, Object>> objectProperties = domainOntologyService.objectProperties();
        List<Map<String, Object>> datatypeProperties = domainOntologyService.datatypeProperties();
        List<Map<String, Object>> questions = competencyQuestions(root);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("classCount", classes.size());
        summary.put("objectPropertyCount", objectProperties.size());
        summary.put("datatypePropertyCount", datatypeProperties.size());
        summary.put("valueSetCount", mapValue(root.get("valueSets")).size());
        summary.put("competencyQuestionCount", questions.size());
        summary.put("artifactCount", 6);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("id", stringValue(root.get("id")));
        response.put("label", stringValue(root.get("label")));
        response.put("version", stringValue(root.get("version")));
        response.put("description", stringValue(root.get("description")));
        response.put("namespace", stringValue(root.getOrDefault("namespace", namespace)));
        response.put("status", stringValue(root.get("status")));
        response.put("source", stringValue(root.get("source")));
        response.put("sourceOfTruth", domainOntologyService.domainModelPath().toString());
        response.put("generatedAt", OffsetDateTime.now().toString());
        response.put("summary", summary);
        response.put("currentGraph", semanticGraphService.currentGraph());
        response.put("artifacts", artifacts());
        return response;
    }

    public Map<String, Object> quality() {
        Map<String, Object> root = domainOntologyService.root();
        Map<String, Object> classes = mapValue(root.get("classes"));
        Map<String, Object> objectProperties = mapValue(root.get("objectProperties"));
        Map<String, Object> datatypeProperties = mapValue(root.get("datatypeProperties"));
        List<Map<String, Object>> validationChecks = validationChecks(root);
        List<Map<String, Object>> questions = evaluateCompetencyQuestions(root);

        long failedChecks = validationChecks.stream().filter(row -> "fail".equals(row.get("status"))).count();
        long warningChecks = validationChecks.stream().filter(row -> "warning".equals(row.get("status"))).count();
        long passedQuestions = questions.stream().filter(row -> "pass".equals(row.get("status"))).count();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("classCount", classes.size());
        summary.put("objectPropertyCount", objectProperties.size());
        summary.put("datatypePropertyCount", datatypeProperties.size());
        summary.put("validationCheckCount", validationChecks.size());
        summary.put("validationFailCount", failedChecks);
        summary.put("validationWarningCount", warningChecks);
        summary.put("competencyQuestionCount", questions.size());
        summary.put("competencyQuestionPassCount", passedQuestions);
        summary.put("status", failedChecks == 0 && passedQuestions == questions.size() ? "pass" : "attention");

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("generatedAt", OffsetDateTime.now().toString());
        response.put("sourceOfTruth", domainOntologyService.domainModelPath().toString());
        response.put("qualityReportPath", qualityReportPath.toString());
        response.put("summary", summary);
        response.put("validationChecks", validationChecks);
        response.put("competencyQuestions", questions);
        return response;
    }

    public Path artifactPath(String artifact) {
        return switch (stringValue(artifact)) {
            case "domain", "yaml" -> domainOntologyService.domainModelPath();
            case "owl" -> ontologyPath;
            case "ttl" -> ontologyPath.resolveSibling("ocap-ontology-v1.ttl");
            case "shacl" -> shaclPath;
            case "abox", "instances" -> instancesPath;
            case "quality", "quality-report" -> qualityReportPath;
            default -> throw new IllegalArgumentException("不支持的本体导出物: " + artifact);
        };
    }

    private List<Map<String, Object>> validationChecks(Map<String, Object> root) {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(fileParseCheck("owl_parse", "OWL/RDFXML 解析", ontologyPath, RDFFormat.RDFXML));
        rows.add(fileParseCheck("abox_parse", "ABox Turtle 解析", instancesPath, RDFFormat.TURTLE));
        rows.add(fileParseCheck("shacl_parse", "SHACL Turtle 解析", shaclPath, RDFFormat.TURTLE));
        rows.add(yamlDiagnosticCheck());
        rows.add(classHierarchyCheck(root));
        rows.add(endpointCheck(root));
        rows.add(inverseCheck(root));
        rows.add(inverseSemanticsCheck(root));
        rows.add(propertyChainCheck(root));
        rows.add(cardinalityCheck(root));
        rows.add(shaclProfileCheck(root));
        rows.add(Map.of(
                "id", "reasoning_profile",
                "label", "推理配置",
                "status", "info",
                "message", "当前内置 asserted hierarchy、subClassOf 传递闭包和 domain/range profile 检查；完整 OWL DL reasoner 可在后续接入 HermiT/ELK。",
                "items", List.of("taxonomy-closure", "domain-range-profile")));
        return rows;
    }

    private Map<String, Object> fileParseCheck(String id, String label, Path path, RDFFormat format) {
        if (!Files.isRegularFile(path)) {
            return check(id, label, "fail", "文件不存在", List.of(path.toString()));
        }
        Repository probe = new SailRepository(new MemoryStore());
        probe.init();
        try (RepositoryConnection connection = probe.getConnection()) {
            connection.add(new File(path.toString()), "", format);
            return check(id, label, "pass", "通过", List.of(path.toString(), connection.size() + " triples"));
        } catch (Exception exc) {
            return check(id, label, "fail", exc.getMessage(), List.of(path.toString()));
        } finally {
            probe.shutDown();
        }
    }

    private Map<String, Object> yamlDiagnosticCheck() {
        List<Map<String, Object>> diagnostics = domainOntologyService.diagnostics();
        boolean hasError = diagnostics.stream().anyMatch(row -> "error".equals(row.get("severity")));
        String status = hasError ? "fail" : diagnostics.isEmpty() ? "pass" : "warning";
        return check("yaml_quality_gate", "领域 YAML 质量门禁", status, diagnostics.isEmpty() ? "通过" : "存在诊断项", diagnostics);
    }

    private Map<String, Object> classHierarchyCheck(Map<String, Object> root) {
        List<String> cycles = classHierarchyCycles(mapValue(root.get("classes")));
        return check("class_hierarchy_acyclic", "类层级没有继承环", cycles.isEmpty() ? "pass" : "fail", cycles.isEmpty() ? "通过" : "发现继承环", cycles);
    }

    private Map<String, Object> endpointCheck(Map<String, Object> root) {
        Map<String, Object> classes = mapValue(root.get("classes"));
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, Object> entry : mapValue(root.get("objectProperties")).entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            String domain = stringValue(config.get("domain"));
            String range = stringValue(config.get("range"));
            if (!classes.containsKey(domain) || !classes.containsKey(range)) {
                missing.add(entry.getKey() + " " + domain + " -> " + range);
            }
        }
        for (Map.Entry<String, Object> entry : mapValue(root.get("datatypeProperties")).entrySet()) {
            Map<String, Object> config = mapValue(entry.getValue());
            String domain = stringValue(config.get("domain"));
            if (!classes.containsKey(domain)) {
                missing.add(entry.getKey() + " " + domain);
            }
        }
        return check("property_endpoints", "属性 domain/range 均指向已声明类", missing.isEmpty() ? "pass" : "fail", missing.isEmpty() ? "通过" : "存在缺失端点", missing);
    }

    private Map<String, Object> inverseCheck(Map<String, Object> root) {
        List<String> missing = mapValue(root.get("objectProperties")).entrySet().stream()
                .filter(entry -> stringValue(mapValue(entry.getValue()).get("inverseOf")).isBlank())
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
        return check("inverse_of_present", "对象属性均声明 inverseOf", missing.isEmpty() ? "pass" : "warning", missing.isEmpty() ? "通过" : "存在缺失 inverseOf", missing);
    }

    private Map<String, Object> inverseSemanticsCheck(Map<String, Object> root) {
        List<String> findings = invalidInverseFindings(mapValue(root.get("objectProperties")));
        return check("inverse_of_semantics", "对象属性 inverseOf 语义闭合", findings.isEmpty() ? "pass" : "fail", findings.isEmpty() ? "通过" : "inverseOf 存在命名、自引用、重复或闭合问题", findings);
    }

    private Map<String, Object> propertyChainCheck(Map<String, Object> root) {
        Map<String, Object> objectProperties = mapValue(root.get("objectProperties"));
        Set<String> knownProperties = generatedObjectPropertyNames(objectProperties);
        List<String> findings = new ArrayList<>();
        List<String> chains = new ArrayList<>();
        for (Map.Entry<String, Object> entry : objectProperties.entrySet()) {
            List<String> propertyChain = stringList(mapValue(entry.getValue()).get("propertyChain"));
            if (propertyChain.isEmpty()) {
                continue;
            }
            chains.add(entry.getKey() + ": " + String.join(" -> ", propertyChain));
            if (propertyChain.size() < 2) {
                findings.add("objectProperties." + entry.getKey() + ".propertyChain must contain at least two properties");
            }
            for (String propertyId : propertyChain) {
                if (!knownProperties.contains(propertyId)) {
                    findings.add("objectProperties." + entry.getKey() + ".propertyChain references missing " + propertyId);
                }
            }
        }
        if (!findings.isEmpty()) {
            return check("property_chain_axiom", "Property chain 指向已声明对象属性", "fail", "propertyChain 存在缺失引用", findings);
        }
        if (!chains.isEmpty()) {
            return check("property_chain_axiom", "Property chain 指向已声明对象属性", "pass", "通过", chains);
        }
        return check("property_chain_axiom", "Property chain 指向已声明对象属性", "info", "未配置 property chain", List.of());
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
            if (!inverse.matches("[a-z][A-Za-z0-9_]*")) {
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

    private Map<String, Object> cardinalityCheck(Map<String, Object> root) {
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, Object> entry : mapValue(root.get("objectProperties")).entrySet()) {
            if (cardinalityText(mapValue(entry.getValue())).isBlank()) {
                missing.add("objectProperties." + entry.getKey());
            }
        }
        for (Map.Entry<String, Object> entry : mapValue(root.get("datatypeProperties")).entrySet()) {
            if (cardinalityText(mapValue(entry.getValue())).isBlank()) {
                missing.add("datatypeProperties." + entry.getKey());
            }
        }
        return check("cardinality_present", "属性均声明基数", missing.isEmpty() ? "pass" : "warning", missing.isEmpty() ? "通过" : "存在缺失基数", missing);
    }

    private Map<String, Object> shaclProfileCheck(Map<String, Object> root) {
        List<String> findings = new ArrayList<>();
        Map<String, Object> classes = mapValue(root.get("classes"));
        Map<String, Set<String>> subclassClosure = subclassClosure(classes);
        Map<String, Set<String>> typesByInstance = typesByInstance();

        validateObjectPropertyProfile(root, subclassClosure, typesByInstance, findings);
        validateDatatypePropertyProfile(root, subclassClosure, typesByInstance, findings);

        return check("shacl_profile_validation", "SHACL profile 约束检查", findings.isEmpty() ? "pass" : "fail", findings.isEmpty() ? "通过" : "ABox 存在约束问题", findings);
    }

    private void validateObjectPropertyProfile(
            Map<String, Object> root,
            Map<String, Set<String>> subclassClosure,
            Map<String, Set<String>> typesByInstance,
            List<String> findings) {
        try (RepositoryConnection connection = repository.getConnection()) {
            ValueFactory vf = connection.getValueFactory();
            for (Map.Entry<String, Object> entry : mapValue(root.get("objectProperties")).entrySet()) {
                String propertyName = entry.getKey();
                Map<String, Object> config = mapValue(entry.getValue());
                String domain = stringValue(config.get("domain"));
                String range = stringValue(config.get("range"));
                Integer min = integerValue(config.get("minCardinality"));
                Integer max = integerValue(config.get("maxCardinality"));
                IRI property = vf.createIRI(namespace + propertyName);
                for (String instance : instancesOf(domain, subclassClosure, typesByInstance)) {
                    IRI subject = vf.createIRI(namespace + instance);
                    List<org.eclipse.rdf4j.model.Value> values = objectValues(connection, subject, property);
                    if (min != null && values.size() < min) {
                        findings.add(instance + "." + propertyName + " 少于 minCardinality=" + min);
                    }
                    if (max != null && values.size() > max) {
                        findings.add(instance + "." + propertyName + " 超过 maxCardinality=" + max);
                    }
                    for (org.eclipse.rdf4j.model.Value value : values) {
                        if (!(value instanceof IRI iri) || !targetInRange(localName(iri.stringValue()), range, subclassClosure, typesByInstance)) {
                            findings.add(instance + "." + propertyName + " 指向不符合 range=" + range + " 的对象 " + localName(value.stringValue()));
                        }
                    }
                }
            }
        }
    }

    private void validateDatatypePropertyProfile(
            Map<String, Object> root,
            Map<String, Set<String>> subclassClosure,
            Map<String, Set<String>> typesByInstance,
            List<String> findings) {
        try (RepositoryConnection connection = repository.getConnection()) {
            ValueFactory vf = connection.getValueFactory();
            for (Map.Entry<String, Object> entry : mapValue(root.get("datatypeProperties")).entrySet()) {
                String propertyName = entry.getKey();
                Map<String, Object> config = mapValue(entry.getValue());
                String domain = stringValue(config.get("domain"));
                String range = firstNonBlank(stringValue(config.get("range")), "string");
                String valueSet = stringValue(config.get("valueSet"));
                Set<String> allowedValues = valueSetAllowedValues(root, valueSet);
                Integer min = integerValue(config.get("minCardinality"));
                Integer max = integerValue(config.get("maxCardinality"));
                IRI property = vf.createIRI(namespace + propertyName);
                for (String instance : instancesOf(domain, subclassClosure, typesByInstance)) {
                    IRI subject = vf.createIRI(namespace + instance);
                    List<org.eclipse.rdf4j.model.Value> values = objectValues(connection, subject, property);
                    if (min != null && values.size() < min) {
                        findings.add(instance + "." + propertyName + " 少于 minCardinality=" + min);
                    }
                    if (max != null && values.size() > max) {
                        findings.add(instance + "." + propertyName + " 超过 maxCardinality=" + max);
                    }
                    for (org.eclipse.rdf4j.model.Value value : values) {
                        if (!(value instanceof Literal literal) || !literalMatchesRange(literal, range)) {
                            findings.add(instance + "." + propertyName + " 字面量不符合 range=" + range + ": " + value.stringValue());
                        }
                        if (!allowedValues.isEmpty() && !allowedValues.contains(value.stringValue())) {
                            findings.add(instance + "." + propertyName + " 不在 valueSet=" + valueSet + " 中: " + value.stringValue());
                        }
                    }
                }
            }
        }
    }

    private Set<String> valueSetAllowedValues(Map<String, Object> root, String valueSet) {
        if (valueSet.isBlank()) {
            return Set.of();
        }
        Map<String, Object> config = mapValue(mapValue(root.get("valueSets")).get(valueSet));
        Map<String, Object> values = mapValue(config.get("values"));
        Set<String> allowed = new LinkedHashSet<>();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            String label = stringValue(entry.getKey());
            String code = stringValue(entry.getValue());
            if (!label.isBlank()) {
                allowed.add(label);
            }
            if (!code.isBlank()) {
                allowed.add(code);
            }
        }
        return allowed;
    }

    private List<Map<String, Object>> evaluateCompetencyQuestions(Map<String, Object> root) {
        Map<String, Object> classes = mapValue(root.get("classes"));
        Map<String, Object> objectProperties = mapValue(root.get("objectProperties"));
        Map<String, Object> datatypeProperties = mapValue(root.get("datatypeProperties"));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : listValue(root.get("competencyQuestions"))) {
            Map<String, Object> question = mapValue(item);
            String id = stringValue(question.get("id"));
            List<String> missingClasses = missingReferences(question.get("requiredClasses"), classes);
            List<String> missingObjectProperties = missingReferences(question.get("requiredObjectProperties"), objectProperties);
            List<String> missingDatatypeProperties = missingReferences(question.get("requiredDatatypeProperties"), datatypeProperties);
            List<Map<String, Object>> evidence = evaluateEvidenceTriples(question.get("evidenceTriples"));
            Map<String, Object> sampleResult = evaluateSampleSparql(stringValue(question.get("sampleSparql")));
            boolean missingEvidence = evidence.stream().anyMatch(row -> !Boolean.TRUE.equals(row.get("present")));
            boolean sparqlFailed = "fail".equals(sampleResult.get("status")) || numberValue(sampleResult.get("rowCount")) == 0;
            boolean passed = missingClasses.isEmpty()
                    && missingObjectProperties.isEmpty()
                    && missingDatatypeProperties.isEmpty()
                    && !missingEvidence
                    && !sparqlFailed;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id);
            row.put("question", stringValue(question.get("question")));
            row.put("intent", stringValue(question.get("intent")));
            row.put("status", passed ? "pass" : "fail");
            row.put("missingClasses", missingClasses);
            row.put("missingObjectProperties", missingObjectProperties);
            row.put("missingDatatypeProperties", missingDatatypeProperties);
            row.put("evidence", evidence);
            row.put("sampleSparql", stringValue(question.get("sampleSparql")));
            row.put("sampleResult", sampleResult);
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> evaluateEvidenceTriples(Object value) {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (RepositoryConnection connection = repository.getConnection()) {
            ValueFactory vf = connection.getValueFactory();
            for (Object item : listValue(value)) {
                Map<String, Object> triple = mapValue(item);
                String subject = stringValue(triple.get("subject"));
                String predicate = stringValue(triple.get("predicate"));
                String object = stringValue(triple.get("object"));
                boolean present = !subject.isBlank()
                        && !predicate.isBlank()
                        && !object.isBlank()
                        && connection.hasStatement(
                                vf.createIRI(namespace + subject),
                                vf.createIRI(namespace + predicate),
                                vf.createIRI(namespace + object),
                                false);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("subject", subject);
                row.put("predicate", predicate);
                row.put("object", object);
                row.put("present", present);
                rows.add(row);
            }
        }
        return rows;
    }

    private Map<String, Object> evaluateSampleSparql(String sparql) {
        if (sparql.isBlank()) {
            return Map.of("status", "info", "rowCount", 0, "message", "未配置 sampleSparql");
        }
        try (RepositoryConnection connection = repository.getConnection()) {
            var query = connection.prepareTupleQuery(QueryLanguage.SPARQL, sparql);
            List<Map<String, String>> examples = new ArrayList<>();
            int count = 0;
            try (var result = query.evaluate()) {
                var names = result.getBindingNames();
                while (result.hasNext()) {
                    var bindingSet = result.next();
                    if (examples.size() < 3) {
                        Map<String, String> example = new LinkedHashMap<>();
                        for (String name : names) {
                            org.eclipse.rdf4j.model.Value value = bindingSet.getValue(name);
                            example.put(name, value == null ? "" : localName(value.stringValue()));
                        }
                        examples.add(example);
                    }
                    count++;
                }
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("status", "pass");
            row.put("rowCount", count);
            row.put("message", count + " rows");
            row.put("examples", examples);
            return row;
        } catch (Exception exc) {
            return Map.of("status", "fail", "rowCount", 0, "message", exc.getMessage());
        }
    }

    private List<Map<String, Object>> artifacts() {
        return List.of(
                artifact("domain", "领域 YAML", domainOntologyService.domainModelPath(), "/api/ontology/exports/domain"),
                artifact("owl", "OWL/RDFXML", ontologyPath, "/api/ontology/exports/owl"),
                artifact("ttl", "Turtle", ontologyPath.resolveSibling("ocap-ontology-v1.ttl"), "/api/ontology/exports/ttl"),
                artifact("shacl", "SHACL", shaclPath, "/api/ontology/exports/shacl"),
                artifact("abox", "ABox 事实", instancesPath, "/api/ontology/exports/abox"),
                artifact("quality", "质量报告", qualityReportPath, "/api/ontology/exports/quality"));
    }

    private Map<String, Object> artifact(String id, String label, Path path, String exportUrl) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("label", label);
        row.put("path", path.toString());
        row.put("exists", Files.isRegularFile(path));
        row.put("exportUrl", exportUrl);
        return row;
    }

    private List<Map<String, Object>> competencyQuestions(Map<String, Object> root) {
        return listValue(root.get("competencyQuestions")).stream()
                .map(this::mapValue)
                .toList();
    }

    private Map<String, Object> check(String id, String label, String status, String message, Object items) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("label", label);
        row.put("status", status);
        row.put("message", firstNonBlank(message, status));
        row.put("items", items == null ? List.of() : items);
        return row;
    }

    private Map<String, Set<String>> typesByInstance() {
        Map<String, Set<String>> grouped = new LinkedHashMap<>();
        try (RepositoryConnection connection = repository.getConnection()) {
            var query = connection.prepareTupleQuery(QueryLanguage.SPARQL, prefixes() + """
                    SELECT ?instance ?type
                    WHERE {
                      ?instance a ?type .
                      FILTER(STRSTARTS(STR(?instance), STR(bm:)))
                      FILTER(STRSTARTS(STR(?type), STR(bm:)))
                    }
                    """);
            try (var result = query.evaluate()) {
                while (result.hasNext()) {
                    var bindingSet = result.next();
                    String instance = localName(bindingSet.getValue("instance").stringValue());
                    String type = localName(bindingSet.getValue("type").stringValue());
                    grouped.computeIfAbsent(instance, ignored -> new LinkedHashSet<>()).add(type);
                }
            }
        }
        return grouped;
    }

    private List<org.eclipse.rdf4j.model.Value> objectValues(RepositoryConnection connection, IRI subject, IRI predicate) {
        List<org.eclipse.rdf4j.model.Value> values = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        try (var statements = connection.getStatements(subject, predicate, null)) {
            while (statements.hasNext()) {
                org.eclipse.rdf4j.model.Value value = statements.next().getObject();
                if (seen.add(value.stringValue())) {
                    values.add(value);
                }
            }
        }
        return values;
    }

    private boolean targetInRange(
            String target,
            String range,
            Map<String, Set<String>> subclassClosure,
            Map<String, Set<String>> typesByInstance) {
        Set<String> targetTypes = typesByInstance.getOrDefault(target, Set.of());
        for (String type : targetTypes) {
            if (type.equals(range) || subclassClosure.getOrDefault(type, Set.of()).contains(range)) {
                return true;
            }
        }
        return false;
    }

    private List<String> instancesOf(String domain, Map<String, Set<String>> subclassClosure, Map<String, Set<String>> typesByInstance) {
        return typesByInstance.entrySet().stream()
                .filter(entry -> entry.getValue().stream().anyMatch(type -> type.equals(domain) || subclassClosure.getOrDefault(type, Set.of()).contains(domain)))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    private boolean literalMatchesRange(Literal literal, String range) {
        String datatype = literal.getDatatype() == null ? "" : literal.getDatatype().stringValue();
        if ("string".equals(range) || "text".equals(range)) {
            return true;
        }
        if ("integer".equals(range)) {
            return datatype.endsWith("#integer") || datatype.endsWith("#int") || datatype.endsWith("#long") || datatype.endsWith("#nonNegativeInteger");
        }
        if ("decimal".equals(range)) {
            return datatype.endsWith("#decimal") || datatype.endsWith("#integer") || datatype.endsWith("#double") || datatype.endsWith("#float");
        }
        if ("boolean".equals(range)) {
            return datatype.endsWith("#boolean");
        }
        if ("date".equals(range)) {
            return datatype.endsWith("#date");
        }
        return true;
    }

    private Map<String, Set<String>> subclassClosure(Map<String, Object> classes) {
        Map<String, String> parentByClass = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : classes.entrySet()) {
            parentByClass.put(entry.getKey(), stringValue(mapValue(entry.getValue()).get("subClassOf")));
        }
        Map<String, Set<String>> closure = new LinkedHashMap<>();
        for (String className : parentByClass.keySet()) {
            Set<String> parents = new LinkedHashSet<>();
            String parent = parentByClass.get(className);
            while (!parent.isBlank() && !parents.contains(parent)) {
                parents.add(parent);
                parent = parentByClass.getOrDefault(parent, "");
            }
            closure.put(className, parents);
        }
        return closure;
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

    private List<String> missingReferences(Object value, Map<String, Object> declared) {
        return listValue(value).stream()
                .map(this::stringValue)
                .filter(item -> !item.isBlank())
                .filter(item -> !declared.containsKey(item))
                .sorted()
                .toList();
    }

    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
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
        if (value == null) {
            return List.of();
        }
        return List.of(value);
    }

    private List<String> stringList(Object value) {
        return listValue(value).stream()
                .map(this::stringValue)
                .filter(item -> !item.isBlank())
                .toList();
    }

    private Integer integerValue(Object value) {
        String text = stringValue(value);
        if (text.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException exc) {
            return null;
        }
    }

    private int numberValue(Object value) {
        try {
            return Integer.parseInt(stringValue(value));
        } catch (NumberFormatException exc) {
            return 0;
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

    private String prefixes() {
        return """
                PREFIX bm: <%s>
                PREFIX owl: <http://www.w3.org/2002/07/owl#>
                PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                """.formatted(namespace);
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

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
