package com.keyang.ontology.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.Yaml;

@Service
public class PlatformDataSourceService {
    private static final int DEFAULT_SAMPLE_LIMIT = 20;
    private static final int MAX_SAMPLE_LIMIT = 100;

    private final ObjectMapper objectMapper;
    private final Path dataSourcesPath;
    private final Path ontologyMappingPath;

    public PlatformDataSourceService(
            ObjectMapper objectMapper,
            @Value("${platform.dataSourcesPath}") String dataSourcesPath,
            @Value("${admin.ontologyMappingPath}") String ontologyMappingPath) {
        this.objectMapper = objectMapper;
        this.dataSourcesPath = Path.of(dataSourcesPath);
        this.ontologyMappingPath = Path.of(ontologyMappingPath);
    }

    public Map<String, Object> catalog() {
        List<Map<String, Object>> sources = dataSources().stream()
                .map(this::publicSource)
                .toList();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("mode", "local-control-plane");
        response.put("defaultDataSourceId", sources.isEmpty() ? "" : sources.get(0).get("id"));
        response.put("dataSources", sources);
        response.put("capabilities", List.of("testConnection", "listTables", "tableSchema", "sampleRows", "tableProfile"));
        return response;
    }

    public Map<String, Object> dataSource(String id) {
        return publicSource(resolve(id));
    }

    public Map<String, Object> dataSourceForPublish(String workspaceId, String requestedId) {
        if (requestedId != null && !requestedId.isBlank()) {
            return new LinkedHashMap<>(resolve(requestedId));
        }
        return dataSources().stream()
                .filter(source -> workspaceId == null || workspaceId.isBlank()
                        || workspaceId.equals(source.get("workspaceId")))
                .findFirst()
                .map(LinkedHashMap::new)
                .orElseGet(() -> new LinkedHashMap<>(resolve("")));
    }

    public synchronized Map<String, Object> upsert(Map<String, Object> payload) {
        List<Map<String, Object>> sources = mutableDataSources();
        String incomingId = normalizeId(stringValue(payload.get("id")));
        if (incomingId.isBlank()) {
            incomingId = normalizeId(firstNonBlank(
                    stringValue(payload.get("displayName")),
                    stringValue(payload.get("database")),
                    "data_source_" + System.currentTimeMillis()));
        }

        String lookupId = incomingId;
        Map<String, Object> previous = sources.stream()
                .filter(source -> lookupId.equals(source.get("id")))
                .findFirst()
                .orElse(new LinkedHashMap<>());

        Map<String, Object> source = new LinkedHashMap<>();
        source.put("id", incomingId);
        source.put("displayName", firstNonBlank(
                stringValue(payload.get("displayName")),
                stringValue(previous.get("displayName")),
                incomingId));
        source.put("type", normalizeType(firstNonBlank(stringValue(payload.get("type")), stringValue(previous.get("type")), "mysql")));
        source.put("host", firstNonBlank(stringValue(payload.get("host")), stringValue(previous.get("host")), "localhost"));
        source.put("port", intValue(payload.get("port"), intValue(previous.get("port"), 3306)));
        source.put("database", firstNonBlank(stringValue(payload.get("database")), stringValue(previous.get("database"))));
        source.put("user", firstNonBlank(stringValue(payload.get("user")), stringValue(previous.get("user")), "root"));
        if (payload.containsKey("password")) {
            source.put("password", stringValue(payload.get("password")));
        } else {
            source.put("password", stringValue(previous.get("password")));
        }
        source.put("jdbcUrl", firstNonBlank(stringValue(payload.get("jdbcUrl")), stringValue(previous.get("jdbcUrl"))));
        source.put("description", firstNonBlank(stringValue(payload.get("description")), stringValue(previous.get("description"))));
        source.put("workspaceId", firstNonBlank(stringValue(payload.get("workspaceId")), stringValue(previous.get("workspaceId")), WorkspaceService.ACTIVE_WORKSPACE_ID));
        source.put("status", "configured");
        source.put("updatedAt", OffsetDateTime.now().toString());

        if (stringValue(source.get("database")).isBlank()) {
            throw new IllegalArgumentException("数据库名不能为空。");
        }
        if (!"mysql".equals(source.get("type"))) {
            throw new IllegalArgumentException("当前版本只支持 MySQL 数据源。");
        }

        boolean replaced = false;
        for (int i = 0; i < sources.size(); i++) {
            if (incomingId.equals(sources.get(i).get("id"))) {
                sources.set(i, source);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            sources.add(source);
        }
        writeSources(sources);
        return publicSource(source);
    }

    public Map<String, Object> testConnection(String id) {
        Map<String, Object> source = resolve(id);
        long started = System.nanoTime();
        try (Connection connection = connect(source)) {
            boolean valid = connection.isValid(5);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("id", source.get("id"));
            response.put("status", valid ? "ok" : "failed");
            response.put("message", valid ? "连接成功。" : "连接未通过 isValid 校验。");
            response.put("databaseProduct", connection.getMetaData().getDatabaseProductName());
            response.put("databaseVersion", connection.getMetaData().getDatabaseProductVersion());
            response.put("latencyMs", elapsedMs(started));
            response.put("checkedAt", OffsetDateTime.now().toString());
            return response;
        } catch (Exception exc) {
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("id", source.get("id"));
            response.put("status", "failed");
            response.put("message", exc.getMessage());
            response.put("latencyMs", elapsedMs(started));
            response.put("checkedAt", OffsetDateTime.now().toString());
            return response;
        }
    }

    public Map<String, Object> tables(String id) {
        Map<String, Object> source = resolve(id);
        List<Map<String, Object>> rows = new ArrayList<>();
        String database = stringValue(source.get("database"));
        String sql = """
                SELECT TABLE_NAME, TABLE_TYPE, TABLE_ROWS, TABLE_COMMENT
                FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = ?
                ORDER BY TABLE_NAME
                """;
        try (Connection connection = connect(source);
             var statement = connection.prepareStatement(sql)) {
            statement.setString(1, database);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("name", result.getString("TABLE_NAME"));
                    row.put("type", result.getString("TABLE_TYPE"));
                    row.put("estimatedRows", result.getObject("TABLE_ROWS"));
                    row.put("comment", result.getString("TABLE_COMMENT"));
                    rows.add(row);
                }
            }
        } catch (Exception exc) {
            throw new IllegalStateException("读取源表失败: " + exc.getMessage(), exc);
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("dataSource", publicSource(source));
        response.put("tables", rows);
        response.put("tableCount", rows.size());
        return response;
    }

