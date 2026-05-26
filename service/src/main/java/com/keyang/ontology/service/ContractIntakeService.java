package com.keyang.ontology.service;

import java.io.File;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.eclipse.rdf4j.model.Model;
import org.eclipse.rdf4j.model.Namespace;
import org.eclipse.rdf4j.model.Resource;
import org.eclipse.rdf4j.model.ValueFactory;
import org.eclipse.rdf4j.model.impl.LinkedHashModel;
import org.eclipse.rdf4j.model.impl.SimpleNamespace;
import org.eclipse.rdf4j.model.impl.SimpleValueFactory;
import org.eclipse.rdf4j.model.vocabulary.RDF;
import org.eclipse.rdf4j.model.vocabulary.RDFS;
import org.eclipse.rdf4j.model.vocabulary.OWL;
import org.eclipse.rdf4j.model.vocabulary.XSD;
import org.eclipse.rdf4j.query.QueryLanguage;
import org.eclipse.rdf4j.repository.Repository;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.rio.Rio;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

@Service
public class ContractIntakeService {
    private static final Pattern NUMBER_PATTERN = Pattern.compile("-?\\d+(?:\\.\\d+)?");
    private static final Pattern CHINESE_DATE = Pattern.compile("(\\d{4})年(\\d{1,2})月(\\d{1,2})日");
    private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");
    private static final String NAMESPACE = "http://www.semanticweb.org/business-mock/ontology#";
    private static final String PUBLISH_STATUS_PENDING = "PendingPublish";
    private static final String PUBLISH_STATUS_PUBLISHED = "Published";

    private record CandidateScore(double confidence, List<String> evidence) {
    }

    private final Repository repository;
    private final AuditLogService auditLogService;
    private final PlatformDataSourceService dataSourceService;
    private final LlmContractExtractionService llmExtractionService;
    private final ObjectMapper objectMapper;
    private final Path storageDir;
    private final Path uploadDir;
    private final Path extractionDir;
    private final Path catalogPath;
    private final Path schemaPath;
    private final Path businessContextPath;
    private final Path contractInstancesPath;
    private final Yaml yaml;
    private final Map<String, Thread> intelligenceThreads = new ConcurrentHashMap<>();

    public ContractIntakeService(
            Repository repository,
            AuditLogService auditLogService,
            PlatformDataSourceService dataSourceService,
            LlmContractExtractionService llmExtractionService,
            ObjectMapper objectMapper,
            @Value("${platform.contractStorageDir}") String storageDir,
            @Value("${platform.contractCatalogPath}") String catalogPath,
            @Value("${platform.contractExtractionSchemaPath}") String schemaPath,
            @Value("${semantic.contractInstancesPath}") String contractInstancesPath) {
        this.repository = repository;
        this.auditLogService = auditLogService;
        this.dataSourceService = dataSourceService;
        this.llmExtractionService = llmExtractionService;
        this.objectMapper = objectMapper;
        this.storageDir = Path.of(storageDir).toAbsolutePath().normalize();
        this.uploadDir = this.storageDir.resolve("uploads");
        this.extractionDir = this.storageDir.resolve("extractions");
        this.businessContextPath = this.storageDir.resolve("business_context.json");
        this.catalogPath = Path.of(catalogPath).toAbsolutePath().normalize();
        this.schemaPath = Path.of(schemaPath).toAbsolutePath().normalize();
        this.contractInstancesPath = Path.of(contractInstancesPath).toAbsolutePath().normalize();

        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setIndent(2);
        options.setWidth(120);
        this.yaml = new Yaml(options);
    }

    public Map<String, Object> schema() {
        return readYaml(schemaPath);
    }

    public synchronized Map<String, Object> updateSchema(Map<String, Object> payload) {
        writeYaml(schemaPath, payload);
        auditLogService.record("update_contract_extraction_schema", "ContractExtractionSchema", "default", payload);
        return schema();
    }

