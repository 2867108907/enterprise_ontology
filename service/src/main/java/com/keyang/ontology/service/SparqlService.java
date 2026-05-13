package com.keyang.ontology.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.keyang.ontology.dto.SparqlResponse;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.query.QueryLanguage;
import org.eclipse.rdf4j.query.TupleQuery;
import org.eclipse.rdf4j.repository.Repository;
import org.springframework.stereotype.Service;

@Service
public class SparqlService {
    private static final int DEFAULT_LIMIT = 100;
    private static final int MAX_LIMIT = 500;

    private final Repository repository;
    private final SparqlValidator sparqlValidator;

    public SparqlService(Repository repository, SparqlValidator sparqlValidator) {
        this.repository = repository;
        this.sparqlValidator = sparqlValidator;
    }

    public SparqlResponse query(String query, Integer requestedLimit) {
        sparqlValidator.validate(query);
        int limit = normalizeLimit(requestedLimit);
        String executableQuery = ensureLimit(query, limit);

        try (var connection = repository.getConnection()) {
            TupleQuery tupleQuery = connection.prepareTupleQuery(QueryLanguage.SPARQL, executableQuery);
            try (var result = tupleQuery.evaluate()) {
                List<String> variables = result.getBindingNames();
                List<Map<String, String>> rows = new ArrayList<>();

                while (result.hasNext()) {
                    var bindingSet = result.next();
                    Map<String, String> row = new LinkedHashMap<>();
                    for (String variable : variables) {
                        Value value = bindingSet.getValue(variable);
                        row.put(variable, value == null ? null : value.stringValue());
                    }
                    rows.add(row);
                }

                return new SparqlResponse(variables, rows, rows.size());
            }
        }
    }

    private int normalizeLimit(Integer requestedLimit) {
        if (requestedLimit == null || requestedLimit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(requestedLimit, MAX_LIMIT);
    }

    private String ensureLimit(String query, int limit) {
        String normalized = query.toLowerCase(Locale.ROOT);
        if (normalized.matches("(?s).*\\blimit\\s+\\d+\\s*$")) {
            return query;
        }
        return query + "\nLIMIT " + limit;
    }
}
