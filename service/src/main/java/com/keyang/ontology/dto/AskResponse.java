package com.keyang.ontology.dto;

import java.util.List;
import java.util.Map;

public record AskResponse(
        String question,
        String provider,
        String model,
        String sparql,
        String answer,
        List<String> reasoningSteps,
        Map<String, Long> timingsMs,
        SparqlResponse result,
        String countSparql,
        Integer totalMatches,
        boolean partialResult,
        String queryMode,
        boolean thinkingEnabled,
        boolean thinkingFallback,
        boolean answerTimedOut,
        String matchedQuestionCode,
        String matchedQuestionTitle,
        Map<String, Object> foundryEvidence) {
}
