package vn.finledger.ingestion.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import vn.finledger.ingestion.dedup.MultiSourceIngestionResult;
import vn.finledger.ingestion.dedup.MultiSourceIngestionService;
import vn.finledger.ingestion.domain.BankAccountMapping;
import vn.finledger.ingestion.dto.ConnectFinancialSourceRequest;
import vn.finledger.ingestion.dto.QuickImportItemResult;
import vn.finledger.ingestion.dto.QuickImportSummaryResponse;
import vn.finledger.ingestion.dto.QuickPasteSyncRequest;
import vn.finledger.ingestion.parsers.BankStatementImportParser;
import vn.finledger.ingestion.parsers.FinancialMessageParserPlugin;
import vn.finledger.ingestion.parsers.IngestionChannel;
import vn.finledger.ingestion.parsers.ParsedBalanceEvent;
import vn.finledger.ingestion.parsers.TransferDirection;
import vn.finledger.ingestion.repository.BankAccountMappingRepository;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

/**
 * Everyday-user bank synchronization service supporting:
 * 1) Quick-paste SMS / App notification / Email alerts (single or multi-message)
 * 2) Bulk VCB / MoMo statement import (.csv / .xlsx)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuickBankImportService {

    private static final int MAX_PASTE_CHUNKS = 100;
    private static final long MAX_STATEMENT_BYTES = 5L * 1024L * 1024L;

    private final List<FinancialMessageParserPlugin> parserPlugins;
    private final BankStatementImportParser statementParser;
    private final BankAccountMappingRepository mappingRepository;
    private final ConnectedSourceService connectedSourceService;
    private final MultiSourceIngestionService multiSourceIngestionService;

    public QuickImportSummaryResponse importQuickPaste(UUID userId, QuickPasteSyncRequest request) {
        List<String> chunks = splitPasteChunks(request.getRawText(), request.getProviderHint());
        if (chunks.isEmpty()) {
            throw new IllegalArgumentException("Vui lòng dán ít nhất một tin nhắn biến động số dư VCB hoặc MoMo.");
        }
        if (chunks.size() > MAX_PASTE_CHUNKS) {
            throw new IllegalArgumentException("Mỗi lần dán nhanh hỗ trợ tối đa " + MAX_PASTE_CHUNKS + " tin nhắn.");
        }

        List<CandidateEvent> candidates = new ArrayList<>();
        for (String chunk : chunks) {
            Optional<ParsedBalanceEvent> parsed = tryParseMessage(chunk, request.getProviderHint());
            candidates.add(new CandidateEvent(parsed.orElse(null), chunk));
        }

        return processCandidateEvents(
                userId,
                "QUICK_PASTE",
                normalizeProviderHint(request.getProviderHint()),
                candidates,
                request.isPreviewOnly(),
                request.isAutoCreateSource()
        );
    }

    public QuickImportSummaryResponse importStatementFile(
            UUID userId,
            MultipartFile file,
            String providerHint,
            boolean previewOnly,
            boolean autoCreateSource) {

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Vui lòng chọn file sao kê .xlsx hoặc .csv để tải lên.");
        }
        if (file.getSize() > MAX_STATEMENT_BYTES) {
            throw new IllegalArgumentException("File sao kê không được vượt quá 5 MB.");
        }

        String filename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "statement.csv";
        String lower = filename.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".csv") && !lower.endsWith(".xlsx")) {
            throw new IllegalArgumentException("Chỉ hỗ trợ file sao kê định dạng .xlsx hoặc .csv.");
        }

        BankStatementImportParser.StatementParseResult parsedStatement;
        try {
            parsedStatement = statementParser.parse(file.getInputStream(), filename, providerHint);
        } catch (IOException e) {
            throw new IllegalArgumentException("Không đọc được file tải lên: " + e.getMessage());
        }

        if (parsedStatement.events().isEmpty()) {
            throw new IllegalArgumentException(
                    "Không tìm thấy dòng giao dịch hợp lệ trong file sao kê. Vui lòng kiểm tra file xuất từ Vietcombank hoặc MoMo (.xlsx / .csv).");
        }

        List<CandidateEvent> candidates = parsedStatement.events().stream()
                .map(ev -> new CandidateEvent(ev, ev.rawDescription()))
                .toList();

        return processCandidateEvents(
                userId,
                "STATEMENT",
                parsedStatement.detectedProvider(),
                candidates,
                previewOnly,
                autoCreateSource
        );
    }

    private QuickImportSummaryResponse processCandidateEvents(
            UUID userId,
            String channelLabel,
            String defaultProvider,
            List<CandidateEvent> candidates,
            boolean previewOnly,
            boolean autoCreateSource) {

        List<QuickImportItemResult> items = new ArrayList<>();
        Set<String> autoCreatedSources = new LinkedHashSet<>();
        Map<String, BankAccountMapping> localMappingCache = new HashMap<>();

        int readyCount = 0;
        int processedCount = 0;
        int duplicateCount = 0;
        int internalTransferCount = 0;
        int unparsedCount = 0;
        int errorCount = 0;
        BigDecimal totalIn = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_EVEN);
        BigDecimal totalOut = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_EVEN);
        String detectedProvider = defaultProvider;

        for (CandidateEvent candidate : candidates) {
            ParsedBalanceEvent event = candidate.event();
            if (event == null) {
                unparsedCount++;
                items.add(QuickImportItemResult.builder()
                        .status("UNPARSED")
                        .rawExcerpt(excerpt(candidate.rawText()))
                        .message("Không nhận diện được định dạng tin nhắn VCB hoặc MoMo.")
                        .build());
                continue;
            }

            if (detectedProvider == null || "AUTO".equalsIgnoreCase(detectedProvider)) {
                detectedProvider = event.providerCode();
            }

            BigDecimal amt = event.amount().setScale(4, RoundingMode.HALF_EVEN);
            if (event.transferDirection() == TransferDirection.IN) {
                totalIn = totalIn.add(amt).setScale(4, RoundingMode.HALF_EVEN);
            } else {
                totalOut = totalOut.add(amt).setScale(4, RoundingMode.HALF_EVEN);
            }

            if (previewOnly) {
                Optional<BankAccountMapping> existing = findExistingMapping(userId, event, localMappingCache);
                readyCount++;
                String note = existing.isPresent()
                        ? "Sẽ ghi vào ví " + event.providerCode()
                        : (autoCreateSource
                            ? "Sẽ tự tạo ví " + event.providerCode() + " khi xác nhận"
                            : "Chưa liên kết ví " + event.providerCode());
                items.add(QuickImportItemResult.builder()
                        .status("READY")
                        .providerCode(event.providerCode())
                        .transferDirection(event.transferDirection().name())
                        .amount(amt)
                        .runningBalanceAfterTx(event.runningBalanceAfterTx())
                        .description(event.rawDescription())
                        .referenceCode(event.extractedReferenceCode())
                        .occurredAt(event.occurredAt())
                        .linkedBankTransfer(event.linkedBankTransfer())
                        .rawExcerpt(excerpt(candidate.rawText()))
                        .message(note)
                        .build());
                continue;
            }

            try {
                BankAccountMapping mapping = resolveOrAutoCreateMapping(
                        userId, event, autoCreateSource, autoCreatedSources, localMappingCache);
                if (mapping == null) {
                    errorCount++;
                    items.add(QuickImportItemResult.builder()
                            .status("UNLINKED_SOURCE")
                            .providerCode(event.providerCode())
                            .transferDirection(event.transferDirection().name())
                            .amount(amt)
                            .description(event.rawDescription())
                            .occurredAt(event.occurredAt())
                            .rawExcerpt(excerpt(candidate.rawText()))
                            .message("Chưa liên kết tài khoản " + event.providerCode() + ".")
                            .build());
                    continue;
                }

                MultiSourceIngestionResult res = multiSourceIngestionService.ingestParsedEventForMapping(
                        mapping, event, candidate.rawText());

                String st = res.getStatus();
                if ("PROCESSED".equals(st)) {
                    processedCount++;
                } else if ("MERGED_DUPLICATE".equals(st)) {
                    duplicateCount++;
                } else if ("INTERNAL_TRANSFER_CREATED".equals(st) || "INTERNAL_TRANSFER_LINKED".equals(st)) {
                    internalTransferCount++;
                }

                items.add(QuickImportItemResult.builder()
                        .status(st)
                        .providerCode(res.getProviderCode())
                        .transferDirection(res.getTransferDirection())
                        .amount(res.getAmount())
                        .runningBalanceAfterTx(res.getRunningBalanceAfterTx())
                        .description(res.getCleanDescription())
                        .referenceCode(res.getExtractedReferenceCode())
                        .occurredAt(event.occurredAt())
                        .linkedBankTransfer(event.linkedBankTransfer())
                        .targetCategoryName(res.getTargetCategoryName())
                        .journalEntryId(res.getJournalEntryId())
                        .sourcesMerged(res.getSourcesMerged())
                        .rawExcerpt(excerpt(candidate.rawText()))
                        .message(describeResultStatus(st, res.getTargetCategoryName()))
                        .build());
            } catch (Exception ex) {
                log.warn("Quick import item failed: {}", ex.getMessage());
                errorCount++;
                items.add(QuickImportItemResult.builder()
                        .status("ERROR")
                        .providerCode(event.providerCode())
                        .transferDirection(event.transferDirection().name())
                        .amount(amt)
                        .description(event.rawDescription())
                        .occurredAt(event.occurredAt())
                        .rawExcerpt(excerpt(candidate.rawText()))
                        .message(ex.getMessage() != null ? ex.getMessage() : "Lỗi xử lý giao dịch.")
                        .build());
            }
        }

        return QuickImportSummaryResponse.builder()
                .previewOnly(previewOnly)
                .sourceChannel(channelLabel)
                .detectedProvider(detectedProvider != null ? detectedProvider : "AUTO")
                .totalRows(candidates.size())
                .readyCount(readyCount)
                .processedCount(processedCount)
                .duplicateCount(duplicateCount)
                .internalTransferCount(internalTransferCount)
                .unparsedCount(unparsedCount)
                .errorCount(errorCount)
                .totalInAmount(totalIn)
                .totalOutAmount(totalOut)
                .autoCreatedSources(new ArrayList<>(autoCreatedSources))
                .items(items)
                .build();
    }

    private Optional<BankAccountMapping> findExistingMapping(
            UUID userId,
            ParsedBalanceEvent event,
            Map<String, BankAccountMapping> cache) {

        String provider = event.providerCode().toUpperCase(Locale.ROOT);
        String identifier = event.accountIdentifier() != null ? event.accountIdentifier().trim() : "";
        String cacheKey = provider + "|" + identifier;
        if (cache.containsKey(cacheKey)) {
            return Optional.of(cache.get(cacheKey));
        }

        Optional<BankAccountMapping> found = Optional.empty();
        if (!identifier.isBlank()) {
            found = mappingRepository.findByUserIdAndProviderCodeAndAccountIdentifier(userId, provider, identifier);
        }
        if (found.isEmpty()) {
            found = mappingRepository.findFirstByUserIdAndProviderCodeOrderByCreatedAtAsc(userId, provider);
        }
        found.ifPresent(m -> cache.put(cacheKey, m));
        return found;
    }

    private BankAccountMapping resolveOrAutoCreateMapping(
            UUID userId,
            ParsedBalanceEvent event,
            boolean autoCreateSource,
            Set<String> autoCreatedSources,
            Map<String, BankAccountMapping> cache) {

        Optional<BankAccountMapping> existing = findExistingMapping(userId, event, cache);
        if (existing.isPresent()) {
            return existing.get();
        }
        if (!autoCreateSource) {
            return null;
        }

        String provider = event.providerCode().toUpperCase(Locale.ROOT);
        String identifier = event.accountIdentifier() != null && !event.accountIdentifier().isBlank()
                ? event.accountIdentifier().trim()
                : (provider + "-" + userId.toString().substring(0, 8).toUpperCase(Locale.ROOT));

        String walletName = "MOMO".equals(provider) ? "Ví MoMo" : "Vietcombank";
        connectedSourceService.connectSource(userId, ConnectFinancialSourceRequest.builder()
                .providerCode(provider)
                .accountIdentifier(identifier)
                .walletName(walletName)
                .build());

        autoCreatedSources.add(provider);
        Optional<BankAccountMapping> created = mappingRepository
                .findFirstByUserIdAndProviderCodeOrderByCreatedAtAsc(userId, provider);
        created.ifPresent(m -> cache.put(provider + "|" + identifier, m));
        return created.orElse(null);
    }

    private List<String> splitPasteChunks(String rawText, String providerHint) {
        if (rawText == null || rawText.isBlank()) {
            return Collections.emptyList();
        }
        String[] blocks = rawText.trim().split("(?:\\r?\\n\\s*\\r?\\n+|\\r?\\n-{3,}\\r?\\n)");
        List<String> chunks = new ArrayList<>();

        for (String block : blocks) {
            String trimmedBlock = block.trim();
            if (trimmedBlock.isBlank()) continue;

            List<String> nonBlankLines = Arrays.stream(trimmedBlock.split("\\r?\\n"))
                    .map(String::trim)
                    .filter(s -> !s.isBlank())
                    .toList();

            if (nonBlankLines.size() <= 1) {
                chunks.add(trimmedBlock);
                continue;
            }

            long parsableLines = nonBlankLines.stream()
                    .filter(line -> tryParseMessage(line, providerHint).isPresent())
                    .count();

            if (parsableLines >= 2) {
                chunks.addAll(nonBlankLines);
            } else {
                chunks.add(trimmedBlock);
            }
        }
        return chunks;
    }

    private Optional<ParsedBalanceEvent> tryParseMessage(String rawMessage, String providerHint) {
        String hint = normalizeProviderHint(providerHint);
        String senderHint = "AUTO".equals(hint) ? null : hint;
        Instant now = Instant.now();

        for (FinancialMessageParserPlugin plugin : parserPlugins) {
            if (!"AUTO".equals(hint) && !hint.equalsIgnoreCase(plugin.providerCode())) {
                continue;
            }
            if (plugin.supports(senderHint, null, rawMessage, IngestionChannel.QUICK_PASTE)) {
                Optional<ParsedBalanceEvent> parsed = plugin.parse(
                        senderHint, null, rawMessage, IngestionChannel.QUICK_PASTE, now);
                if (parsed.isPresent()) {
                    return parsed;
                }
            }
        }
        return Optional.empty();
    }

    private String normalizeProviderHint(String raw) {
        if (raw == null || raw.isBlank()) return "AUTO";
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (upper.contains("VCB") || upper.contains("VIETCOMBANK")) return "VCB";
        if (upper.contains("MOMO")) return "MOMO";
        return "AUTO";
    }

    private String describeResultStatus(String status, String categoryName) {
        return switch (status) {
            case "PROCESSED" -> "Đã ghi sổ" + (categoryName != null ? " (" + categoryName + ")" : "");
            case "MERGED_DUPLICATE" -> "Đã tồn tại — bỏ qua ghi trùng";
            case "INTERNAL_TRANSFER_CREATED" -> "Chuyển nội bộ VCB ↔ MoMo (Không tính chi tiêu)";
            case "INTERNAL_TRANSFER_LINKED" -> "Đã khớp lệnh chuyển nội bộ VCB ↔ MoMo";
            default -> status;
        };
    }

    private String excerpt(String raw) {
        if (raw == null) return "";
        String singleLine = raw.replaceAll("\\s+", " ").trim();
        return singleLine.length() > 90 ? singleLine.substring(0, 90) + "..." : singleLine;
    }

    private record CandidateEvent(ParsedBalanceEvent event, String rawText) {
    }
}
