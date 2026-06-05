package com.keyang.ontology.service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

@Service
public class BusinessGraphService {
    private final DomainOntologyService domainOntologyService;

    public BusinessGraphService(DomainOntologyService domainOntologyService) {
        this.domainOntologyService = domainOntologyService;
    }

    public Map<String, Object> graph() {
        Map<String, Object> workspace = domainOntologyService.workspace();
        List<Map<String, Object>> classRows = domainOntologyService.classes();
        List<Map<String, Object>> objectPropertyRows = domainOntologyService.objectProperties();
        List<Map<String, Object>> datatypePropertyRows = domainOntologyService.datatypeProperties();
        List<Map<String, Object>> diagnostics = domainOntologyService.diagnostics();

        Map<String, NodeDraft> nodes = new LinkedHashMap<>();
        Map<String, EdgeDraft> edges = new LinkedHashMap<>();
        ingestClasses(classRows, nodes, edges);
        ingestObjectProperties(objectPropertyRows, nodes, edges);

        List<NodeDraft> visibleNodes = nodes.values().stream()
                .map(NodeDraft::finalizeStatus)
                .sorted(Comparator.comparingInt((NodeDraft node) -> groupOrder(node.group)).thenComparing(node -> node.id))
                .toList();
        List<EdgeDraft> visibleEdges = edges.values().stream()
                .map(EdgeDraft::finalizeStatus)
                .filter(edge -> nodes.containsKey(edge.source) && nodes.containsKey(edge.target))
                .sorted(Comparator.comparingInt((EdgeDraft edge) -> edgeStatusOrder(edge.status))
                        .thenComparing(edge -> edge.source)
                        .thenComparing(edge -> edge.target)
                        .thenComparing(edge -> edge.property))
                .toList();

        List<Map<String, Object>> nodeRows = visibleNodes.stream().map(NodeDraft::toMap).toList();
        List<Map<String, Object>> edgeRows = visibleEdges.stream().map(EdgeDraft::toMap).toList();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("architectureConstructCount", nodeRows.size());
        summary.put("upperConceptCount", countGroup(visibleNodes, "upper_domain"));
        summary.put("actorConceptCount", countGroup(visibleNodes, "industry_actor"));
        summary.put("mappingConceptCount", countGroup(visibleNodes, "deployment_asset"));
        summary.put("semanticServiceConceptCount", countGroup(visibleNodes, "software_system"));
        summary.put("reasoningConceptCount", countGroup(visibleNodes, "capability"));
        summary.put("executionObjectCount", countGroup(visibleNodes, "execution_object"));
        summary.put("contextConceptCount", countGroup(visibleNodes, "implementation_context"));
        summary.put("requirementConceptCount", countGroup(visibleNodes, "requirement_context"));
        summary.put("domainConceptCount", nodeRows.size());
        summary.put("classCount", nodeRows.size());
        summary.put("classConstructCount", nodeRows.size());
        summary.put("objectPropertyCount", objectPropertyRows.size());
        summary.put("datatypePropertyCount", datatypePropertyRows.size());
        summary.put("individualCount", numberValue(workspace.get("individualCount")));
        summary.put("axiomCount", edgeRows.size() + datatypePropertyRows.size() + cardinalityAxiomCount(objectPropertyRows, datatypePropertyRows));
        summary.put("shapeCount", nodeRows.size());
        summary.put("namedGraphCount", 1);
        summary.put("relationCount", edgeRows.size());
        summary.put("ontologyConceptCount", nodeRows.size());
        summary.put("semanticRelationCount", objectPropertyRows.size());
        summary.put("attentionCount", diagnostics.size());
        summary.put("issueCount", diagnostics.stream().filter(row -> !"info".equals(row.get("severity"))).count());
        summary.put("sourceOfTruth", workspace.getOrDefault("sourceOfTruth", "domain-yaml"));

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("workspaceId", workspace.getOrDefault("id", ""));
        response.put("workspaceName", workspace.getOrDefault("displayName", ""));
        response.put("generatedAt", OffsetDateTime.now().toString());
        response.put("mode", "domain_ontology_model");
        response.put("modelSource", "domain-yaml");
        response.put("ontologySource", workspace.getOrDefault("sourcePath", ""));
        response.put("summary", summary);
        response.put("groups", groupsFor(nodeRows));
        response.put("nodes", nodeRows);
        response.put("edges", edgeRows);
        response.put("diagnostics", diagnostics);
        response.put("warnings", diagnostics.stream().filter(row -> !"info".equals(row.get("severity"))).toList());
        return response;
    }

