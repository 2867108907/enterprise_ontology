package com.keyang.ontology.service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

@Service
public class CodingModelClient {
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .build();
    private final ObjectMapper objectMapper;
    private final Map<String, ModelConfig> configs;
    private final String defaultProvider;

    public CodingModelClient(
            ObjectMapper objectMapper,
            Environment environment,
            @Value("${model.settingPath:}") String modelSettingPath,
            @Value("${bailian.baseUrl}") String bailianBaseUrl,
            @Value("${bailian.apiKey:}") String bailianApiKey,
            @Value("${bailian.model}") String bailianModel,
            @Value("${bailian.temperature}") double bailianTemperature) {
        this.objectMapper = objectMapper;
        Map<String, ModelConfig> fallback = new LinkedHashMap<>();
        fallback.put("bailian", new ModelConfig("bailian", "百炼 Qwen3.6 Plus", bailianBaseUrl, bailianApiKey, bailianModel, bailianTemperature));
        ModelSettings settings = loadModelSettings(modelSettingPath, environment, fallback);
        this.configs = settings.configs();
        this.defaultProvider = settings.defaultProvider();
    }

    public String model(String provider) {
        ModelConfig config = resolve(provider);
        return config.model();
    }

    public String providerName(String provider) {
        return resolve(provider).name();
    }

    public String normalizedProvider(String provider) {
        return resolve(provider).provider();
    }