    public Map<String, Object> upload(MultipartFile file, String workspaceId, String dataSourceId, boolean runIntelligence) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("合同文件不能为空。");
        }
        try {
            Files.createDirectories(uploadDir);
            Files.createDirectories(extractionDir);

            String originalName = file.getOriginalFilename() == null ? "contract.pdf" : file.getOriginalFilename();
            String id = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").format(OffsetDateTime.now()) + "-" + safeToken(baseName(originalName));
            Path uploadPath = uploadDir.resolve(id + "-" + safeFileName(originalName));
            Files.write(uploadPath, file.getBytes());

            String text = extractText(uploadPath, originalName);
            List<Map<String, Object>> knownDocuments;
            synchronized (this) {
                knownDocuments = knownContractDocuments("");
            }
            Map<String, Object> extraction = buildExtraction(id, originalName, uploadPath, text, workspaceId, dataSourceId, runIntelligence, knownDocuments);
            synchronized (this) {
                writeExtraction(extraction);
                upsertCatalog(extraction);
                auditLogService.record("upload_contract", "ContractDocument", id, Map.of("fileName", originalName));
            }
            return extraction;
        } catch (Exception exc) {
            throw new IllegalStateException("合同上传识别失败: " + exc.getMessage(), exc);
        }
    }

    public synchronized List<Map<String, Object>> listExtractions() {
        ensureStorage();
        List<Map<String, Object>> rows = new ArrayList<>();
        try (var stream = Files.list(extractionDir)) {
            stream.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.reverseOrder())
                    .forEach(path -> rows.add(readJson(path)));
        } catch (Exception exc) {
            throw new IllegalStateException("读取合同抽取列表失败: " + exc.getMessage(), exc);
        }
        rows.forEach(this::normalizeContractKnowledge);
        rebuildRelationCandidates(rows);
        rows.forEach(this::validateAndReviewExtraction);
        return rows;
    }

    public synchronized Map<String, Object> extraction(String id) {
        Map<String, Object> extraction = readExtraction(id);
        normalizeContractKnowledge(extraction);
        refreshRelationCandidates(extraction);
        validateAndReviewExtraction(extraction);
        return extraction;
    }

    public synchronized Map<String, Object> updateExtraction(String id, Map<String, Object> payload) {
        Map<String, Object> extraction = readExtraction(id);
        if (payload.containsKey("extracted")) {
            extraction.put("extracted", payload.get("extracted"));
            normalizeContractKnowledge(extraction);
            rebuildLinks(extraction);
        }
        if (payload.containsKey("llmExtraction")) {
            extraction.put("llmExtraction", payload.get("llmExtraction"));
            normalizeContractKnowledge(extraction);
        }
        if (payload.containsKey("status")) {
            extraction.put("status", stringValue(payload.get("status")));
        }
        if (payload.containsKey("workspaceId")) {
            extraction.put("workspaceId", stringValue(payload.get("workspaceId")));
        }
        if (payload.containsKey("dataSourceId")) {
            extraction.put("dataSourceId", stringValue(payload.get("dataSourceId")));
        }
        rebuildLinks(extraction);
        refreshRelationCandidates(extraction);
        validateAndReviewExtraction(extraction);
        extraction.put("updatedAt", now());
        writeExtraction(extraction);
        upsertCatalog(extraction);
        auditLogService.record("update_contract_extraction", "ContractExtraction", id, payload);
        return extraction;
    }

    public Map<String, Object> refreshIntelligence(String id, Map<String, Object> payload) {
        Thread currentThread = Thread.currentThread();
        Thread existingThread = intelligenceThreads.putIfAbsent(id, currentThread);
        if (existingThread != null) {
            if (existingThread.isAlive()) {
                throw new IllegalStateException("该合同文件已有智能解析任务正在执行。");
            }
            intelligenceThreads.replace(id, existingThread, currentThread);
        }

        String fileName;
        String text;
        Map<String, Object> ruleDraft;
        List<Map<String, Object>> knownDocuments;
        int timeoutSeconds = Math.max(15, Math.min(120, intValue(payload.get("timeoutSeconds"), 60)));
        try {
            synchronized (this) {
                Map<String, Object> extraction = readExtraction(id);
                fileName = stringValue(extraction.get("fileName"));
                text = fullTextForExtraction(extraction);
                Map<String, Object> extracted = mapValue(extraction.get("extracted"));
                ruleDraft = new LinkedHashMap<>();
                ruleDraft.put("contract", mapValue(extracted.get("contract")));
                ruleDraft.put("document", mapValue(extracted.get("document")));
                ruleDraft.put("bundle", mapValue(extracted.get("bundle")));
                knownDocuments = knownContractDocuments(id);

                Map<String, Object> running = llmExtractionService.skipped("智能解析正在执行。");
                running.put("status", "Running");
                running.put("reviewWarnings", List.of());
                extraction.put("llmExtraction", running);
                extraction.put("updatedAt", now());
                writeExtraction(extraction);
                upsertCatalog(extraction);
            }

            Map<String, Object> llmExtraction = llmExtractionService.extract(fileName, text, ruleDraft, knownDocuments, timeoutSeconds);
            synchronized (this) {
                Map<String, Object> extraction = readExtraction(id);
                if (currentThread.isInterrupted()) {
                    llmExtraction = llmExtractionService.cancelled("智能解析已被用户终止。");
                }
                extraction.put("llmExtraction", llmExtraction);
                normalizeContractKnowledge(extraction);
                rebuildLinks(extraction);
                refreshRelationCandidates(extraction);
                validateAndReviewExtraction(extraction);
                extraction.put("updatedAt", now());
                writeExtraction(extraction);
                upsertCatalog(extraction);
                if ("Confirmed".equalsIgnoreCase(stringValue(extraction.get("status")))) {
                    markPendingPublish(extraction, "智能解析已更新，需重新发布。");
                    Map<String, Object> preparation = prepareConfirmedForPublish();
                    extraction.put("publishPreparation", preparation);
                    writeExtraction(extraction);
                    upsertCatalog(extraction);
                }
                auditLogService.record("refresh_contract_intelligence", "ContractExtraction", id, Map.of(
                        "llmStatus", llmExtraction.getOrDefault("status", ""),
                        "provider", llmExtraction.getOrDefault("provider", "")));
                return extraction;
            }
        } finally {
            intelligenceThreads.remove(id, currentThread);
        }
    }

    public Map<String, Object> cancelIntelligence(String id) {
        Thread runningThread = intelligenceThreads.remove(id);
        boolean cancelled = runningThread != null && runningThread.isAlive();
        if (cancelled) {
            runningThread.interrupt();
        }
        synchronized (this) {
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("id", id);
            response.put("cancelled", cancelled);
            Path extractionPath = extractionDir.resolve(safeRecordId(id) + ".json");
            if (Files.isRegularFile(extractionPath)) {
                Map<String, Object> extraction = readJson(extractionPath);
                extraction.put("llmExtraction", llmExtractionService.cancelled(cancelled
                        ? "智能解析已终止。"
                        : "当前没有正在执行的智能解析。"));
                normalizeContractKnowledge(extraction);
                validateAndReviewExtraction(extraction);
                extraction.put("updatedAt", now());
                writeExtraction(extraction);
                upsertCatalog(extraction);
            }
            auditLogService.record("cancel_contract_intelligence", "ContractExtraction", id, response);
            return response;
        }
    }

    public synchronized Map<String, Object> deleteExtraction(String id) {
        Map<String, Object> extraction = readExtraction(id);
        String status = stringValue(extraction.get("status"));
        String filePath = stringValue(extraction.get("filePath"));
        Path extractionPath = extractionDir.resolve(safeRecordId(id) + ".json");
        boolean deletedExtraction = deleteIfManaged(extractionPath, extractionDir);
        boolean deletedUpload = filePath.isBlank() ? false : deleteIfManaged(Path.of(filePath), uploadDir);
        removeCatalog(id);
        refreshStoredExtractions();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("id", id);
        response.put("deleted", deletedExtraction);
        response.put("deletedUpload", deletedUpload);
        if ("Confirmed".equalsIgnoreCase(status)) {
            response.put("publishPreparation", prepareConfirmedForPublish());
        }
        auditLogService.record("delete_contract_extraction", "ContractExtraction", id, response);
        return response;
    }

    public synchronized Map<String, Object> confirm(String id, Map<String, Object> payload) {
        Map<String, Object> extraction = updateExtraction(id, payload == null ? Map.of() : payload);
        extraction.put("status", "Confirmed");
        extraction.put("confirmedAt", now());
        markPendingPublish(extraction, "合同事实已确认，等待发布中心发布。");
        writeExtraction(extraction);
        upsertCatalog(extraction);
        Map<String, Object> preparation = prepareConfirmedForPublish();
        extraction.put("publishPreparation", preparation);
        writeExtraction(extraction);
        auditLogService.record("confirm_contract_extraction", "ContractExtraction", id, preparation);
        return extraction;
    }

    public synchronized Map<String, Object> resolveReviewItem(String id, Map<String, Object> payload) {
        Map<String, Object> extraction = readExtraction(id);
        Map<String, Object> extracted = mapValue(extraction.get("extracted"));
        List<Map<String, Object>> resolutions = listOfMaps(extracted.get("reviewResolutions"));
        String reviewKey = firstNonBlank(
                stringValue(payload.get("reviewKey")),
                reviewKey(payload.get("code"), payload.get("message"), payload.get("evidence")));
        if (reviewKey.isBlank()) {
            throw new IllegalArgumentException("复核项标识不能为空。");
        }
        resolutions.removeIf(row -> reviewKey.equals(stringValue(row.get("reviewKey"))));
        Map<String, Object> resolution = new LinkedHashMap<>();
        resolution.put("reviewKey", reviewKey);
        resolution.put("code", payload.getOrDefault("code", ""));
        resolution.put("message", payload.getOrDefault("message", ""));
        resolution.put("evidence", evidenceText(payload.get("evidence")));
        resolution.put("status", "Resolved");
        resolution.put("resolvedBy", firstNonBlank(stringValue(payload.get("resolvedBy")), "local-admin"));
        resolution.put("resolvedAt", now());
        if (payload.containsKey("note")) {
            resolution.put("note", payload.get("note"));
        }
        resolutions.add(resolution);
        extracted.put("reviewResolutions", resolutions);
        extraction.put("extracted", extracted);
        validateAndReviewExtraction(extraction);
        extraction.put("updatedAt", now());
        writeExtraction(extraction);
        upsertCatalog(extraction);
        auditLogService.record("resolve_contract_review_item", "ContractExtraction", id, resolution);
        return extraction;
    }

    public synchronized Map<String, Object> reopenReviewItem(String id, Map<String, Object> payload) {
        Map<String, Object> extraction = readExtraction(id);
        Map<String, Object> extracted = mapValue(extraction.get("extracted"));
        List<Map<String, Object>> resolutions = listOfMaps(extracted.get("reviewResolutions"));
        String reviewKey = firstNonBlank(
                stringValue(payload.get("reviewKey")),
                reviewKey(payload.get("code"), payload.get("message"), payload.get("evidence")));
        if (reviewKey.isBlank()) {
            throw new IllegalArgumentException("复核项标识不能为空。");
        }
        boolean removed = resolutions.removeIf(row -> reviewKey.equals(stringValue(row.get("reviewKey"))));
        extracted.put("reviewResolutions", resolutions);
        extraction.put("extracted", extracted);
        validateAndReviewExtraction(extraction);
        extraction.put("updatedAt", now());
        writeExtraction(extraction);
        upsertCatalog(extraction);
        auditLogService.record("reopen_contract_review_item", "ContractExtraction", id, Map.of(
                "reviewKey", reviewKey,
                "removed", removed));
        return extraction;
    }

    public synchronized Map<String, Object> confirmRelation(String relationId, Map<String, Object> payload) {
        return updateRelationStatus(relationId, "Confirmed", payload == null ? Map.of() : payload);
    }

    public synchronized Map<String, Object> rejectRelation(String relationId, Map<String, Object> payload) {
        return updateRelationStatus(relationId, "Rejected", payload == null ? Map.of() : payload);
    }

    public synchronized Map<String, Object> syncConfirmed() {
        Map<String, Object> response = prepareConfirmedForPublish();
        response.put("compatibilityEndpoint", "/api/contracts/sync");
        response.put("message", "合同事实快照已准备完成，将在发布中心发布后进入正式运行图谱。");
        return response;
    }

    public synchronized Map<String, Object> prepareConfirmedForPublish() {
        return writeConfirmedContractInstancesForMode(contractInstancesPath, "draft_prepare", "");
    }

    public synchronized Map<String, Object> publishPreview() {
        List<Map<String, Object>> rows = listExtractions();
        List<Map<String, Object>> confirmed = rows.stream()
                .filter(row -> "Confirmed".equalsIgnoreCase(stringValue(row.get("status"))))
                .toList();
        Map<String, Object> documentTypes = new LinkedHashMap<>();
        Map<String, Object> publishStatuses = new LinkedHashMap<>();
        List<String> bundleIds = new ArrayList<>();
        int pending = 0;
        int published = 0;
        int draft = 0;
        int reviewWarnings = 0;
        int confirmedRelations = 0;
        int lineItems = 0;
        int paymentMilestones = 0;
        int deliveryMilestones = 0;
        int serviceLevels = 0;
        List<Map<String, Object>> previewRows = new ArrayList<>();

        for (Map<String, Object> row : rows) {
            Map<String, Object> extracted = mapValue(row.get("extracted"));
            Map<String, Object> bundle = mapValue(extracted.get("bundle"));
            Map<String, Object> document = mapValue(extracted.get("document"));
            String status = stringValue(row.get("status"));
            String publishStatus = stringValue(row.get("publishStatus"));
            incrementCount(documentTypes, firstNonBlank(stringValue(document.get("documentType")), "Unknown"));
            incrementCount(publishStatuses, publishStatus.isBlank() ? "Unpublished" : publishStatus);
            String bundleId = stringValue(bundle.get("bundleId"));
            if (!bundleId.isBlank() && !bundleIds.contains(bundleId)) {
                bundleIds.add(bundleId);
            }
            if ("Confirmed".equalsIgnoreCase(status)) {
                if (PUBLISH_STATUS_PENDING.equalsIgnoreCase(publishStatus)) {
                    pending++;
                } else if (PUBLISH_STATUS_PUBLISHED.equalsIgnoreCase(publishStatus)) {
                    published++;
                }
                reviewWarnings += listOfMaps(extracted.get("reviewWarnings")).size();
                confirmedRelations += confirmedRelations(row).size();
                lineItems += listOfMaps(extracted.get("lines")).size();
                paymentMilestones += listOfMaps(extracted.get("paymentMilestones")).size();
                deliveryMilestones += listOfMaps(extracted.get("deliveryMilestones")).size();
                serviceLevels += listOfMaps(extracted.get("serviceLevelCommitments")).size();
                if (previewRows.size() < 12) {
                    previewRows.add(contractPublishPreviewRow(row));
                }
            } else {
                draft++;
            }
        }

        Model model = contractModel(confirmed);
        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("status", pending > 0 ? "PendingPublish" : confirmed.isEmpty() ? "Empty" : "Ready");
        preview.put("mode", "contract_fact_snapshot");
        preview.put("includedContracts", confirmed.size());
        preview.put("pendingPublishContracts", pending);
        preview.put("alreadyPublishedContracts", published);
        preview.put("draftContracts", draft);
        preview.put("bundleCount", bundleIds.size());
        preview.put("documentTypes", documentTypes);
        preview.put("publishStatuses", publishStatuses);
        preview.put("confirmedRelations", confirmedRelations);
        preview.put("lineItems", lineItems);
        preview.put("paymentMilestones", paymentMilestones);
        preview.put("deliveryMilestones", deliveryMilestones);
        preview.put("serviceLevelCommitments", serviceLevels);
        preview.put("reviewWarnings", reviewWarnings);
        preview.put("estimatedTriples", model.size());
        preview.put("artifact", "contract-instances.ttl");
        preview.put("updateStrategy", "随发布 run 导出合同事实快照，正式图谱只加载当前 run 的合同 RDF。");
        preview.put("rows", previewRows);
        return preview;
    }

    public synchronized Map<String, Object> writeConfirmedContractInstances(Path targetPath) {
        return writeConfirmedContractInstancesForMode(targetPath, "publish", "");
    }

    public synchronized Map<String, Object> writeConfirmedContractInstances(Path targetPath, String publishRunId) {
        return writeConfirmedContractInstancesForMode(targetPath, "publish", publishRunId);
    }

    private Map<String, Object> writeConfirmedContractInstancesForMode(Path targetPath, String mode, String publishRunId) {
        refreshStoredExtractions();
        List<Map<String, Object>> confirmed = listExtractions().stream()
                .filter(row -> "Confirmed".equalsIgnoreCase(stringValue(row.get("status"))))
                .toList();
        Model model = contractModel(confirmed);
        Path normalizedTargetPath = targetPath.toAbsolutePath().normalize();
        writeModel(model, normalizedTargetPath);
        if ("publish".equals(mode) && !stringValue(publishRunId).isBlank()) {
            markConfirmedPublished(confirmed, publishRunId, normalizedTargetPath);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("mode", mode);
        response.put("status", "ReadyForPublish");
        response.put("confirmedContracts", confirmed.size());
        response.put("contractTriples", model.size());
        response.put("contractInstancesPath", normalizedTargetPath.toString());
        response.put("publishEffect", "正式运行图谱将在发布中心发布后更新。");
        return response;
    }

    public synchronized Map<String, Object> businessContext() {
        return readBusinessContext();
    }

    public synchronized Map<String, Object> upsertBusinessCustomer(Map<String, Object> payload) {
        Map<String, Object> context = readBusinessContext();
        List<Map<String, Object>> customers = listOfMaps(context.get("customers"));
        String name = firstNonBlank(stringValue(payload.get("name")), stringValue(payload.get("displayName")));
        if (name.isBlank()) {
            throw new IllegalArgumentException("客户名称不能为空。");
        }
        String id = firstNonBlank(stringValue(payload.get("id")), "customer:" + safeToken(name));
        Map<String, Object> row = existingOrNew(customers, id);
        row.put("id", id);
        row.put("name", name);
        copyOptional(payload, row, "code", "owner", "description");
        row.put("status", firstNonBlank(stringValue(payload.get("status")), stringValue(row.get("status")), "Active"));
        touchBusinessRow(row);
        upsertById(customers, row);
        context.put("customers", customers);
        saveBusinessContext(context);
        syncExtractionsForBusinessContext(context);
        auditLogService.record("upsert_business_customer", "BusinessCustomer", id, row);
        return row;
    }

    public synchronized Map<String, Object> upsertBusinessProject(Map<String, Object> payload) {
        Map<String, Object> context = readBusinessContext();
        List<Map<String, Object>> customers = listOfMaps(context.get("customers"));
        List<Map<String, Object>> projects = listOfMaps(context.get("projects"));
        String name = firstNonBlank(stringValue(payload.get("name")), stringValue(payload.get("displayName")));
        if (name.isBlank()) {
            throw new IllegalArgumentException("项目名称不能为空。");
        }
        String customerId = stringValue(payload.get("customerId"));
        Map<String, Object> customer = findById(customers, customerId);
        if (customer == null) {
            String customerName = stringValue(payload.get("customerName"));
            if (customerName.isBlank()) {
                throw new IllegalArgumentException("请先选择有效客户。");
            }
            customerId = firstNonBlank(customerId, "customer:" + safeToken(customerName));
            customer = existingOrNew(customers, customerId);
            customer.put("id", customerId);
            customer.put("name", customerName);
            customer.put("status", firstNonBlank(stringValue(customer.get("status")), "Active"));
            touchBusinessRow(customer);
            upsertById(customers, customer);
            context.put("customers", customers);
        }
        String customerName = stringValue(customer.get("name"));
        String id = firstNonBlank(stringValue(payload.get("id")), "project:" + safeToken(customerName + "_" + name));
        Map<String, Object> row = existingOrNew(projects, id);
        row.put("id", id);
        row.put("customerId", customerId);
        row.put("name", name);
        copyOptional(payload, row, "code", "owner", "description");
        row.put("status", firstNonBlank(stringValue(payload.get("status")), stringValue(row.get("status")), "Active"));
        touchBusinessRow(row);
        upsertById(projects, row);
        List<Map<String, Object>> bundles = listOfMaps(context.get("bundles"));
        for (Map<String, Object> bundle : bundles) {
            if (id.equals(stringValue(bundle.get("projectId")))) {
                bundle.put("customerId", customerId);
                touchBusinessRow(bundle);
            }
        }
        context.put("projects", projects);
        context.put("bundles", bundles);
        saveBusinessContext(context);
        syncExtractionsForBusinessContext(context);
        auditLogService.record("upsert_business_project", "BusinessProject", id, row);
        return row;
    }

    public synchronized Map<String, Object> upsertBusinessBundle(Map<String, Object> payload) {
        Map<String, Object> context = readBusinessContext();
        List<Map<String, Object>> projects = listOfMaps(context.get("projects"));
        List<Map<String, Object>> bundles = listOfMaps(context.get("bundles"));
        String name = firstNonBlank(stringValue(payload.get("name")), stringValue(payload.get("bundleName")));
        if (name.isBlank()) {
            throw new IllegalArgumentException("合同组名称不能为空。");
        }
        String projectId = stringValue(payload.get("projectId"));
        Map<String, Object> project = findById(projects, projectId);
        if (project == null) {
            String projectName = stringValue(payload.get("projectName"));
            String customerIdFromPayload = stringValue(payload.get("customerId"));
            String customerName = stringValue(payload.get("customerName"));
            if (projectName.isBlank() || customerName.isBlank()) {
                throw new IllegalArgumentException("请先选择有效项目。");
            }
            List<Map<String, Object>> customers = listOfMaps(context.get("customers"));
            Map<String, Object> customer = findById(customers, customerIdFromPayload);
            if (customer == null) {
                String nextCustomerId = firstNonBlank(customerIdFromPayload, "customer:" + safeToken(customerName));
                customer = existingOrNew(customers, nextCustomerId);
                customer.put("id", nextCustomerId);
                customer.put("name", customerName);
                customer.put("status", firstNonBlank(stringValue(customer.get("status")), "Active"));
                touchBusinessRow(customer);
                upsertById(customers, customer);
                context.put("customers", customers);
                customerIdFromPayload = nextCustomerId;
            }
            projectId = firstNonBlank(projectId, "project:" + safeToken(customerName + "_" + projectName));
            project = existingOrNew(projects, projectId);
            project.put("id", projectId);
            project.put("customerId", customerIdFromPayload);
            project.put("name", projectName);
            project.put("status", firstNonBlank(stringValue(project.get("status")), "Active"));
            touchBusinessRow(project);
            upsertById(projects, project);
            context.put("projects", projects);
        }
        String primaryContractNo = stringValue(payload.get("primaryContractNo"));
        String customerId = stringValue(project.get("customerId"));
        String id = firstNonBlank(
                stringValue(payload.get("id")),
                primaryContractNo.isBlank()
                        ? "bundle:" + safeToken(projectId + "_" + name)
                        : "CB_" + safeToken(primaryContractNo));
        Map<String, Object> row = existingOrNew(bundles, id);
        row.put("id", id);
        row.put("customerId", customerId);
        row.put("projectId", projectId);
        row.put("name", name);
        row.put("primaryContractNo", primaryContractNo);
        row.put("supplierName", stringValue(payload.get("supplierName")));
        copyOptional(payload, row, "code", "owner", "description");
        row.put("status", firstNonBlank(stringValue(payload.get("status")), stringValue(row.get("status")), "Active"));
        touchBusinessRow(row);
        upsertById(bundles, row);
        context.put("bundles", bundles);
        saveBusinessContext(context);
        syncExtractionsForBusinessContext(context);
        auditLogService.record("upsert_business_bundle", "ContractBundle", id, row);
        return row;
    }

    public synchronized Map<String, Object> deleteBusinessCustomer(String customerId) {
        Map<String, Object> context = readBusinessContext();
        List<Map<String, Object>> customers = listOfMaps(context.get("customers"));
        List<Map<String, Object>> projects = listOfMaps(context.get("projects"));
        List<Map<String, Object>> bundles = listOfMaps(context.get("bundles"));
        String id = stringValue(customerId);
        Map<String, Object> customer = findById(customers, id);
        if (customer == null) {
            throw new IllegalArgumentException("客户不存在: " + id);
        }
        if (projects.stream().anyMatch(project -> id.equals(stringValue(project.get("customerId"))))) {
            throw new IllegalArgumentException("客户下仍有项目，请先移动或删除项目。");
        }
        if (bundles.stream().anyMatch(bundle -> id.equals(stringValue(bundle.get("customerId"))))) {
            throw new IllegalArgumentException("客户下仍有合同档案，请先移动或删除合同档案。");
        }
        String customerName = stringValue(customer.get("name"));
        if (rawExtractions().stream().anyMatch(extraction -> sameNonBlankBusinessName(customerName, customerNameOfExtraction(extraction)))) {
            throw new IllegalArgumentException("客户仍有关联合同文件，请先在合同档案中调整或删除文件。");
        }
        customers.removeIf(row -> id.equals(stringValue(row.get("id"))));
        context.put("customers", customers);
        saveBusinessContext(context);
        Map<String, Object> response = Map.of("deleted", true, "type", "customer", "id", id);
        auditLogService.record("delete_business_customer", "BusinessCustomer", id, response);
        return response;
    }

    public synchronized Map<String, Object> deleteBusinessProject(String projectId) {
        Map<String, Object> context = readBusinessContext();
        List<Map<String, Object>> projects = listOfMaps(context.get("projects"));
        List<Map<String, Object>> bundles = listOfMaps(context.get("bundles"));
        String id = stringValue(projectId);
        Map<String, Object> project = findById(projects, id);
        if (project == null) {
            throw new IllegalArgumentException("项目不存在: " + id);
        }
        if (bundles.stream().anyMatch(bundle -> id.equals(stringValue(bundle.get("projectId"))))) {
            throw new IllegalArgumentException("项目下仍有合同档案，请先移动或删除合同档案。");
        }
        String projectName = stringValue(project.get("name"));
        if (rawExtractions().stream().anyMatch(extraction -> sameNonBlankBusinessName(projectName, projectNameOfExtraction(extraction)))) {
            throw new IllegalArgumentException("项目仍有关联合同文件，请先在合同档案中调整或删除文件。");
        }
        projects.removeIf(row -> id.equals(stringValue(row.get("id"))));
        context.put("projects", projects);
        saveBusinessContext(context);
        Map<String, Object> response = Map.of("deleted", true, "type", "project", "id", id);
        auditLogService.record("delete_business_project", "BusinessProject", id, response);
        return response;
    }

    public synchronized Map<String, Object> deleteBusinessBundle(String bundleId) {
        Map<String, Object> context = readBusinessContext();
        List<Map<String, Object>> bundles = listOfMaps(context.get("bundles"));
        String id = stringValue(bundleId);
        Map<String, Object> bundle = findById(bundles, id);
        if (bundle == null) {
            throw new IllegalArgumentException("合同档案不存在: " + id);
        }
        if (rawExtractions().stream().anyMatch(extraction -> bundleMatchesExtraction(bundle, extraction))) {
            throw new IllegalArgumentException("合同档案下仍有合同文件，请先移动或删除文件。");
        }
        bundles.removeIf(row -> id.equals(stringValue(row.get("id"))));
        context.put("bundles", bundles);
        saveBusinessContext(context);
        Map<String, Object> response = Map.of("deleted", true, "type", "bundle", "id", id);
        auditLogService.record("delete_business_bundle", "ContractBundle", id, response);
        return response;
    }

    private Map<String, Object> buildExtraction(String id, String originalName, Path uploadPath, String text, String workspaceId, String dataSourceId, boolean runIntelligence, List<Map<String, Object>> knownDocuments) {
        Map<String, Object> schema = schema();
        Map<String, Object> contract = extractContractFields(schema, text, originalName);
        Map<String, Object> ruleDraft = new LinkedHashMap<>();
        ruleDraft.put("contract", contract);
        ruleDraft.put("knownDocuments", knownDocuments);
        Map<String, Object> llmExtraction = runIntelligence
                ? llmExtractionService.extract(originalName, text, ruleDraft, knownDocuments)
                : llmExtractionService.skipped("上传已生成规则抽取草稿；需要时可手动点击智能重析。");
        applyLlmExtractionToContract(contract, llmExtraction);
        repairContractIdentity(contract, originalName, text);
        String contractId = firstNonBlank(stringValue(contract.get("contractId")), safeToken(baseName(originalName)).toUpperCase(Locale.ROOT));
        contract.put("contractId", contractId);
        contract.putIfAbsent("currency", "CNY");
        contract.put("sourceDocument", originalName);
        applyDocumentSpecificTerms(contract, detectDocumentType(originalName, text, contract), text);

        List<Map<String, Object>> lines = extractLineItems(schema, text, contractId);
        List<Map<String, Object>> payments = extractPaymentMilestones(schema, text, contract, contractId);
        List<Map<String, Object>> deliveryMilestones = extractDeliveryMilestones(contract, contractId);
        List<Map<String, Object>> serviceCommitments = extractServiceCommitments(schema, text, contractId);
        lines = mergeLlmLineItems(lines, llmExtraction, contractId);
        payments = mergeLlmPaymentMilestones(payments, llmExtraction, contractId);
        Map<String, Object> document = buildContractDocument(id, originalName, text, contract);
        applyLlmExtractionToDocument(document, contract, llmExtraction);
        Map<String, Object> bundle = buildContractBundle(document, contract);
        document.put("bundleId", bundle.get("bundleId"));
        contract.put("documentId", document.get("documentId"));
        contract.put("bundleId", bundle.get("bundleId"));

        Map<String, Object> extracted = new LinkedHashMap<>();
        extracted.put("bundle", bundle);
        extracted.put("document", document);
        extracted.put("contract", contract);
        extracted.put("lines", lines);
        extracted.put("paymentMilestones", payments);
        extracted.put("deliveryMilestones", deliveryMilestones);
        extracted.put("serviceLevelCommitments", serviceCommitments);
        mergeLlmDynamicFacts(extracted, llmExtraction);

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("workspaceId", firstNonBlank(workspaceId, WorkspaceService.ACTIVE_WORKSPACE_ID));
        row.put("dataSourceId", stringValue(dataSourceId));
        row.put("status", "Draft");
        row.put("fileName", originalName);
        row.put("filePath", uploadPath.toString());
        row.put("uploadedAt", now());
        row.put("updatedAt", now());
        row.put("schemaVersion", schema.getOrDefault("version", "unknown"));
        row.put("textPreview", preview(text));
        row.put("textLength", text.length());
        row.put("extracted", extracted);
        row.put("llmExtraction", llmExtraction);
        rebuildLinks(row);
        refreshRelationCandidates(row);
        validateAndReviewExtraction(row);
        return row;
    }

    private void applyLlmExtractionToContract(Map<String, Object> contract, Map<String, Object> llmExtraction) {
        if (!llmSucceeded(llmExtraction)) {
            return;
        }
        Map<String, Object> document = mapValue(llmExtraction.get("document"));
        double documentConfidence = doubleValue(document.get("confidence"));
        if (documentConfidence >= 0.6) {
            putIfFound(contract, "contractId", document.get("contractNo"));
            putIfFound(contract, "originalContractNo", document.get("relatedContractNo"));
            putIfFound(contract, "contractName", document.get("documentName"));
        }
        for (Map<String, Object> field : listOfMaps(llmExtraction.get("coreFields"))) {
            double confidence = doubleValue(field.get("confidence"));
            if (confidence > 0 && confidence < 0.65) {
                continue;
            }
            String key = contractFieldKey(stringValue(field.get("field")));
            if (key.isBlank()) {
                continue;
            }
            Object value = firstPresent(field.get("normalizedValue"), field.get("value"));
            putIfFound(contract, key, value);
        }
    }

    private void applyLlmExtractionToDocument(Map<String, Object> document, Map<String, Object> contract, Map<String, Object> llmExtraction) {
        if (!llmSucceeded(llmExtraction)) {
            return;
        }
        Map<String, Object> understood = mapValue(llmExtraction.get("document"));
        double confidence = doubleValue(understood.get("confidence"));
        if (confidence >= 0.6) {
            String documentType = stringValue(understood.get("documentType"));
            if (isSupportedDocumentType(documentType)) {
                document.put("documentType", documentType);
            }
            putIfFound(document, "documentName", understood.get("documentName"));
            putIfFound(document, "contractNo", firstPresent(understood.get("contractNo"), contract.get("contractId")));
            putIfFound(document, "originalContractNo", firstPresent(understood.get("relatedContractNo"), contract.get("originalContractNo")));
            String primaryNo = "MainContract".equals(stringValue(document.get("documentType")))
                    ? stringValue(document.get("contractNo"))
                    : firstNonBlank(stringValue(document.get("originalContractNo")), stringValue(document.get("contractNo")));
            putIfFound(document, "primaryContractNo", primaryNo);
            putIfFound(document, "summary", understood.get("summary"));
            putIfFound(document, "businessIntent", understood.get("businessIntent"));
            putIfFound(document, "relationType", understood.get("relationType"));
            document.put("llmConfidence", confidence);
        }
    }

    private List<Map<String, Object>> mergeLlmLineItems(List<Map<String, Object>> existing, Map<String, Object> llmExtraction, String contractId) {
        if (!existing.isEmpty() || !llmSucceeded(llmExtraction)) {
            return existing;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        int index = 1;
        for (Map<String, Object> item : listOfMaps(llmExtraction.get("lineItems"))) {
            String moduleName = firstNonBlank(
                    stringValue(item.get("moduleName")),
                    stringValue(item.get("title")),
                    stringValue(item.get("name")));
            if (moduleName.isBlank()) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("lineId", "CL_" + safeToken(contractId) + "_LLM_" + String.format("%03d", index++));
            row.put("phase", item.getOrDefault("phase", ""));
            row.put("lineCategory", "LLM抽取");
            row.put("moduleName", moduleName);
            row.put("quantity", item.getOrDefault("quantity", ""));
            row.put("amountTaxIncluded", item.getOrDefault("amountTaxIncluded", ""));
            row.put("taxRate", item.getOrDefault("taxRate", ""));
            row.put("remark", firstNonBlank(stringValue(item.get("description")), stringValue(item.get("evidence"))));
            row.put("confidence", item.getOrDefault("confidence", ""));
            row.put("evidence", item.getOrDefault("evidence", ""));
            row.put("contractObjectKey", "ProcurementContract:" + contractId);
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> mergeLlmPaymentMilestones(List<Map<String, Object>> existing, Map<String, Object> llmExtraction, String contractId) {
        if (!existing.isEmpty() || !llmSucceeded(llmExtraction)) {
            return existing;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        int index = 1;
        for (Map<String, Object> item : listOfMaps(llmExtraction.get("paymentMilestones"))) {
            String trigger = stringValue(item.get("triggerCondition"));
            if (trigger.isBlank()) {
                continue;
            }
            int sequence = intValue(item.get("sequence"), index);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("milestoneId", "PM_" + safeToken(contractId) + "_LLM_" + String.format("%03d", index++));
            row.put("phase", item.getOrDefault("phase", ""));
            row.put("sequence", sequence);
            row.put("triggerCondition", trigger);
            row.put("percentage", item.getOrDefault("percentage", ""));
            row.put("amountTaxIncluded", item.getOrDefault("amountTaxIncluded", ""));
            row.put("paymentMethod", item.getOrDefault("paymentMethod", ""));
            row.put("confidence", item.getOrDefault("confidence", ""));
            row.put("evidence", item.getOrDefault("evidence", ""));
            row.put("contractObjectKey", "ProcurementContract:" + contractId);
            rows.add(row);
        }
        return rows;
    }

    private void mergeLlmDynamicFacts(Map<String, Object> extracted, Map<String, Object> llmExtraction) {
        if (llmExtraction.isEmpty()) {
            return;
        }
        extracted.put("smartCoreFields", listOfMaps(llmExtraction.get("coreFields")));
        extracted.put("changeEvents", listOfMaps(llmExtraction.get("changeEvents")));
        extracted.put("clauseFacts", listOfMaps(llmExtraction.get("clauseFacts")));
        extracted.put("risks", listOfMaps(llmExtraction.get("risks")));
        extracted.put("reviewWarnings", listOfMaps(llmExtraction.get("reviewWarnings")));
    }

    private String contractFieldKey(String raw) {
        String key = normalizeName(raw);
        return switch (key) {
            case "contractid", "contractno", "contractnumber", "合同编号", "协议编号" -> "contractId";
            case "originalcontractno", "relatedcontractno", "primarycontractno", "主合同编号", "原合同编号", "关联原合同" -> "originalContractNo";
            case "contractname", "documentname", "合同名称", "文件名称" -> "contractName";
            case "projectname", "项目名称" -> "projectName";
            case "buyername", "customername", "甲方", "采购方" -> "buyerName";
            case "suppliername", "sellername", "乙方", "供应商" -> "supplierName";
            case "signingdate", "签署日期", "签订日期" -> "signingDate";
            case "totaltaxincludedamount", "amounttaxincluded", "totalamount", "含税总额", "变更后含税总价" -> "totalTaxIncludedAmount";
            case "totaluntaxedamount", "amountuntaxed", "未税总额" -> "totalUntaxedAmount";
            case "taxrate", "税率" -> "taxRate";
            case "promiseddeliverydate", "deliverydate", "duedate", "约定交付日期", "调整后交付日期" -> "promisedDeliveryDate";
            case "warrantymonths", "warrantyperiodmonths", "质保月数", "质保期" -> "warrantyMonths";
            case "supplierbankaccount", "bankaccount", "收款账号" -> "supplierBankAccount";
            case "supplierbankname", "bankname", "开户行" -> "supplierBankName";
            default -> "";
        };
    }

    private boolean llmSucceeded(Map<String, Object> llmExtraction) {
        return "Succeeded".equalsIgnoreCase(stringValue(llmExtraction.get("status")));
    }

    private boolean isSupportedDocumentType(String documentType) {
        return switch (documentType) {
            case "MainContract", "SupplementalAgreement", "ChangeAgreement", "TechnicalAgreement", "AcceptanceDocument", "ServiceAgreement" -> true;
            default -> false;
        };
    }

    private Object firstPresent(Object... values) {
        for (Object value : values) {
            if (!isBlank(value)) {
                return value;
            }
        }
        return "";
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> extractContractFields(Map<String, Object> schema, String text, String originalName) {
        Map<String, Object> values = new LinkedHashMap<>();
        Map<String, Object> evidence = new LinkedHashMap<>();
        for (Map<String, Object> field : listOfMaps(schema.get("fields"))) {
            String name = stringValue(field.get("name"));
            String type = stringValue(field.getOrDefault("type", "string"));
            String source = scopedText(text, stringValue(field.get("scopeAfter")));
            Object value = extractFirstValue(field, source, type);
            if (isBlank(value) && field.containsKey("defaultValue")) {
                value = field.get("defaultValue");
            }
            if (!isBlank(value)) {
                values.put(name, value);
                evidence.put(name, Map.of(
                        "label", field.getOrDefault("label", name),
                        "source", snippetAround(source, String.valueOf(value))));
            }
        }
        values.put("fileName", originalName);
        values.put("evidence", evidence);
        return values;
    }

    private Object extractFirstValue(Map<String, Object> field, String text, String type) {
        int occurrence = intValue(field.get("occurrence"), 1);
        for (String regex : stringList(field.get("patterns"))) {
            Matcher matcher = Pattern.compile(regex, Pattern.MULTILINE | Pattern.DOTALL).matcher(text);
            int seen = 0;
            while (matcher.find()) {
                seen += 1;
                if (seen != occurrence) {
                    continue;
                }
                String raw = namedOrFirstGroup(matcher, "value");
                if (!raw.isBlank()) {
                    Object normalized = normalizeValue(raw, type);
                    int multiplier = intValue(field.get("multiplier"), 1);
                    if (multiplier != 1 && normalized instanceof Integer number) {
                        return number * multiplier;
                    }
                    return normalized;
                }
            }
        }
        return null;
    }

    private List<Map<String, Object>> extractLineItems(Map<String, Object> schema, String text, String contractId) {
        Map<String, Object> lineSpec = mapValue(schema.get("lineItems"));
        String rowPattern = stringValue(lineSpec.get("rowPattern"));
        if (rowPattern.isBlank()) {
            return List.of();
        }
        Pattern rowRegex = Pattern.compile(rowPattern);
        List<Map<String, Object>> lines = new ArrayList<>();
        String pendingModule = "";
        String[] rawLines = text.split("\\R");
        for (int i = 0; i < rawLines.length; i++) {
            String line = cleanLine(rawLines[i]);
            if (line.isBlank()) {
                continue;
            }
            Matcher matcher = rowRegex.matcher(line);
            if (!matcher.find()) {
                if (!containsMoney(line) && looksLikeContinuation(line)) {
                    pendingModule = joinWords(pendingModule, line);
                }
                continue;
            }

            String module = firstNonBlank(group(matcher, "module"), pendingModule);
            if (i + 1 < rawLines.length) {
                String next = cleanLine(rawLines[i + 1]);
                if (!containsMoney(next) && looksLikeContinuation(next) && (next.startsWith("(") || next.startsWith("（"))) {
                    module = joinWords(module, next);
                    i += 1;
                }
            }
            if (module.isBlank()) {
                module = "合同明细" + (lines.size() + 1);
            }
            String lineId = "CL_" + safeToken(contractId) + "_" + String.format("%03d", lines.size() + 1);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("lineId", lineId);
            item.put("phase", phaseForLine(lineSpec, module));
            item.put("lineCategory", firstNonBlank(group(matcher, "lineCategory"), categoryForLine(lineSpec, module)));
            item.put("moduleName", compactSpaces(module));
            item.put("quantity", normalizeValue(group(matcher, "quantity"), "integer"));
            item.put("unitPriceUntaxed", normalizeValue(group(matcher, "unitPrice"), "decimal"));
            item.put("amountUntaxed", normalizeValue(group(matcher, "amountUntaxed"), "decimal"));
            item.put("taxRate", normalizeValue(group(matcher, "taxRate"), "decimal"));
            item.put("amountTaxIncluded", normalizeValue(group(matcher, "amountTaxIncluded"), "decimal"));
            item.put("remark", group(matcher, "remark"));
            item.put("contractObjectKey", "ProcurementContract:" + contractId);
            lines.add(item);
            pendingModule = "";
        }
        return lines;
    }

    private List<Map<String, Object>> extractPaymentMilestones(Map<String, Object> schema, String text, Map<String, Object> contract, String contractId) {
        Map<String, Object> spec = mapValue(schema.get("paymentMilestones"));
        String rowPattern = stringValue(spec.get("rowPattern"));
        if (rowPattern.isBlank()) {
            return List.of();
        }
        Pattern rowRegex = Pattern.compile(rowPattern, Pattern.MULTILINE | Pattern.DOTALL);
        Matcher matcher = rowRegex.matcher(text);
        List<Map<String, Object>> rows = new ArrayList<>();
        while (matcher.find()) {
            int sequence = intValue(group(matcher, "sequence"), rows.size() + 1);
            String trigger = compactSpaces(group(matcher, "trigger"));
            String percentage = stringValue(normalizeValue(group(matcher, "percentage") + "%", "decimal"));
            String phase = phaseForPayment(spec, trigger, sequence);
            String basisField = basisFieldForPayment(spec, trigger, sequence);
            String basis = stringValue(contract.get(basisField));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("milestoneId", "PM_" + safeToken(contractId) + "_" + String.format("%03d", sequence));
            row.put("phase", phase);
            row.put("sequence", sequence);
            row.put("triggerCondition", trigger);
            row.put("percentage", percentage);
            row.put("basisAmountTaxIncluded", basis);
            row.put("amountTaxIncluded", multiplyMoney(basis, percentage));
            row.put("paymentMethod", text.contains("银行转账") ? "电汇或银行转账" : "");
            row.put("contractObjectKey", "ProcurementContract:" + contractId);
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> extractDeliveryMilestones(Map<String, Object> contract, String contractId) {
        String dueDate = stringValue(contract.get("promisedDeliveryDate"));
        if (dueDate.isBlank()) {
            return List.of();
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("milestoneId", "DM_" + safeToken(contractId) + "_001");
        row.put("name", firstNonBlank(stringValue(contract.get("projectName")), "合同交付"));
        row.put("dueDate", dueDate);
        row.put("responsibleParty", "乙方");
        row.put("sourceClause", "项目进度/交付条款");
        row.put("contractObjectKey", "ProcurementContract:" + contractId);
        return List.of(row);
    }

    private List<Map<String, Object>> extractServiceCommitments(Map<String, Object> schema, String text, String contractId) {
        List<Map<String, Object>> rows = new ArrayList<>();
        int index = 1;
        for (Map<String, Object> field : listOfMaps(schema.get("serviceLevelCommitments"))) {
            String type = stringValue(field.getOrDefault("type", "string"));
            Object value = extractFirstValue(field, text, type);
            if (isBlank(value)) {
                continue;
            }
            String key = stringValue(field.get("name"));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("commitmentId", "SLA_" + safeToken(contractId) + "_" + String.format("%03d", index++));
            row.put("name", field.getOrDefault("label", key));
            row.put("condition", field.getOrDefault("label", key) + "=" + value);
            row.put("responseHours", key.toLowerCase(Locale.ROOT).contains("response") ? value : null);
            row.put("resolveHours", key.toLowerCase(Locale.ROOT).contains("resolve") ? value : null);
            row.put("onsiteHours", key.toLowerCase(Locale.ROOT).contains("onsite") ? value : null);
            row.put("trainingSessions", key.toLowerCase(Locale.ROOT).contains("training") ? value : null);
            row.put("warrantyMonths", null);
            row.put("contractObjectKey", "ProcurementContract:" + contractId);
            rows.add(row);
        }
        return rows;
    }

    private void normalizeContractKnowledge(Map<String, Object> extraction) {
        if (isBlank(extraction.get("workspaceId"))) {
            extraction.put("workspaceId", WorkspaceService.ACTIVE_WORKSPACE_ID);
        }
        extraction.putIfAbsent("dataSourceId", "");
        Map<String, Object> extracted = mapValue(extraction.get("extracted"));
        Map<String, Object> contract = mapValue(extracted.get("contract"));
        Map<String, Object> document = mapValue(extracted.get("document"));
        Map<String, Object> bundle = mapValue(extracted.get("bundle"));
        Map<String, Object> llmExtraction = mapValue(extraction.get("llmExtraction"));

        String fileName = stringValue(extraction.get("fileName"));
        String text = stringValue(extraction.get("textPreview"));
        applyLlmExtractionToContract(contract, llmExtraction);
        repairContractIdentity(contract, fileName, text);
        String detectedType = detectDocumentType(fileName, text, contract);
        applyDocumentSpecificTerms(contract, detectedType, text);
        if (document.isEmpty()) {
            document = buildContractDocument(stringValue(extraction.get("id")), fileName, text, contract);
        } else {
            fillMissing(document, "documentId", "DOC_" + safeToken(firstNonBlank(stringValue(extraction.get("id")), fileName)));
            if (isBlank(document.get("documentType")) || shouldRefreshDocumentType(stringValue(document.get("documentType")), detectedType, contract)) {
                document.put("documentType", detectedType);
            }
            if (isBlank(document.get("documentName"))
                    || shouldRefreshDocumentName(stringValue(document.get("documentName")), detectedType)
                    || shouldPreferFileNameForDocumentName(stringValue(document.get("documentName")), detectedType, fileName)) {
                document.put("documentName", documentNameFor(detectedType, fileName, contract));
            }
            fillMissing(document, "sourceFileName", fileName);
            refreshFallbackValue(document, "contractNo", stringValue(contract.get("contractId")), fileName);
            String originalContractNo = inferOriginalContractNo(text, contract);
            refreshFallbackValue(document, "originalContractNo", originalContractNo, fileName);
            String primaryContractNo = "MainContract".equals(stringValue(document.get("documentType")))
                    ? stringValue(contract.get("contractId"))
                    : firstNonBlank(originalContractNo, stringValue(contract.get("contractId")));
            refreshFallbackValue(document, "primaryContractNo", primaryContractNo, fileName);
            fillMissing(document, "customerName", stringValue(contract.get("buyerName")));
            fillMissing(document, "supplierName", stringValue(contract.get("supplierName")));
            fillMissing(document, "projectName", stringValue(contract.get("projectName")));
            fillMissing(document, "signingDate", firstNonBlank(stringValue(contract.get("signingDate")), inferSigningDate(text)));
        }
        applyLlmExtractionToDocument(document, contract, llmExtraction);
        if (bundle.isEmpty()) {
            bundle = buildContractBundle(document, contract);
        } else {
            Map<String, Object> rebuilt = buildContractBundle(document, contract);
            for (var entry : rebuilt.entrySet()) {
                fillMissing(bundle, entry.getKey(), entry.getValue());
            }
            refreshFallbackBundleValue(bundle, "bundleId", stringValue(rebuilt.get("bundleId")), fileName);
            refreshFallbackBundleValue(bundle, "primaryContractNo", stringValue(rebuilt.get("primaryContractNo")), fileName);
            if (isBlank(bundle.get("bundleName")) || isGenericBundleName(stringValue(bundle.get("bundleName")))) {
                bundle.put("bundleName", rebuilt.get("bundleName"));
            }
            if (shouldApplyBundleEffectiveValues(stringValue(document.get("documentType")))) {
                putIfFound(bundle, "totalEffectiveAmount", rebuilt.get("totalEffectiveAmount"));
                putIfFound(bundle, "effectiveDeliveryDate", rebuilt.get("effectiveDeliveryDate"));
            }
        }
        document.put("bundleId", bundle.get("bundleId"));
        contract.put("documentId", document.get("documentId"));
        contract.put("bundleId", bundle.get("bundleId"));
        String contractId = firstNonBlank(stringValue(contract.get("contractId")), safeToken(baseName(fileName)).toUpperCase(Locale.ROOT));
        extracted.put("lines", mergeLlmLineItems(listOfMaps(extracted.get("lines")), llmExtraction, contractId));
        extracted.put("paymentMilestones", mergeLlmPaymentMilestones(listOfMaps(extracted.get("paymentMilestones")), llmExtraction, contractId));
        mergeLlmDynamicFacts(extracted, llmExtraction);
        extracted.put("bundle", bundle);
        extracted.put("document", document);
        extracted.put("contract", contract);
        extraction.put("extracted", extracted);
    }

    private Map<String, Object> buildContractDocument(String id, String fileName, String text, Map<String, Object> contract) {
        Map<String, Object> document = new LinkedHashMap<>();
        String documentType = detectDocumentType(fileName, text, contract);
        String contractNo = stringValue(contract.get("contractId"));
        String originalContractNo = inferOriginalContractNo(text, contract);
        String primaryContractNo = "MainContract".equals(documentType)
                ? contractNo
                : firstNonBlank(originalContractNo, contractNo);
        document.put("documentId", "DOC_" + safeToken(firstNonBlank(id, contractNo, fileName)));
        document.put("documentType", documentType);
        document.put("documentName", documentNameFor(documentType, fileName, contract));
        document.put("sourceFileName", fileName);
        document.put("contractNo", contractNo);
        document.put("originalContractNo", originalContractNo);
        document.put("primaryContractNo", primaryContractNo);
        document.put("customerName", stringValue(contract.get("buyerName")));
        document.put("supplierName", stringValue(contract.get("supplierName")));
        document.put("projectName", stringValue(contract.get("projectName")));
        document.put("signingDate", firstNonBlank(stringValue(contract.get("signingDate")), inferSigningDate(text)));
        document.put("status", "Draft");
        return document;
    }

    private Map<String, Object> buildContractBundle(Map<String, Object> document, Map<String, Object> contract) {
        String primaryContractNo = firstNonBlank(
                stringValue(document.get("primaryContractNo")),
                stringValue(document.get("originalContractNo")),
                stringValue(document.get("contractNo")),
                stringValue(contract.get("contractId")));
        String projectName = firstNonBlank(stringValue(document.get("projectName")), stringValue(contract.get("projectName")));
        String customerName = firstNonBlank(stringValue(document.get("customerName")), stringValue(contract.get("buyerName")));
        String seed = firstNonBlank(primaryContractNo, customerName + "_" + projectName, stringValue(document.get("documentId")));
        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("bundleId", "CB_" + safeToken(seed));
        bundle.put("bundleName", firstNonBlank(projectName, "合同组") + "合同组");
        bundle.put("customerName", customerName);
        bundle.put("projectName", projectName);
        bundle.put("primaryContractNo", primaryContractNo);
        bundle.put("currentStatus", "Active");
        bundle.put("totalEffectiveAmount", contract.get("totalTaxIncludedAmount"));
        bundle.put("effectiveDeliveryDate", contract.get("promisedDeliveryDate"));
        return bundle;
    }

    private void fillMissing(Map<String, Object> target, String key, Object value) {
        if (isBlank(target.get(key)) && !isBlank(value)) {
            target.put(key, value);
        }
    }

    private void refreshFallbackValue(Map<String, Object> target, String key, String value, String fileName) {
        if (value.isBlank()) {
            return;
        }
        String current = stringValue(target.get(key));
        if (current.isBlank() || isFileNameFallback(current, fileName)) {
            target.put(key, value);
        }
    }

    private void refreshFallbackBundleValue(Map<String, Object> target, String key, String value, String fileName) {
        if (value.isBlank()) {
            return;
        }
        String current = stringValue(target.get(key));
        if (current.isBlank() || isFileNameFallback(current, fileName) || isBundleFileNameFallback(current, fileName)) {
            target.put(key, value);
        }
    }

    private void repairContractIdentity(Map<String, Object> contract, String fileName, String text) {
        String inferredContractNo = inferContractNo(text);
        if (!inferredContractNo.isBlank()
                && (isBlank(contract.get("contractId")) || isFileNameFallback(stringValue(contract.get("contractId")), fileName))) {
            contract.put("contractId", inferredContractNo);
        }
        String originalContractNo = inferOriginalContractNo(text, contract);
        if (!originalContractNo.isBlank()) {
            contract.put("originalContractNo", originalContractNo);
        }
    }

    private boolean isFileNameFallback(String value, String fileName) {
        String token = safeToken(baseName(fileName));
        return !token.isBlank() && sameToken(value, token);
    }

    private boolean isBundleFileNameFallback(String value, String fileName) {
        String current = stringValue(value);
        if (current.startsWith("CB_")) {
            current = current.substring(3);
        }
        return isFileNameFallback(current, fileName);
    }

    private void applyDocumentSpecificTerms(Map<String, Object> contract, String documentType, String text) {
        if (!"SupplementalAgreement".equals(documentType) && !"ChangeAgreement".equals(documentType)) {
            return;
        }
        putIfFound(contract, "totalTaxIncludedAmount", inferValue(text, "decimal",
                "变更后含税总价\\s*(?<value>[0-9,]+(?:\\.\\d{2})?)",
                "调整后含税总价\\s*(?<value>[0-9,]+(?:\\.\\d{2})?)"));
        putIfFound(contract, "promisedDeliveryDate", inferValue(text, "date",
                "调整后交付日期[:：]?\\s*(?<value>\\d{4}年\\d{1,2}月\\d{1,2}日)",
                "变更后交付日期[:：]?\\s*(?<value>\\d{4}年\\d{1,2}月\\d{1,2}日)"));
        putIfFound(contract, "warrantyMonths", inferValue(text, "integer",
                "修改为[:：].*?提供(?<value>\\d+年)免费软件升级与维护",
                "变更为[:：].*?提供(?<value>\\d+年)免费软件升级与维护"));
    }

    private void putIfFound(Map<String, Object> target, String key, Object value) {
        if (!isBlank(value)) {
            target.put(key, value);
        }
    }

    private String inferContractNo(String text) {
        return stringValue(inferValue(text, "string",
                "协议编号[:：]\\s*(?<value>[A-Za-z0-9_\\-]+)",
                "补充协议(?:编号|号)[:：]\\s*(?<value>[A-Za-z0-9_\\-]+)",
                "合同编号[:：]\\s*(?<value>[A-Za-z0-9_\\-]+)"));
    }

    private Object inferValue(String text, String type, String... patterns) {
        String normalizedText = Normalizer.normalize(text, Normalizer.Form.NFKC);
        for (String regex : patterns) {
            Matcher matcher = Pattern.compile(regex, Pattern.MULTILINE | Pattern.DOTALL).matcher(normalizedText);
            if (matcher.find()) {
                String raw = namedOrFirstGroup(matcher, "value");
                if (!raw.isBlank()) {
                    return normalizeValue(raw, type);
                }
            }
        }
        return "";
    }

    private String detectDocumentType(String fileName, String text, Map<String, Object> contract) {
        String header = normalizeName(fileName + " " + contract.get("contractType") + " " + contract.get("contractName"));
        String body = normalizeName(text);
        String source = header + body;
        if (source.contains("补充协议") || source.contains("补充合同")) {
            return "SupplementalAgreement";
        }
        if (source.contains("变更协议") || source.contains("变更单") || source.contains("合同变更")) {
            return "ChangeAgreement";
        }
        if (source.contains("技术协议") || source.contains("技术附件") || source.contains("技术规格") || source.contains("技术方案")) {
            return "TechnicalAgreement";
        }
        if (header.contains("售后") || header.contains("维保协议") || header.contains("维护协议") || header.contains("服务协议")
                || body.contains("售后服务协议") || body.contains("维保协议") || body.contains("维护服务协议") || body.contains("服务期限")) {
            return "ServiceAgreement";
        }
        if (source.contains("验收单") || source.contains("验收报告") || source.contains("验收确认")) {
            return "AcceptanceDocument";
        }
        return "MainContract";
    }

    private boolean shouldRefreshDocumentType(String currentType, String detectedType, Map<String, Object> contract) {
        if (currentType.equals(detectedType)) {
            return false;
        }
        if (documentTypePriority(detectedType) > documentTypePriority(currentType)) {
            return true;
        }
        String contractText = normalizeName(contract.get("contractName") + " " + contract.get("contractType"));
        return "ServiceAgreement".equals(currentType)
                && "MainContract".equals(detectedType)
                && (contractText.contains("采购合同") || contractText.contains("主合同"));
    }

    private int documentTypePriority(String documentType) {
        return switch (documentType) {
            case "SupplementalAgreement", "ChangeAgreement" -> 500;
            case "TechnicalAgreement" -> 400;
            case "ServiceAgreement" -> 350;
            case "AcceptanceDocument" -> 300;
            case "MainContract" -> 100;
            default -> 0;
        };
    }

    private String documentNameFor(String documentType, String fileName, Map<String, Object> contract) {
        String extractedName = stringValue(contract.get("contractName"));
        if (!"MainContract".equals(documentType) && fileNameMatchesDocumentType(documentType, fileName)) {
            return firstNonBlank(baseName(fileName), fileName);
        }
        if (!"MainContract".equals(documentType) && isGenericContractName(extractedName)) {
            return firstNonBlank(baseName(fileName), fileName);
        }
        return firstNonBlank(extractedName, baseName(fileName), fileName);
    }

    private boolean fileNameMatchesDocumentType(String documentType, String fileName) {
        String name = normalizeName(fileName);
        return switch (documentType) {
            case "SupplementalAgreement" -> name.contains("补充协议") || name.contains("补充合同");
            case "ChangeAgreement" -> name.contains("变更协议") || name.contains("变更单") || name.contains("合同变更");
            case "TechnicalAgreement" -> name.contains("技术协议") || name.contains("技术附件") || name.contains("技术规格");
            case "AcceptanceDocument" -> name.contains("验收单") || name.contains("验收报告") || name.contains("验收确认");
            case "ServiceAgreement" -> name.contains("售后") || name.contains("维保") || name.contains("维护") || name.contains("服务协议");
            default -> false;
        };
    }

    private boolean shouldRefreshDocumentName(String currentName, String documentType) {
        return !"MainContract".equals(documentType) && isGenericContractName(currentName);
    }

    private boolean shouldPreferFileNameForDocumentName(String currentName, String documentType, String fileName) {
        return !"MainContract".equals(documentType)
                && fileNameMatchesDocumentType(documentType, fileName)
                && !sameBusinessName(currentName, baseName(fileName));
    }

    private boolean isGenericContractName(String value) {
        String name = normalizeName(value);
        return name.isBlank() || "采购合同".equals(name) || "软件采购合同".equals(name);
    }

    private boolean isGenericBundleName(String value) {
        String name = normalizeName(value);
        return name.isBlank() || "合同组".equals(name) || "合同组合同组".equals(name);
    }

    private boolean shouldApplyBundleEffectiveValues(String documentType) {
        return "SupplementalAgreement".equals(documentType)
                || "ChangeAgreement".equals(documentType)
                || "ServiceAgreement".equals(documentType)
                || "MainContract".equals(documentType);
    }

    private String inferOriginalContractNo(String text, Map<String, Object> contract) {
        String configured = stringValue(contract.get("originalContractNo"));
        if (!configured.isBlank()) {
            return configured;
        }
        String[] patterns = {
                "关联原合同[:：\\s]*(?<value>[A-Za-z0-9_\\-]+)",
                "原合同信息[:：\\s]*合同编号\\s*(?<value>[A-Za-z0-9_\\-]+)",
                "原\\s*合同[:：\\s]*(?<value>[A-Za-z0-9_\\-]+)",
                "原\\s*(?:主)?合同(?:编号|号)[:：\\s]*(?<value>[A-Za-z0-9_\\-]+)",
                "主\\s*合同(?:编号|号)[:：\\s]*(?<value>[A-Za-z0-9_\\-]+)",
                "对应合同(?:编号|号)[:：\\s]*(?<value>[A-Za-z0-9_\\-]+)",
                "采购合同(?:编号|号)[:：\\s]*(?<value>[A-Za-z0-9_\\-]+)"
        };
        for (String regex : patterns) {
            Matcher matcher = Pattern.compile(regex, Pattern.MULTILINE).matcher(text);
            if (matcher.find()) {
                return namedOrFirstGroup(matcher, "value");
            }
        }
        return "";
    }

    private String inferSigningDate(String text) {
        String[] patterns = {
                "签(?:署|订)日期[:：\\s]*(?<value>\\d{4}年\\d{1,2}月\\d{1,2}日)",
                "签(?:署|订)日期[:：\\s]*(?<value>\\d{4}[-/]\\d{1,2}[-/]\\d{1,2})"
        };
        for (String regex : patterns) {
            Matcher matcher = Pattern.compile(regex, Pattern.MULTILINE).matcher(text);
            if (matcher.find()) {
                return stringValue(normalizeValue(namedOrFirstGroup(matcher, "value"), "date"));
            }
        }
        return "";
    }

    private void refreshRelationCandidates(Map<String, Object> extraction) {
        List<Map<String, Object>> peers = rawExtractions();
        peers.removeIf(row -> stringValue(row.get("id")).equals(stringValue(extraction.get("id"))));
        peers.add(extraction);
        peers.forEach(this::normalizeContractKnowledge);
        rebuildRelationCandidates(peers);
        peers.stream()
                .filter(row -> stringValue(row.get("id")).equals(stringValue(extraction.get("id"))))
                .findFirst()
                .ifPresent(row -> {
                    extraction.put("relationCandidates", row.getOrDefault("relationCandidates", List.of()));
                    extraction.put("relations", row.getOrDefault("relations", List.of()));
                });
    }

    private void rebuildRelationCandidates(List<Map<String, Object>> rows) {
        List<Map<String, Object>> peers = rows.stream().peek(this::normalizeContractKnowledge).toList();
        for (Map<String, Object> row : peers) {
            Map<String, Object> document = documentOf(row);
            String documentType = stringValue(document.get("documentType"));
            if ("MainContract".equals(documentType)) {
                row.putIfAbsent("relationCandidates", List.of());
                continue;
            }
            List<Map<String, Object>> existing = listOfMaps(row.get("relations"));
            List<Map<String, Object>> candidates = relationCandidatesFor(row, peers, existing);
            row.put("relationCandidates", candidates);
            row.put("relations", candidates.stream()
                    .filter(candidate -> !"Candidate".equals(stringValue(candidate.get("status"))))
                    .toList());
        }
    }

    private List<Map<String, Object>> relationCandidatesFor(Map<String, Object> source, List<Map<String, Object>> peers, List<Map<String, Object>> existingRelations) {
        Map<String, Object> sourceDocument = documentOf(source);
        String sourceId = stringValue(source.get("id"));
        String relationType = relationTypeForDocument(stringValue(sourceDocument.get("documentType")));
        if (relationType.isBlank()) {
            return List.of();
        }
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (Map<String, Object> target : peers) {
            if (sourceId.equals(stringValue(target.get("id")))) {
                continue;
            }
            Map<String, Object> targetDocument = documentOf(target);
            if (!"MainContract".equals(stringValue(targetDocument.get("documentType")))) {
                continue;
            }
            CandidateScore score = scoreRelation(sourceDocument, targetDocument);
            if (score.confidence() < 0.25) {
                continue;
            }
            String relationId = relationId(sourceDocument, relationType, targetDocument);
            Map<String, Object> previous = findRelation(existingRelations, relationId);
            Map<String, Object> previousStatus = previous.isEmpty()
                    ? confirmedRelationBetweenDocuments(existingRelations, sourceDocument, targetDocument)
                    : previous;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("relationId", relationId);
            row.put("relationType", relationType);
            row.put("sourceDocumentId", sourceDocument.get("documentId"));
            row.put("sourceDocumentName", sourceDocument.get("documentName"));
            row.put("sourceDocumentType", sourceDocument.get("documentType"));
            row.put("targetDocumentId", targetDocument.get("documentId"));
            row.put("targetDocumentName", targetDocument.get("documentName"));
            row.put("targetDocumentType", targetDocument.get("documentType"));
            row.put("bundleId", targetDocument.get("bundleId"));
            row.put("confidence", score.confidence());
            row.put("evidence", score.evidence());
            row.put("status", previousStatus.isEmpty() ? "Candidate" : previousStatus.getOrDefault("status", "Candidate"));
            if (!previousStatus.isEmpty()) {
                copyRelationStatus(row, previousStatus);
            }
            candidates.add(row);
        }
        candidates.sort((a, b) -> Double.compare(doubleValue(b.get("confidence")), doubleValue(a.get("confidence"))));
        return candidates.size() > 5 ? candidates.subList(0, 5) : candidates;
    }

    private Map<String, Object> confirmedRelationBetweenDocuments(List<Map<String, Object>> relations, Map<String, Object> source, Map<String, Object> target) {
        String sourceId = stringValue(source.get("documentId"));
        String targetId = stringValue(target.get("documentId"));
        return relations.stream()
                .filter(row -> sourceId.equals(stringValue(row.get("sourceDocumentId")))
                        && targetId.equals(stringValue(row.get("targetDocumentId")))
                        && "Confirmed".equalsIgnoreCase(stringValue(row.get("status"))))
                .findFirst()
                .orElseGet(LinkedHashMap::new);
    }

    private void copyRelationStatus(Map<String, Object> target, Map<String, Object> source) {
        for (String key : List.of("status", "confirmedBy", "confirmedAt", "note")) {
            if (source.containsKey(key)) {
                target.put(key, source.get(key));
            }
        }
    }

    private CandidateScore scoreRelation(Map<String, Object> source, Map<String, Object> target) {
        BigDecimal score = BigDecimal.ZERO;
        List<String> evidence = new ArrayList<>();
        String originalNo = stringValue(source.get("originalContractNo"));
        String sourcePrimaryNo = stringValue(source.get("primaryContractNo"));
        String targetNo = stringValue(target.get("contractNo"));
        if (!originalNo.isBlank() && sameToken(originalNo, targetNo)) {
            score = score.add(BigDecimal.valueOf(0.5));
            evidence.add("原合同编号匹配：" + originalNo);
        } else if (!sourcePrimaryNo.isBlank() && sameToken(sourcePrimaryNo, targetNo)) {
            score = score.add(BigDecimal.valueOf(0.35));
            evidence.add("合同组主合同号匹配：" + sourcePrimaryNo);
        }
        if (sameBusinessName(stringValue(source.get("projectName")), stringValue(target.get("projectName")))) {
            score = score.add(BigDecimal.valueOf(0.2));
            evidence.add("项目名称一致：" + source.get("projectName"));
        }
        if (sameBusinessName(stringValue(source.get("customerName")), stringValue(target.get("customerName")))) {
            score = score.add(BigDecimal.valueOf(0.15));
            evidence.add("客户一致：" + source.get("customerName"));
        }
        if (sameBusinessName(stringValue(source.get("supplierName")), stringValue(target.get("supplierName")))) {
            score = score.add(BigDecimal.valueOf(0.15));
            evidence.add("乙方/服务商一致：" + source.get("supplierName"));
        }
        if (stringValue(source.get("bundleId")).equals(stringValue(target.get("bundleId")))) {
            score = score.add(BigDecimal.valueOf(0.1));
            evidence.add("合同组编号一致：" + source.get("bundleId"));
        }
        double confidence = Math.min(0.98, score.doubleValue());
        return new CandidateScore(confidence, evidence);
    }

    private String relationTypeForDocument(String documentType) {
        return switch (documentType) {
            case "TechnicalAgreement" -> "definesTechnicalScopeOf";
            case "SupplementalAgreement", "ChangeAgreement" -> "amends";
            case "AcceptanceDocument" -> "accepts";
            case "ServiceAgreement" -> "extendsServiceOf";
            default -> "";
        };
    }

    private Map<String, Object> updateRelationStatus(String relationId, String status, Map<String, Object> payload) {
        List<Map<String, Object>> rows = rawExtractions();
        rows.forEach(this::normalizeContractKnowledge);
        rebuildRelationCandidates(rows);
        for (Map<String, Object> extraction : rows) {
            List<Map<String, Object>> candidates = listOfMaps(extraction.get("relationCandidates"));
            Map<String, Object> relation = findRelation(candidates, relationId);
            if (relation.isEmpty()) {
                relation = findRelation(listOfMaps(extraction.get("relations")), relationId);
            }
            if (relation.isEmpty()) {
                continue;
            }
            relation.put("status", status);
            relation.put("confirmedBy", stringValue(payload.getOrDefault("confirmedBy", "local-admin")));
            relation.put("confirmedAt", now());
            if (payload.containsKey("note")) {
                relation.put("note", payload.get("note"));
            }
            List<Map<String, Object>> relations = listOfMaps(extraction.get("relations"));
            relations.removeIf(row -> relationId.equals(row.get("relationId")));
            relations.add(relation);
            extraction.put("relations", relations);
            candidates.removeIf(row -> relationId.equals(row.get("relationId")));
            candidates.add(relation);
            extraction.put("relationCandidates", candidates);
            extraction.put("updatedAt", now());
            validateAndReviewExtraction(extraction);
            writeExtraction(extraction);
            upsertCatalog(extraction);
            if ("Confirmed".equals(status)) {
                markPendingPublish(extraction, "合同文件关系已确认，等待发布中心发布。");
                writeExtraction(extraction);
                upsertCatalog(extraction);
                prepareConfirmedForPublish();
            }
            auditLogService.record(status.equals("Confirmed") ? "confirm_contract_relation" : "reject_contract_relation",
                    "ContractDocumentRelation", relationId, relation);
            return relation;
        }
        throw new IllegalArgumentException("合同关系不存在: " + relationId);
    }

    private List<Map<String, Object>> rawExtractions() {
        ensureStorage();
        List<Map<String, Object>> rows = new ArrayList<>();
        try (var stream = Files.list(extractionDir)) {
            stream.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.reverseOrder())
                    .forEach(path -> rows.add(readJson(path)));
        } catch (Exception exc) {
            throw new IllegalStateException("读取合同抽取列表失败: " + exc.getMessage(), exc);
        }
        return rows;
    }

    private List<Map<String, Object>> knownContractDocuments(String excludeId) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> extraction : rawExtractions()) {
            if (!excludeId.isBlank() && excludeId.equals(stringValue(extraction.get("id")))) {
                continue;
            }
            Map<String, Object> extracted = mapValue(extraction.get("extracted"));
            Map<String, Object> document = mapValue(extracted.get("document"));
            Map<String, Object> bundle = mapValue(extracted.get("bundle"));
            Map<String, Object> contract = mapValue(extracted.get("contract"));
            if (document.isEmpty() && contract.isEmpty()) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", extraction.get("id"));
            row.put("status", extraction.get("status"));
            row.put("fileName", extraction.get("fileName"));
            row.put("documentType", document.get("documentType"));
            row.put("documentName", document.get("documentName"));
            row.put("contractNo", firstNonBlank(stringValue(document.get("contractNo")), stringValue(contract.get("contractId"))));
            row.put("originalContractNo", firstNonBlank(stringValue(document.get("originalContractNo")), stringValue(contract.get("originalContractNo"))));
            row.put("primaryContractNo", firstNonBlank(stringValue(document.get("primaryContractNo")), stringValue(bundle.get("primaryContractNo"))));
            row.put("bundleId", bundle.get("bundleId"));
            row.put("projectName", firstNonBlank(stringValue(document.get("projectName")), stringValue(contract.get("projectName"))));
            row.put("customerName", firstNonBlank(stringValue(document.get("customerName")), stringValue(contract.get("buyerName"))));
            row.put("supplierName", firstNonBlank(stringValue(document.get("supplierName")), stringValue(contract.get("supplierName"))));
            rows.add(row);
            if (rows.size() >= 30) {
                break;
            }
        }
        return rows;
    }

    private String fullTextForExtraction(Map<String, Object> extraction) {
        String fileName = stringValue(extraction.get("fileName"));
        String filePath = stringValue(extraction.get("filePath"));
        if (!filePath.isBlank()) {
            try {
                Path path = Path.of(filePath);
                if (Files.isRegularFile(path)) {
                    return extractText(path, fileName);
                }
            } catch (Exception ignored) {
                // Fall back to the stored preview below.
            }
        }
        return stringValue(extraction.get("textPreview"));
    }

    private Map<String, Object> documentOf(Map<String, Object> extraction) {
        return mapValue(mapValue(extraction.get("extracted")).get("document"));
    }

    private Map<String, Object> findRelation(List<Map<String, Object>> relations, String relationId) {
        return relations.stream()
                .filter(row -> relationId.equals(stringValue(row.get("relationId"))))
                .findFirst()
                .orElseGet(LinkedHashMap::new);
    }

    private String relationId(Map<String, Object> source, String relationType, Map<String, Object> target) {
        return "REL_" + safeToken(stringValue(source.get("documentId")) + "_" + relationType + "_" + target.get("documentId"));
    }

    private boolean sameToken(String left, String right) {
        String a = safeToken(left).toLowerCase(Locale.ROOT);
        String b = safeToken(right).toLowerCase(Locale.ROOT);
        return !a.isBlank() && a.equals(b);
    }

    @SuppressWarnings("unchecked")
    private void rebuildLinks(Map<String, Object> extraction) {
        Map<String, Object> extracted = mapValue(extraction.get("extracted"));
        Map<String, Object> bundle = mapValue(extracted.get("bundle"));
        Map<String, Object> document = mapValue(extracted.get("document"));
        Map<String, Object> contract = mapValue(extracted.get("contract"));
        List<Map<String, Object>> lines = listOfMaps(extracted.get("lines"));

        List<Map<String, Object>> links = new ArrayList<>();
        contract.remove("supplierObjectKey");
        String customerName = firstNonBlank(
                stringValue(bundle.get("customerName")),
                stringValue(document.get("customerName")),
                stringValue(contract.get("customerName")),
                stringValue(contract.get("buyerName")));
        if (!customerName.isBlank()) {
            Map<String, Object> customerLink = findExisting("Customer", "hasCustomerName", customerName);
            if (customerLink.isEmpty()) {
                customerLink = createCandidate("Customer", "Customer:" + generatedCustomerId(customerName), customerName, "客户对象未匹配，需在当前对象模型中确认客户主数据。");
            }
            customerLink.put("source", "contract.buyerName");
            customerLink.put("sourceValue", customerName);
            links.add(customerLink);
            contract.put("customerObjectKey", customerLink.get("targetKey"));
        }

        for (Map<String, Object> line : lines) {
            String moduleName = stringValue(line.get("moduleName"));
            line.remove("supplierObjectKey");
            line.remove("materialObjectKey");
            line.remove("purchaseOrderObjectKey");
            if (moduleName.isBlank()) {
                continue;
            }
            Map<String, Object> moduleLink = findExisting("ProductModule", "hasModuleName", moduleName);
            if (moduleLink.isEmpty()) {
                moduleLink = findExisting("ProductModule", "hasModuleCode", moduleName);
            }
            if (moduleLink.isEmpty()) {
                moduleLink = createCandidate("ProductModule", "ProductModule:" + generatedProductModuleId(moduleName), moduleName, "产品模块未匹配，需在当前对象模型中确认模块主数据。");
            }
            moduleLink.put("source", "line." + line.get("lineId") + ".moduleName");
            moduleLink.put("sourceValue", moduleName);
            links.add(moduleLink);
            line.put("moduleObjectKey", moduleLink.get("targetKey"));
        }
        extracted.put("contract", contract);
        extracted.put("lines", lines);
        extraction.put("extracted", extracted);
        extraction.put("links", links);
    }

    private void validateAndReviewExtraction(Map<String, Object> extraction) {
        Map<String, Object> extracted = mapValue(extraction.get("extracted"));
        Map<String, Object> document = mapValue(extracted.get("document"));
        Map<String, Object> contract = mapValue(extracted.get("contract"));
        Map<String, Object> llmExtraction = mapValue(extraction.get("llmExtraction"));
        List<Map<String, Object>> reviewResolutions = listOfMaps(extracted.get("reviewResolutions"));
        List<Map<String, Object>> riskRows = listOfMaps(extracted.get("risks"));
        List<Map<String, Object>> checks = new ArrayList<>();
        List<Map<String, Object>> schemaErrors = new ArrayList<>();
        List<Map<String, Object>> warnings = new ArrayList<>();

        for (Map<String, Object> warning : listOfMaps(llmExtraction.get("reviewWarnings"))) {
            addReviewWarning(warnings, warning);
        }

        addRequiredFieldCheck(checks, schemaErrors, warnings, "extracted.document.documentId",
                "DOCUMENT_ID_REQUIRED", "文件 ID", document.get("documentId"), document.get("documentName"));
        addRequiredFieldCheck(checks, schemaErrors, warnings, "extracted.document.documentType",
                "DOCUMENT_TYPE_REQUIRED", "文件类型", document.get("documentType"), document.get("documentName"));
        addRequiredFieldCheck(checks, schemaErrors, warnings, "extracted.document.contractNo",
                "DOCUMENT_CONTRACT_NO_REQUIRED", "文件合同编号", document.get("contractNo"), document.get("documentName"));
        addRequiredFieldCheck(checks, schemaErrors, warnings, "extracted.contract.contractId",
                "CONTRACT_ID_REQUIRED", "合同编号", contract.get("contractId"), fieldEvidence(contract, "contractId"));

        if (llmSucceeded(llmExtraction)) {
            validateLlmDocument(mapValue(llmExtraction.get("document")), checks, schemaErrors, warnings);
            validateEvidenceRows("llmExtraction.coreFields", listOfMaps(llmExtraction.get("coreFields")), checks, schemaErrors, warnings);
            validateEvidenceRows("extracted.changeEvents", listOfMaps(extracted.get("changeEvents")), checks, schemaErrors, warnings);
            validateEvidenceRows("extracted.clauseFacts", listOfMaps(extracted.get("clauseFacts")), checks, schemaErrors, warnings);
            validateEvidenceRows("extracted.lines", listOfMaps(extracted.get("lines")), checks, schemaErrors, warnings);
            validateEvidenceRows("extracted.paymentMilestones", listOfMaps(extracted.get("paymentMilestones")), checks, schemaErrors, warnings);
        } else if (!llmExtraction.isEmpty() && "Skipped".equalsIgnoreCase(stringValue(llmExtraction.get("status")))) {
            addCheck(checks, "LLM_EXTRACTION_SKIPPED", "Skipped",
                    "LLM 智能解析未执行，当前草稿来自规则抽取。", llmExtraction.get("reviewWarnings"));
        } else if (!llmExtraction.isEmpty() && "Running".equalsIgnoreCase(stringValue(llmExtraction.get("status")))) {
            addCheck(checks, "LLM_EXTRACTION_RUNNING", "Warning",
                    "LLM 智能解析正在执行，完成后会更新草稿。", llmExtraction.get("reviewWarnings"));
        } else if (!llmExtraction.isEmpty() && "Cancelled".equalsIgnoreCase(stringValue(llmExtraction.get("status")))) {
            addCheck(checks, "LLM_EXTRACTION_CANCELLED", "Warning",
                    "LLM 智能解析已终止，当前草稿保留规则抽取结果。", llmExtraction.get("reviewWarnings"));
            addReviewWarning(warnings, "LLM_EXTRACTION_CANCELLED",
                    "LLM 智能解析已终止，当前草稿保留规则抽取结果。", llmExtraction.get("reviewWarnings"), "medium");
        } else if (!llmExtraction.isEmpty() && !isBlank(llmExtraction.get("status"))) {
            addCheck(checks, "LLM_EXTRACTION_AVAILABLE", "Warning",
                    "LLM 智能解析未成功，当前草稿主要来自规则抽取。", llmExtraction.get("error"));
            addReviewWarning(warnings, "LLM_EXTRACTION_UNAVAILABLE",
                    "LLM 智能解析未成功，当前草稿主要来自规则抽取。", llmExtraction.get("error"), "medium");
        }

        validateRelationConsistency(extraction, document, checks, schemaErrors, warnings);
        validateTaxRateConsistency(contract, listOfMaps(extracted.get("lines")), checks, warnings);
        validateChangeConsistency(contract, listOfMaps(extracted.get("lines")), listOfMaps(extracted.get("paymentMilestones")),
                listOfMaps(extracted.get("changeEvents")), checks, warnings);

        applyReviewResolutions(checks, warnings, schemaErrors, riskRows, reviewResolutions);
        boolean schemaValid = schemaErrors.isEmpty();
        long openCheckCount = checks.stream()
                .filter(row -> List.of("Failed", "Warning").contains(stringValue(row.get("status"))))
                .filter(row -> !reviewResolved(row))
                .count();
        long openWarningCount = warnings.stream().filter(row -> !reviewResolved(row)).count();
        long openRiskCount = riskRows.stream().filter(row -> !reviewResolved(row)).count();
        long openSchemaErrorCount = schemaErrors.stream().filter(row -> !reviewResolved(row)).count();
        boolean reviewRequired = openSchemaErrorCount > 0 || openWarningCount > 0 || openRiskCount > 0 || openCheckCount > 0;
        Map<String, Object> verification = new LinkedHashMap<>();
        verification.put("status", reviewRequired ? "ReviewRequired" : "Passed");
        verification.put("schemaValid", schemaValid);
        verification.put("schemaErrors", schemaErrors);
        verification.put("checks", checks);
        verification.put("warnings", warnings);
        verification.put("openReviewCount", openSchemaErrorCount + openWarningCount + openRiskCount + openCheckCount);
        verification.put("resolvedReviewCount", reviewResolutions.size());
        verification.put("checkedAt", now());

        extracted.put("verification", verification);
        extracted.put("reviewWarnings", warnings);
        extracted.put("reviewResolutions", reviewResolutions);
        extracted.put("risks", riskRows);
        extraction.put("extracted", extracted);
        if (!llmExtraction.isEmpty()) {
            llmExtraction.put("schemaValid", schemaValid);
            llmExtraction.put("schemaErrors", schemaErrors);
            llmExtraction.put("verificationStatus", verification.get("status"));
            extraction.put("llmExtraction", llmExtraction);
        }
    }

    private void validateLlmDocument(
            Map<String, Object> document,
            List<Map<String, Object>> checks,
            List<Map<String, Object>> schemaErrors,
            List<Map<String, Object>> warnings) {
        addRequiredFieldCheck(checks, schemaErrors, warnings, "llmExtraction.document.documentType",
                "LLM_DOCUMENT_TYPE_REQUIRED", "智能判断文件类型", document.get("documentType"), document.get("evidence"));
        addRequiredFieldCheck(checks, schemaErrors, warnings, "llmExtraction.document.evidence",
                "LLM_DOCUMENT_EVIDENCE_REQUIRED", "智能判断证据", document.get("evidence"), document.get("documentName"));
        double confidence = doubleValue(document.get("confidence"));
        if (confidence <= 0) {
            addSchemaError(schemaErrors, "llmExtraction.document.confidence", "LLM_DOCUMENT_CONFIDENCE_REQUIRED",
                    "智能文件判断缺少置信度。", document.get("documentName"));
            addCheck(checks, "LLM_DOCUMENT_CONFIDENCE", "Failed", "智能文件判断缺少置信度。", document.get("documentName"));
        } else {
            addCheck(checks, "LLM_DOCUMENT_CONFIDENCE", confidence >= 0.65 ? "Passed" : "Warning",
                    "智能文件判断置信度 " + Math.round(confidence * 100) + "%。", document.get("evidence"));
            if (confidence < 0.65) {
                addReviewWarning(warnings, "LOW_DOCUMENT_CONFIDENCE",
                        "智能文件判断置信度低，需要人工复核。", document.get("evidence"), "medium");
            }
        }
    }

    private void validateEvidenceRows(
            String path,
            List<Map<String, Object>> rows,
            List<Map<String, Object>> checks,
            List<Map<String, Object>> schemaErrors,
            List<Map<String, Object>> warnings) {
        int index = 0;
        for (Map<String, Object> row : rows) {
            String title = firstNonBlank(
                    stringValue(row.get("title")),
                    stringValue(row.get("label")),
                    stringValue(row.get("moduleName")),
                    stringValue(row.get("triggerCondition")),
                    stringValue(row.get("field")),
                    path + "[" + index + "]");
            String rowPath = path + "[" + index + "]";
            if (isBlank(row.get("evidence"))) {
                addSchemaError(schemaErrors, rowPath + ".evidence", "EVIDENCE_REQUIRED", title + " 缺少原文证据。", row);
                addCheck(checks, "EVIDENCE_REQUIRED", "Failed", title + " 缺少原文证据。", row);
                addReviewWarning(warnings, "EVIDENCE_REQUIRED", title + " 缺少原文证据。", title, "high");
            }
            double confidence = doubleValue(row.get("confidence"));
            if (confidence <= 0) {
                addSchemaError(schemaErrors, rowPath + ".confidence", "CONFIDENCE_REQUIRED", title + " 缺少置信度。", row.get("evidence"));
                addCheck(checks, "CONFIDENCE_REQUIRED", "Failed", title + " 缺少置信度。", row.get("evidence"));
                addReviewWarning(warnings, "CONFIDENCE_REQUIRED", title + " 缺少置信度。", row.get("evidence"), "high");
            } else if (confidence < 0.65) {
                addCheck(checks, "LOW_CONFIDENCE", "Warning", title + " 置信度低，需要人工复核。", row.get("evidence"));
                addReviewWarning(warnings, "LOW_CONFIDENCE", title + " 置信度低，需要人工复核。", row.get("evidence"), "medium");
            }
            if (Boolean.parseBoolean(stringValue(row.get("requiresReview")))) {
                addCheck(checks, "LLM_REQUIRES_REVIEW", "Warning", title + " 被模型标记为需要人工复核。", row.get("evidence"));
                addReviewWarning(warnings, "LLM_REQUIRES_REVIEW", title + " 被模型标记为需要人工复核。", row.get("evidence"), "medium");
            }
            index++;
        }
    }

    private void validateRelationConsistency(
            Map<String, Object> extraction,
            Map<String, Object> document,
            List<Map<String, Object>> checks,
            List<Map<String, Object>> schemaErrors,
            List<Map<String, Object>> warnings) {
        String documentType = stringValue(document.get("documentType"));
        if ("MainContract".equals(documentType) || documentType.isBlank()) {
            addCheck(checks, "DOCUMENT_RELATION", "Passed", "主合同不需要挂接到其他合同文件。", document.get("documentName"));
            return;
        }
        String expectedRelationType = relationTypeForDocument(documentType);
        if (expectedRelationType.isBlank()) {
            addCheck(checks, "DOCUMENT_RELATION", "Skipped", "该文件类型暂不需要生成主合同关系。", document.get("documentType"));
            return;
        }
        String relatedContractNo = firstNonBlank(
                stringValue(document.get("originalContractNo")),
                stringValue(document.get("primaryContractNo")));
        addRequiredFieldCheck(checks, schemaErrors, warnings, "extracted.document.originalContractNo",
                "RELATED_CONTRACT_NO_REQUIRED", "关联主合同编号", relatedContractNo, document.get("documentName"));

        Map<String, Object> relation = bestRelation(extraction);
        if (relation.isEmpty()) {
            addCheck(checks, "DOCUMENT_RELATION", "Failed", "未找到可挂接的主合同关系候选。", document.get("documentName"));
            addReviewWarning(warnings, "DOCUMENT_RELATION_MISSING", "未找到可挂接的主合同关系候选。", document.get("documentName"), "high");
            return;
        }
        String actualRelationType = stringValue(relation.get("relationType"));
        double confidence = doubleValue(relation.get("confidence"));
        String relationStatus = stringValue(relation.get("status"));
        boolean relationTypeMatches = expectedRelationType.equals(actualRelationType);
        boolean strongEnough = confidence >= 0.75;
        boolean confirmed = "Confirmed".equalsIgnoreCase(relationStatus);
        addCheck(checks, "DOCUMENT_RELATION_TYPE", relationTypeMatches ? "Passed" : "Warning",
                relationTypeMatches ? "文件关系类型匹配：" + actualRelationType : "文件关系类型不匹配，期望 " + expectedRelationType + "，实际 " + actualRelationType + "。",
                relation.get("evidence"));
        addCheck(checks, "DOCUMENT_RELATION_CONFIDENCE", strongEnough ? "Passed" : "Warning",
                "主合同关系置信度 " + Math.round(confidence * 100) + "%，状态：" + firstNonBlank(relationStatus, "Candidate") + "。",
                relation.get("evidence"));
        if (!relationTypeMatches || !strongEnough || !confirmed) {
            addReviewWarning(warnings, "DOCUMENT_RELATION_REVIEW",
                    "合同文件关系需要人工确认后再入图谱。", relation.get("evidence"), strongEnough ? "medium" : "high");
        }

        Map<String, Object> targetDocument = targetDocumentForRelation(relation);
        if (targetDocument.isEmpty()) {
            return;
        }
        String targetContractNo = stringValue(targetDocument.get("contractNo"));
        if (!relatedContractNo.isBlank() && !targetContractNo.isBlank()) {
            boolean sameNo = sameToken(relatedContractNo, targetContractNo);
            addCheck(checks, "RELATED_CONTRACT_NO_MATCH", sameNo ? "Passed" : "Failed",
                    sameNo ? "关联主合同编号与目标主合同一致。" : "关联主合同编号与目标主合同不一致。",
                    relatedContractNo + " -> " + targetContractNo);
            if (!sameNo) {
                addReviewWarning(warnings, "RELATED_CONTRACT_NO_MISMATCH",
                        "关联主合同编号与目标主合同不一致。", relatedContractNo + " -> " + targetContractNo, "high");
            }
        }
        compareBusinessName(document, targetDocument, "projectName", "项目名称", checks, warnings);
        compareBusinessName(document, targetDocument, "customerName", "甲方", checks, warnings);
        compareBusinessName(document, targetDocument, "supplierName", "乙方", checks, warnings);
    }

    private void validateTaxRateConsistency(
            Map<String, Object> contract,
            List<Map<String, Object>> lines,
            List<Map<String, Object>> checks,
            List<Map<String, Object>> warnings) {
        BigDecimal contractRate = rateValue(contract.get("taxRate"));
        if (contractRate == null) {
            addCheck(checks, "TAX_RATE_CONSISTENCY", "Skipped", "合同税率为空，无法做税率复核。", contract.get("contractId"));
            return;
        }
        List<String> mismatches = new ArrayList<>();
        boolean foundLineRate = false;
        for (Map<String, Object> line : lines) {
            BigDecimal lineRate = rateValue(line.get("taxRate"));
            if (lineRate == null) {
                continue;
            }
            foundLineRate = true;
            if (!decimalClose(contractRate, lineRate, new BigDecimal("0.0001"))) {
                mismatches.add(firstNonBlank(stringValue(line.get("moduleName")), stringValue(line.get("lineId"))) + "=" + line.get("taxRate"));
            }
        }
        if (!foundLineRate) {
            addCheck(checks, "TAX_RATE_CONSISTENCY", "Skipped", "明细中没有税率，跳过税率一致性复核。", contract.get("taxRate"));
            return;
        }
        if (mismatches.isEmpty()) {
            removeReviewWarning(warnings, "TAX_RATE_INCONSISTENCY");
            addCheck(checks, "TAX_RATE_CONSISTENCY", "Passed", "合同税率与明细税率一致。", contract.get("taxRate"));
        } else {
            addCheck(checks, "TAX_RATE_CONSISTENCY", "Warning", "合同税率与部分明细税率不一致。", String.join("; ", mismatches));
            addReviewWarning(warnings, "TAX_RATE_INCONSISTENCY", "合同税率与部分明细税率不一致。", String.join("; ", mismatches), "medium");
        }
    }

    private void validateChangeConsistency(
            Map<String, Object> contract,
            List<Map<String, Object>> lines,
            List<Map<String, Object>> payments,
            List<Map<String, Object>> changeEvents,
            List<Map<String, Object>> checks,
            List<Map<String, Object>> warnings) {
        BigDecimal contractTotal = decimalValue(contract.get("totalTaxIncludedAmount"));
        String contractDeliveryDate = normalizedDate(contract.get("promisedDeliveryDate"));
        int contractWarrantyMonths = intValue(contract.get("warrantyMonths"), -1);
        for (Map<String, Object> event : changeEvents) {
            String type = stringValue(event.get("changeType"));
            if ("amount".equals(type)) {
                BigDecimal before = decimalValue(event.get("beforeValue"));
                BigDecimal after = decimalValue(event.get("afterValue"));
                if (after != null && contractTotal != null) {
                    boolean matches = decimalClose(after, contractTotal, BigDecimal.ONE);
                    addCheck(checks, "AMOUNT_AFTER_MATCHES_CONTRACT", matches ? "Passed" : "Warning",
                            matches ? "变更后含税总额与合同有效金额一致。" : "变更后含税总额与合同有效金额不一致。",
                            event.get("evidence"));
                    if (!matches) {
                        addReviewWarning(warnings, "AMOUNT_AFTER_MISMATCH",
                                "变更后含税总额与合同有效金额不一致。", event.get("evidence"), "high");
                    }
                }
                if (before != null && after != null) {
                    BigDecimal delta = after.subtract(before);
                    BigDecimal lineSum = sumDecimalField(lines, "amountTaxIncluded");
                    BigDecimal paymentSum = sumDecimalField(payments, "amountTaxIncluded");
                    if (lineSum != null) {
                        boolean matches = decimalClose(delta, lineSum, BigDecimal.ONE);
                        addCheck(checks, "AMOUNT_DELTA_MATCHES_LINES", matches ? "Passed" : "Warning",
                                matches ? "追加明细金额与总价增量一致。" : "追加明细金额与总价增量不一致。",
                                "delta=" + delta.toPlainString() + ", lines=" + lineSum.toPlainString());
                        if (!matches) {
                            addReviewWarning(warnings, "AMOUNT_DELTA_LINE_MISMATCH",
                                    "追加明细金额与总价增量不一致。", "delta=" + delta.toPlainString() + ", lines=" + lineSum.toPlainString(), "high");
                        }
                    }
                    if (paymentSum != null) {
                        boolean matches = decimalClose(delta, paymentSum, BigDecimal.ONE);
                        addCheck(checks, "AMOUNT_DELTA_MATCHES_PAYMENTS", matches ? "Passed" : "Warning",
                                matches ? "追加付款节点金额与总价增量一致。" : "追加付款节点金额与总价增量不一致。",
                                "delta=" + delta.toPlainString() + ", payments=" + paymentSum.toPlainString());
                        if (!matches) {
                            addReviewWarning(warnings, "AMOUNT_DELTA_PAYMENT_MISMATCH",
                                    "追加付款节点金额与总价增量不一致。", "delta=" + delta.toPlainString() + ", payments=" + paymentSum.toPlainString(), "high");
                        }
                    }
                }
            }
            if ("delivery".equals(type)) {
                String afterDate = normalizedDate(event.get("afterValue"));
                if (!afterDate.isBlank() && !contractDeliveryDate.isBlank()) {
                    boolean matches = afterDate.equals(contractDeliveryDate);
                    addCheck(checks, "DELIVERY_AFTER_MATCHES_CONTRACT", matches ? "Passed" : "Warning",
                            matches ? "变更后交付日期与合同有效交付日期一致。" : "变更后交付日期与合同有效交付日期不一致。",
                            event.get("evidence"));
                    if (!matches) {
                        addReviewWarning(warnings, "DELIVERY_AFTER_MISMATCH",
                                "变更后交付日期与合同有效交付日期不一致。", event.get("evidence"), "medium");
                    }
                }
            }
            if ("warranty".equals(type)) {
                int afterMonths = monthsValue(event.get("afterValue"));
                if (afterMonths > 0 && contractWarrantyMonths > 0) {
                    boolean matches = afterMonths == contractWarrantyMonths;
                    addCheck(checks, "WARRANTY_AFTER_MATCHES_CONTRACT", matches ? "Passed" : "Warning",
                            matches ? "变更后质保期与合同有效质保期一致。" : "变更后质保期与合同有效质保期不一致。",
                            event.get("evidence"));
                    if (!matches) {
                        addReviewWarning(warnings, "WARRANTY_AFTER_MISMATCH",
                                "变更后质保期与合同有效质保期不一致。", event.get("evidence"), "medium");
                    }
                }
            }
        }
    }

    private void compareBusinessName(
            Map<String, Object> source,
            Map<String, Object> target,
            String key,
            String label,
            List<Map<String, Object>> checks,
            List<Map<String, Object>> warnings) {
        String left = stringValue(source.get(key));
        String right = stringValue(target.get(key));
        if (left.isBlank() || right.isBlank()) {
            return;
        }
        boolean matches = sameBusinessName(left, right);
        addCheck(checks, "RELATION_" + key.toUpperCase(Locale.ROOT) + "_MATCH", matches ? "Passed" : "Warning",
                matches ? label + "与目标主合同一致。" : label + "与目标主合同不一致。",
                left + " -> " + right);
        if (!matches) {
            addReviewWarning(warnings, "RELATION_" + key.toUpperCase(Locale.ROOT) + "_MISMATCH",
                    label + "与目标主合同不一致。", left + " -> " + right, "medium");
        }
    }

    private void addRequiredFieldCheck(
            List<Map<String, Object>> checks,
            List<Map<String, Object>> schemaErrors,
            List<Map<String, Object>> warnings,
            String path,
            String code,
            String label,
            Object value,
            Object evidence) {
        if (isBlank(value)) {
            addSchemaError(schemaErrors, path, code, label + "缺失。", evidence);
            addCheck(checks, code, "Failed", label + "缺失。", evidence);
            addReviewWarning(warnings, code, label + "缺失。", evidence, "high");
        } else {
            addCheck(checks, code, "Passed", label + "已识别。", evidence);
        }
    }

    private void addSchemaError(List<Map<String, Object>> schemaErrors, String path, String code, String message, Object evidence) {
        String normalizedEvidence = evidenceText(evidence);
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("path", path);
        error.put("code", code);
        error.put("message", message);
        error.put("evidence", normalizedEvidence);
        error.put("reviewKey", reviewKey(code, message, normalizedEvidence));
        schemaErrors.add(error);
    }

    private void addCheck(List<Map<String, Object>> checks, String code, String status, String message, Object evidence) {
        String normalizedEvidence = evidenceText(evidence);
        Map<String, Object> check = new LinkedHashMap<>();
        check.put("code", code);
        check.put("status", status);
        check.put("message", message);
        check.put("evidence", normalizedEvidence);
        check.put("reviewKey", reviewKey(code, message, normalizedEvidence));
        checks.add(check);
    }

    private void addReviewWarning(List<Map<String, Object>> warnings, Map<String, Object> warning) {
        String code = firstNonBlank(stringValue(warning.get("code")), stringValue(warning.get("riskType")), "REVIEW_WARNING");
        String message = firstNonBlank(stringValue(warning.get("message")), stringValue(warning.get("title")), stringValue(warning.get("reason")));
        addReviewWarning(warnings, code, message, warning.get("evidence"), warning.getOrDefault("severity", "medium"));
    }

    private void addReviewWarning(List<Map<String, Object>> warnings, String code, String message, Object evidence, Object severity) {
        if (message.isBlank()) {
            return;
        }
        String normalizedCode = stringValue(code).toUpperCase(Locale.ROOT);
        String normalizedEvidence = evidenceText(evidence);
        for (Map<String, Object> existing : warnings) {
            if (normalizedCode.equalsIgnoreCase(stringValue(existing.get("code")))
                    && message.equals(stringValue(existing.get("message")))) {
                return;
            }
        }
        Map<String, Object> warning = new LinkedHashMap<>();
        warning.put("code", normalizedCode);
        warning.put("message", message);
        warning.put("evidence", normalizedEvidence);
        warning.put("severity", firstNonBlank(stringValue(severity), "medium"));
        warning.put("reviewKey", reviewKey(normalizedCode, message, normalizedEvidence));
        warnings.add(warning);
    }

    private void applyReviewResolutions(
            List<Map<String, Object>> checks,
            List<Map<String, Object>> warnings,
            List<Map<String, Object>> schemaErrors,
            List<Map<String, Object>> risks,
            List<Map<String, Object>> resolutions) {
        Map<String, Map<String, Object>> resolutionByKey = new LinkedHashMap<>();
        for (Map<String, Object> resolution : resolutions) {
            String key = stringValue(resolution.get("reviewKey"));
            if (!key.isBlank() && "Resolved".equalsIgnoreCase(stringValue(resolution.get("status")))) {
                resolutionByKey.put(key, resolution);
            }
        }
        checks.forEach(row -> applyReviewResolution(row, resolutionByKey));
        warnings.forEach(row -> applyReviewResolution(row, resolutionByKey));
        schemaErrors.forEach(row -> applyReviewResolution(row, resolutionByKey));
        risks.forEach(row -> applyReviewResolution(row, resolutionByKey));
    }

    private void applyReviewResolution(Map<String, Object> row, Map<String, Map<String, Object>> resolutionByKey) {
        String key = reviewKey(row);
        row.put("reviewKey", key);
        Map<String, Object> resolution = resolutionByKey.get(key);
        if (resolution == null) {
            return;
        }
        row.put("reviewStatus", "Resolved");
        row.put("resolvedBy", resolution.get("resolvedBy"));
        row.put("resolvedAt", resolution.get("resolvedAt"));
        if (resolution.containsKey("note")) {
            row.put("resolutionNote", resolution.get("note"));
        }
    }

    private boolean reviewResolved(Map<String, Object> row) {
        return "Resolved".equalsIgnoreCase(stringValue(row.get("reviewStatus")));
    }

    private String reviewKey(Map<String, Object> row) {
        String explicit = stringValue(row.get("reviewKey"));
        if (!explicit.isBlank()) {
            return explicit;
        }
        String code = firstNonBlank(stringValue(row.get("code")), stringValue(row.get("riskType")), stringValue(row.get("type")), "REVIEW_ITEM");
        String message = firstNonBlank(
                stringValue(row.get("message")),
                stringValue(row.get("title")),
                stringValue(row.get("reason")),
                stringValue(row.get("recommendation")));
        return reviewKey(code, message, row.get("evidence"));
    }

    private String reviewKey(Object code, Object message, Object evidence) {
        String normalizedCode = firstNonBlank(stringValue(code), "REVIEW_ITEM").toUpperCase(Locale.ROOT);
        String normalizedMessage = compactSpaces(stringValue(message));
        String normalizedEvidence = evidenceText(evidence);
        String raw = normalizedCode + "|" + normalizedMessage + "|" + normalizedEvidence;
        return safeToken(normalizedCode) + "_" + Integer.toHexString(raw.hashCode());
    }

    private void removeReviewWarning(List<Map<String, Object>> warnings, String code) {
        warnings.removeIf(row -> code.equalsIgnoreCase(stringValue(row.get("code"))));
    }

    private Map<String, Object> bestRelation(Map<String, Object> extraction) {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(listOfMaps(extraction.get("relationCandidates")));
        rows.addAll(listOfMaps(extraction.get("relations")));
        Map<String, Object> best = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            if (best.isEmpty() || doubleValue(row.get("confidence")) > doubleValue(best.get("confidence"))) {
                best = row;
            }
        }
        return best;
    }

    private Map<String, Object> targetDocumentForRelation(Map<String, Object> relation) {
        String targetDocumentId = stringValue(relation.get("targetDocumentId"));
        if (targetDocumentId.isBlank()) {
            return Map.of();
        }
        for (Map<String, Object> extraction : rawExtractions()) {
            normalizeContractKnowledge(extraction);
            Map<String, Object> document = documentOf(extraction);
            if (targetDocumentId.equals(stringValue(document.get("documentId")))) {
                return document;
            }
        }
        return Map.of();
    }

    private BigDecimal decimalValue(Object value) {
        String raw = stringValue(value)
                .replace(",", "")
                .replace("¥", "")
                .replace("￥", "")
                .replace("元", "");
        Matcher matcher = NUMBER_PATTERN.matcher(raw);
        if (!matcher.find()) {
            return null;
        }
        try {
            return new BigDecimal(matcher.group());
        } catch (Exception exc) {
            return null;
        }
    }

    private BigDecimal rateValue(Object value) {
        String raw = stringValue(value).replace(",", "");
        Matcher matcher = NUMBER_PATTERN.matcher(raw);
        if (!matcher.find()) {
            return null;
        }
        try {
            BigDecimal rate = new BigDecimal(matcher.group());
            if (raw.contains("%") || rate.compareTo(BigDecimal.ONE) > 0) {
                rate = rate.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
            }
            return rate;
        } catch (Exception exc) {
            return null;
        }
    }

    private boolean decimalClose(BigDecimal left, BigDecimal right, BigDecimal tolerance) {
        if (left == null || right == null) {
            return false;
        }
        return left.subtract(right).abs().compareTo(tolerance) <= 0;
    }

    private BigDecimal sumDecimalField(List<Map<String, Object>> rows, String field) {
        BigDecimal sum = BigDecimal.ZERO;
        boolean found = false;
        for (Map<String, Object> row : rows) {
            BigDecimal value = decimalValue(row.get(field));
            if (value != null) {
                sum = sum.add(value);
                found = true;
            }
        }
        return found ? sum : null;
    }

    private String normalizedDate(Object value) {
        String raw = stringValue(value);
        if (raw.isBlank()) {
            return "";
        }
        Matcher chinese = CHINESE_DATE.matcher(raw);
        if (chinese.find()) {
            return "%s-%02d-%02d".formatted(chinese.group(1), Integer.parseInt(chinese.group(2)), Integer.parseInt(chinese.group(3)));
        }
        Matcher iso = Pattern.compile("(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})").matcher(raw);
        if (iso.find()) {
            return "%s-%02d-%02d".formatted(iso.group(1), Integer.parseInt(iso.group(2)), Integer.parseInt(iso.group(3)));
        }
        return "";
    }

    private int monthsValue(Object value) {
        String raw = stringValue(value);
        Matcher matcher = NUMBER_PATTERN.matcher(raw);
        if (!matcher.find()) {
            return -1;
        }
        int number = new BigDecimal(matcher.group()).intValue();
        if (raw.contains("年")) {
            return number * 12;
        }
        return number;
    }

    private String evidenceText(Object evidence) {
        if (evidence instanceof Map<?, ?> || evidence instanceof List<?>) {
            return jsonString(evidence);
        }
        return stringValue(evidence);
    }

    private String fieldEvidence(Map<String, Object> contract, String field) {
        Map<String, Object> evidence = mapValue(contract.get("evidence"));
        Map<String, Object> fieldEvidence = mapValue(evidence.get(field));
        return firstNonBlank(
                stringValue(fieldEvidence.get("source")),
                stringValue(fieldEvidence.get("label")),
                stringValue(contract.get(field)));
    }

    private Map<String, Object> findExisting(String targetType, String labelProperty, String label) {
        if (label == null || label.isBlank()) {
            return Map.of();
        }
        String query = """
                PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>
                SELECT ?entity ?label
                WHERE {
                  ?entity a bm:%s ;
                          bm:%s ?label .
                }
                LIMIT 1000
                """.formatted(targetType, labelProperty);
        try (var connection = repository.getConnection()) {
            var tupleQuery = connection.prepareTupleQuery(QueryLanguage.SPARQL, query);
            try (var result = tupleQuery.evaluate()) {
                while (result.hasNext()) {
                    var row = result.next();
                    String found = row.getValue("label") == null ? "" : row.getValue("label").stringValue();
                    if (sameBusinessLabel(labelProperty, found, label)) {
                        Map<String, Object> link = new LinkedHashMap<>();
                        link.put("targetType", targetType);
                        link.put("targetKey", localEntityKey(row.getValue("entity").stringValue()));
                        link.put("targetLabel", found);
                        link.put("status", "matched");
                        link.put("confidence", 0.98);
                        link.put("reason", "按名称精确匹配");
                        return link;
                    }
                }
            }
        }
        return Map.of();
    }

    private Model contractModel(List<Map<String, Object>> extractions) {
        ValueFactory vf = SimpleValueFactory.getInstance();
        Model model = new LinkedHashModel();
        Namespace bmNs = new SimpleNamespace("bm", NAMESPACE);
        model.setNamespace(bmNs);
        model.setNamespace(new SimpleNamespace("rdf", RDF.NAMESPACE));
        model.setNamespace(new SimpleNamespace("rdfs", RDFS.NAMESPACE));
        model.setNamespace(new SimpleNamespace("xsd", XSD.NAMESPACE));
        addBridgeSchema(model, vf);
        Map<String, Resource> canonicalContractsByNo = businessContractsByContractNo(vf);
        Map<String, Map<String, Map<String, Object>>> effectiveTermsByBundle = effectiveTermsByBundle(extractions);
        Map<String, Boolean> emittedEffectiveBundles = new LinkedHashMap<>();

        for (Map<String, Object> extraction : extractions) {
            normalizeContractKnowledge(extraction);
            validateAndReviewExtraction(extraction);
            Map<String, Object> extracted = mapValue(extraction.get("extracted"));
            Map<String, Object> bundle = mapValue(extracted.get("bundle"));
            Map<String, Object> document = mapValue(extracted.get("document"));
            Map<String, Object> contract = mapValue(extracted.get("contract"));
            List<Map<String, Object>> lines = listOfMaps(extracted.get("lines"));
            List<Map<String, Object>> payments = listOfMaps(extracted.get("paymentMilestones"));
            List<Map<String, Object>> deliveries = listOfMaps(extracted.get("deliveryMilestones"));
            List<Map<String, Object>> serviceLevels = listOfMaps(extracted.get("serviceLevelCommitments"));
            List<Map<String, Object>> changeEvents = listOfMaps(extracted.get("changeEvents"));
            List<Map<String, Object>> clauseFacts = listOfMaps(extracted.get("clauseFacts"));
            List<Map<String, Object>> risks = listOfMaps(extracted.get("risks"));
            List<Map<String, Object>> reviewWarnings = listOfMaps(extracted.get("reviewWarnings"));
            Map<String, Object> verification = mapValue(extracted.get("verification"));
            List<Map<String, Object>> verificationChecks = listOfMaps(verification.get("checks"));
            List<Map<String, Object>> relations = confirmedRelations(extraction);
            String contractId = stringValue(contract.get("contractId"));
            String bundleId = stringValue(bundle.get("bundleId"));
            Map<String, Object> effectiveBundle = effectiveBundle(bundle, effectiveTermsByBundle.get(bundleId));
            Resource bundleUri = entity(vf, "ContractBundle:" + effectiveBundle.get("bundleId"));
            addType(model, vf, bundleUri, "ContractBundle", stringValue(bundle.get("bundleName")));
            addLiteralProperties(model, vf, bundleUri, effectiveBundle, mapping(
                    "bundleId", "hasBundleId",
                    "bundleName", "hasBundleName",
                    "customerName", "hasCustomerName",
                    "projectName", "hasProjectName",
                    "primaryContractNo", "hasPrimaryContractNo",
                    "currentStatus", "hasCurrentStatus",
                    "totalEffectiveAmount", "hasTotalEffectiveAmount",
                    "effectiveDeliveryDate", "hasEffectiveDeliveryDate"));

            Resource documentUri = entity(vf, "ContractDocument:" + document.get("documentId"));
            addType(model, vf, documentUri, "ContractDocument", stringValue(document.get("documentName")));
            addLiteralProperties(model, vf, documentUri, document, mapping(
                    "documentId", "hasDocumentId",
                    "documentType", "hasDocumentType",
                    "documentName", "hasDocumentName",
                    "sourceFileName", "hasSourceFileName",
                    "contractNo", "hasContractNo",
                    "originalContractNo", "hasOriginalContractNo",
                    "primaryContractNo", "hasPrimaryContractNo",
                    "customerName", "hasCustomerName",
                    "supplierName", "hasSupplierName",
                    "projectName", "hasProjectName",
                    "signingDate", "hasSigningDate",
                    "status", "hasDocumentStatus"));
            model.add(bundleUri, iri(vf, "hasDocument"), documentUri);
            model.add(documentUri, iri(vf, "belongsToBundle"), bundleUri);

            Resource contractUri = entity(vf, "ProcurementContract:" + contractId);
            addType(model, vf, contractUri, "ProcurementContract", "采购合同 " + contractId);
            addLiteralProperties(model, vf, contractUri, contract, mapping(
                    "contractId", "hasContractId",
                    "contractName", "hasContractName",
                    "contractType", "hasContractType",
                    "projectName", "hasProjectName",
                    "buyerName", "hasBuyerName",
                    "buyerAddress", "hasBuyerAddress",
                    "buyerContact", "hasBuyerContact",
                    "buyerEmail", "hasBuyerEmail",
                    "buyerPhone", "hasBuyerPhone",
                    "currency", "hasCurrency",
                    "totalUntaxedAmount", "hasTotalUntaxedAmount",
                    "totalTaxIncludedAmount", "hasTotalTaxIncludedAmount",
                    "phaseOneTaxIncludedAmount", "hasPhaseOneTaxIncludedAmount",
                    "phaseTwoTaxIncludedAmount", "hasPhaseTwoTaxIncludedAmount",
                    "taxRate", "hasTaxRate",
                    "promisedDeliveryDate", "hasPromisedDeliveryDate",
                    "warrantyMonths", "hasWarrantyMonths",
                    "supplierBankAccount", "hasSupplierBankAccount",
                    "supplierBankName", "hasSupplierBankName",
                    "supplierBankRoutingNo", "hasSupplierBankRoutingNo",
                    "sourceDocument", "hasSourceDocument"));
            model.add(documentUri, iri(vf, "representsContract"), contractUri);
            model.add(contractUri, iri(vf, "hasContractDocument"), documentUri);
            Resource bundleContractUri = canonicalBusinessContractForBundle(canonicalContractsByNo, bundle, document, contract);
            Resource documentContractUri = canonicalBusinessContractForDocument(canonicalContractsByNo, document, contract);
            if (bundleContractUri != null) {
                model.add(bundleUri, iri(vf, "hasBusinessContract"), bundleContractUri);
            }
            if (documentContractUri != null) {
                model.add(documentUri, iri(vf, "evidences"), documentContractUri);
                model.add(contractUri, iri(vf, "sameCanonicalEntity"), documentContractUri);
            }
            if (!bundleId.isBlank() && !emittedEffectiveBundles.containsKey(bundleId)) {
                addEffectiveTerms(model, vf, bundleUri, effectiveTermsByBundle.get(bundleId));
                emittedEffectiveBundles.put(bundleId, true);
            }

            for (Map<String, Object> line : lines) {
                Resource lineUri = entity(vf, "ContractLine:" + line.get("lineId"));
                addType(model, vf, lineUri, "ContractLine", "合同明细 " + line.get("moduleName"));
                addLiteralProperties(model, vf, lineUri, line, mapping(
                        "lineId", "hasLineId",
                        "phase", "hasPhase",
                        "lineCategory", "hasLineCategory",
                        "moduleName", "hasModuleName",
                        "quantity", "hasQuantity",
                        "unitPriceUntaxed", "hasUnitPriceUntaxed",
                        "amountUntaxed", "hasAmountUntaxed",
                        "taxRate", "hasTaxRate",
                        "amountTaxIncluded", "hasAmountTaxIncluded",
                        "remark", "hasRemark"));
                model.add(contractUri, iri(vf, "hasContractLine"), lineUri);
                model.add(lineUri, iri(vf, "belongsToContract"), contractUri);
            }

            for (Map<String, Object> payment : payments) {
                Resource paymentUri = entity(vf, "PaymentMilestone:" + payment.get("milestoneId"));
                addType(model, vf, paymentUri, "PaymentMilestone", "付款节点 " + payment.get("sequence"));
                addLiteralProperties(model, vf, paymentUri, payment, mapping(
                        "milestoneId", "hasMilestoneId",
                        "phase", "hasPhase",
                        "sequence", "hasSequence",
                        "triggerCondition", "hasTriggerCondition",
                        "percentage", "hasPercentage",
                        "basisAmountTaxIncluded", "hasBasisAmountTaxIncluded",
                        "amountTaxIncluded", "hasAmountTaxIncluded",
                        "paymentMethod", "hasPaymentMethod"));
                model.add(contractUri, iri(vf, "hasPaymentMilestone"), paymentUri);
                model.add(paymentUri, iri(vf, "belongsToContract"), contractUri);
            }

            for (Map<String, Object> delivery : deliveries) {
                Resource deliveryUri = entity(vf, "DeliveryMilestone:" + delivery.get("milestoneId"));
                addType(model, vf, deliveryUri, "DeliveryMilestone", "交付节点 " + delivery.get("name"));
                addLiteralProperties(model, vf, deliveryUri, delivery, mapping(
                        "milestoneId", "hasMilestoneId",
                        "name", "hasMilestoneName",
                        "dueDate", "hasDueDate",
                        "responsibleParty", "hasResponsibleParty",
                        "sourceClause", "hasSourceClause"));
                model.add(contractUri, iri(vf, "hasDeliveryMilestone"), deliveryUri);
                model.add(deliveryUri, iri(vf, "belongsToContract"), contractUri);
            }

            for (Map<String, Object> sla : serviceLevels) {
                Resource slaUri = entity(vf, "ServiceLevelCommitment:" + sla.get("commitmentId"));
                addType(model, vf, slaUri, "ServiceLevelCommitment", "服务承诺 " + sla.get("name"));
                addLiteralProperties(model, vf, slaUri, sla, mapping(
                        "commitmentId", "hasCommitmentId",
                        "name", "hasCommitmentName",
                        "condition", "hasCondition",
                        "responseHours", "hasResponseHours",
                        "resolveHours", "hasResolveHours",
                        "onsiteHours", "hasOnsiteHours",
                        "trainingSessions", "hasTrainingSessions",
                        "warrantyMonths", "hasWarrantyMonths"));
                model.add(contractUri, iri(vf, "hasServiceLevelCommitment"), slaUri);
                model.add(slaUri, iri(vf, "belongsToContract"), contractUri);
            }

            for (int i = 0; i < changeEvents.size(); i++) {
                addChangeEvent(model, vf, documentUri, contractUri, changeEvents.get(i), stringValue(document.get("documentId")), i + 1);
            }
            for (int i = 0; i < clauseFacts.size(); i++) {
                addClauseFact(model, vf, documentUri, contractUri, clauseFacts.get(i), stringValue(document.get("documentId")), i + 1);
            }
            for (int i = 0; i < risks.size(); i++) {
                addRiskFinding(model, vf, documentUri, contractUri, risks.get(i), stringValue(document.get("documentId")), i + 1);
            }
            for (int i = 0; i < reviewWarnings.size(); i++) {
                addReviewWarningFact(model, vf, documentUri, contractUri, reviewWarnings.get(i), stringValue(document.get("documentId")), i + 1);
            }
            for (int i = 0; i < verificationChecks.size(); i++) {
                addVerificationCheck(model, vf, documentUri, contractUri, verificationChecks.get(i), stringValue(document.get("documentId")), i + 1);
            }

            for (Map<String, Object> relation : relations) {
                addDocumentRelation(model, vf, relation);
            }
        }
        return model;
    }

    private void addBridgeSchema(Model model, ValueFactory vf) {
        Resource contractClass = iri(vf, "Contract");
        model.add(contractClass, RDF.TYPE, OWL.CLASS);
        model.add(contractClass, RDFS.LABEL, vf.createLiteral("业务合同", "zh"));
        addBridgeObjectProperty(model, vf, "hasBusinessContract", "ContractBundle", "Contract", "对应业务合同");
        addBridgeObjectProperty(model, vf, "evidences", "ContractDocument", "Contract", "佐证业务合同");
        addBridgeObjectProperty(model, vf, "sameCanonicalEntity", "ProcurementContract", "Contract", "同一规范实体");
    }

    private void addBridgeObjectProperty(Model model, ValueFactory vf, String property, String domain, String range, String label) {
        Resource predicate = iri(vf, property);
        model.add(predicate, RDF.TYPE, OWL.OBJECTPROPERTY);
        model.add(predicate, RDFS.DOMAIN, iri(vf, domain));
        model.add(predicate, RDFS.RANGE, iri(vf, range));
        model.add(predicate, RDFS.LABEL, vf.createLiteral(label, "zh"));
    }

    private Map<String, Resource> businessContractsByContractNo(ValueFactory vf) {
        Map<String, Resource> result = new LinkedHashMap<>();
        String sparql = """
                PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>
                SELECT ?contract ?contractNo
                WHERE {
                  ?contract a bm:Contract ;
                            bm:hasContractNo ?contractNo .
                }
                """;
        try (var connection = repository.getConnection()) {
            var query = connection.prepareTupleQuery(QueryLanguage.SPARQL, sparql);
            try (var rows = query.evaluate()) {
                while (rows.hasNext()) {
                    var row = rows.next();
                    String contractNo = row.getValue("contractNo") == null ? "" : row.getValue("contractNo").stringValue();
                    String contractUri = row.getValue("contract") == null ? "" : row.getValue("contract").stringValue();
                    if (!contractNo.isBlank() && !contractUri.isBlank()) {
                        result.put(contractNo, vf.createIRI(contractUri));
                    }
                }
            }
        } catch (Exception ignored) {
            // Bridge edges are best-effort; contract intake RDF must still be publishable without an active business graph.
        }
        return result;
    }

    private Resource canonicalBusinessContractForBundle(
            Map<String, Resource> contractsByNo,
            Map<String, Object> bundle,
            Map<String, Object> document,
            Map<String, Object> contract) {
        return firstBusinessContract(contractsByNo,
                bundle.get("primaryContractNo"),
                document.get("primaryContractNo"),
                document.get("originalContractNo"),
                contract.get("originalContractNo"),
                contract.get("contractId"),
                document.get("contractNo"));
    }

    private Resource canonicalBusinessContractForDocument(
            Map<String, Resource> contractsByNo,
            Map<String, Object> document,
            Map<String, Object> contract) {
        return firstBusinessContract(contractsByNo,
                document.get("contractNo"),
                contract.get("contractId"),
                document.get("originalContractNo"),
                document.get("primaryContractNo"),
                contract.get("originalContractNo"));
    }

    private Resource firstBusinessContract(Map<String, Resource> contractsByNo, Object... candidates) {
        for (Object candidate : candidates) {
            String value = stringValue(candidate);
            if (value.isBlank()) {
                continue;
            }
            Resource exact = contractsByNo.get(value);
            if (exact != null) {
                return exact;
            }
        }
        return null;
    }

    private void addChangeEvent(
            Model model,
            ValueFactory vf,
            Resource documentUri,
            Resource contractUri,
            Map<String, Object> event,
            String documentId,
            int index) {
        Resource eventUri = entity(vf, "ContractChangeEvent:" + documentId + "_" + index + "_" + safeToken(firstNonBlank(
                stringValue(event.get("title")), stringValue(event.get("changeType")))));
        addType(model, vf, eventUri, "ContractChangeEvent", stringValue(event.get("title")));
        addLiteralProperties(model, vf, eventUri, event, mapping(
                "changeType", "hasChangeType",
                "title", "hasTitle",
                "affectedClause", "hasAffectedClause",
                "beforeValue", "hasBeforeValue",
                "afterValue", "hasAfterValue",
                "impact", "hasImpact",
                "confidence", "hasConfidence",
                "evidence", "hasEvidence",
                "requiresReview", "requiresReview"));
        model.add(documentUri, iri(vf, "hasChangeEvent"), eventUri);
        model.add(contractUri, iri(vf, "hasChangeEvent"), eventUri);
        model.add(eventUri, iri(vf, "belongsToContractDocument"), documentUri);
        model.add(eventUri, iri(vf, "belongsToContract"), contractUri);
    }

    private void addClauseFact(
            Model model,
            ValueFactory vf,
            Resource documentUri,
            Resource contractUri,
            Map<String, Object> fact,
            String documentId,
            int index) {
        Resource factUri = entity(vf, "ContractClauseFact:" + documentId + "_" + index + "_" + safeToken(firstNonBlank(
                stringValue(fact.get("title")), stringValue(fact.get("factType")))));
        addType(model, vf, factUri, "ContractClauseFact", stringValue(fact.get("title")));
        addLiteralProperties(model, vf, factUri, fact, mapping(
                "factType", "hasFactType",
                "title", "hasTitle",
                "value", "hasFactValue",
                "party", "hasParty",
                "deadline", "hasDeadline",
                "amount", "hasAmount",
                "confidence", "hasConfidence",
                "evidence", "hasEvidence",
                "requiresReview", "requiresReview"));
        model.add(documentUri, iri(vf, "hasClauseFact"), factUri);
        model.add(contractUri, iri(vf, "hasClauseFact"), factUri);
        model.add(factUri, iri(vf, "belongsToContractDocument"), documentUri);
        model.add(factUri, iri(vf, "belongsToContract"), contractUri);
    }

    private void addRiskFinding(
            Model model,
            ValueFactory vf,
            Resource documentUri,
            Resource contractUri,
            Map<String, Object> risk,
            String documentId,
            int index) {
        Resource riskUri = entity(vf, "ContractRiskFinding:" + documentId + "_" + index + "_" + safeToken(firstNonBlank(
                stringValue(risk.get("title")), stringValue(risk.get("riskType")))));
        addType(model, vf, riskUri, "ContractRiskFinding", stringValue(risk.get("title")));
        addLiteralProperties(model, vf, riskUri, risk, mapping(
                "riskType", "hasRiskType",
                "title", "hasTitle",
                "severity", "hasSeverity",
                "reason", "hasReason",
                "evidence", "hasEvidence",
                "recommendation", "hasRecommendation"));
        model.add(documentUri, iri(vf, "hasRiskFinding"), riskUri);
        model.add(contractUri, iri(vf, "hasRiskFinding"), riskUri);
        model.add(riskUri, iri(vf, "belongsToContractDocument"), documentUri);
        model.add(riskUri, iri(vf, "belongsToContract"), contractUri);
    }

    private void addReviewWarningFact(
            Model model,
            ValueFactory vf,
            Resource documentUri,
            Resource contractUri,
            Map<String, Object> warning,
            String documentId,
            int index) {
        Resource warningUri = entity(vf, "ContractReviewWarning:" + documentId + "_" + index + "_" + safeToken(firstNonBlank(
                stringValue(warning.get("code")), stringValue(warning.get("message")))));
        addType(model, vf, warningUri, "ContractReviewWarning", stringValue(warning.get("message")));
        addLiteralProperties(model, vf, warningUri, warning, mapping(
                "code", "hasWarningCode",
                "message", "hasMessage",
                "severity", "hasSeverity",
                "evidence", "hasEvidence"));
        model.add(documentUri, iri(vf, "hasReviewWarning"), warningUri);
        model.add(contractUri, iri(vf, "hasReviewWarning"), warningUri);
        model.add(warningUri, iri(vf, "belongsToContractDocument"), documentUri);
        model.add(warningUri, iri(vf, "belongsToContract"), contractUri);
    }

    private void addVerificationCheck(
            Model model,
            ValueFactory vf,
            Resource documentUri,
            Resource contractUri,
            Map<String, Object> check,
            String documentId,
            int index) {
        Resource checkUri = entity(vf, "ContractVerificationCheck:" + documentId + "_" + index + "_" + safeToken(firstNonBlank(
                stringValue(check.get("code")), stringValue(check.get("message")))));
        addType(model, vf, checkUri, "ContractVerificationCheck", stringValue(check.get("message")));
        addLiteralProperties(model, vf, checkUri, check, mapping(
                "code", "hasCheckCode",
                "status", "hasCheckStatus",
                "message", "hasMessage",
                "evidence", "hasEvidence"));
        model.add(documentUri, iri(vf, "hasVerificationCheck"), checkUri);
        model.add(contractUri, iri(vf, "hasVerificationCheck"), checkUri);
        model.add(checkUri, iri(vf, "belongsToContractDocument"), documentUri);
        model.add(checkUri, iri(vf, "belongsToContract"), contractUri);
    }

    private List<Map<String, Object>> confirmedRelations(Map<String, Object> extraction) {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(listOfMaps(extraction.get("relations")));
        rows.addAll(listOfMaps(extraction.get("relationCandidates")));
        Map<String, Map<String, Object>> unique = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            if ("Confirmed".equalsIgnoreCase(stringValue(row.get("status")))) {
                unique.put(stringValue(row.get("relationId")), row);
            }
        }
        return new ArrayList<>(unique.values());
    }

    private void addDocumentRelation(Model model, ValueFactory vf, Map<String, Object> relation) {
        String relationId = stringValue(relation.get("relationId"));
        String relationType = stringValue(relation.get("relationType"));
        Resource relationUri = entity(vf, "ContractDocumentRelation:" + relationId);
        Resource sourceUri = entity(vf, "ContractDocument:" + relation.get("sourceDocumentId"));
        Resource targetUri = entity(vf, "ContractDocument:" + relation.get("targetDocumentId"));
        addType(model, vf, relationUri, "ContractDocumentRelation", "合同文件关系 " + relationType);
        addLiteralProperties(model, vf, relationUri, relation, mapping(
                "relationId", "hasRelationId",
                "relationType", "hasRelationType",
                "confidence", "hasConfidence",
                "status", "hasRelationStatus",
                "confirmedBy", "hasConfirmedBy",
                "confirmedAt", "hasConfirmedAt"));
        addLiteral(model, vf, relationUri, "hasEvidence", jsonString(relation.get("evidence")));
        model.add(relationUri, iri(vf, "hasSourceContractDocument"), sourceUri);
        model.add(relationUri, iri(vf, "hasTargetContractDocument"), targetUri);
        model.add(sourceUri, iri(vf, relationType), targetUri);
        if (!isBlank(relation.get("bundleId"))) {
            model.add(relationUri, iri(vf, "belongsToBundle"), entity(vf, "ContractBundle:" + relation.get("bundleId")));
        }
    }

    private Map<String, Object> effectiveBundle(Map<String, Object> bundle, Map<String, Map<String, Object>> terms) {
        Map<String, Object> result = new LinkedHashMap<>(bundle);
        if (terms == null) {
            return result;
        }
        Map<String, Object> amount = terms.get("effective_amount");
        Map<String, Object> delivery = terms.get("delivery_due_date");
        if (amount != null) {
            result.put("totalEffectiveAmount", amount.get("currentValue"));
        }
        if (delivery != null) {
            result.put("effectiveDeliveryDate", delivery.get("currentValue"));
        }
        return result;
    }

    private Map<String, Map<String, Map<String, Object>>> effectiveTermsByBundle(List<Map<String, Object>> extractions) {
        Map<String, Map<String, Map<String, Object>>> result = new LinkedHashMap<>();
        for (Map<String, Object> extraction : extractions) {
            normalizeContractKnowledge(extraction);
            Map<String, Object> extracted = mapValue(extraction.get("extracted"));
            Map<String, Object> bundle = mapValue(extracted.get("bundle"));
            Map<String, Object> document = mapValue(extracted.get("document"));
            Map<String, Object> contract = mapValue(extracted.get("contract"));
            String bundleId = stringValue(bundle.get("bundleId"));
            if (bundleId.isBlank()) {
                continue;
            }
            Map<String, Map<String, Object>> bundleTerms = result.computeIfAbsent(bundleId, ignored -> new LinkedHashMap<>());
            considerEffectiveTerm(bundleTerms, bundleId, document, extraction, "effective_amount", "含税总金额", contract.get("totalTaxIncludedAmount"));
            considerEffectiveTerm(bundleTerms, bundleId, document, extraction, "delivery_due_date", "约定交付日期", contract.get("promisedDeliveryDate"));
            considerEffectiveTerm(bundleTerms, bundleId, document, extraction, "warranty_months", "质保月数", contract.get("warrantyMonths"));
        }
        return result;
    }

    private void considerEffectiveTerm(
            Map<String, Map<String, Object>> bundleTerms,
            String bundleId,
            Map<String, Object> document,
            Map<String, Object> extraction,
            String termType,
            String label,
            Object currentValue) {
        if (isBlank(currentValue)) {
            return;
        }
        String documentType = stringValue(document.get("documentType"));
        String sourceDate = firstNonBlank(
                stringValue(document.get("signingDate")),
                stringValue(extraction.get("confirmedAt")),
                stringValue(extraction.get("updatedAt")),
                stringValue(extraction.get("uploadedAt")));
        Map<String, Object> term = new LinkedHashMap<>();
        term.put("termId", bundleId + "_" + termType);
        term.put("bundleId", bundleId);
        term.put("termType", termType);
        term.put("label", label);
        term.put("currentValue", currentValue);
        term.put("sourceDocumentId", document.get("documentId"));
        term.put("sourceDocumentName", document.get("documentName"));
        term.put("sourceDocumentType", documentType);
        term.put("sourceDate", sourceDate);
        term.put("evidence", "来源文件：" + firstNonBlank(stringValue(document.get("documentName")), stringValue(document.get("sourceFileName")))
                + "（" + documentType + "）");
        term.put("_priority", effectiveTermPriority(documentType, termType));

        Map<String, Object> existing = bundleTerms.get(termType);
        if (existing == null
                || intValue(term.get("_priority"), 0) > intValue(existing.get("_priority"), 0)
                || (intValue(term.get("_priority"), 0) == intValue(existing.get("_priority"), 0)
                && stringValue(term.get("sourceDate")).compareTo(stringValue(existing.get("sourceDate"))) > 0)) {
            bundleTerms.put(termType, term);
        }
    }

    private int effectiveTermPriority(String documentType, String termType) {
        if ("warranty_months".equals(termType) && "ServiceAgreement".equals(documentType)) {
            return 400;
        }
        return switch (documentType) {
            case "ChangeAgreement", "SupplementalAgreement" -> 300;
            case "TechnicalAgreement" -> 250;
            case "ServiceAgreement" -> 220;
            case "MainContract" -> 100;
            default -> 50;
        };
    }

    private void addEffectiveTerms(Model model, ValueFactory vf, Resource bundleUri, Map<String, Map<String, Object>> terms) {
        if (terms == null || terms.isEmpty()) {
            return;
        }
        for (Map<String, Object> term : terms.values()) {
            addEffectiveTerm(model, vf, bundleUri, term);
        }
    }

    private void addEffectiveTerm(Model model, ValueFactory vf, Resource bundleUri, Map<String, Object> term) {
        String termId = stringValue(term.get("termId"));
        Object currentValue = term.get("currentValue");
        if (termId.isBlank() || isBlank(currentValue)) {
            return;
        }
        Resource termUri = entity(vf, "EffectiveContractTerm:" + termId);
        addType(model, vf, termUri, "EffectiveContractTerm", stringValue(term.get("label")));
        addLiteral(model, vf, termUri, "hasTermId", termId);
        addLiteral(model, vf, termUri, "hasTermType", term.get("termType"));
        addLiteral(model, vf, termUri, "hasCurrentValue", currentValue);
        addLiteral(model, vf, termUri, "hasEvidence", term.get("evidence"));
        model.add(termUri, iri(vf, "appliesToBundle"), bundleUri);
        if (!isBlank(term.get("sourceDocumentId"))) {
            model.add(termUri, iri(vf, "hasTermSourceDocument"), entity(vf, "ContractDocument:" + term.get("sourceDocumentId")));
        }
        model.add(bundleUri, iri(vf, "hasEffectiveTerm"), termUri);
    }

    private void addLiteralProperties(Model model, ValueFactory vf, Resource subject, Map<String, Object> values, Map<String, String> mapping) {
        for (var entry : mapping.entrySet()) {
            addLiteral(model, vf, subject, entry.getValue(), values.get(entry.getKey()));
        }
    }

    private void addType(Model model, ValueFactory vf, Resource subject, String className, String label) {
        model.add(subject, RDF.TYPE, iri(vf, className));
        if (!label.isBlank()) {
            model.add(subject, RDFS.LABEL, vf.createLiteral(label, "zh"));
        }
    }

    private void addLiteral(Model model, ValueFactory vf, Resource subject, String property, Object value) {
        if (isBlank(value)) {
            return;
        }
        String raw = stringValue(value);
        String normalizedProperty = property.toLowerCase(Locale.ROOT);
        boolean identifierLike = normalizedProperty.contains("id")
                || normalizedProperty.contains("phone")
                || normalizedProperty.contains("account")
                || normalizedProperty.contains("routing");
        if (raw.matches("\\d{4}-\\d{2}-\\d{2}")) {
            model.add(subject, iri(vf, property), vf.createLiteral(raw, XSD.DATE));
        } else if (!identifierLike && raw.matches("-?\\d+")) {
            model.add(subject, iri(vf, property), vf.createLiteral(Integer.parseInt(raw)));
        } else if (!identifierLike && raw.matches("-?\\d+\\.\\d+")) {
            model.add(subject, iri(vf, property), vf.createLiteral(new BigDecimal(raw)));
        } else {
            model.add(subject, iri(vf, property), vf.createLiteral(raw));
        }
    }

    private Resource entity(ValueFactory vf, String objectKey) {
        String safe = objectKey == null ? "Unknown" : objectKey.replace(":", "_").replaceAll("[^A-Za-z0-9_\\-]", "_");
        return iri(vf, safe);
    }

    private org.eclipse.rdf4j.model.IRI iri(ValueFactory vf, String local) {
        return vf.createIRI(NAMESPACE + local);
    }

    private void writeModel(Model model) {
        writeModel(model, contractInstancesPath);
    }

    private void writeModel(Model model, Path targetPath) {
        try {
            Files.createDirectories(targetPath.getParent());
            StringWriter writer = new StringWriter();
            Rio.write(model, writer, RDFFormat.TURTLE);
            Files.writeString(targetPath, writer.toString(), StandardCharsets.UTF_8);
        } catch (Exception exc) {
            throw new IllegalStateException("写入合同实例图谱失败: " + exc.getMessage(), exc);
        }
    }

    private void markPendingPublish(Map<String, Object> extraction, String reason) {
        extraction.put("publishStatus", PUBLISH_STATUS_PENDING);
        extraction.put("publishStatusLabel", "待发布");
        extraction.put("pendingPublishAt", now());
        extraction.put("pendingPublishReason", reason);
    }

    private void markConfirmedPublished(List<Map<String, Object>> confirmed, String publishRunId, Path contractInstancesPath) {
        String publishedAt = now();
        String path = contractInstancesPath.toString();
        for (Map<String, Object> extraction : confirmed) {
            extraction.put("publishStatus", PUBLISH_STATUS_PUBLISHED);
            extraction.put("publishStatusLabel", "已发布");
            extraction.put("publishedAt", publishedAt);
            extraction.put("publishedRunId", publishRunId);
            extraction.put("publishedContractInstancesPath", path);
            extraction.put("updatedAt", publishedAt);
            extraction.remove("pendingPublishAt");
            extraction.remove("pendingPublishReason");
            writeExtraction(extraction);
            upsertCatalog(extraction);
        }
    }

    private Map<String, Object> contractPublishPreviewRow(Map<String, Object> extraction) {
        Map<String, Object> extracted = mapValue(extraction.get("extracted"));
        Map<String, Object> bundle = mapValue(extracted.get("bundle"));
        Map<String, Object> document = mapValue(extracted.get("document"));
        Map<String, Object> contract = mapValue(extracted.get("contract"));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", extraction.get("id"));
        row.put("fileName", extraction.get("fileName"));
        row.put("documentName", firstNonBlank(
                stringValue(document.get("documentName")),
                stringValue(contract.get("contractName")),
                stringValue(extraction.get("fileName"))));
        row.put("documentType", document.getOrDefault("documentType", ""));
        row.put("contractNo", firstNonBlank(
                stringValue(document.get("contractNo")),
                stringValue(contract.get("contractId")),
                stringValue(document.get("originalContractNo"))));
        row.put("bundleId", bundle.getOrDefault("bundleId", ""));
        row.put("projectName", firstNonBlank(
                stringValue(bundle.get("projectName")),
                stringValue(document.get("projectName")),
                stringValue(contract.get("projectName"))));
        row.put("status", extraction.get("status"));
        row.put("publishStatus", extraction.get("publishStatus"));
        row.put("pendingPublishAt", extraction.getOrDefault("pendingPublishAt", ""));
        row.put("publishedRunId", extraction.getOrDefault("publishedRunId", ""));
        row.put("relationCount", confirmedRelations(extraction).size());
        row.put("reviewWarnings", listOfMaps(extracted.get("reviewWarnings")).size());
        row.put("lineItems", listOfMaps(extracted.get("lines")).size());
        row.put("paymentMilestones", listOfMaps(extracted.get("paymentMilestones")).size());
        return row;
    }

    private String extractText(Path file, String originalName) throws Exception {
        String lower = originalName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) {
            try (var document = Loader.loadPDF(file.toFile())) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setSortByPosition(true);
                return stripper.getText(document);
            }
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private void writeExtraction(Map<String, Object> extraction) {
        try {
            Files.createDirectories(extractionDir);
            String id = stringValue(extraction.get("id"));
            Files.writeString(extractionDir.resolve(id + ".json"),
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(extraction),
                    StandardCharsets.UTF_8);
        } catch (Exception exc) {
            throw new IllegalStateException("保存合同抽取结果失败: " + exc.getMessage(), exc);
        }
    }

    private Map<String, Object> readExtraction(String id) {
        Path path = extractionDir.resolve(safeRecordId(id) + ".json");
        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("合同抽取记录不存在: " + id);
        }
        return readJson(path);
    }

    private void upsertCatalog(Map<String, Object> extraction) {
        List<Map<String, Object>> rows = readCatalog();
        String id = stringValue(extraction.get("id"));
        rows.removeIf(row -> id.equals(row.get("id")));
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("id", id);
        summary.put("status", extraction.get("status"));
        summary.put("fileName", extraction.get("fileName"));
        summary.put("uploadedAt", extraction.get("uploadedAt"));
        summary.put("updatedAt", extraction.get("updatedAt"));
        summary.put("publishStatus", extraction.get("publishStatus"));
        summary.put("publishStatusLabel", extraction.get("publishStatusLabel"));
        summary.put("pendingPublishAt", extraction.get("pendingPublishAt"));
        summary.put("pendingPublishReason", extraction.get("pendingPublishReason"));
        summary.put("publishedAt", extraction.get("publishedAt"));
        summary.put("publishedRunId", extraction.get("publishedRunId"));
        summary.put("extracted", extraction.get("extracted"));
        summary.put("llmExtraction", extraction.getOrDefault("llmExtraction", Map.of()));
        summary.put("links", extraction.get("links"));
        summary.put("relationCandidates", extraction.getOrDefault("relationCandidates", List.of()));
        summary.put("relations", extraction.getOrDefault("relations", List.of()));
        rows.add(0, summary);
        try {
            Files.createDirectories(catalogPath.getParent());
            Files.writeString(catalogPath, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(rows), StandardCharsets.UTF_8);
        } catch (Exception exc) {
            throw new IllegalStateException("写入合同目录失败: " + exc.getMessage(), exc);
        }
    }

    private List<Map<String, Object>> readCatalog() {
        if (!Files.isRegularFile(catalogPath)) {
            return new ArrayList<>();
        }
        try {
            return objectMapper.readValue(Files.readString(catalogPath, StandardCharsets.UTF_8), new TypeReference<List<Map<String, Object>>>() {
            });
        } catch (Exception exc) {
            return new ArrayList<>();
        }
    }

    private void removeCatalog(String id) {
        List<Map<String, Object>> rows = readCatalog();
        rows.removeIf(row -> id.equals(stringValue(row.get("id"))));
        try {
            Files.createDirectories(catalogPath.getParent());
            Files.writeString(catalogPath, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(rows), StandardCharsets.UTF_8);
        } catch (Exception exc) {
            throw new IllegalStateException("写入合同目录失败: " + exc.getMessage(), exc);
        }
    }

    private Map<String, Object> readBusinessContext() {
        Map<String, Object> context;
        if (Files.isRegularFile(businessContextPath)) {
            context = readJson(businessContextPath);
        } else {
            context = new LinkedHashMap<>();
        }
        context.putIfAbsent("version", "1.0");
        context.put("customers", listOfMaps(context.get("customers")));
        context.put("projects", listOfMaps(context.get("projects")));
        context.put("bundles", listOfMaps(context.get("bundles")));
        context.putIfAbsent("updatedAt", "");
        return context;
    }

    private void saveBusinessContext(Map<String, Object> context) {
        context.put("version", firstNonBlank(stringValue(context.get("version")), "1.0"));
        context.put("updatedAt", now());
        try {
            Files.createDirectories(businessContextPath.getParent());
            Files.writeString(
                    businessContextPath,
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(context),
                    StandardCharsets.UTF_8);
        } catch (Exception exc) {
            throw new IllegalStateException("写入业务对象管理上下文失败: " + exc.getMessage(), exc);
        }
    }

    private Map<String, Object> existingOrNew(List<Map<String, Object>> rows, String id) {
        Map<String, Object> existing = findById(rows, id);
        if (existing != null) {
            return new LinkedHashMap<>(existing);
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("createdAt", now());
        return row;
    }

    private Map<String, Object> findById(List<Map<String, Object>> rows, String id) {
        if (id.isBlank()) {
            return null;
        }
        for (Map<String, Object> row : rows) {
            if (id.equals(stringValue(row.get("id")))) {
                return row;
            }
        }
        return null;
    }

    private void upsertById(List<Map<String, Object>> rows, Map<String, Object> next) {
        String id = stringValue(next.get("id"));
        rows.removeIf(row -> id.equals(stringValue(row.get("id"))));
        rows.add(next);
    }

    private void copyOptional(Map<String, Object> source, Map<String, Object> target, String... fields) {
        for (String field : fields) {
            if (source.containsKey(field)) {
                target.put(field, stringValue(source.get(field)));
            }
        }
    }

    private void touchBusinessRow(Map<String, Object> row) {
        row.putIfAbsent("createdAt", now());
        row.put("updatedAt", now());
    }

    private int syncExtractionsForBusinessContext(Map<String, Object> context) {
        List<Map<String, Object>> customers = listOfMaps(context.get("customers"));
        List<Map<String, Object>> projects = listOfMaps(context.get("projects"));
        List<Map<String, Object>> bundles = listOfMaps(context.get("bundles"));
        Map<String, Map<String, Object>> customersById = rowsById(customers);
        Map<String, Map<String, Object>> projectsById = rowsById(projects);
        Map<String, Map<String, Object>> bundlesById = rowsById(bundles);

        int changed = 0;
        for (Map<String, Object> extraction : rawExtractions()) {
            if (!applyBusinessContextToExtraction(extraction, customersById, projectsById, bundlesById, bundles)) {
                continue;
            }
            normalizeContractKnowledge(extraction);
            rebuildLinks(extraction);
            refreshRelationCandidates(extraction);
            validateAndReviewExtraction(extraction);
            if ("Confirmed".equalsIgnoreCase(stringValue(extraction.get("status")))) {
                markPendingPublish(extraction, "业务上下文已更新，等待发布中心发布。");
            }
            extraction.put("updatedAt", now());
            writeExtraction(extraction);
            upsertCatalog(extraction);
            changed++;
        }
        if (changed > 0) {
            prepareConfirmedForPublish();
        }
        return changed;
    }

    private boolean applyBusinessContextToExtraction(
            Map<String, Object> extraction,
            Map<String, Map<String, Object>> customersById,
            Map<String, Map<String, Object>> projectsById,
            Map<String, Map<String, Object>> bundlesById,
            List<Map<String, Object>> bundles) {
        Map<String, Object> extracted = mapValue(extraction.get("extracted"));
        if (extracted.isEmpty()) {
            return false;
        }
        Map<String, Object> bundleData = mapValue(extracted.get("bundle"));
        Map<String, Object> document = mapValue(extracted.get("document"));
        Map<String, Object> contract = mapValue(extracted.get("contract"));
        Map<String, Object> bundle = findBusinessBundleForExtraction(bundleData, document, contract, bundlesById, bundles);
        if (bundle == null) {
            return false;
        }

        Map<String, Object> project = projectsById.get(stringValue(bundle.get("projectId")));
        String customerId = firstNonBlank(stringValue(bundle.get("customerId")), stringValue(project == null ? "" : project.get("customerId")));
        Map<String, Object> customer = customersById.get(customerId);
        String bundleId = stringValue(bundle.get("id"));
        String bundleName = stringValue(bundle.get("name"));
        String projectName = stringValue(project == null ? "" : project.get("name"));
        String customerName = stringValue(customer == null ? "" : customer.get("name"));
        String primaryContractNo = stringValue(bundle.get("primaryContractNo"));
        String supplierName = stringValue(bundle.get("supplierName"));
        String status = firstNonBlank(stringValue(bundle.get("status")), "Active");

        boolean changed = false;
        changed |= putContextText(bundleData, "bundleId", bundleId);
        changed |= putContextText(bundleData, "bundleName", bundleName);
        changed |= putContextText(bundleData, "customerName", customerName);
        changed |= putContextText(bundleData, "projectName", projectName);
        changed |= putContextText(bundleData, "primaryContractNo", primaryContractNo);
        changed |= putContextText(bundleData, "currentStatus", status);

        changed |= putContextText(document, "bundleId", bundleId);
        changed |= putContextText(document, "customerName", customerName);
        changed |= putContextText(document, "projectName", projectName);
        changed |= putContextText(document, "primaryContractNo", primaryContractNo);
        changed |= putContextText(document, "supplierName", supplierName);

        changed |= putContextText(contract, "bundleId", bundleId);
        changed |= putContextText(contract, "buyerName", customerName);
        changed |= putContextText(contract, "projectName", projectName);
        changed |= putContextText(contract, "supplierName", supplierName);

        if (changed) {
            extracted.put("bundle", bundleData);
            extracted.put("document", document);
            extracted.put("contract", contract);
            extraction.put("extracted", extracted);
        }
        return changed;
    }

    private Map<String, Object> findBusinessBundleForExtraction(
            Map<String, Object> bundleData,
            Map<String, Object> document,
            Map<String, Object> contract,
            Map<String, Map<String, Object>> bundlesById,
            List<Map<String, Object>> bundles) {
        String bundleId = firstNonBlank(
                stringValue(bundleData.get("bundleId")),
                stringValue(document.get("bundleId")),
                stringValue(contract.get("bundleId")));
        Map<String, Object> bundle = bundlesById.get(bundleId);
        if (bundle != null) {
            return bundle;
        }
        String primaryContractNo = firstNonBlank(
                stringValue(bundleData.get("primaryContractNo")),
                stringValue(document.get("primaryContractNo")),
                stringValue(document.get("originalContractNo")),
                stringValue(contract.get("originalContractNo")),
                stringValue(contract.get("contractId")));
        if (primaryContractNo.isBlank()) {
            return null;
        }
        return bundles.stream()
                .filter(row -> sameToken(primaryContractNo, stringValue(row.get("primaryContractNo"))))
                .findFirst()
                .orElse(null);
    }

    private Map<String, Map<String, Object>> rowsById(List<Map<String, Object>> rows) {
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String id = stringValue(row.get("id"));
            if (!id.isBlank()) {
                result.put(id, row);
            }
        }
        return result;
    }

    private boolean putContextText(Map<String, Object> target, String key, String value) {
        String next = stringValue(value);
        if (next.isBlank()) {
            return false;
        }
        if (next.equals(stringValue(target.get(key)))) {
            return false;
        }
        target.put(key, next);
        return true;
    }

    private boolean bundleMatchesExtraction(Map<String, Object> bundle, Map<String, Object> extraction) {
        String bundleId = stringValue(bundle.get("id"));
        if (!bundleId.isBlank() && bundleId.equals(bundleIdOfExtraction(extraction))) {
            return true;
        }
        String primaryContractNo = stringValue(bundle.get("primaryContractNo"));
        if (primaryContractNo.isBlank()) {
            return false;
        }
        Map<String, Object> extracted = mapValue(extraction.get("extracted"));
        Map<String, Object> bundleData = mapValue(extracted.get("bundle"));
        Map<String, Object> document = mapValue(extracted.get("document"));
        Map<String, Object> contract = mapValue(extracted.get("contract"));
        return sameToken(primaryContractNo, stringValue(bundleData.get("primaryContractNo")))
                || sameToken(primaryContractNo, stringValue(document.get("primaryContractNo")))
                || sameToken(primaryContractNo, stringValue(document.get("originalContractNo")))
                || sameToken(primaryContractNo, stringValue(document.get("contractNo")))
                || sameToken(primaryContractNo, stringValue(contract.get("originalContractNo")))
                || sameToken(primaryContractNo, stringValue(contract.get("contractId")));
    }

    private String bundleIdOfExtraction(Map<String, Object> extraction) {
        Map<String, Object> extracted = mapValue(extraction.get("extracted"));
        Map<String, Object> bundle = mapValue(extracted.get("bundle"));
        Map<String, Object> document = mapValue(extracted.get("document"));
        Map<String, Object> contract = mapValue(extracted.get("contract"));
        return firstNonBlank(
                stringValue(bundle.get("bundleId")),
                stringValue(document.get("bundleId")),
                stringValue(contract.get("bundleId")));
    }

    private String customerNameOfExtraction(Map<String, Object> extraction) {
        Map<String, Object> extracted = mapValue(extraction.get("extracted"));
        Map<String, Object> bundle = mapValue(extracted.get("bundle"));
        Map<String, Object> document = mapValue(extracted.get("document"));
        Map<String, Object> contract = mapValue(extracted.get("contract"));
        return firstNonBlank(
                stringValue(bundle.get("customerName")),
                stringValue(document.get("customerName")),
                stringValue(contract.get("buyerName")));
    }

    private String projectNameOfExtraction(Map<String, Object> extraction) {
        Map<String, Object> extracted = mapValue(extraction.get("extracted"));
        Map<String, Object> bundle = mapValue(extracted.get("bundle"));
        Map<String, Object> document = mapValue(extracted.get("document"));
        Map<String, Object> contract = mapValue(extracted.get("contract"));
        return firstNonBlank(
                stringValue(bundle.get("projectName")),
                stringValue(document.get("projectName")),
                stringValue(contract.get("projectName")));
    }

    private void refreshStoredExtractions() {
        List<Map<String, Object>> rows = rawExtractions();
        rows.forEach(this::normalizeContractKnowledge);
        rebuildRelationCandidates(rows);
        for (Map<String, Object> row : rows) {
            rebuildLinks(row);
            validateAndReviewExtraction(row);
            row.put("updatedAt", now());
            writeExtraction(row);
            upsertCatalog(row);
        }
    }

    private boolean deleteIfManaged(Path path, Path managedRoot) {
        try {
            Path normalizedPath = path.toAbsolutePath().normalize();
            Path normalizedRoot = managedRoot.toAbsolutePath().normalize();
            if (!normalizedPath.startsWith(normalizedRoot)) {
                throw new IllegalArgumentException("拒绝删除受控目录之外的文件: " + normalizedPath);
            }
            return Files.deleteIfExists(normalizedPath);
        } catch (IllegalArgumentException exc) {
            throw exc;
        } catch (Exception exc) {
            throw new IllegalStateException("删除合同文件失败: " + exc.getMessage(), exc);
        }
    }

    private Map<String, Object> readJson(Path path) {
        try {
            return objectMapper.readValue(Files.readString(path, StandardCharsets.UTF_8), new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception exc) {
            throw new IllegalStateException("读取 JSON 失败: " + path + " - " + exc.getMessage(), exc);
        }
    }

    private Map<String, Object> readYaml(Path path) {
        try (var input = Files.newInputStream(path)) {
            Object loaded = yaml.load(input);
            return mapValue(loaded);
        } catch (Exception exc) {
            throw new IllegalStateException("读取合同抽取 Schema 失败: " + exc.getMessage(), exc);
        }
    }

    private void writeYaml(Path path, Map<String, Object> root) {
        try (var writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            yaml.dump(root, writer);
        } catch (Exception exc) {
            throw new IllegalStateException("写入合同抽取 Schema 失败: " + exc.getMessage(), exc);
        }
    }

    private void ensureStorage() {
        try {
            Files.createDirectories(storageDir);
            Files.createDirectories(uploadDir);
            Files.createDirectories(extractionDir);
        } catch (Exception exc) {
            throw new IllegalStateException("初始化合同存储失败: " + exc.getMessage(), exc);
        }
    }

    private String phaseForLine(Map<String, Object> spec, String module) {
        for (Map<String, Object> item : listOfMaps(spec.get("phaseBreakPatterns"))) {
            if (Pattern.compile(stringValue(item.get("pattern")), Pattern.CASE_INSENSITIVE).matcher(module).find()) {
                return stringValue(item.get("phase"));
            }
        }
        return stringValue(spec.getOrDefault("defaultPhase", ""));
    }

    private String categoryForLine(Map<String, Object> spec, String module) {
        Map<String, Object> hints = mapValue(spec.get("categoryHints"));
        for (String hint : stringList(hints.get("service"))) {
            if (module.contains(hint)) {
                return "实施服务费";
            }
        }
        return "软件";
    }

    private String phaseForPayment(Map<String, Object> spec, String trigger, int sequence) {
        for (Map<String, Object> item : listOfMaps(spec.get("phaseHints"))) {
            if (Pattern.compile(stringValue(item.get("pattern")), Pattern.CASE_INSENSITIVE).matcher(trigger).find()) {
                return stringValue(item.get("phase"));
            }
        }
        for (Map<String, Object> item : listOfMaps(spec.get("sequencePhaseRanges"))) {
            int min = intValue(item.get("min"), Integer.MIN_VALUE);
            int max = intValue(item.get("max"), Integer.MAX_VALUE);
            if (sequence >= min && sequence <= max) {
                return stringValue(item.get("phase"));
            }
        }
        return "";
    }

    private String basisFieldForPayment(Map<String, Object> spec, String trigger, int sequence) {
        for (Map<String, Object> item : listOfMaps(spec.get("phaseHints"))) {
            if (Pattern.compile(stringValue(item.get("pattern")), Pattern.CASE_INSENSITIVE).matcher(trigger).find()) {
                return stringValue(item.get("basisField"));
            }
        }
        for (Map<String, Object> item : listOfMaps(spec.get("sequencePhaseRanges"))) {
            int min = intValue(item.get("min"), Integer.MIN_VALUE);
            int max = intValue(item.get("max"), Integer.MAX_VALUE);
            if (sequence >= min && sequence <= max) {
                return stringValue(item.get("basisField"));
            }
        }
        return "totalTaxIncludedAmount";
    }

    private Object normalizeValue(String raw, String type) {
        String value = compactSpaces(raw).replace("【", "").replace("】", "");
        if (type.equals("date")) {
            Matcher matcher = CHINESE_DATE.matcher(value);
            if (matcher.find()) {
                return "%s-%02d-%02d".formatted(matcher.group(1), Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3)));
            }
            return value.replace("/", "-").replace("年", "-").replace("月", "-").replace("日", "");
        }
        if (type.equals("decimal")) {
            String cleaned = value.replace(",", "").replace("%", "");
            Matcher matcher = NUMBER_PATTERN.matcher(cleaned);
            if (!matcher.find()) {
                return value;
            }
            BigDecimal decimal = new BigDecimal(matcher.group());
            if (value.contains("%")) {
                decimal = decimal.divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
            }
            return decimal.stripTrailingZeros().toPlainString();
        }
        if (type.equals("integer")) {
            Matcher matcher = NUMBER_PATTERN.matcher(value.replace(",", ""));
            if (!matcher.find()) {
                return value;
            }
            int number = new BigDecimal(matcher.group()).intValue();
            if (value.contains("年")) {
                number = number * 12;
            }
            return number;
        }
        return value;
    }

    private String multiplyMoney(String amount, String rate) {
        if (amount == null || amount.isBlank() || rate == null || rate.isBlank()) {
            return "";
        }
        try {
            return new BigDecimal(amount).multiply(new BigDecimal(rate)).setScale(2, RoundingMode.HALF_UP).toPlainString();
        } catch (Exception exc) {
            return "";
        }
    }

    private String scopedText(String text, String scopeAfter) {
        if (scopeAfter.isBlank()) {
            return text;
        }
        Matcher matcher = Pattern.compile(scopeAfter).matcher(text);
        if (matcher.find()) {
            return text.substring(matcher.end());
        }
        return text;
    }

    private String namedOrFirstGroup(Matcher matcher, String name) {
        String named = group(matcher, name);
        if (!named.isBlank()) {
            return named;
        }
        return matcher.groupCount() >= 1 ? stringValue(matcher.group(1)) : matcher.group();
    }

    private String group(Matcher matcher, String name) {
        try {
            String value = matcher.group(name);
            return value == null ? "" : value.trim();
        } catch (Exception exc) {
            return "";
        }
    }

    private Map<String, Object> createCandidate(String targetType, String targetKey, String label, String reason) {
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("targetType", targetType);
        link.put("targetKey", targetKey);
        link.put("targetLabel", label);
        link.put("status", "create_candidate");
        link.put("confidence", 0.7);
        link.put("reason", reason);
        return link;
    }

    private boolean sameBusinessName(String left, String right) {
        String a = normalizeName(left);
        String b = normalizeName(right);
        return !a.isBlank() && (a.equals(b) || a.contains(b) || b.contains(a));
    }

    private boolean sameBusinessLabel(String labelProperty, String left, String right) {
        if ("hasModuleCode".equals(labelProperty)) {
            String a = normalizeName(left);
            String b = normalizeName(right);
            return !a.isBlank() && a.equals(b);
        }
        return sameBusinessName(left, right);
    }

    private boolean sameNonBlankBusinessName(String left, String right) {
        String a = normalizeName(left);
        String b = normalizeName(right);
        return !a.isBlank() && !b.isBlank() && (a.equals(b) || a.contains(b) || b.contains(a));
    }

    private String normalizeName(String value) {
        return Normalizer.normalize(stringValue(value), Normalizer.Form.NFKC)
                .replaceAll("[\\s_（）()\\-]+", "")
                .toLowerCase(Locale.ROOT);
    }

    private String generatedCustomerId(String customerName) {
        String token = asciiToken(customerName);
        return "CUS_" + (token.isBlank() ? "CONTRACT" : token.toUpperCase(Locale.ROOT));
    }

    private String generatedProductModuleId(String moduleName) {
        String token = asciiToken(moduleName);
        return "MOD_" + (token.isBlank() ? "CONTRACT" : token.toUpperCase(Locale.ROOT));
    }

    private String categoryUri(Map<String, Object> line) {
        return stringValue(line.get("lineCategory")).contains("服务") ? "cat_service" : "cat_software";
    }

    private String localEntityKey(String uri) {
        if (uri.startsWith(NAMESPACE)) {
            return uri.substring(NAMESPACE.length());
        }
        return uri;
    }

    private boolean containsMoney(String line) {
        return line.matches(".*\\d{1,3}(,\\d{3})*\\.\\d{2}.*");
    }

    private boolean looksLikeContinuation(String line) {
        if (line.length() > 48 || line.contains("：") || line.contains(":")) {
            return false;
        }
        return line.matches(".*[A-Za-z\\u4e00-\\u9fa5&()（）\\-].*");
    }

    private String cleanLine(String line) {
        return HTML_TAG.matcher(line).replaceAll("").trim();
    }

    private String compactSpaces(String value) {
        return stringValue(value).replaceAll("\\s+", " ").trim();
    }

    private String joinWords(String left, String right) {
        return compactSpaces((left == null ? "" : left) + " " + (right == null ? "" : right));
    }

    private String joinNonBlank(Object... values) {
        List<String> parts = new ArrayList<>();
        for (Object value : values) {
            String text = stringValue(value);
            if (!text.isBlank()) {
                parts.add(text);
            }
        }
        return String.join(" / ", parts);
    }

    private String jsonString(Object value) {
        if (isBlank(value)) {
            return "";
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exc) {
            return stringValue(value);
        }
    }

    private String snippetAround(String text, String value) {
        int index = text.indexOf(value);
        if (index < 0) {
            return "";
        }
        int start = Math.max(0, index - 40);
        int end = Math.min(text.length(), index + value.length() + 40);
        return compactSpaces(text.substring(start, end));
    }

    private String preview(String text) {
        String compact = compactSpaces(text);
        return compact.length() > 2000 ? compact.substring(0, 2000) : compact;
    }

    private String baseName(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private String safeFileName(String value) {
        String sanitized = value.replaceAll("[\\\\/:*?\"<>|]+", "_").trim();
        return sanitized.isBlank() ? "contract.pdf" : sanitized;
    }

    private String safeRecordId(String value) {
        return stringValue(value).replaceAll("[\\\\/:*?\"<>|]+", "_");
    }

    private String safeToken(String value) {
        String normalized = Normalizer.normalize(stringValue(value), Normalizer.Form.NFKC);
        return normalized.replaceAll("[^A-Za-z0-9\\u4e00-\\u9fa5]+", "_").replaceAll("_+", "_").replaceAll("^_|_$", "");
    }

    private String asciiToken(String value) {
        String normalized = Normalizer.normalize(stringValue(value), Normalizer.Form.NFKC);
        String ascii = normalized.replaceAll("[^A-Za-z0-9]+", "_").replaceAll("_+", "_").replaceAll("^_|_$", "");
        if (!ascii.isBlank() && normalized.matches("[\\x00-\\x7F]+")) {
            return ascii;
        }
        String hash = Integer.toUnsignedString(normalizeName(normalized).hashCode(), 36).toUpperCase(Locale.ROOT);
        return ascii.isBlank() ? hash : ascii + "_" + hash;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private void incrementCount(Map<String, Object> counts, String key) {
        String normalizedKey = firstNonBlank(key, "Unknown");
        counts.put(normalizedKey, intValue(counts.get(normalizedKey), 0) + 1);
    }

    private String now() {
        return OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    private Map<String, String> mapping(String... values) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int i = 0; i + 1 < values.length; i += 2) {
            result.put(values[i], values[i + 1]);
        }
        return result;
    }

    private boolean isBlank(Object value) {
        return value == null || String.valueOf(value).isBlank();
    }

    private int intValue(Object value, int fallback) {
        if (value == null || String.valueOf(value).isBlank()) {
            return fallback;
        }
        try {
            return new BigDecimal(String.valueOf(value).replaceAll("[^0-9.-]", "")).intValue();
        } catch (Exception exc) {
            return fallback;
        }
    }

    private double doubleValue(Object value) {
        if (value == null || String.valueOf(value).isBlank()) {
            return 0.0;
        }
        try {
            return new BigDecimal(String.valueOf(value)).doubleValue();
        } catch (Exception exc) {
            return 0.0;
        }
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (var entry : map.entrySet()) {
                result.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return result;
        }
        return new LinkedHashMap<>();
    }

    private List<Map<String, Object>> listOfMaps(Object value) {
        if (!(value instanceof List<?> list)) {
            return new ArrayList<>();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : list) {
            result.add(mapValue(item));
        }
        return result;
    }

    private List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(this::stringValue).filter(item -> !item.isBlank()).toList();
        }
        if (value == null || String.valueOf(value).isBlank()) {
            return List.of();
        }
        return List.of(String.valueOf(value));
    }
}