    public Map<String, Object> tableSchema(String id, String table) {
        Map<String, Object> source = resolve(id);
        ensureKnownTable(source, table);
        List<Map<String, Object>> columns = new ArrayList<>();
        String sql = """
                SELECT COLUMN_NAME, ORDINAL_POSITION, DATA_TYPE, COLUMN_TYPE, IS_NULLABLE,
                       COLUMN_KEY, COLUMN_DEFAULT, COLUMN_COMMENT
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?
                ORDER BY ORDINAL_POSITION
                """;
        try (Connection connection = connect(source);
             var statement = connection.prepareStatement(sql)) {
            statement.setString(1, stringValue(source.get("database")));
            statement.setString(2, table);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    String columnName = result.getString("COLUMN_NAME");
                    String dataType = result.getString("DATA_TYPE");
                    row.put("name", columnName);
                    row.put("ordinal", result.getInt("ORDINAL_POSITION"));
                    row.put("dataType", dataType);
                    row.put("columnType", result.getString("COLUMN_TYPE"));
                    row.put("nullable", "YES".equalsIgnoreCase(result.getString("IS_NULLABLE")));
                    row.put("key", result.getString("COLUMN_KEY"));
                    row.put("defaultValue", result.getString("COLUMN_DEFAULT"));
                    row.put("comment", result.getString("COLUMN_COMMENT"));
                    row.put("suggestedSemanticType", inferSemanticType(columnName, dataType));
                    columns.add(row);
                }
            }
        } catch (Exception exc) {
            throw new IllegalStateException("读取字段结构失败: " + exc.getMessage(), exc);
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("dataSource", publicSource(source));
        response.put("table", table);
        response.put("columns", columns);
        response.put("columnCount", columns.size());
        return response;
    }

    public Map<String, Object> sampleRows(String id, String table, Integer requestedLimit) {
        Map<String, Object> source = resolve(id);
        ensureKnownTable(source, table);
        int limit = requestedLimit == null || requestedLimit <= 0
                ? DEFAULT_SAMPLE_LIMIT
                : Math.min(requestedLimit, MAX_SAMPLE_LIMIT);
        List<Map<String, Object>> rows = new ArrayList<>();
        String sql = "SELECT * FROM " + quoteIdentifier(table) + " LIMIT " + limit;
        try (Connection connection = connect(source);
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            ResultSetMetaData meta = result.getMetaData();
            while (result.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    row.put(meta.getColumnLabel(i), cleanValue(result.getObject(i)));
                }
                rows.add(row);
            }
        } catch (Exception exc) {
            throw new IllegalStateException("读取样例数据失败: " + exc.getMessage(), exc);
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("dataSource", publicSource(source));
        response.put("table", table);
        response.put("limit", limit);
        response.put("rows", rows);
        response.put("rowCount", rows.size());
        return response;
    }

    public Map<String, Object> tableProfile(String id, String table) {
        Map<String, Object> source = resolve(id);
        ensureKnownTable(source, table);
        Map<String, Object> schema = tableSchema(id, table);
        List<Map<String, Object>> columns = listOfMaps(schema.get("columns"));
        long totalRows = tableRowCount(source, table);
        List<Map<String, Object>> profiledColumns = new ArrayList<>();
        for (Map<String, Object> column : columns) {
            Map<String, Object> row = new LinkedHashMap<>(column);
            String columnName = stringValue(column.get("name"));
            ColumnStats stats = columnStats(source, table, columnName);
            row.put("nullCount", stats.nullCount());
            row.put("distinctCount", stats.distinctCount());
            row.put("nullRate", totalRows == 0 ? 0 : roundRate((double) stats.nullCount() / totalRows));
            row.put("primaryKeyCandidate", "PRI".equalsIgnoreCase(stringValue(column.get("key")))
                    || (totalRows > 0 && stats.distinctCount() == totalRows && stats.nullCount() == 0));
            row.put("enumCandidate", totalRows > 0 && stats.distinctCount() > 1 && stats.distinctCount() <= 20);
            if (Boolean.TRUE.equals(row.get("enumCandidate"))) {
                row.put("topValues", topValues(source, table, columnName));
            }
            profiledColumns.add(row);
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("dataSource", publicSource(source));
        response.put("table", table);
        response.put("rowCount", totalRows);
        response.put("columns", profiledColumns);
        response.put("primaryKeyCandidates", profiledColumns.stream()
                .filter(column -> Boolean.TRUE.equals(column.get("primaryKeyCandidate")))
                .map(column -> column.get("name"))
                .toList());
        response.put("enumCandidates", profiledColumns.stream()
                .filter(column -> Boolean.TRUE.equals(column.get("enumCandidate")))
                .map(column -> column.get("name"))
                .toList());
        return response;
    }

    public Map<String, Object> foreignKeys(String id) {
        Map<String, Object> source = resolve(id);
        String database = stringValue(source.get("database"));
        List<Map<String, Object>> rows = new ArrayList<>();
        String sql = """
                SELECT CONSTRAINT_NAME, TABLE_NAME, COLUMN_NAME, REFERENCED_TABLE_NAME, REFERENCED_COLUMN_NAME
                FROM information_schema.KEY_COLUMN_USAGE
                WHERE TABLE_SCHEMA = ? AND REFERENCED_TABLE_NAME IS NOT NULL
                ORDER BY TABLE_NAME, ORDINAL_POSITION
                """;
        try (Connection connection = connect(source);
             var statement = connection.prepareStatement(sql)) {
            statement.setString(1, database);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("constraintName", result.getString("CONSTRAINT_NAME"));
                    row.put("sourceTable", result.getString("TABLE_NAME"));
                    row.put("sourceColumn", result.getString("COLUMN_NAME"));
                    row.put("targetTable", result.getString("REFERENCED_TABLE_NAME"));
                    row.put("targetColumn", result.getString("REFERENCED_COLUMN_NAME"));
                    rows.add(row);
                }
            }
        } catch (Exception exc) {
            throw new IllegalStateException("读取外键关系失败: " + exc.getMessage(), exc);
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("dataSource", publicSource(source));
        response.put("foreignKeys", rows);
        response.put("foreignKeyCount", rows.size());
        return response;
    }

    public Map<String, Object> findByOntologyLabel(String id, String targetType, String rdfProperty, String label, Integer requestedLimit) {
        if (label == null || label.isBlank()) {
            return Map.of(
                    "dataSource", publicSource(resolve(id)),
                    "targetType", targetType,
                    "rdfProperty", rdfProperty,
                    "label", "",
                    "rows", List.of(),
                    "rowCount", 0);
        }
        Map<String, Object> source = resolve(id);
        Map<String, Object> objectConfig = objectConfig(targetType);
        String table = stringValue(objectConfig.get("table"));
        String pk = stringValue(objectConfig.get("pk"));
        String labelColumn = labelColumn(objectConfig, rdfProperty);
        if (table.isBlank() || pk.isBlank() || labelColumn.isBlank()) {
            return Map.of(
                    "dataSource", publicSource(source),
                    "targetType", targetType,
                    "rdfProperty", rdfProperty,
                    "label", label,
                    "rows", List.of(),
                    "rowCount", 0,
                    "reason", "对象模型未配置可查询源表或标签字段。");
        }
        ensureKnownTable(source, table);
        int limit = requestedLimit == null || requestedLimit <= 0 ? 5 : Math.min(requestedLimit, 20);
        String sql = "SELECT * FROM " + quoteIdentifier(table)
                + " WHERE " + quoteIdentifier(labelColumn) + " = ? OR " + quoteIdentifier(labelColumn) + " LIKE ?"
                + " LIMIT " + limit;
        List<Map<String, Object>> rows = new ArrayList<>();
        try (Connection connection = connect(source);
             var statement = connection.prepareStatement(sql)) {
            statement.setString(1, label);
            statement.setString(2, "%" + label + "%");
            try (ResultSet result = statement.executeQuery()) {
                ResultSetMetaData meta = result.getMetaData();
                while (result.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        row.put(meta.getColumnLabel(i), cleanValue(result.getObject(i)));
                    }
                    Object pkValue = row.get(pk);
                    row.put("objectKey", targetType + ":" + stringValue(pkValue));
                    row.put("targetLabel", row.get(labelColumn));
                    rows.add(row);
                }
            }
        } catch (Exception exc) {
            throw new IllegalStateException("按对象标签查询数据源失败: " + exc.getMessage(), exc);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("dataSource", publicSource(source));
        response.put("targetType", targetType);
        response.put("rdfProperty", rdfProperty);
        response.put("label", label);
        response.put("table", table);
        response.put("labelColumn", labelColumn);
        response.put("rows", rows);
        response.put("rowCount", rows.size());
        return response;
    }

    private Map<String, Object> objectConfig(String targetType) {
        try {
            Map<String, Object> root = mapValue(new Yaml().load(Files.readString(ontologyMappingPath, StandardCharsets.UTF_8)));
            Map<String, Object> objects = new LinkedHashMap<>();
            objects.putAll(mapValue(root.get("objects")));
            objects.putAll(mapValue(root.get("document_objects")));
            Map<String, Object> direct = mapValue(objects.get(targetType));
            if (!direct.isEmpty()) {
                return direct;
            }
            for (var entry : objects.entrySet()) {
                Map<String, Object> candidate = mapValue(entry.getValue());
                if (targetType.equals(candidate.get("rdf_class"))) {
                    return candidate;
                }
            }
        } catch (Exception exc) {
            throw new IllegalStateException("读取对象映射失败: " + exc.getMessage(), exc);
        }
        return new LinkedHashMap<>();
    }

    private String labelColumn(Map<String, Object> objectConfig, String rdfProperty) {
        for (Map<String, Object> property : listOfMaps(mapValue(objectConfig.get("properties")).values().stream().toList())) {
            if (rdfProperty.equals(property.get("rdf_property"))) {
                return stringValue(property.get("column"));
            }
        }
        return "";
    }

    private void ensureKnownTable(Map<String, Object> source, String table) {
        if (table == null || table.isBlank()) {
            throw new IllegalArgumentException("源表名不能为空。");
        }
        boolean exists = listTableNames(source).contains(table);
        if (!exists) {
            throw new IllegalArgumentException("源表不存在或不可访问: " + table);
        }
    }

    private List<String> listTableNames(Map<String, Object> source) {
        String sql = """
                SELECT TABLE_NAME
                FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = ?
                """;
        List<String> names = new ArrayList<>();
        try (Connection connection = connect(source);
             var statement = connection.prepareStatement(sql)) {
            statement.setString(1, stringValue(source.get("database")));
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    names.add(result.getString("TABLE_NAME"));
                }
            }
        } catch (Exception exc) {
            throw new IllegalStateException("校验源表失败: " + exc.getMessage(), exc);
        }
        return names;
    }

    private long tableRowCount(Map<String, Object> source, String table) {
        String sql = "SELECT COUNT(*) AS cnt FROM " + quoteIdentifier(table);
        try (Connection connection = connect(source);
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            return result.next() ? result.getLong("cnt") : 0L;
        } catch (Exception exc) {
            throw new IllegalStateException("统计源表行数失败: " + exc.getMessage(), exc);
        }
    }

    private ColumnStats columnStats(Map<String, Object> source, String table, String column) {
        String quotedColumn = quoteIdentifier(column);
        String sql = "SELECT SUM(CASE WHEN " + quotedColumn + " IS NULL THEN 1 ELSE 0 END) AS nulls, "
                + "COUNT(DISTINCT " + quotedColumn + ") AS distincts FROM " + quoteIdentifier(table);
        try (Connection connection = connect(source);
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            if (!result.next()) {
                return new ColumnStats(0, 0);
            }
            return new ColumnStats(result.getLong("nulls"), result.getLong("distincts"));
        } catch (Exception exc) {
            throw new IllegalStateException("统计字段画像失败 " + column + ": " + exc.getMessage(), exc);
        }
    }

    private List<Map<String, Object>> topValues(Map<String, Object> source, String table, String column) {
        String quotedColumn = quoteIdentifier(column);
        String sql = "SELECT " + quotedColumn + " AS value, COUNT(*) AS hits FROM " + quoteIdentifier(table)
                + " WHERE " + quotedColumn + " IS NOT NULL GROUP BY " + quotedColumn + " ORDER BY hits DESC LIMIT 8";
        List<Map<String, Object>> rows = new ArrayList<>();
        try (Connection connection = connect(source);
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            while (result.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("value", cleanValue(result.getObject("value")));
                row.put("hits", result.getLong("hits"));
                rows.add(row);
            }
        } catch (Exception exc) {
            throw new IllegalStateException("读取字段候选枚举失败 " + column + ": " + exc.getMessage(), exc);
        }
        return rows;
    }

    private Connection connect(Map<String, Object> source) throws SQLException {
        String jdbcUrl = stringValue(source.get("jdbcUrl"));
        if (jdbcUrl.isBlank()) {
            jdbcUrl = "jdbc:mysql://%s:%d/%s?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC&useSSL=false&allowPublicKeyRetrieval=true"
                    .formatted(stringValue(source.get("host")), intValue(source.get("port"), 3306), stringValue(source.get("database")));
        }
        return DriverManager.getConnection(jdbcUrl, stringValue(source.get("user")), stringValue(source.get("password")));
    }

    private List<Map<String, Object>> dataSources() {
        List<Map<String, Object>> stored = readSources();
        if (!stored.isEmpty()) {
            return stored;
        }
        Map<String, Object> bootstrap = bootstrapSource();
        return bootstrap.isEmpty() ? List.of() : List.of(bootstrap);
    }

    private List<Map<String, Object>> mutableDataSources() {
        List<Map<String, Object>> stored = readSources();
        if (!stored.isEmpty()) {
            return stored;
        }
        Map<String, Object> bootstrap = bootstrapSource();
        List<Map<String, Object>> sources = new ArrayList<>();
        if (!bootstrap.isEmpty()) {
            sources.add(bootstrap);
        }
        return sources;
    }

    private List<Map<String, Object>> readSources() {
        if (!Files.exists(dataSourcesPath)) {
            return new ArrayList<>();
        }
        try {
            Object loaded = objectMapper.readValue(Files.readString(dataSourcesPath, StandardCharsets.UTF_8),
                    new TypeReference<List<Map<String, Object>>>() {
                    });
            if (loaded instanceof List<?> list) {
                List<Map<String, Object>> rows = new ArrayList<>();
                for (Object item : list) {
                    if (item instanceof Map<?, ?> map) {
                        rows.add(stringMap(map));
                    }
                }
                return rows;
            }
        } catch (Exception exc) {
            throw new IllegalStateException("读取数据源配置失败: " + exc.getMessage(), exc);
        }
        return new ArrayList<>();
    }

    private void writeSources(List<Map<String, Object>> sources) {
        try {
            Files.createDirectories(dataSourcesPath.getParent());
            sources.sort(Comparator.comparing(row -> stringValue(row.get("id"))));
            Files.writeString(dataSourcesPath, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(sources), StandardCharsets.UTF_8);
        } catch (Exception exc) {
            throw new IllegalStateException("写入数据源配置失败: " + exc.getMessage(), exc);
        }
    }

    private Map<String, Object> resolve(String id) {
        String normalized = normalizeId(id);
        if (normalized.isBlank()) {
            return dataSources().stream()
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("尚未配置数据源。"));
        }
        return dataSources().stream()
                .filter(source -> normalized.equals(source.get("id")))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("数据源不存在: " + id));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> bootstrapSource() {
        if (!Files.exists(ontologyMappingPath)) {
            return Map.of();
        }
        try (var input = Files.newInputStream(ontologyMappingPath)) {
            Object loaded = new Yaml().load(input);
            if (!(loaded instanceof Map<?, ?> root)) {
                return Map.of();
            }
            Object mysqlValue = root.get("mysql");
            if (!(mysqlValue instanceof Map<?, ?> mysql)) {
                return Map.of();
            }
            String database = stringValue(mysql.get("database"));
            Map<String, Object> source = new LinkedHashMap<>();
            source.put("id", normalizeId(database.isBlank() ? "business_mock_mysql" : database + "_mysql"));
            source.put("displayName", database.isBlank() ? "MySQL 数据源" : database + " MySQL");
            source.put("type", "mysql");
            source.put("host", firstNonBlank(stringValue(mysql.get("host")), "localhost"));
            source.put("port", intValue(mysql.get("port"), 3306));
            source.put("database", database);
            source.put("user", firstNonBlank(stringValue(mysql.get("user")), "root"));
            source.put("password", stringValue(mysql.get("password")));
            source.put("jdbcUrl", "");
            source.put("description", "从 ontology_mapping.yaml 自动发现的当前合同知识源库。");
            source.put("workspaceId", WorkspaceService.ACTIVE_WORKSPACE_ID);
            source.put("status", "bootstrap");
            source.put("updatedAt", "");
            return source;
        } catch (Exception exc) {
            return Map.of();
        }
    }

    private Map<String, Object> publicSource(Map<String, Object> source) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", source.get("id"));
        row.put("displayName", source.getOrDefault("displayName", source.get("id")));
        row.put("type", source.getOrDefault("type", "mysql"));
        row.put("host", source.getOrDefault("host", ""));
        row.put("port", source.getOrDefault("port", 3306));
        row.put("database", source.getOrDefault("database", ""));
        row.put("user", source.getOrDefault("user", ""));
        row.put("jdbcUrlConfigured", !stringValue(source.get("jdbcUrl")).isBlank());
        row.put("passwordConfigured", !stringValue(source.get("password")).isBlank());
        row.put("description", source.getOrDefault("description", ""));
        row.put("workspaceId", source.getOrDefault("workspaceId", WorkspaceService.ACTIVE_WORKSPACE_ID));
        row.put("status", source.getOrDefault("status", "configured"));
        row.put("updatedAt", source.getOrDefault("updatedAt", ""));
        return row;
    }

    private Map<String, Object> stringMap(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return stringMap(map);
        }
        return new LinkedHashMap<>();
    }

    private List<Map<String, Object>> listOfMaps(Object value) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    result.add(stringMap(map));
                }
            }
        }
        return result;
    }

    private double roundRate(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private Object cleanValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Date || value instanceof Timestamp) {
            return value.toString();
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.stripTrailingZeros().toPlainString();
        }
        if (value instanceof byte[] bytes) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        return value;
    }

    private String inferSemanticType(String columnName, String dataType) {
        String name = columnName == null ? "" : columnName.toLowerCase(Locale.ROOT);
        String type = dataType == null ? "" : dataType.toLowerCase(Locale.ROOT);
        if (name.endsWith("_id") || "id".equals(name)) {
            return "identifier";
        }
        if (name.contains("date") || name.endsWith("_at") || type.contains("date") || type.contains("time")) {
            return "date";
        }
        if (name.contains("amount") || name.contains("price") || name.contains("qty") || name.contains("quantity")
                || type.contains("decimal") || type.contains("int")) {
            return "measure";
        }
        if (name.contains("status") || name.contains("type") || name.contains("result") || name.contains("level")) {
            return "enum";
        }
        return "attribute";
    }

    private String quoteIdentifier(String value) {
        if (value == null || !Pattern.matches("[A-Za-z0-9_]+", value)) {
            throw new IllegalArgumentException("非法表名: " + value);
        }
        return "`" + value.replace("`", "``") + "`";
    }

    private String normalizeId(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_\\-]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
    }

    private String normalizeType(String value) {
        return value == null || value.isBlank() ? "mysql" : value.trim().toLowerCase(Locale.ROOT);
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private int intValue(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(String.valueOf(value));
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private long elapsedMs(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    private record ColumnStats(long nullCount, long distinctCount) {
    }
}
