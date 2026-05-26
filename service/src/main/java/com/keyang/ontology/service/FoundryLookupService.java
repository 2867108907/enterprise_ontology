package com.keyang.ontology.service;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.keyang.ontology.dto.SparqlResponse;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.Yaml;

@Service
public class FoundryLookupService {
    private static final String NAMESPACE = "http://www.semanticweb.org/business-mock/ontology#";
    private static final int MAX_OBJECTS = 32;
    private static final int MAX_RAW_SNAPSHOTS = 32;
    private static final int MAX_RULE_FINDINGS = 32;

    private final WorkspaceService workspaceService;
    private final ObjectMapper objectMapper;
    private final Path baseMappingPath;
    private final Yaml yaml = new Yaml();

    public FoundryLookupService(
            WorkspaceService workspaceService,
            ObjectMapper objectMapper,
            @Value("${admin.ontologyMappingPath}") String baseMappingPath) {
        this.workspaceService = workspaceService;
        this.objectMapper = objectMapper;
        this.baseMappingPath = Path.of(baseMappingPath);
    }

    public Map<String, Object> enrich(SparqlResponse result, Map<String, Object> context) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("lookupMode", "relationship-graph-to-extracted-data-layer");
        evidence.put("status", "skipped");
        evidence.put("objects", List.of());
        evidence.put("rawSnapshots", List.of());
        evidence.put("ruleFindings", List.of());
        evidence.put("warnings", List.of());

        if (result == null || result.rows().isEmpty()) {
            evidence.put("reason", "关系图谱查询没有返回可回查的对象。");
            return evidence;
        }

