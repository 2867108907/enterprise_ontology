package com.keyang.ontology.service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class OntologyGenerationService {
    private final SemanticGraphService semanticGraphService;
    private final Path projectRoot;
    private final Path generatorScript;
    private final Path generatorPython;

    public OntologyGenerationService(
            SemanticGraphService semanticGraphService,
            @Value("${platform.projectRoot}") String projectRoot,
            @Value("${ontology.generatorScript:${platform.projectRoot}/scripts/generate_ontology_v2.py}") String generatorScript,
            @Value("${ontology.generatorPython:${platform.projectRoot}/.venv/bin/python}") String generatorPython) {
        this.semanticGraphService = semanticGraphService;
        this.projectRoot = Path.of(projectRoot).toAbsolutePath().normalize();
        this.generatorScript = Path.of(generatorScript).toAbsolutePath().normalize();
        this.generatorPython = Path.of(generatorPython).toAbsolutePath().normalize();
    }

    public synchronized Map<String, Object> generateAndReload() {
        Map<String, Object> generation = runGenerator();
        Map<String, Object> graph = semanticGraphService.reloadDefault();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", "generated");
        response.put("generatedAt", OffsetDateTime.now().toString());
        response.put("generator", generation);
        response.put("graph", graph);
        return response;
    }

    private Map<String, Object> runGenerator() {
        if (!Files.isRegularFile(generatorScript)) {
            throw new IllegalStateException("本体生成脚本不存在: " + generatorScript);
        }
        String python = Files.isExecutable(generatorPython) ? generatorPython.toString() : "python3";
        ProcessBuilder builder = new ProcessBuilder(python, generatorScript.toString());
        builder.directory(projectRoot.toFile());
        builder.redirectErrorStream(true);
        builder.environment().put("PYTHONIOENCODING", "utf-8");
        try {
            Process process = builder.start();
            boolean finished = process.waitFor(90, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new IllegalStateException("本体生成超时，请检查生成脚本。");
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (process.exitValue() != 0) {
                throw new IllegalStateException("本体生成失败: " + output.trim());
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("status", "pass");
            result.put("python", python);
            result.put("script", generatorScript.toString());
            result.put("output", outputLines(output));
            return result;
        } catch (InterruptedException exc) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("本体生成被中断。", exc);
        } catch (Exception exc) {
            if (exc instanceof IllegalStateException state) {
                throw state;
            }
            throw new IllegalStateException("本体生成失败: " + exc.getMessage(), exc);
        }
    }

    private List<String> outputLines(String output) {
        List<String> lines = new ArrayList<>();
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.isBlank()) {
                lines.add(trimmed);
            }
        }
        return lines;
    }
}
