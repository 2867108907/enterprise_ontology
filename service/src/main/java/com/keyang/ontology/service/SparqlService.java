package com.keyang.ontology.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    private static final Pattern TRAILING_LIMIT = Pattern.compile("(?is)\\blimit\\s+(\\d+)\\s*$");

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

                while (result.hasNext() && rows.size() < limit) {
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
        Matcher matcher = TRAILING_LIMIT.matcher(query);
        if (matcher.find()) {
            int existingLimit = parseLimit(matcher.group(1), limit);
            int enforcedLimit = Math.min(existingLimit, limit);
            return query.substring(0, matcher.start()).stripTrailing() + "\nLIMIT " + enforcedLimit;
        }
        return query + "\nLIMIT " + limit;
    }

    private int parseLimit(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exc) {
            return fallback;
        }
    }
}