        List<String> warnings = new ArrayList<>();
        try {
            Map<String, Object> workspace = resolveWorkspace(context);
            Map<String, Object> backingResources = mapValue(workspace.get("backingResources"));
            Map<String, Object> collections = mapValue(backingResources.get("mongoCollections"));
            MongoConfig mongo = resolveMongoConfig(backingResources, collections);
            if (mongo.objectsCollection().isBlank()) {
                evidence.put("reason", "当前业务域没有发布态提取数据层。");
                evidence.put("warnings", warnings);
                return evidence;
            }

            List<String> objectTypes = objectTypes(workspace);
            CandidateSet candidates = collectCandidates(result, objectTypes);
            if (candidates.objectKeys().isEmpty() && candidates.propertyProbes().isEmpty() && candidates.ruleCodes().isEmpty()) {
                evidence.put("reason", "关系图谱结果中没有对象、业务主键或规则码可用于提取数据层回查。");
                evidence.put("warnings", warnings);
                return evidence;
            }

            try (MongoClient client = MongoClients.create(mongo.uri())) {
                MongoDatabase db = client.getDatabase(mongo.database());
                List<Map<String, Object>> objects = queryObjects(db, mongo.objectsCollection(), candidates);
                Set<String> resolvedObjectKeys = objectKeys(objects);
                List<Map<String, Object>> rawSnapshots = queryRawSnapshots(db, mongo.rawCollection(), resolvedObjectKeys);
                List<Map<String, Object>> ruleFindings = queryRuleFindings(db, mongo.ruleFindingsCollection(), candidates, resolvedObjectKeys);

                evidence.put("status", "ok");
                evidence.put("workspaceId", workspace.getOrDefault("id", ""));
                evidence.put("publishRun", backingResources.getOrDefault("publishRun", ""));
                evidence.put("mongoDatabase", mongo.database());
                evidence.put("collections", Map.of(
                        "objects", mongo.objectsCollection(),
                        "raw", mongo.rawCollection(),
                        "ruleFindings", mongo.ruleFindingsCollection()));
                evidence.put("candidateObjectKeys", new ArrayList<>(candidates.objectKeys()));
                evidence.put("candidateRuleCodes", new ArrayList<>(candidates.ruleCodes()));
                evidence.put("objects", compactObjects(objects));
                evidence.put("rawSnapshots", compactRawSnapshots(rawSnapshots));
                evidence.put("ruleFindings", compactRuleFindings(ruleFindings));
                evidence.put("objectCount", objects.size());
                evidence.put("rawSnapshotCount", rawSnapshots.size());
                evidence.put("ruleFindingCount", ruleFindings.size());
                evidence.put("warnings", warnings);
                return evidence;
            }
        } catch (Exception exc) {
            warnings.add(exc.getMessage());
            evidence.put("status", "failed");
            evidence.put("reason", exc.getMessage());
            evidence.put("warnings", warnings);
            return evidence;
        }
    }

    private Map<String, Object> resolveWorkspace(Map<String, Object> context) {
        String workspaceId = stringValue(context == null ? "" : context.get("workspaceId"));
        if (!workspaceId.isBlank()) {
            return workspaceService.workspace(workspaceId);
        }
        return workspaceService.activeWorkspace();
    }

    private MongoConfig resolveMongoConfig(Map<String, Object> backingResources, Map<String, Object> collections) {
        Map<String, Object> mapping = loadMapping(stringValue(backingResources.get("objectModel")));
        Map<String, Object> mongo = mapValue(mapping.get("mongodb"));
        String uri = firstNonBlank(stringValue(mongo.get("uri")), "mongodb://localhost:27017");
        String database = firstNonBlank(stringValue(mongo.get("database")), "foundry_v2");
        Map<String, Object> mappingCollections = mapValue(mongo.get("collections"));
        String objects = firstNonBlank(
                stringValue(collections.get("objects")),
                stringValue(mappingCollections.get("objects")),
                "objects");
        String raw = firstNonBlank(
                stringValue(collections.get("raw")),
                stringValue(mappingCollections.get("raw")),
                "raw_snapshots");
        String ruleFindings = firstNonBlank(
                stringValue(collections.get("rule_findings")),
                stringValue(mappingCollections.get("rule_findings")),
                "rule_findings");
        return new MongoConfig(uri, database, objects, raw, ruleFindings);
    }

    private Map<String, Object> loadMapping(String configuredPath) {
        Path path = configuredPath.isBlank() ? baseMappingPath : Path.of(configuredPath);
        if (!Files.exists(path)) {
            path = baseMappingPath;
        }
        if (!Files.exists(path)) {
            return Map.of();
        }
        try (var input = Files.newInputStream(path)) {
            Object loaded = yaml.load(input);
            return loaded instanceof Map<?, ?> map ? stringMap(map) : Map.of();
        } catch (Exception exc) {
            return Map.of();
        }
    }

    private CandidateSet collectCandidates(SparqlResponse result, List<String> objectTypes) {
        Set<String> objectKeys = new LinkedHashSet<>();
        Set<String> ruleCodes = new LinkedHashSet<>();
        List<PropertyProbe> probes = new ArrayList<>();

        for (Map<String, String> row : result.rows()) {
            for (var entry : row.entrySet()) {
                String variable = entry.getKey();
                String value = stringValue(entry.getValue());
                if (value.isBlank()) {
                    continue;
                }
                String objectKey = objectKeyFromUri(value, objectTypes);
                if (!objectKey.isBlank()) {
                    objectKeys.add(objectKey);
                    continue;
                }
                addDirectObjectKey(objectKeys, variable, value);
                addPropertyProbes(probes, variable, value);
                if ("ruleCode".equals(variable)) {
                    ruleCodes.add(value);
                }
            }
        }
        return new CandidateSet(objectKeys, probes, ruleCodes);
    }

    private void addDirectObjectKey(Set<String> objectKeys, String variable, String value) {
        String type = switch (variable) {
            case "acceptanceId" -> "AcceptanceRecord";
            case "lineId" -> "ContractLine";
            case "contractId" -> "Contract";
            case "customerId" -> "Customer";
            case "milestoneId" -> "DeliveryMilestone";
            case "invoiceId" -> "Invoice";
            case "snapshotId" -> "ModuleRunSnapshot";
            case "paymentId" -> "PaymentMilestone";
            case "moduleId" -> "ProductModule";
            case "projectId" -> "Project";
            case "ticketId" -> "ServiceTicket";
            case "noteId" -> "DemoNote";
            default -> "";
        };
        if (!type.isBlank()) {
            objectKeys.add(type + ":" + value);
        }
    }

    private void addPropertyProbes(List<PropertyProbe> probes, String variable, String value) {
        switch (variable) {
            case "contractNo" -> {
                probes.add(new PropertyProbe("Contract", "contractNo", value));
                probes.add(new PropertyProbe("Contract", "originalContractNo", value));
            }
            case "originalContractNo", "primaryContractNo" -> {
                probes.add(new PropertyProbe("Contract", "contractNo", value));
                probes.add(new PropertyProbe("Contract", "originalContractNo", value));
                probes.add(new PropertyProbe("Project", "primaryContractNo", value));
            }
            case "invoiceNo" -> probes.add(new PropertyProbe("Invoice", "invoiceNo", value));
            case "moduleCode" -> probes.add(new PropertyProbe("ProductModule", "moduleCode", value));
            case "moduleName" -> probes.add(new PropertyProbe("ProductModule", "moduleName", value));
            case "projectName" -> probes.add(new PropertyProbe("Project", "projectName", value));
            case "customerName" -> probes.add(new PropertyProbe("Customer", "customerName", value));
            default -> {
            }
        }
    }

    private String objectKeyFromUri(String value, List<String> objectTypes) {
        if (!value.startsWith(NAMESPACE)) {
            return "";
        }
        String local = URLDecoder.decode(value.substring(NAMESPACE.length()), StandardCharsets.UTF_8);
        List<String> sortedTypes = objectTypes.stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
        for (String type : sortedTypes) {
            String prefix = type + "_";
            if (local.startsWith(prefix) && local.length() > prefix.length()) {
                return type + ":" + local.substring(prefix.length());
            }
        }
        return "";
    }

    private List<Map<String, Object>> queryObjects(MongoDatabase db, String collectionName, CandidateSet candidates) {
        List<Bson> filters = new ArrayList<>();
        if (!candidates.objectKeys().isEmpty()) {
            filters.add(Filters.in("objectKey", candidates.objectKeys()));
        }
        for (PropertyProbe probe : candidates.propertyProbes()) {
            filters.add(Filters.and(
                    Filters.eq("objectType", probe.objectType()),
                    Filters.eq("properties." + probe.propertyName(), probe.value())));
        }
        if (filters.isEmpty()) {
            return List.of();
        }
        MongoCollection<Document> collection = db.getCollection(collectionName);
        return documents(collection.find(orFilter(filters))
                .projection(Projections.excludeId())
                .limit(MAX_OBJECTS));
    }

    private List<Map<String, Object>> queryRawSnapshots(MongoDatabase db, String collectionName, Set<String> objectKeys) {
        if (collectionName.isBlank() || objectKeys.isEmpty()) {
            return List.of();
        }
        MongoCollection<Document> collection = db.getCollection(collectionName);
        return documents(collection.find(Filters.in("objectKey", objectKeys))
                .projection(Projections.excludeId())
                .limit(MAX_RAW_SNAPSHOTS));
    }

    private List<Map<String, Object>> queryRuleFindings(
            MongoDatabase db,
            String collectionName,
            CandidateSet candidates,
            Set<String> resolvedObjectKeys) {
        if (collectionName.isBlank()) {
            return List.of();
        }
        List<Bson> filters = new ArrayList<>();
        if (!candidates.ruleCodes().isEmpty()) {
            filters.add(Filters.in("ruleCode", candidates.ruleCodes()));
        }
        if (!resolvedObjectKeys.isEmpty()) {
            filters.add(Filters.in("targetObject", resolvedObjectKeys));
        }
        if (filters.isEmpty()) {
            return List.of();
        }
        MongoCollection<Document> collection = db.getCollection(collectionName);
        return documents(collection.find(orFilter(filters))
                .projection(Projections.excludeId())
                .limit(MAX_RULE_FINDINGS));
    }

    private Bson orFilter(List<Bson> filters) {
        return filters.size() == 1 ? filters.get(0) : Filters.or(filters);
    }

    private List<Map<String, Object>> documents(Iterable<Document> documents) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Document document : documents) {
            rows.add(objectMapper.convertValue(document, new TypeReference<Map<String, Object>>() {
            }));
        }
        return rows;
    }

    private Set<String> objectKeys(List<Map<String, Object>> objects) {
        Set<String> keys = new LinkedHashSet<>();
        for (Map<String, Object> object : objects) {
            String key = stringValue(object.get("objectKey"));
            if (!key.isBlank()) {
                keys.add(key);
            }
        }
        return keys;
    }

    private List<Map<String, Object>> compactObjects(List<Map<String, Object>> objects) {
        return objects.stream()
                .map(object -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("objectKey", object.get("objectKey"));
                    row.put("objectType", object.get("objectType"));
                    row.put("label", object.get("label"));
                    row.put("properties", object.getOrDefault("properties", Map.of()));
                    row.put("relations", object.getOrDefault("relations", Map.of()));
                    row.put("source", object.getOrDefault("source", Map.of()));
                    row.put("quality", object.getOrDefault("quality", Map.of()));
                    row.put("fieldLineage", object.getOrDefault("fieldLineage", Map.of()));
                    return row;
                })
                .toList();
    }

    private List<Map<String, Object>> compactRawSnapshots(List<Map<String, Object>> snapshots) {
        return snapshots.stream()
                .map(snapshot -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("objectKey", snapshot.get("objectKey"));
                    row.put("source", snapshot.getOrDefault("source", Map.of()));
                    row.put("raw", snapshot.getOrDefault("raw", Map.of()));
                    return row;
                })
                .toList();
    }

    private List<Map<String, Object>> compactRuleFindings(List<Map<String, Object>> findings) {
        return findings.stream()
                .map(finding -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("findingKey", finding.get("findingKey"));
                    row.put("ruleCode", finding.get("ruleCode"));
                    row.put("ruleName", finding.get("ruleName"));
                    row.put("severity", finding.get("severity"));
                    row.put("targetObject", finding.get("targetObject"));
                    row.put("relatedObjects", finding.getOrDefault("relatedObjects", List.of()));
                    row.put("evidence", finding.getOrDefault("evidence", Map.of()));
                    row.put("recommendation", finding.getOrDefault("recommendation", ""));
                    row.put("status", finding.getOrDefault("status", ""));
                    return row;
                })
                .toList();
    }

    private List<String> objectTypes(Map<String, Object> workspace) {
        List<Map<String, Object>> objects = listOfMaps(workspace.get("modelObjects"));
        if (objects.isEmpty()) {
            return List.of("AcceptanceRecord", "ContractLine", "Contract", "Customer", "DeliveryMilestone",
                    "DemoNote", "Invoice", "ModuleRunSnapshot", "PaymentMilestone", "ProductModule", "Project", "ServiceTicket");
        }
        return objects.stream()
                .map(object -> stringValue(object.get("id")))
                .filter(value -> !value.isBlank())
                .distinct()
                .toList();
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

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return stringMap(map);
        }
        return new LinkedHashMap<>();
    }

    private Map<String, Object> stringMap(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    private List<Map<String, Object>> listOfMaps(Object value) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    result.add(stringMap(map));
                }
            }
        }
        return result;
    }

    private record MongoConfig(
            String uri,
            String database,
            String objectsCollection,
            String rawCollection,
            String ruleFindingsCollection) {
    }

    private record CandidateSet(
            Set<String> objectKeys,
            List<PropertyProbe> propertyProbes,
            Set<String> ruleCodes) {
    }

    private record PropertyProbe(String objectType, String propertyName, String value) {
    }
}
