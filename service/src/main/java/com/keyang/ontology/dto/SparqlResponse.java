package com.keyang.ontology.dto;

import java.util.List;
import java.util.Map;

public record SparqlResponse(List<String> variables, List<Map<String, String>> rows, int rowCount) {
}
