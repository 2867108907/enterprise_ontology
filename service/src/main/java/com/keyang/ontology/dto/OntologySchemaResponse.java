package com.keyang.ontology.dto;

import java.util.List;
import java.util.Map;

public record OntologySchemaResponse(
        String namespace,
        List<Map<String, String>> classes,
        List<Map<String, String>> objectProperties,
        List<Map<String, String>> datatypeProperties,
        Map<String, List<Map<String, String>>> enums) {
}