    private void ingestClasses(List<Map<String, Object>> classRows, Map<String, NodeDraft> nodes, Map<String, EdgeDraft> edges) {
        for (Map<String, Object> row : classRows) {
            String id = text(row, "id");
            if (id.isBlank()) {
                continue;
            }
            NodeDraft node = nodes.computeIfAbsent(id, NodeDraft::new);
            node.ontologyConcept = true;
            node.abstractConcept = Boolean.TRUE.equals(row.get("abstractConcept"));
            node.label = firstNonBlank(text(row, "label"), id);
            node.group = firstNonBlank(text(row, "group"), "other");
            node.status = node.group;
            node.conceptKind = firstNonBlank(text(row, "conceptKind"), "class");
            node.semanticRole = "ontology-concept";
            node.definition = text(row, "definition");
            node.sources.add("domain-yaml");
            node.sources.add(text(row, "source"));
            node.axioms.addAll(stringList(row.get("synonyms")).stream().map(value -> "synonym " + value).toList());
            String parent = text(row, "subClassOf");
            if (!parent.isBlank()) {
                node.axioms.add("subClassOf " + parent);
                nodes.computeIfAbsent(parent, NodeDraft::new).sources.add("domain-yaml");
                EdgeDraft edge = edges.computeIfAbsent(edgeId(id, "subTypeOf", parent), ignored -> new EdgeDraft(id, "subTypeOf", parent));
                edge.ontologyDefined = true;
                edge.relationName = "属于";
                edge.relationKind = "taxonomy";
                edge.semanticMeaning = node.label + " 是 " + parent + " 的下位概念。";
                edge.cardinality = "exactly-one";
                edge.sources.add("domain-yaml");
            }
        }
    }

    private void ingestObjectProperties(List<Map<String, Object>> propertyRows, Map<String, NodeDraft> nodes, Map<String, EdgeDraft> edges) {
        for (Map<String, Object> row : propertyRows) {
            String source = text(row, "domain");
            String target = text(row, "range");
            String property = text(row, "id");
            if (source.isBlank() || target.isBlank() || property.isBlank()) {
                continue;
            }
            nodes.computeIfAbsent(source, NodeDraft::new).sources.add("domain-yaml");
            nodes.computeIfAbsent(target, NodeDraft::new).sources.add("domain-yaml");
            EdgeDraft edge = edges.computeIfAbsent(edgeId(source, property, target), ignored -> new EdgeDraft(source, property, target));
            edge.ontologyDefined = true;
            edge.relationName = firstNonBlank(text(row, "label"), property);
            edge.relationKind = firstNonBlank(text(row, "relationKind"), "semantic-relation");
            edge.semanticMeaning = text(row, "notes");
            edge.inverseOf = text(row, "inverseOf");
            edge.direction = text(row, "direction");
            edge.cardinality = text(row, "cardinality");
            edge.minCardinality = text(row, "minCardinality");
            edge.maxCardinality = text(row, "maxCardinality");
            edge.sources.add("domain-yaml");
        }
    }

    private long countGroup(List<NodeDraft> nodes, String group) {
        return nodes.stream().filter(node -> group.equals(node.group)).count();
    }

    private long cardinalityAxiomCount(List<Map<String, Object>> objectProperties, List<Map<String, Object>> datatypeProperties) {
        long count = 0;
        for (Map<String, Object> row : objectProperties) {
            if (!text(row, "minCardinality").isBlank()) {
                count++;
            }
            if (!text(row, "maxCardinality").isBlank()) {
                count++;
            }
        }
        for (Map<String, Object> row : datatypeProperties) {
            if (!text(row, "minCardinality").isBlank()) {
                count++;
            }
            if (!text(row, "maxCardinality").isBlank()) {
                count++;
            }
        }
        return count;
    }

    private List<Map<String, Object>> groups() {
        return List.of(
                group("upper_domain", "OCAP根类", 1),
                group("industry_actor", "责任角色", 2),
                group("deployment_asset", "配置对象", 3),
                group("software_system", "系统对象", 4),
                group("capability", "OCAP流程对象", 5),
                group("execution_object", "制造上下文", 6),
                group("requirement_context", "能力问题", 7),
                group("implementation_context", "OCAP上下文", 8),
                group("other", "其他对象", 9));
    }

    private List<Map<String, Object>> groupsFor(List<Map<String, Object>> nodeRows) {
        Set<String> visibleGroups = new LinkedHashSet<>();
        for (Map<String, Object> node : nodeRows) {
            String group = stringValue(node.get("group"));
            if (!group.isBlank()) {
                visibleGroups.add(group);
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> group : groups()) {
            if (visibleGroups.contains(stringValue(group.get("id")))) {
                rows.add(group);
            }
        }
        return rows;
    }

    private Map<String, Object> group(String id, String label, int order) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("label", label);
        row.put("order", order);
        return row;
    }

