package vn.finledger.ingestion.parsers;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Pure-JDK statement parser for Vietcombank Digibank and MoMo exported .csv / .xlsx files.
 * Enforces BigDecimal (HALF_EVEN), XXE-safe XML parsing, sparse XLSX column alignment,
 * chronological ordering, and deterministic deduplication reference codes.
 */
@Component
public class BankStatementImportParser {

    private static final int MAX_XML_ENTRY_BYTES = 15 * 1024 * 1024;
    private static final int MAX_HEADER_SCAN_ROWS = 25;
    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);

    private static final Pattern ACCOUNT_PREAMBLE_PATTERN = Pattern.compile(
            "(?:SO\\s*TAI\\s*KHOAN|TAI\\s*KHOAN|ACCOUNT\\s*(?:NO|NUMBER)|SO\\s*VI|SDT)\\s*[:\\-]?\\s*([0-9]{8,16})\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern CELL_COL_PATTERN = Pattern.compile("^([A-Za-z]+)");

    private static final List<DateTimeFormatter> DATE_TIME_FORMATTERS = List.of(
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss"),
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
    );

    private static final List<DateTimeFormatter> DATE_ONLY_FORMATTERS = List.of(
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            DateTimeFormatter.ofPattern("d/M/yyyy"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy"),
            DateTimeFormatter.ofPattern("d-M-yyyy"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd")
    );

    public record StatementParseResult(
            String detectedProvider,
            String detectedAccountNumber,
            List<ParsedBalanceEvent> events,
            int skippedRows
    ) {
    }

    public StatementParseResult parse(InputStream inputStream, String filename, String providerHint) {
        String lowerName = filename != null ? filename.toLowerCase(Locale.ROOT) : "";
        List<List<String>> rows;
        try {
            if (lowerName.endsWith(".xlsx")) {
                rows = readXlsxRows(inputStream);
            } else if (lowerName.endsWith(".csv") || lowerName.isBlank()) {
                rows = readCsvRows(inputStream);
            } else {
                throw new IllegalArgumentException("Chỉ hỗ trợ file sao kê định dạng .xlsx hoặc .csv.");
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Không đọc được nội dung file sao kê: " + e.getMessage());
        }

        if (rows.isEmpty()) {
            throw new IllegalArgumentException("File sao kê trống hoặc không có dữ liệu.");
        }

        ColumnMapping mapping = findHeaderMapping(rows);
        if (mapping == null) {
            throw new IllegalArgumentException(
                    "Không nhận diện được các cột sao kê (Ngày GD, Số tiền / Ghi nợ / Ghi có, Nội dung). Vui lòng dùng file xuất gốc từ Vietcombank hoặc MoMo.");
        }

        String detectedAccount = extractAccountNumber(rows, mapping.headerRowIndex);
        String resolvedProvider = resolveProvider(providerHint, rows, mapping);

        List<IndexedEvent> parsedList = new ArrayList<>();
        Map<String, Integer> sameDayKeyCounters = new HashMap<>();
        int skippedRows = 0;

        for (int r = mapping.headerRowIndex + 1; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            if (isRowBlank(row)) {
                continue;
            }
            if (isFooterSummaryRow(row)) {
                continue;
            }

            Optional<ParsedBalanceEvent> evOpt = parseStatementRow(
                    row,
                    r,
                    mapping,
                    resolvedProvider,
                    detectedAccount,
                    sameDayKeyCounters
            );
            if (evOpt.isPresent()) {
                parsedList.add(new IndexedEvent(r, evOpt.get()));
            } else {
                skippedRows++;
            }
        }

        // Chronological sort (oldest -> newest) so final runningBalanceAfterTx reflects latest tx
        parsedList.sort(Comparator
                .comparing((IndexedEvent ie) -> ie.event().occurredAt())
                .thenComparingInt(IndexedEvent::rowIndex));

        List<ParsedBalanceEvent> orderedEvents = parsedList.stream()
                .map(IndexedEvent::event)
                .toList();

        return new StatementParseResult(resolvedProvider, detectedAccount, orderedEvents, skippedRows);
    }

    private Optional<ParsedBalanceEvent> parseStatementRow(
            List<String> row,
            int rowIndex,
            ColumnMapping m,
            String provider,
            String detectedAccount,
            Map<String, Integer> sameDayKeyCounters) {

        Instant occurredAt = parseDateCell(getCell(row, m.dateCol));
        if (occurredAt == null) {
            return Optional.empty();
        }

        TransferDirection direction = null;
        BigDecimal amount = null;

        if (m.debitCol >= 0 || m.creditCol >= 0) {
            BigDecimal debit = m.debitCol >= 0 ? parsePositiveAmount(getCell(row, m.debitCol)) : null;
            BigDecimal credit = m.creditCol >= 0 ? parsePositiveAmount(getCell(row, m.creditCol)) : null;
            if (debit != null && debit.compareTo(BigDecimal.ZERO) > 0 && (credit == null || credit.compareTo(BigDecimal.ZERO) == 0)) {
                direction = TransferDirection.OUT;
                amount = debit;
            } else if (credit != null && credit.compareTo(BigDecimal.ZERO) > 0) {
                direction = TransferDirection.IN;
                amount = credit;
            }
        }

        if (amount == null && m.amountCol >= 0) {
            String rawAmt = getCell(row, m.amountCol);
            SignedAmount parsedSigned = parseSignedAmount(rawAmt);
            if (parsedSigned != null && parsedSigned.amount.compareTo(BigDecimal.ZERO) > 0) {
                amount = parsedSigned.amount;
                direction = parsedSigned.direction;
                if (direction == null && m.typeCol >= 0) {
                    direction = detectDirectionFromType(getCell(row, m.typeCol));
                }
                if (direction == null) {
                    direction = detectDirectionFromText(getCell(row, m.descCol));
                }
            }
        }

        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0 || direction == null) {
            return Optional.empty();
        }

        BigDecimal runningBalance = m.balanceCol >= 0 ? parsePositiveAmount(getCell(row, m.balanceCol)) : null;
        String descRaw = m.descCol >= 0 ? getCell(row, m.descCol) : "";
        String refRaw = m.refCol >= 0 ? getCell(row, m.refCol) : "";

        String cleanDesc = cleanStatementDescription(descRaw, m.typeCol >= 0 ? getCell(row, m.typeCol) : "");
        String refCode = refRaw != null && !refRaw.isBlank() ? refRaw.trim() : null;

        if (refCode == null) {
            String baseKey = provider + "|" + occurredAt + "|" + direction.name() + "|"
                    + amount.setScale(4, RoundingMode.HALF_EVEN).toPlainString() + "|"
                    + VietnameseBankParsingSupport.normalizeUpper(cleanDesc);
            int seq = sameDayKeyCounters.merge(baseKey, 1, Integer::sum);
            refCode = "STMT-" + sha256Hex(baseKey + "|" + seq).substring(0, 14).toUpperCase(Locale.ROOT);
        }

        String upperDesc = VietnameseBankParsingSupport.normalizeUpper(cleanDesc);
        boolean linkedTransfer = false;
        String counterpartyProvider = null;
        String counterpartyHint = null;

        if ("VCB".equals(provider)
                && (upperDesc.contains("MOMO") || upperDesc.contains("MSERVICE") || upperDesc.contains("M_SERVICE"))) {
            linkedTransfer = true;
            counterpartyProvider = "MOMO";
            counterpartyHint = "MOMO";
        } else if ("MOMO".equals(provider)
                && (upperDesc.contains("VIETCOMBANK") || upperDesc.contains("VCB"))
                && (upperDesc.contains("NAP") || upperDesc.contains("RUT") || upperDesc.contains("LIEN KET") || upperDesc.contains("NGAN HANG"))) {
            linkedTransfer = true;
            counterpartyProvider = "VCB";
            counterpartyHint = "VCB";
        }

        ParsedBalanceEvent event = new ParsedBalanceEvent(
                provider,
                IngestionChannel.STATEMENT_IMPORT,
                detectedAccount,
                direction,
                amount.setScale(4, RoundingMode.HALF_EVEN),
                runningBalance != null ? runningBalance.setScale(4, RoundingMode.HALF_EVEN) : null,
                cleanDesc,
                refCode,
                counterpartyHint,
                linkedTransfer,
                counterpartyProvider,
                occurredAt
        );
        return Optional.of(event);
    }

    // -------------------------------------------------------------------------
    // Header & Metadata Detection
    // -------------------------------------------------------------------------

    private ColumnMapping findHeaderMapping(List<List<String>> rows) {
        int limit = Math.min(rows.size(), MAX_HEADER_SCAN_ROWS);
        for (int i = 0; i < limit; i++) {
            List<String> row = rows.get(i);
            int dateCol = -1;
            int debitCol = -1;
            int creditCol = -1;
            int amountCol = -1;
            int typeCol = -1;
            int balanceCol = -1;
            int descCol = -1;
            int refCol = -1;

            for (int c = 0; c < row.size(); c++) {
                String norm = VietnameseBankParsingSupport.normalizeUpper(row.get(c));
                if (norm.isBlank()) continue;

                if (dateCol < 0 && (norm.contains("NGAY GD") || norm.contains("NGAY GIAO DICH")
                        || norm.equals("NGAY") || norm.contains("THOI GIAN") || norm.equals("DATE")
                        || norm.contains("TRANSACTION DATE"))) {
                    dateCol = c;
                } else if (debitCol < 0 && (norm.contains("GHI NO") || norm.contains("PHAT SINH NO")
                        || norm.contains("TIEN RA") || norm.equals("DEBIT") || norm.equals("CHI"))) {
                    debitCol = c;
                } else if (creditCol < 0 && (norm.contains("GHI CO") || norm.contains("PHAT SINH CO")
                        || norm.contains("TIEN VAO") || norm.equals("CREDIT") || norm.equals("THU"))) {
                    creditCol = c;
                } else if (balanceCol < 0 && (norm.contains("SO DU") || norm.equals("BALANCE"))) {
                    balanceCol = c;
                } else if (amountCol < 0 && (norm.contains("SO TIEN") || norm.equals("AMOUNT")
                        || norm.contains("BIEN DONG") || norm.equals("GIA TRI"))) {
                    amountCol = c;
                } else if (typeCol < 0 && (norm.contains("LOAI GIAO DICH") || norm.equals("LOAI")
                        || norm.equals("TYPE") || norm.contains("CHIEU"))) {
                    typeCol = c;
                } else if (descCol < 0 && (norm.contains("NOI DUNG") || norm.contains("MO TA")
                        || norm.contains("DIEN GIAI") || norm.contains("CHI TIET")
                        || norm.contains("DESCRIPTION") || norm.contains("LOI NHAN") || norm.contains("MEMO"))) {
                    descCol = c;
                } else if (refCol < 0 && (norm.equals("SO CT") || norm.contains("CHUNG TU")
                        || norm.contains("MA GD") || norm.contains("MA GIAO DICH")
                        || norm.equals("DOC NO") || norm.contains("TRANS ID") || norm.equals("REF"))) {
                    refCol = c;
                }
            }

            boolean hasAmountColumn = (debitCol >= 0 || creditCol >= 0 || amountCol >= 0);
            if (dateCol >= 0 && hasAmountColumn) {
                return new ColumnMapping(i, dateCol, debitCol, creditCol, amountCol, typeCol, balanceCol, descCol, refCol);
            }
        }
        return null;
    }

    private String resolveProvider(String providerHint, List<List<String>> rows, ColumnMapping mapping) {
        if (providerHint != null && !providerHint.isBlank() && !"AUTO".equalsIgnoreCase(providerHint.trim())) {
            String upper = providerHint.trim().toUpperCase(Locale.ROOT);
            if (upper.contains("VCB") || upper.contains("VIETCOMBANK")) return "VCB";
            if (upper.contains("MOMO")) return "MOMO";
        }
        int preambleScan = Math.min(rows.size(), mapping.headerRowIndex + 5);
        for (int i = 0; i < preambleScan; i++) {
            String joined = VietnameseBankParsingSupport.normalizeUpper(String.join(" ", rows.get(i)));
            if (joined.contains("MOMO") || joined.contains("VI MOMO") || joined.contains("MSERVICE")) {
                return "MOMO";
            }
            if (joined.contains("VIETCOMBANK") || joined.contains("VCB") || joined.contains("DIGIBANK")) {
                return "VCB";
            }
        }
        return (mapping.debitCol >= 0 || mapping.creditCol >= 0) ? "VCB" : "MOMO";
    }

    private String extractAccountNumber(List<List<String>> rows, int headerRowIndex) {
        int limit = Math.min(rows.size(), Math.max(headerRowIndex, 10));
        for (int i = 0; i < limit; i++) {
            String joined = VietnameseBankParsingSupport.normalizeUpper(String.join(" ", rows.get(i)));
            Matcher matcher = ACCOUNT_PREAMBLE_PATTERN.matcher(joined);
            if (matcher.find()) {
                return matcher.group(1);
            }
        }
        return null;
    }

    private boolean isFooterSummaryRow(List<String> row) {
        String firstNonEmpty = "";
        for (String cell : row) {
            if (cell != null && !cell.isBlank()) {
                firstNonEmpty = VietnameseBankParsingSupport.normalizeUpper(cell);
                break;
            }
        }
        return firstNonEmpty.startsWith("TONG ")
                || firstNonEmpty.startsWith("CONG PHAT SINH")
                || firstNonEmpty.startsWith("SO DU DAU KY")
                || firstNonEmpty.startsWith("SO DU CUOI KY")
                || firstNonEmpty.equals("TOTAL");
    }

    private String cleanStatementDescription(String descRaw, String typeRaw) {
        String desc = descRaw != null ? descRaw.replaceAll("\\s+", " ").trim() : "";
        String type = typeRaw != null ? typeRaw.trim() : "";
        if (desc.isBlank() && !type.isBlank()) {
            return type;
        }
        if (desc.isBlank()) {
            return "Giao dịch từ sao kê";
        }
        return desc.length() > 240 ? desc.substring(0, 240) : desc;
    }

    // -------------------------------------------------------------------------
    // Parsing Helpers (Dates & Strictly BigDecimal Money)
    // -------------------------------------------------------------------------

    private Instant parseDateCell(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim().replaceAll("\\s+", " ");

        // Check Excel serial date (e.g. "46044" or "46044.5234")
        if (trimmed.matches("^\\d{4,6}(?:\\.\\d+)?$")) {
            try {
                BigDecimal serial = new BigDecimal(trimmed);
                if (serial.compareTo(new BigDecimal("35000")) >= 0 && serial.compareTo(new BigDecimal("65000")) <= 0) {
                    long wholeDays = serial.longValue();
                    BigDecimal fractionalDay = serial.subtract(BigDecimal.valueOf(wholeDays));
                    long extraSeconds = fractionalDay
                            .multiply(BigDecimal.valueOf(86400L))
                            .setScale(0, RoundingMode.HALF_EVEN)
                            .longValue();
                    LocalDate date = EXCEL_EPOCH.plusDays(wholeDays);
                    return date.atStartOfDay(VietnameseBankParsingSupport.VIETNAM_ZONE)
                            .plusSeconds(extraSeconds)
                            .toInstant();
                }
            } catch (Exception ignored) {
                // Fall through to string parsers
            }
        }

        for (DateTimeFormatter fmt : DATE_TIME_FORMATTERS) {
            try {
                LocalDateTime ldt = LocalDateTime.parse(trimmed, fmt);
                return ldt.atZone(VietnameseBankParsingSupport.VIETNAM_ZONE).toInstant();
            } catch (Exception ignored) {
                // Next
            }
        }
        for (DateTimeFormatter fmt : DATE_ONLY_FORMATTERS) {
            try {
                LocalDate ld = LocalDate.parse(trimmed, fmt);
                return ld.atTime(12, 0).atZone(VietnameseBankParsingSupport.VIETNAM_ZONE).toInstant();
            } catch (Exception ignored) {
                // Next
            }
        }
        return null;
    }

    private BigDecimal parsePositiveAmount(String raw) {
        SignedAmount sa = parseSignedAmount(raw);
        if (sa == null || sa.amount == null || sa.amount.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        return sa.amount;
    }

    private SignedAmount parseSignedAmount(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.trim().replaceAll("(?i)VND|VNĐ|DONG|[đĐ]", "").trim();
        if (text.isBlank()) {
            return null;
        }
        TransferDirection explicitDir = null;
        if (text.startsWith("-")) {
            explicitDir = TransferDirection.OUT;
            text = text.substring(1).trim();
        } else if (text.startsWith("+")) {
            explicitDir = TransferDirection.IN;
            text = text.substring(1).trim();
        } else if (text.startsWith("(") && text.endsWith(")")) {
            explicitDir = TransferDirection.OUT;
            text = text.substring(1, text.length() - 1).trim();
        }

        // Remove decimal ".00" / ",00" if whole VND or convert via parseVndAmount
        String cleaned = text.replaceAll("\\s+", "");
        if (cleaned.matches("^\\d+(?:\\.0+)?$")) {
            int dotIdx = cleaned.indexOf('.');
            if (dotIdx > 0) {
                cleaned = cleaned.substring(0, dotIdx);
            }
        }
        Optional<BigDecimal> parsed = VietnameseBankParsingSupport.parseVndAmount(cleaned);
        if (parsed.isEmpty()) {
            return null;
        }
        return new SignedAmount(parsed.get().setScale(4, RoundingMode.HALF_EVEN), explicitDir);
    }

    private TransferDirection detectDirectionFromType(String rawType) {
        if (rawType == null || rawType.isBlank()) return null;
        String upper = VietnameseBankParsingSupport.normalizeUpper(rawType);
        if (upper.contains("NHAN") || upper.contains("NAP") || upper.contains("THU")
                || upper.contains("CONG") || upper.contains("CREDIT") || upper.equals("IN")) {
            return TransferDirection.IN;
        }
        if (upper.contains("CHI") || upper.contains("CHUYEN") || upper.contains("THANH TOAN")
                || upper.contains("RUT") || upper.contains("TRU") || upper.contains("DEBIT") || upper.equals("OUT")) {
            return TransferDirection.OUT;
        }
        return null;
    }

    private TransferDirection detectDirectionFromText(String desc) {
        if (desc == null) return TransferDirection.OUT;
        String upper = VietnameseBankParsingSupport.normalizeUpper(desc);
        if (upper.startsWith("NHAN TIEN") || upper.contains("NAP TIEN") || upper.contains("HOAN TIEN")) {
            return TransferDirection.IN;
        }
        return TransferDirection.OUT;
    }

    // -------------------------------------------------------------------------
    // CSV Reader (UTF-8 BOM + auto delimiter + RFC-4180 quotes)
    // -------------------------------------------------------------------------

    private List<List<String>> readCsvRows(InputStream is) throws IOException {
        byte[] allBytes = readLimitedBytes(is, MAX_XML_ENTRY_BYTES);
        String content = new String(allBytes, StandardCharsets.UTF_8);
        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }

        char delimiter = detectCsvDelimiter(content);
        List<List<String>> rows = new ArrayList<>();
        List<String> currentRow = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < content.length() && content.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    field.append(c);
                }
            } else {
                if (c == '"') {
                    inQuotes = true;
                } else if (c == delimiter) {
                    currentRow.add(field.toString().trim());
                    field.setLength(0);
                } else if (c == '\r') {
                    // Ignore CR
                } else if (c == '\n') {
                    currentRow.add(field.toString().trim());
                    field.setLength(0);
                    if (!isRowBlank(currentRow)) {
                        rows.add(currentRow);
                    }
                    currentRow = new ArrayList<>();
                } else {
                    field.append(c);
                }
            }
        }
        if (field.length() > 0 || !currentRow.isEmpty()) {
            currentRow.add(field.toString().trim());
            if (!isRowBlank(currentRow)) {
                rows.add(currentRow);
            }
        }
        return rows;
    }

    private char detectCsvDelimiter(String content) {
        int scanLimit = Math.min(content.length(), 4000);
        int commas = 0;
        int semicolons = 0;
        int lines = 0;
        for (int i = 0; i < scanLimit && lines < 10; i++) {
            char c = content.charAt(i);
            if (c == ',') commas++;
            else if (c == ';') semicolons++;
            else if (c == '\n') lines++;
        }
        return semicolons > commas ? ';' : ',';
    }

    // -------------------------------------------------------------------------
    // XLSX Reader (Pure JDK ZipInputStream + XXE-Hardened DOM XML)
    // -------------------------------------------------------------------------

    private List<List<String>> readXlsxRows(InputStream is) throws Exception {
        byte[] sharedStringsBytes = null;
        byte[] firstSheetBytes = null;

        try (ZipInputStream zis = new ZipInputStream(is, StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/');
                if ("xl/sharedStrings.xml".equalsIgnoreCase(name)) {
                    sharedStringsBytes = readLimitedBytes(zis, MAX_XML_ENTRY_BYTES);
                } else if ("xl/worksheets/sheet1.xml".equalsIgnoreCase(name)) {
                    firstSheetBytes = readLimitedBytes(zis, MAX_XML_ENTRY_BYTES);
                } else if (firstSheetBytes == null && name.toLowerCase(Locale.ROOT).startsWith("xl/worksheets/sheet")
                        && name.toLowerCase(Locale.ROOT).endsWith(".xml")) {
                    firstSheetBytes = readLimitedBytes(zis, MAX_XML_ENTRY_BYTES);
                }
                zis.closeEntry();
            }
        }

        if (firstSheetBytes == null) {
            throw new IllegalArgumentException("File .xlsx không hợp lệ hoặc không có trang tính (worksheet).");
        }

        DocumentBuilderFactory dbf = createHardenedXmlFactory();
        List<String> sharedStrings = sharedStringsBytes != null
                ? parseSharedStrings(dbf, sharedStringsBytes)
                : Collections.emptyList();

        Document sheetDoc = dbf.newDocumentBuilder().parse(new ByteArrayInputStream(firstSheetBytes));
        NodeList rowNodes = sheetDoc.getElementsByTagNameNS("*", "row");
        if (rowNodes.getLength() == 0) {
            rowNodes = sheetDoc.getElementsByTagName("row");
        }

        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < rowNodes.getLength(); i++) {
            Element rowEl = (Element) rowNodes.item(i);
            List<String> rowValues = new ArrayList<>();

            NodeList cellNodes = rowEl.getChildNodes();
            for (int j = 0; j < cellNodes.getLength(); j++) {
                Node node = cellNodes.item(j);
                if (node.getNodeType() != Node.ELEMENT_NODE) continue;
                String local = node.getLocalName() != null ? node.getLocalName() : node.getNodeName();
                if (!"c".equals(local)) continue;

                Element cellEl = (Element) node;
                String cellRef = cellEl.getAttribute("r");
                int colIdx = cellRef != null && !cellRef.isBlank()
                        ? parseColumnIndex(cellRef)
                        : rowValues.size();

                while (rowValues.size() <= colIdx) {
                    rowValues.add("");
                }
                rowValues.set(colIdx, extractCellText(cellEl, sharedStrings));
            }
            if (!isRowBlank(rowValues)) {
                rows.add(rowValues);
            }
        }
        return rows;
    }

    private DocumentBuilderFactory createHardenedXmlFactory() throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        return dbf;
    }

    private List<String> parseSharedStrings(DocumentBuilderFactory dbf, byte[] bytes) throws Exception {
        Document doc = dbf.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
        NodeList siNodes = doc.getElementsByTagNameNS("*", "si");
        if (siNodes.getLength() == 0) {
            siNodes = doc.getElementsByTagName("si");
        }
        List<String> strings = new ArrayList<>(siNodes.getLength());
        for (int i = 0; i < siNodes.getLength(); i++) {
            Element si = (Element) siNodes.item(i);
            NodeList tNodes = si.getElementsByTagNameNS("*", "t");
            if (tNodes.getLength() == 0) {
                tNodes = si.getElementsByTagName("t");
            }
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < tNodes.getLength(); k++) {
                sb.append(tNodes.item(k).getTextContent());
            }
            strings.add(sb.toString());
        }
        return strings;
    }

    private String extractCellText(Element cellEl, List<String> sharedStrings) {
        String type = cellEl.getAttribute("t");
        if ("inlineStr".equals(type)) {
            NodeList tNodes = cellEl.getElementsByTagNameNS("*", "t");
            if (tNodes.getLength() == 0) tNodes = cellEl.getElementsByTagName("t");
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < tNodes.getLength(); k++) {
                sb.append(tNodes.item(k).getTextContent());
            }
            return sb.toString().trim();
        }

        NodeList vNodes = cellEl.getElementsByTagNameNS("*", "v");
        if (vNodes.getLength() == 0) vNodes = cellEl.getElementsByTagName("v");
        if (vNodes.getLength() == 0) {
            return "";
        }
        String raw = vNodes.item(0).getTextContent();
        if (raw == null) return "";

        if ("s".equals(type)) {
            try {
                int idx = Integer.parseInt(raw.trim());
                return idx >= 0 && idx < sharedStrings.size() ? sharedStrings.get(idx).trim() : "";
            } catch (NumberFormatException ignored) {
                return "";
            }
        }
        return raw.trim();
    }

    private int parseColumnIndex(String cellRef) {
        Matcher m = CELL_COL_PATTERN.matcher(cellRef.trim());
        if (!m.find()) {
            return 0;
        }
        String letters = m.group(1).toUpperCase(Locale.ROOT);
        int col = 0;
        for (int i = 0; i < letters.length(); i++) {
            col = col * 26 + (letters.charAt(i) - 'A' + 1);
        }
        return Math.max(0, col - 1);
    }

    private byte[] readLimitedBytes(InputStream is, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = is.read(buf)) >= 0) {
            total += n;
            if (total > maxBytes) {
                throw new IllegalArgumentException("File sao kê vượt quá giới hạn kích thước cho phép.");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private String getCell(List<String> row, int colIdx) {
        if (colIdx < 0 || colIdx >= row.size()) return "";
        String val = row.get(colIdx);
        return val != null ? val : "";
    }

    private boolean isRowBlank(List<String> row) {
        for (String cell : row) {
            if (cell != null && !cell.isBlank()) return false;
        }
        return true;
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private record ColumnMapping(
            int headerRowIndex,
            int dateCol,
            int debitCol,
            int creditCol,
            int amountCol,
            int typeCol,
            int balanceCol,
            int descCol,
            int refCol
    ) {
    }

    private record SignedAmount(BigDecimal amount, TransferDirection direction) {
    }

    private record IndexedEvent(int rowIndex, ParsedBalanceEvent event) {
    }
}
