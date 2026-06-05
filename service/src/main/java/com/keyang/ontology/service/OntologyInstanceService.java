package com.keyang.ontology.service;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.rdf4j.query.QueryLanguage;
import org.eclipse.rdf4j.repository.Repository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class OntologyInstanceService {
    private final Repository repository;
    private final String namespace;
    private final Path instancesPath;

    public OntologyInstanceService(
            Repository repository,
            @Value("${semantic.namespace}") String namespace,
            @Value("${semantic.instancesPath}") String instancesPath) {
        this.repository = repository;
        this.namespace = namespace;
        this.instancesPath = Path.of(instancesPath).toAbsolutePath().normalize();
    }

    public Map<String, Object> graph() {
        List<Map<String, String>> instances = instanceRows();
        List<Map<String, String>> relations = relationRows();
        Map<String, List<Map<String, String>>> propertiesByInstance = propertiesByInstance();
        Set<String> types = new LinkedHashSet<>();

        List<Map<String, Object>> instancePayload = new ArrayList<>();
        for (Map<String, String> row : instances) {
            String id = row.getOrDefault("id", "");
            String type = row.getOrDefault("type", "");
            if (!type.isBlank()) {
                types.add(type);
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("label", firstNonBlank(row.get("label"), id));
            item.put("type", type);
            item.put("typeLabel", firstNonBlank(row.get("typeLabel"), type));
            item.put("properties", propertiesByInstance.getOrDefault(id, List.of()));
            instancePayload.add(item);
        }

        List<Map<String, Object>> relationPayload = new ArrayList<>();
        for (Map<String, String> row : relations) {
            Map<String, Object> item = new LinkedHashMap<>();
            String source = row.getOrDefault("source", "");
            String predicate = row.getOrDefault("predicate", "");
            String target = row.getOrDefault("target", "");
            String relationKind = row.getOrDefault("relationKind", "");
            item.put("id", source + "__" + predicate + "__" + target);
            item.put("source", source);
            item.put("sourceLabel", firstNonBlank(row.get("sourceLabel"), source));
            item.put("predicate", predicate);
            item.put("predicateLabel", firstNonBlank(row.get("predicateLabel"), predicate));
            item.put("target", target);
            item.put("targetLabel", firstNonBlank(row.get("targetLabel"), target));
            item.put("targetType", row.getOrDefault("targetType", ""));
            item.put("targetTypeLabel", row.getOrDefault("targetTypeLabel", ""));
            item.put("factType", "inferred-fact".equals(relationKind) ? "inferred" : "explicit");
            item.put("relationKind", relationKind);
            relationPayload.add(item);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("instanceCount", instancePayload.size());
        summary.put("relationCount", relationPayload.size());
        summary.put("typeCount", types.size());
        summary.put("sourceOfTruth", instancesPath.toString());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("namespace", namespace);
        response.put("generatedAt", OffsetDateTime.now().toString());
        response.put("mode", "ontology_abox_facts");
        response.put("summary", summary);
        response.put("instances", instancePayload);
        response.put("relations", relationPayload);
        return response;
    }

    private List<Map<String, String>> instanceRows() {
        return queryRows(prefixes() + """
                SELECT ?id
                       (SAMPLE(?rawLabel) AS ?label)
                       (SAMPLE(?rawType) AS ?type)
                       (SAMPLE(?rawTypeLabel) AS ?typeLabel)
                WHERE {
                  ?instance a owl:NamedIndividual ;
                            a ?rawType .
                  FILTER(STRSTARTS(STR(?instance), STR(bm:)))
                  FILTER(STRSTARTS(STR(?rawType), STR(bm:)))
                  FILTER NOT EXISTS { ?rawType bm:valueSetClass true . }
                  OPTIONAL { ?instance rdfs:label ?rawLabel . }
                  OPTIONAL { ?rawType rdfs:label ?rawTypeLabel . }
                  BIND(REPLACE(STR(?instance), STR(bm:), "") AS ?id)
                }
                GROUP BY ?id
                ORDER BY ?id
                """);
    }

    private List<Map<String, String>> relationRows() {
        return queryRows(prefixes() + """
                SELECT ?source ?predicate ?target
                       (SAMPLE(?rawSourceLabel) AS ?sourceLabel)
                       (SAMPLE(?rawPredicateLabel) AS ?predicateLabel)
                       (SAMPLE(?rawTargetLabel) AS ?targetLabel)
                       (SAMPLE(?rawTargetType) AS ?targetType)
                       (SAMPLE(?rawTargetTypeLabel) AS ?targetTypeLabel)
                       (SAMPLE(?rawRelationKind) AS ?relationKind)
                WHERE {
                  ?sourceIri a owl:NamedIndividual ;
                             ?predicateIri ?targetIri .
                  ?predicateIri a owl:ObjectProperty .
                  FILTER(STRSTARTS(STR(?sourceIri), STR(bm:)))
                  FILTER(STRSTARTS(STR(?predicateIri), STR(bm:)))
                  FILTER(STRSTARTS(STR(?targetIri), STR(bm:)))
                  OPTIONAL { ?sourceIri rdfs:label ?rawSourceLabel . }
                  OPTIONAL { ?predicateIri rdfs:label ?rawPredicateLabel . }
                  OPTIONAL { ?predicateIri bm:relationKind ?rawRelationKind . }
                  OPTIONAL { ?targetIri rdfs:label ?rawTargetLabel . }
                  OPTIONAL {
                    ?targetIri a ?rawTargetType .
                    FILTER(STRSTARTS(STR(?rawTargetType), STR(bm:)))
                    FILTER NOT EXISTS { ?rawTargetType bm:valueSetClass true . }
                    OPTIONAL { ?rawTargetType rdfs:label ?rawTargetTypeLabel . }
                  }
                  BIND(REPLACE(STR(?sourceIri), STR(bm:), "") AS ?source)
                  BIND(REPLACE(STR(?predicateIri), STR(bm:), "") AS ?predicate)
                  BIND(REPLACE(STR(?targetIri), STR(bm:), "") AS ?target)
                }
                GROUP BY ?source ?predicate ?target
                ORDER BY ?source ?predicate ?target
                """);
    }

    private Map<String, List<Map<String, String>>> propertiesByInstance() {
        Map<String, List<Map<String, String>>> grouped = new LinkedHashMap<>();
        for (Map<String, String> row : queryRows(prefixes() + """
                SELECT ?instance ?predicate ?value
                       (SAMPLE(?rawPredicateLabel) AS ?predicateLabel)
                WHERE {
                  ?instanceIri a owl:NamedIndividual ;
                               ?predicateIri ?rawValue .
                  ?predicateIri a owl:DatatypeProperty .
                  FILTER(STRSTARTS(STR(?instanceIri), STR(bm:)))
                  FILTER(STRSTARTS(STR(?predicateIri), STR(bm:)))
                  BIND(REPLACE(STR(?instanceIri), STR(bm:), "") AS ?instance)
                  BIND(REPLACE(STR(?predicateIri), STR(bm:), "") AS ?predicate)
                  BIND(STR(?rawValue) AS ?value)
                  OPTIONAL { ?predicateIri rdfs:label ?rawPredicateLabel . }
                }
                GROUP BY ?instance ?predicate ?value
                ORDER BY ?instance ?predicate
                """)) {
            Map<String, String> property = new LinkedHashMap<>();
            property.put("predicate", row.getOrDefault("predicate", ""));
            property.put("predicateLabel", firstNonBlank(row.get("predicateLabel"), row.get("predicate")));
            property.put("value", row.getOrDefault("value", ""));
            grouped.computeIfAbsent(row.getOrDefault("instance", ""), ignored -> new ArrayList<>()).add(property);
        }
        return grouped;
    }

    private List<Map<String, String>> queryRows(String query) {
        List<Map<String, String>> rows = new ArrayList<>();
        try (var connection = repository.getConnection()) {
            var tupleQuery = connection.prepareTupleQuery(QueryLanguage.SPARQL, query);
            try (var result = tupleQuery.evaluate()) {
                var names = result.getBindingNames();
                while (result.hasNext()) {
                    var bindingSet = result.next();
                    Map<String, String> row = new LinkedHashMap<>();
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
}