    public Map<String, Object> publicSettings() {
        List<Map<String, Object>> providers = configs.values().stream()
                .map(config -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("provider", config.provider());
                    row.put("displayName", config.name());
                    row.put("baseUrl", config.baseUrl());
                    row.put("model", config.model());
                    row.put("temperature", config.temperature());
                    row.put("apiKeyConfigured", !config.apiKey().isBlank());
                    return row;
                })
                .collect(Collectors.toList());
        return Map.of(
                "defaultProvider", defaultProvider,
                "providers", providers);
    }

    public String chat(String provider, String systemPrompt, String userPrompt) {
        return chat(provider, systemPrompt, userPrompt, 0, false, 90, false);
    }

    public String chat(String provider, String systemPrompt, String userPrompt, int maxTokens, boolean jsonMode, int timeoutSeconds) {
        return chat(provider, systemPrompt, userPrompt, maxTokens, jsonMode, timeoutSeconds, false);
    }

    public String chat(String provider, String systemPrompt, String userPrompt, int maxTokens, boolean jsonMode, int timeoutSeconds, boolean enableThinking) {
        ModelConfig config = resolve(provider);
        if (config.apiKey().isBlank()) {
            throw new IllegalStateException(config.name() + " API Key 未配置。请设置对应环境变量后重启服务。");
        }

        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", config.model());
            payload.put("temperature", config.temperature());
            if ("bailian".equals(config.provider()) || config.baseUrl().contains("dashscope")) {
                payload.put("enable_thinking", enableThinking);
            }
            if (maxTokens > 0) {
                payload.put("max_tokens", maxTokens);
            }
            if (jsonMode) {
                payload.put("response_format", Map.of("type", "json_object"));
            }
            payload.put("messages", List.of(
                    Map.of("role", "system", "content", systemPrompt),
                    Map.of("role", "user", "content", userPrompt)));

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(config.baseUrl() + "/chat/completions"))
                    .timeout(Duration.ofSeconds(Math.max(30, timeoutSeconds)))
                    .header("Authorization", "Bearer " + config.apiKey())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException(config.name() + "接口调用失败: HTTP " + response.statusCode() + " " + response.body());
            }

            JsonNode root = objectMapper.readTree(response.body());
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (content.isMissingNode() || content.asText().isBlank()) {
                throw new IllegalStateException(config.name() + "接口返回为空: " + response.body());
            }
            return content.asText();
        } catch (InterruptedException exc) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(config.name() + "接口调用被中断", exc);
        } catch (Exception exc) {
            throw new IllegalStateException(config.name() + "接口调用失败: " + exc.getMessage(), exc);
        }
    }

    private ModelConfig resolve(String provider) {
        String normalized = provider == null || provider.isBlank()
                ? defaultProvider
                : provider.trim().toLowerCase(Locale.ROOT);
        ModelConfig config = switch (normalized) {
            case "bailian", "dashscope", "qwen" -> configs.get("bailian");
            default -> configs.get(normalized);
        };
        if (config == null) {
            throw new IllegalArgumentException("不支持的模型提供方: " + provider);
        };
        return config;
    }

    private ModelSettings loadModelSettings(String settingPath, Environment environment, Map<String, ModelConfig> fallback) {
        String fallbackDefault = fallback.containsKey("bailian") ? "bailian" : fallback.keySet().iterator().next();
        if (settingPath == null || settingPath.isBlank() || !Files.exists(Path.of(settingPath))) {
            return new ModelSettings(fallback, fallbackDefault);
        }

        Path path = Path.of(settingPath);
        try (var input = Files.newInputStream(path)) {
            Map<String, Object> root = objectMapper.readValue(input, new TypeReference<Map<String, Object>>() {
            });
            if (root == null) {
                return new ModelSettings(fallback, fallbackDefault);
            }

            Object providersValue = root.get("providers");
            if (!(providersValue instanceof Map<?, ?> providerMap)) {
                return new ModelSettings(fallback, fallbackDefault);
            }

            Map<String, ModelConfig> loadedConfigs = new LinkedHashMap<>();
            for (var entry : providerMap.entrySet()) {
                String providerKey = stringValue(entry.getKey(), "");
                if (providerKey.isBlank() || !(entry.getValue() instanceof Map<?, ?> rawConfig)) {
                    continue;
                }
                String normalizedProvider = providerKey.trim().toLowerCase(Locale.ROOT);
                if (!booleanValue(rawConfig.get("enabled"), true)) {
                    continue;
                }
                ModelConfig base = fallback.get(normalizedProvider);
                String displayName = stringValue(rawConfig.get("displayName"), base == null ? normalizedProvider : base.name());
                String baseUrl = stringValue(rawConfig.get("baseUrl"), base == null ? "" : base.baseUrl());
                String model = stringValue(rawConfig.get("model"), base == null ? "" : base.model());
                double temperature = doubleValue(rawConfig.get("temperature"), base == null ? 0.1 : base.temperature());
                String apiKey = firstNonBlank(
                        envValue(environment, stringValue(rawConfig.get("apiKeyEnv"), "")),
                        envValue(environment, stringValue(rawConfig.get("fallbackApiKeyEnv"), "")),
                        stringValue(rawConfig.get("apiKey"), ""),
                        base == null ? "" : base.apiKey());
                loadedConfigs.put(normalizedProvider, new ModelConfig(
                        normalizedProvider,
                        displayName,
                        baseUrl,
                        apiKey,
                        model,
                        temperature));
            }

            if (loadedConfigs.isEmpty()) {
                return new ModelSettings(fallback, fallbackDefault);
            }
            String configuredDefault = stringValue(root.get("defaultProvider"), fallbackDefault).trim().toLowerCase(Locale.ROOT);
            String resolvedDefault = loadedConfigs.containsKey(configuredDefault)
                    ? configuredDefault
                    : loadedConfigs.keySet().iterator().next();
            return new ModelSettings(Map.copyOf(loadedConfigs), resolvedDefault);
        } catch (Exception exc) {
            return new ModelSettings(fallback, fallbackDefault);
        }
    }

    private String envValue(Environment environment, String key) {
        if (key == null || key.isBlank()) {
            return "";
        }
        String value = environment.getProperty(key);
        if (value == null || value.isBlank()) {
            value = System.getenv(key);
        }
        return value == null ? "" : value;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private String stringValue(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private boolean booleanValue(Object value, boolean fallback) {
        if (value == null) {
            return fallback;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    private double doubleValue(Object value, double fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException exc) {
            return fallback;
        }
    }

    private record ModelSettings(Map<String, ModelConfig> configs, String defaultProvider) {
    }

    private record ModelConfig(String provider, String name, String baseUrl, String apiKey, String model, double temperature) {
        private ModelConfig {
            baseUrl = baseUrl == null ? "" : trim(baseUrl);
            apiKey = apiKey == null ? "" : apiKey.trim();
        }

        private static String trim(String value) {
            return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
        }
    }
}
