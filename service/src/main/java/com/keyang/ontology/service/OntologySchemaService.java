package com.keyang.ontology.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.keyang.ontology.dto.OntologySchemaResponse;
import org.eclipse.rdf4j.query.QueryLanguage;
import org.eclipse.rdf4j.repository.Repository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class OntologySchemaService {
    private final Repository repository;
    private final String namespace;
    private volatile OntologySchemaResponse cachedSchema;
    private volatile String cachedPromptContext;
    private volatile String cachedCompactPromptContext;

    public OntologySchemaService(Repository repository, @Value("${semantic.namespace}") String namespace) {
        this.repository = repository;
        this.namespace = namespace;
    }

    public OntologySchemaResponse schema() {
        OntologySchemaResponse cached = cachedSchema;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (cachedSchema == null) {
                cachedSchema = new OntologySchemaResponse(
                        namespace,
                        queryRows(classesQuery()),
                        queryRows(objectPropertiesQuery()),
                        queryRows(datatypePropertiesQuery()),
                        enumMap());
            }
            return cachedSchema;
        }
    }

    public synchronized void clearCache() {
        cachedSchema = null;
        cachedPromptContext = null;
        cachedCompactPromptContext = null;
    }

    public String promptContext() {
        String cached = cachedPromptContext;
        if (cached != null) {
            return cached;
        }
        OntologySchemaResponse schema = schema();
        StringBuilder sb = new StringBuilder();
        sb.append("PREFIX bm: <").append(schema.namespace()).append(">\n\n");
        sb.append("Classes:\n");
        for (Map<String, String> row : schema.classes()) {
            sb.append("- bm:").append(row.get("name")).append(" = ").append(row.get("label")).append("\n");
        }
        sb.append("\nObject properties:\n");
        for (Map<String, String> row : schema.objectProperties()) {
            sb.append("- bm:").append(row.get("name"))
                    .append(" domain=").append(row.getOrDefault("domain", ""))
                    .append(" range=").append(row.getOrDefault("range", ""))
                    .append("\n");
        }
        sb.append("\nDatatype properties:\n");
        for (Map<String, String> row : schema.datatypeProperties()) {
            sb.append("- bm:").append(row.get("name"))
                    .append(" domain=").append(row.getOrDefault("domain", ""))
                    .append(" range=").append(row.getOrDefault("range", ""))
                    .append("\n");
        }
        sb.append("\nEnums:\n");
        for (var entry : schema.enums().entrySet()) {
            sb.append("- ").append(entry.getKey()).append(": ");
            List<String> values = new ArrayList<>();
            for (Map<String, String> value : entry.getValue()) {
                values.add("bm:" + value.get("name") + "(" + value.get("label") + ")");
            }
            sb.append(String.join(", ", values)).append("\n");
        }
        cachedPromptContext = sb.toString();
        return cachedPromptContext;
    }

    public String compactPromptContext() {
        String cached = cachedCompactPromptContext;
        if (cached != null) {
            return cached;
        }
        OntologySchemaResponse schema = schema();
        StringBuilder sb = new StringBuilder();
        sb.append("PREFIX bm: <").append(schema.namespace()).append(">\n");
        sb.append("Classes: ");
        sb.append(schema.classes().stream()
                .map(row -> "bm:" + row.get("name") + labelSuffix(row.get("label")))
                .collect(java.util.stream.Collectors.joining(", ")));
        sb.append("\nObject properties: ");
        sb.append(schema.objectProperties().stream()
                .map(row -> "bm:" + row.get("name") + rangeSuffix(row))
                .collect(java.util.stream.Collectors.joining(", ")));
        sb.append("\nDatatype properties: ");
        sb.append(schema.datatypeProperties().stream()
                .map(row -> "bm:" + row.get("name") + rangeSuffix(row))
                .collect(java.util.stream.Collectors.joining(", ")));
        sb.append("\nEnums: ");
        sb.append(schema.enums().entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue().stream()
                        .map(value -> "bm:" + value.get("name") + labelSuffix(value.get("label")))
                        .collect(java.util.stream.Collectors.joining("|")))
                .collect(java.util.stream.Collectors.joining("; ")));
        cachedCompactPromptContext = sb.toString();
        return cachedCompactPromptContext;
    }

    private String labelSuffix(String label) {
        return label == null || label.isBlank() ? "" : "(" + label + ")";
    }

    private String rangeSuffix(Map<String, String> row) {
        String domain = row.getOrDefault("domain", "");
        String range = row.getOrDefault("range", "");
        if (domain.isBlank() && range.isBlank()) {
            return "";
        }
        return "[" + domain + "->" + range + "]";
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

    private Map<String, List<Map<String, String>>> enumMap() {
        Map<String, List<Map<String, String>>> grouped = new TreeMap<>();
        for (Map<String, String> row : queryRows(enumsQuery())) {
            grouped.computeIfAbsent(row.get("enumClass"), ignored -> new ArrayList<>()).add(row);
        }
        return grouped;
    }

    private String localName(String value) {
        if (value.startsWith(namespace)) {
            return value.substring(namespace.length());
        }
        if (value.startsWith("http://www.w3.org/2001/XMLSchema#")) {
            return "xsd:" + value.substring("http://www.w3.org/2001/XMLSchema#".length());
        }
        return value;
    }

    private String prefixes() {
        return """
                PREFIX bm: <%s>
                PREFIX owl: <http://www.w3.org/2002/07/owl#>
                PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                """.formatted(namespace);
    }

    private String classesQuery() {
        return prefixes() + """
                SELECT ?name
                       (SAMPLE(?rawLabel) AS ?label)
                       (SAMPLE(?rawComment) AS ?comment)
                       (SAMPLE(?rawLayer) AS ?layer)
                       (SAMPLE(?rawStatus) AS ?status)
                       (SAMPLE(?rawSource) AS ?source)
                       (GROUP_CONCAT(DISTINCT STR(?rawSynonym); separator="|") AS ?synonyms)
                WHERE {
                  ?class a owl:Class .
                  FILTER(STRSTARTS(STR(?class), STR(bm:)))
                  FILTER NOT EXISTS { ?class bm:valueSetClass true . }
                  OPTIONAL { ?class rdfs:label ?rawLabel . }
                  OPTIONAL { ?class rdfs:comment ?rawComment . }
                  OPTIONAL { ?class bm:domainLayer ?rawLayer . }
                  OPTIONAL { ?class bm:domainStatus ?rawStatus . }
                  OPTIONAL { ?class bm:domainSource ?rawSource . }
                  OPTIONAL { ?class bm:synonym ?rawSynonym . }
                  BIND(REPLACE(STR(?class), STR(bm:), "") AS ?name)
                }
                GROUP BY ?name
                ORDER BY ?name
                """;
    }

    private String objectPropertiesQuery() {
        return prefixes() + """
                SELECT ?name
                       (SAMPLE(?rawLabel) AS ?label)
                       (SAMPLE(?rawDomain) AS ?domain)
                       (SAMPLE(?rawRange) AS ?range)
                       (SAMPLE(?rawInverseOf) AS ?inverseOf)
                       (SAMPLE(?rawDirection) AS ?direction)
                       (SAMPLE(?rawCardinality) AS ?cardinality)
                       (SAMPLE(?rawRelationKind) AS ?relationKind)
                WHERE {
                  ?p a owl:ObjectProperty .
                  FILTER(STRSTARTS(STR(?p), STR(bm:)))
                  OPTIONAL { ?p rdfs:label ?rawLabel . }
                  OPTIONAL { ?p rdfs:domain ?rawDomain . }
                  OPTIONAL { ?p rdfs:range ?rawRange . }
                  OPTIONAL { ?p owl:inverseOf ?rawInverseOf . }
                  OPTIONAL { ?p bm:relationshipDirection ?rawDirection . }
                  OPTIONAL { ?p bm:cardinality ?rawCardinality . }
                  OPTIONAL { ?p bm:relationKind ?rawRelationKind . }
                  BIND(REPLACE(STR(?p), STR(bm:), "") AS ?name)
                }
                GROUP BY ?name
                ORDER BY ?name
                """;
    }

    private String datatypePropertiesQuery() {
        return prefixes() + """
                SELECT ?name
                       (SAMPLE(?rawLabel) AS ?label)
                       (SAMPLE(?rawDomain) AS ?domain)
                       (SAMPLE(?rawRange) AS ?range)
                       (SAMPLE(?rawCardinality) AS ?cardinality)
                WHERE {
                  ?p a owl:DatatypeProperty .
                  FILTER(STRSTARTS(STR(?p), STR(bm:)))
                  OPTIONAL { ?p rdfs:label ?rawLabel . }
                  OPTIONAL { ?p rdfs:domain ?rawDomain . }
                  OPTIONAL { ?p rdfs:range ?rawRange . }
                  OPTIONAL { ?p bm:cardinality ?rawCardinality . }
                  BIND(REPLACE(STR(?p), STR(bm:), "") AS ?name)
                }
                GROUP BY ?name
                ORDER BY ?name
                """;
    }

    private String enumsQuery() {
        return prefixes() + """
                SELECT DISTINCT ?enumClass ?name ?label
                WHERE {
                  ?individual a owl:NamedIndividual ;
                              a ?class .
                  FILTER(STRSTARTS(STR(?individual), STR(bm:)))
                  FILTER(STRSTARTS(STR(?class), STR(bm:)))
                  OPTIONAL { ?individual rdfs:label ?label . }
                  BIND(REPLACE(STR(?class), STR(bm:), "") AS ?enumClass)
                  BIND(REPLACE(STR(?individual), STR(bm:), "") AS ?name)
                }
                ORDER BY ?enumClass ?name
                """;
    }
}