    private int groupOrder(String group) {
        return switch (group) {
            case "upper_domain" -> 1;
            case "industry_actor" -> 2;
            case "deployment_asset" -> 3;
            case "software_system" -> 4;
            case "capability" -> 5;
            case "execution_object" -> 6;
            case "requirement_context" -> 7;
            case "implementation_context" -> 8;
            case "other" -> 9;
            default -> 9;
        };
    }

    private int edgeStatusOrder(String status) {
        return switch (status) {
            case "semantic_relation" -> 1;
            case "schema" -> 4;
            default -> 9;
        };
    }

    private String edgeId(String source, String property, String target) {
        return source + ":" + property + ":" + target;
    }

    private String text(Map<String, Object> row, String key) {
        return stringValue(row.get(key));
    }

    private List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(this::stringValue).filter(item -> !item.isBlank()).toList();
        }
        String text = stringValue(value);
        return text.isBlank() ? List.of() : List.of(text);
    }

    private int numberValue(Object value) {
        try {
            return Integer.parseInt(stringValue(value));
        } catch (NumberFormatException exc) {
            return 0;
        }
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

    private class NodeDraft {
        private final String id;
        private String label;
        private String group = "other";
        private String status = "other";
        private String conceptKind = "";
        private String definition = "";
        private String semanticRole = "";
        private String realizesConcept = "";
        private boolean configured;
        private boolean declared = true;
        private boolean ontologyConcept;
        private boolean abstractConcept;
        private boolean mappingRecommended;
        private long instanceCount;
        private final Set<String> sources = new LinkedHashSet<>();
        private final List<String> axioms = new ArrayList<>();

        private NodeDraft(String id) {
            this.id = id;
            this.label = id;
        }

        private NodeDraft finalizeStatus() {
            if (ontologyConcept) {
                status = group;
                semanticRole = firstNonBlank(semanticRole, "ontology-concept");
            } else {
                status = "schema";
                group = "schema";
                semanticRole = firstNonBlank(semanticRole, "schema-declaration");
            }
            sources.remove("");
            return this;
        }

        private Map<String, Object> toMap() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id);
            row.put("label", firstNonBlank(label, id));
            row.put("group", group);
            row.put("groupLabel", groupLabel(group));
            row.put("status", status);
            row.put("kind", firstNonBlank(conceptKind, "class"));
            row.put("nodeKind", firstNonBlank(conceptKind, "class"));
            row.put("conceptKind", conceptKind);
            row.put("definition", definition);
            row.put("semanticRole", semanticRole);
            row.put("realizesConcept", realizesConcept);
            row.put("axioms", axioms);
            row.put("instanceCount", instanceCount);
            row.put("configured", configured);
            row.put("declared", declared);
            row.put("ontologyConcept", ontologyConcept);
            row.put("abstractConcept", abstractConcept);
            row.put("mappingRecommended", mappingRecommended);
            row.put("sources", new ArrayList<>(sources));
            return row;
        }
    }

    private class EdgeDraft {
        private final String source;
        private final String property;
        private final String target;
        private String relationName = "";
        private String status = "schema";
        private String relationKind = "";
        private String semanticMeaning = "";
        private String inverseOf = "";
        private String direction = "";
        private String cardinality = "";
        private String minCardinality = "";
        private String maxCardinality = "";
        private boolean configured;
        private boolean declared = true;
        private boolean ontologyDefined;
        private final Set<String> sources = new LinkedHashSet<>();

        private EdgeDraft(String source, String property, String target) {
            this.source = source;
            this.property = property;
            this.target = target;
        }

        private EdgeDraft finalizeStatus() {
            status = ontologyDefined ? "semantic_relation" : "schema";
            sources.remove("");
            return this;
        }

        private Map<String, Object> toMap() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", edgeId(source, property, target));
            row.put("source", source);
            row.put("target", target);
            row.put("label", firstNonBlank(relationName, property));
            row.put("property", property);
            row.put("relationKind", relationKind);
            row.put("semanticMeaning", semanticMeaning);
            row.put("inverseOf", inverseOf);
            row.put("direction", direction);
            row.put("cardinality", cardinality);
            row.put("minCardinality", minCardinality);
            row.put("maxCardinality", maxCardinality);
            row.put("status", status);
            row.put("configured", configured);
            row.put("declared", declared);
            row.put("ontologyDefined", ontologyDefined);
            row.put("sources", new ArrayList<>(sources));
            return row;
        }
    }

    private String groupLabel(String group) {
        return switch (group) {
            case "upper_domain" -> "OCAP根类";
            case "industry_actor" -> "责任角色";
            case "deployment_asset" -> "配置对象";
            case "software_system" -> "系统对象";
            case "capability" -> "OCAP流程对象";
            case "execution_object" -> "制造上下文";
            case "implementation_context" -> "OCAP上下文";
            case "requirement_context" -> "能力问题";
            case "other" -> "其他对象";
            case "schema" -> "本体声明";
            default -> group;
        };
    }
}
