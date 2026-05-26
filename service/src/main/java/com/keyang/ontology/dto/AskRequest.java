package com.keyang.ontology.dto;

import java.util.Map;

public record AskRequest(String question, String provider, Integer limit, Map<String, Object> context, Boolean thinking) {
}
