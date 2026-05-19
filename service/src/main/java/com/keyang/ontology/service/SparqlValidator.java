package com.keyang.ontology.service;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.eclipse.rdf4j.query.QueryLanguage;
import org.eclipse.rdf4j.repository.Repository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class SparqlValidator {
    private final Repository repository;
    private final String namespace;
    private Set<String> allowedBmTerms;

    public SparqlValidator(Repository repository, @Value("${semantic.namespace}") String namespace) {
        this.repository = repository;
        this.namespace = namespace;
    }

    public void validate(String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("SPARQL query is empty.");
        }

        String normalized = query.toLowerCase(Locale.ROOT);
        if (!normalized.contains("select")) {
            throw new IllegalArgumentException("Only SELECT SPARQL queries are allowed.");
        }

        List<String> blocked = List.of("insert", "delete", "load", "clear", "drop", "create", "copy", "move", "add", "service", "construct", "describe", "ask");
        for (String keyword : blocked) {
            if (normalized.matches("(?s).*\\b" + keyword + "\\b.*")) {
                throw new IllegalArgumentException("Forbidden SPARQL keyword: " + keyword);
            }
        }

        validatePrefixes(query);
        validateBmTerms(query);
    }

    public synchronized void clearCache() {
        allowedBmTerms = null;
    }

    private void validatePrefixes(String query) {
        Pattern prefixPattern = Pattern.compile("(?im)^\\s*prefix\\s+([a-zA-Z][\\w-]*):");
        var matcher = prefixPattern.matcher(query);
        Set<String> allowed = Set.of("bm", "rdf", "rdfs", "xsd", "owl");
        while (matcher.find()) {
            String prefix = matcher.group(1);
            if (!allowed.contains(prefix)) {
                throw new IllegalArgumentException("Unsupported SPARQL prefix: " + prefix);
            }
        }
    }

    private void validateBmTerms(String query) {
        Set<String> allowed = allowedBmTerms();
        Pattern termPattern = Pattern.compile("\\bbm:([A-Za-z0-9_%\\-]+)");
        var matcher = termPattern.matcher(query);
        while (matcher.find()) {
            String term = matcher.group(1);
            if (!allowed.contains(term)) {
                throw new IllegalArgumentException("Unknown ontology term: bm:" + term);
            }
        }
    }

    private synchronized Set<String> allowedBmTerms() {
        if (allowedBmTerms != null) {
            return allowedBmTerms;
        }

        Set<String> terms = new HashSet<>();
        String query = """
                PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>
                SELECT DISTINCT ?resource
                WHERE {
                  { ?resource ?p ?o . }
                  UNION
                  { ?s ?resource ?o . }
                  UNION
                  { ?s ?p ?resource . }
                  FILTER(STRSTARTS(STR(?resource), STR(bm:)))
                }
                """;

        try (var connection = repository.getConnection()) {
            var tupleQuery = connection.prepareTupleQuery(QueryLanguage.SPARQL, query);
            try (var result = tupleQuery.evaluate()) {
                while (result.hasNext()) {
                    var value = result.next().getValue("resource");
                    if (value != null) {
                        terms.add(value.stringValue().substring(namespace.length()));
                    }
                }
            }
        }
        allowedBmTerms = terms;
        return allowedBmTerms;
    }
}
