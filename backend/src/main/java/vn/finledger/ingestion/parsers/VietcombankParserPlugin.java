package vn.finledger.ingestion.parsers;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser plugin for Vietcombank (VCB) OTT App Push, SMS Banking, and Email alerts.
 */
@Component
@Order(10)
public class VietcombankParserPlugin implements FinancialMessageParserPlugin {

    public static final String PROVIDER_VCB = "VCB";

    private static final Pattern ACCOUNT_PATTERN = Pattern.compile(
            "(?:SO\\s*DU\\s*TK|SD\\s*TK|TK\\s*VCB|TAI\\s*KHOAN(?:\\s+TRICH\\s+NO|\\s+GHI\\s+CO|\\s+THANH\\s+TOAN)?|TK)\\s*[:.]?\\s*(?:VCB\\s*)?(\\d{8,18})\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern DEBIT_ACCOUNT_PATTERN = Pattern.compile(
            "(?:TAI\\s*KHOAN\\s*(?:NGUOI\\s*CHUYEN|TRICH\\s*NO|NGUON|CHUYEN)|TK\\s*(?:NGUOI\\s*CHUYEN|TRICH\\s*NO|NGUON)|DEBIT\\s*ACCOUNT|SOURCE\\s*ACCOUNT)"
                    + "(?:[\\s/()\\-]{0,6}(?:DEBIT\\s*ACCOUNT|SOURCE\\s*ACCOUNT)\\s*\\)?)?"
                    + "\\s*[:.]?\\s*(?:VCB\\s*)?(\\d{6,18})",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern CREDIT_ACCOUNT_PATTERN = Pattern.compile(
            "(?:TAI\\s*KHOAN\\s*GHI\\s*CO|TK\\s*GHI\\s*CO)\\s*[:.]?\\s*(?:VCB\\s*)?(\\d{6,18})",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern UNSIGNED_TABLE_AMOUNT_PATTERN = Pattern.compile(
            "(?:so\\s*tien(?!\\s*phi|\\s*bang\\s*chu)(?:\\s*giao\\s*dich|\\s*chuyen(?:\\s*khoan)?)?|gia\\s*tri|(?<!charge\\s)(?<!fee\\s)amount(?!\\s*in\\s*words))"
                    + "(?:[\\s/()\\-]{0,6}(?:transaction\\s*amount|amount)\\s*\\)?)?"
                    + "\\s*[:\\-]?\\s*(\\d{1,3}(?:[.,]\\d{3})+|\\d+)\\s*(?:VND|DONG|D)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern EMAIL_TRANS_REF_PATTERN = Pattern.compile(
            "(?:ma\\s*giao\\s*dich|so\\s*tham\\s*chieu|so\\s*lenh\\s*giao\\s*dich|order\\s*number|transaction\\s*(?:id|ref(?:erence)?|no))"
                    + "(?:[\\s/()\\-]{0,6}(?:order\\s*number|transaction\\s*(?:id|ref(?:erence)?|no)|ref(?:erence)?\\s*no)\\s*\\)?)?"
                    + "\\s*[:\\-#]?\\s*([A-Za-z0-9._-]{4,32})",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern SIGNED_CHANGE_PATTERN = Pattern.compile(
            "(?:thay\\s*doi|sd\\s*tk\\s*\\d+|tk\\s*(?:vcb)?\\s*\\d+|so\\s*tien|giao\\s*dich)[^\\r\\n+\\-]{0,40}?([+\\-])\\s*(\\d{1,3}(?:[.,]\\d{3})+|\\d+)\\s*(?:VND|DONG|VNĐ|Đ|D)?",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern UNSIGNED_CHANGE_PATTERN = Pattern.compile(
            "([+\\-])\\s*(\\d{1,3}(?:[.,]\\d{3})+|\\d+)\\s*(?:VND|VNĐ|DONG)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern RUNNING_BALANCE_PATTERN = Pattern.compile(
            "(?:so\\s*du(?:\\s+hien\\s+tai|\\s+kha\\s+dung|\\s+sau\\s+gd)?|\\bsd)\\s*[:.]?\\s*(\\d{1,3}(?:[.,]\\d{3})+|\\d+)\\s*(?:VND|VNĐ|DONG)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern REF_BLOCK_PATTERN = Pattern.compile(
            "Ref\\s+([^\\r\\n]+)$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern REF_CODE_MBVCB_PATTERN = Pattern.compile(
            "^(MBVCB\\.\\d+)(?:\\.(\\d{4,10}))?(?:\\.(.+))?$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern REF_CODE_PREFIX_PATTERN = Pattern.compile(
            "^((?:FT|ECOM|VCB|IBFT)[A-Za-z0-9_-]{4,24})(?:[.\\s]+(.+))?$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern NO_REF_DESC_PATTERN = Pattern.compile(
            "(?:Noi\\s*dung(?:\\s*(?:chuyen\\s*tien|giao\\s*dich))?|Mo\\s*ta|Chi\\s*tiet|Details\\s*of\\s*Payment)"
                    + "(?:[\\s/()\\-]{0,6}(?:Details\\s*of\\s*Payment|Details|Remarks|Content|Description)\\s*\\)?)?"
                    + "(?:\\s*[:\\-]\\s*|\\s+)([^\\r\\n]+)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern BOILERPLATE_CUTOFF_PATTERN = Pattern.compile(
            "(?:Cam\\s*on\\s*Quy\\s*khach|Thank\\s*you\\s*for\\s*banking|Luu\\s*y\\s*:|This\\s*confirmation\\s*is\\s*not|De\\s*dam\\s*bao\\s*an\\s*toan|To\\s*ensure\\s*safety|Day\\s*la\\s*email\\s*tu\\s*dong|This\\s*is\\s*an\\s*automated\\s*email)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern VND_TOKEN_PATTERN = Pattern.compile(
            "(\\d{1,3}(?:[.,]\\d{3})+|\\d+)\\s*(?:VND|DONG|D)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private record ReceiptFieldSpec(String key, Pattern pattern) {}

    private static final List<ReceiptFieldSpec> RECEIPT_FIELD_SPECS = List.of(
            new ReceiptFieldSpec("transDateTime", Pattern.compile("(?:Ngay\\s*,?\\s*gio\\s*giao\\s*dich(?:[\\s/()\\-]{0,6}Trans\\.?\\s*Date,?\\s*Time\\s*\\)?)?|Trans\\.?\\s*Date,?\\s*Time)", Pattern.CASE_INSENSITIVE)),
            new ReceiptFieldSpec("orderNumber", Pattern.compile("(?:So\\s*lenh\\s*giao\\s*dich(?:[\\s/()\\-]{0,6}Order\\s*Number\\s*\\)?)?|Order\\s*Number)", Pattern.CASE_INSENSITIVE)),
            new ReceiptFieldSpec("debitAccount", Pattern.compile("(?:Tai\\s*khoan\\s*(?:nguoi\\s*chuyen|nguon|trich\\s*no|chuyen)(?:[\\s/()\\-]{0,6}(?:Debit|Source)\\s*Account\\s*\\)?)?|Debit\\s*Account|Source\\s*Account)", Pattern.CASE_INSENSITIVE)),
            new ReceiptFieldSpec("remitterName", Pattern.compile("(?:Ten\\s*nguoi\\s*chuyen(?:\\s*tien)?(?:[\\s/()\\-]{0,6}Remitter'?s?\\s*Name\\s*\\)?)?|Remitter'?s?\\s*Name)", Pattern.CASE_INSENSITIVE)),
            new ReceiptFieldSpec("creditAccount", Pattern.compile("(?:Tai\\s*khoan\\s*(?:nguoi\\s*huong|nhan|ghi\\s*co)(?:[\\s/()\\-]{0,6}Credit\\s*Account\\s*\\)?)?|Credit\\s*Account)", Pattern.CASE_INSENSITIVE)),
            new ReceiptFieldSpec("beneficiaryName", Pattern.compile("(?:Ten\\s*nguoi\\s*huong(?:[\\s/()\\-]{0,6}Beneficiary\\s*Name\\s*\\)?)?|Nguoi\\s*nhan(?:[\\s/()\\-]{0,6}Beneficiary(?:\\s*Name)?\\s*\\)?)?|Beneficiary\\s*Name)", Pattern.CASE_INSENSITIVE)),
            new ReceiptFieldSpec("beneficiaryBank", Pattern.compile("(?:Ten\\s*ngan\\s*hang\\s*huong(?:[\\s/()\\-]{0,6}Beneficiary\\s*Bank(?:\\s*Name)?\\s*\\)?)?|Ngan\\s*hang\\s*huong(?:[\\s/()\\-]{0,6}Beneficiary\\s*Bank(?:\\s*Name)?\\s*\\)?)?|Beneficiary\\s*Bank(?:\\s*Name)?)", Pattern.CASE_INSENSITIVE)),
            new ReceiptFieldSpec("amountText", Pattern.compile("(?:So\\s*tien(?!\\s*phi|\\s*bang\\s*chu)(?:\\s*giao\\s*dich|\\s*chuyen(?:\\s*khoan)?)?(?:[\\s/()\\-]{0,6}(?:Transaction\\s*)?Amount\\s*\\)?)?)", Pattern.CASE_INSENSITIVE)),
            new ReceiptFieldSpec("chargeCode", Pattern.compile("(?:Loai\\s*phi(?:[\\s/()\\-]{0,6}Charge\\s*Code\\s*\\)?)?|Charge\\s*Code)", Pattern.CASE_INSENSITIVE)),
            new ReceiptFieldSpec("chargeAmountBlock", Pattern.compile("(?:So\\s*tien\\s*phi(?:[\\s/()\\-]{0,6}Charge\\s*Amount)?(?:\\s*Net\\s*income)?(?:\\s*VAT)?|Charge\\s*Amount(?:\\s*Net\\s*income)?(?:\\s*VAT)?)", Pattern.CASE_INSENSITIVE)),
            new ReceiptFieldSpec("detailsOfPayment", Pattern.compile("(?:Noi\\s*dung(?:\\s*(?:chuyen\\s*tien|giao\\s*dich))?(?:[\\s/()\\-]{0,6}(?:Details\\s*of\\s*Payment|Details|Remarks|Content|Description)\\s*\\)?)?|Details\\s*of\\s*Payment)", Pattern.CASE_INSENSITIVE))
    );

    @Override
    public String providerCode() {
        return PROVIDER_VCB;
    }

    @Override
    public boolean supports(String senderHint, String subject, String rawMessage, IngestionChannel channel) {
        if (rawMessage == null || rawMessage.isBlank()) {
            return false;
        }
        if (senderHint != null) {
            String senderUpper = senderHint.trim().toUpperCase(Locale.ROOT);
            boolean senderHasMoMo = senderUpper.contains("MOMO") || senderUpper.contains("MSERVICE");
            boolean senderHasVcb = senderUpper.contains("VCB") || senderUpper.contains("VIETCOMBANK");
            if (senderHasMoMo && !senderHasVcb) {
                return false;
            }
            if ((senderUpper.contains("VIETCOMBANK") || senderUpper.contains("VCBDIGIBANK")) && !senderHasMoMo) {
                return true;
            }
        }

        String combinedAscii = VietnameseBankParsingSupport.normalizeUpper(
                (senderHint != null ? senderHint + " " : "") +
                (subject != null ? subject + " " : "") +
                rawMessage
        );

        boolean hasVcbPattern = ACCOUNT_PATTERN.matcher(combinedAscii).find()
                || DEBIT_ACCOUNT_PATTERN.matcher(combinedAscii).find()
                || combinedAscii.contains("MBVCB.")
                || combinedAscii.contains("VCBDIGIBANK")
                || combinedAscii.contains("TK VCB")
                || combinedAscii.contains("SD TK ")
                || combinedAscii.contains("BIEN LAI CHUYEN TIEN QUA TAI KHOAN")
                || combinedAscii.contains("TAI KHOAN TRICH NO")
                || combinedAscii.contains("TAI KHOAN NGUON");

        if (hasVcbPattern) {
            return true;
        }

        // If message clearly belongs to MoMo ("VI MOMO" / "MA GD:"), do NOT claim it just because VCB is the funding source
        boolean looksLikeMoMo = combinedAscii.contains("VI MOMO")
                || combinedAscii.contains("MA GD:")
                || combinedAscii.contains("MOMO TRUNG TAM");
        if (looksLikeMoMo) {
            return false;
        }

        return senderHint != null && (
                senderHint.toUpperCase(Locale.ROOT).contains("VCB")
                        || senderHint.toUpperCase(Locale.ROOT).contains("VIETCOMBANK")
        );
    }

    @Override
    public Optional<ParsedBalanceEvent> parse(
            String senderHint,
            String subject,
            String rawMessage,
            IngestionChannel channel,
            Instant receivedAt
    ) {
        if (!supports(senderHint, subject, rawMessage, channel)) {
            return Optional.empty();
        }

        String ascii = VietnameseBankParsingSupport.normalizeAscii(rawMessage);
        String upper = ascii.toUpperCase(Locale.ROOT);

        // 1. Account identifier
        String accountIdentifier = null;
        Matcher debitAccMatcher = DEBIT_ACCOUNT_PATTERN.matcher(ascii);
        if (debitAccMatcher.find()) {
            accountIdentifier = debitAccMatcher.group(1);
        } else {
            Matcher accMatcher = ACCOUNT_PATTERN.matcher(ascii);
            if (accMatcher.find()) {
                accountIdentifier = accMatcher.group(1);
            }
        }

        // 2. Signed balance change (+/- amount), with fallback for VCB HTML/table e-receipt emails
        TransferDirection direction;
        BigDecimal amount;
        int searchBalanceAfterIndex;

        Matcher changeMatcher = SIGNED_CHANGE_PATTERN.matcher(ascii);
        if (!changeMatcher.find()) {
            changeMatcher = UNSIGNED_CHANGE_PATTERN.matcher(ascii);
            if (!changeMatcher.find()) {
                Matcher tableAmtMatcher = UNSIGNED_TABLE_AMOUNT_PATTERN.matcher(ascii);
                if (!tableAmtMatcher.find()) {
                    return Optional.empty();
                }
                boolean hasDebitContext = DEBIT_ACCOUNT_PATTERN.matcher(ascii).find()
                        || upper.contains("CHUYEN KHOAN")
                        || upper.contains("CHUYEN TIEN")
                        || upper.contains("BIEN LAI CHUYEN")
                        || upper.contains("THANH TOAN")
                        || upper.contains("TRICH NO")
                        || upper.contains("TAI KHOAN NGUON")
                        || upper.contains("DEBIT ACCOUNT");
                boolean hasCreditOnlyContext = !hasDebitContext
                        && (CREDIT_ACCOUNT_PATTERN.matcher(ascii).find() || upper.contains("NHAN TIEN"));
                direction = hasCreditOnlyContext ? TransferDirection.IN : TransferDirection.OUT;
                Optional<BigDecimal> tableAmtOpt = VietnameseBankParsingSupport.parseVndAmount(tableAmtMatcher.group(1));
                if (tableAmtOpt.isEmpty() || tableAmtOpt.get().compareTo(BigDecimal.ZERO) <= 0) {
                    return Optional.empty();
                }
                amount = tableAmtOpt.get();
                searchBalanceAfterIndex = tableAmtMatcher.end();
            } else {
                String sign = changeMatcher.group(1);
                direction = "-".equals(sign) ? TransferDirection.OUT : TransferDirection.IN;
                Optional<BigDecimal> amountOpt = VietnameseBankParsingSupport.parseVndAmount(changeMatcher.group(2));
                if (amountOpt.isEmpty() || amountOpt.get().compareTo(BigDecimal.ZERO) <= 0) {
                    return Optional.empty();
                }
                amount = amountOpt.get();
                searchBalanceAfterIndex = changeMatcher.end();
            }
        } else {
            String sign = changeMatcher.group(1);
            direction = "-".equals(sign) ? TransferDirection.OUT : TransferDirection.IN;
            Optional<BigDecimal> amountOpt = VietnameseBankParsingSupport.parseVndAmount(changeMatcher.group(2));
            if (amountOpt.isEmpty() || amountOpt.get().compareTo(BigDecimal.ZERO) <= 0) {
                return Optional.empty();
            }
            amount = amountOpt.get();
            searchBalanceAfterIndex = changeMatcher.end();
        }

        // 3. Running balance after tx (always look after the delta match so we don't pick up header words)
        BigDecimal runningBalance = null;
        String tailAfterDelta = ascii.substring(Math.min(searchBalanceAfterIndex, ascii.length()));
        Matcher balMatcher = RUNNING_BALANCE_PATTERN.matcher(tailAfterDelta);
        if (balMatcher.find()) {
            runningBalance = VietnameseBankParsingSupport.parseVndAmount(balMatcher.group(1)).orElse(null);
        }

        // 4. Timestamp
        Instant occurredAt = VietnameseBankParsingSupport.extractTimestampOrDefault(rawMessage, receivedAt);

        // 5. Structured VCB e-receipt fields (for VCB Digibank HTML / flattened email receipts)
        Map<String, String> receiptFields = extractReceiptFields(ascii);
        String structuredReceipt = buildStructuredReceipt(receiptFields);

        // 6. Reference code & actual description
        String refCode = null;
        String cleanDesc = null;

        Matcher refBlockMatcher = REF_BLOCK_PATTERN.matcher(ascii);
        if (refBlockMatcher.find()) {
            String refTail = refBlockMatcher.group(1).trim();
            Matcher mbvcbMatcher = REF_CODE_MBVCB_PATTERN.matcher(refTail);
            if (mbvcbMatcher.matches()) {
                refCode = mbvcbMatcher.group(1);
                cleanDesc = mbvcbMatcher.group(3) != null ? mbvcbMatcher.group(3).trim() : refTail;
            } else {
                Matcher prefixMatcher = REF_CODE_PREFIX_PATTERN.matcher(refTail);
                if (prefixMatcher.matches()) {
                    refCode = prefixMatcher.group(1);
                    cleanDesc = prefixMatcher.group(2) != null ? prefixMatcher.group(2).trim() : refTail;
                } else {
                    int spaceOrDot = findFirstRefSeparator(refTail);
                    if (spaceOrDot > 0) {
                        refCode = refTail.substring(0, spaceOrDot);
                        cleanDesc = refTail.substring(spaceOrDot + 1).trim();
                    } else {
                        refCode = refTail;
                        cleanDesc = refTail;
                    }
                }
            }
        } else {
            if (receiptFields.containsKey("orderNumber")) {
                refCode = receiptFields.get("orderNumber");
            } else {
                Matcher transRefMatcher = EMAIL_TRANS_REF_PATTERN.matcher(ascii);
                if (transRefMatcher.find()) {
                    refCode = transRefMatcher.group(1).trim();
                }
            }

            if (receiptFields.containsKey("detailsOfPayment")) {
                cleanDesc = receiptFields.get("detailsOfPayment");
            } else {
                Matcher noRefDesc = NO_REF_DESC_PATTERN.matcher(ascii);
                if (noRefDesc.find()) {
                    cleanDesc = stripBoilerplate(noRefDesc.group(1).trim());
                } else {
                    cleanDesc = stripBoilerplate(ascii);
                }
            }
        }

        // Strip trailing boilerplate ".CT tu ..." and email legal text
        if (cleanDesc == null || cleanDesc.isBlank()) {
            cleanDesc = stripBoilerplate(ascii);
        } else {
            cleanDesc = stripBoilerplate(cleanDesc);
            String cleanedNoBoiler = cleanDesc.replaceAll("\\.?CT\\s+tu\\s+\\d+.*$", "").trim();
            if (!cleanedNoBoiler.isBlank()) {
                cleanDesc = cleanedNoBoiler;
            }
        }

        // 7. Detect internal MoMo counterparty transfer hint (exclude MomoQR merchant payments like CIRCLE K)
        String upperDescAndRaw = (upper + " " + cleanDesc.toUpperCase(Locale.ROOT));
        boolean hasMoMoQrOnly = upperDescAndRaw.contains("MOMOQR")
                && !upperDescAndRaw.contains("VI MOMO")
                && !upperDescAndRaw.contains("NAP TIEN VI MOMO")
                && !upperDescAndRaw.contains("NAP VI MOMO");
        boolean isMoMoTransfer = !hasMoMoQrOnly && (upperDescAndRaw.contains("MOMO")
                || upperDescAndRaw.contains("M_SERVICE")
                || upperDescAndRaw.contains("MSERVICE"));

        String beneficiaryName = receiptFields.get("beneficiaryName");
        String counterpartyProvider = isMoMoTransfer ? "MOMO" : null;
        String counterpartyHint = isMoMoTransfer
                ? "MOMO"
                : (beneficiaryName != null && !beneficiaryName.isBlank() ? beneficiaryName : null);

        return Optional.of(new ParsedBalanceEvent(
                PROVIDER_VCB,
                channel != null ? channel : IngestionChannel.MOBILE_NOTIFICATION,
                accountIdentifier,
                direction,
                amount,
                runningBalance,
                cleanDesc,
                refCode,
                counterpartyHint,
                isMoMoTransfer,
                counterpartyProvider,
                occurredAt,
                structuredReceipt
        ));
    }

    private record LabelSpan(String key, int start, int end) {}

    private Map<String, String> extractReceiptFields(String ascii) {
        Map<String, String> result = new LinkedHashMap<>();
        if (ascii == null || ascii.isBlank()) {
            return result;
        }
        String upper = ascii.toUpperCase(Locale.ROOT);
        boolean looksLikeReceipt = upper.contains("BIEN LAI CHUYEN TIEN")
                || upper.contains("PAYMENT RECEIPT")
                || upper.contains("TAI KHOAN NGUOI HUONG")
                || upper.contains("CREDIT ACCOUNT")
                || upper.contains("SO LENH GIAO DICH");
        if (!looksLikeReceipt) {
            return result;
        }

        List<LabelSpan> spans = new ArrayList<>();
        for (ReceiptFieldSpec spec : RECEIPT_FIELD_SPECS) {
            Matcher m = spec.pattern().matcher(ascii);
            if (m.find()) {
                spans.add(new LabelSpan(spec.key(), m.start(), m.end()));
            }
        }
        if (spans.size() < 2) {
            return result;
        }
        spans.sort(Comparator.comparingInt(LabelSpan::start).thenComparingInt(LabelSpan::end));

        // Remove overlapping spans
        List<LabelSpan> nonOverlapping = new ArrayList<>();
        int cursor = 0;
        for (LabelSpan span : spans) {
            if (span.start() >= cursor) {
                nonOverlapping.add(span);
                cursor = span.end();
            }
        }

        int receiptEnd = ascii.length();
        Matcher cutoffMatcher = BOILERPLATE_CUTOFF_PATTERN.matcher(ascii);
        if (cutoffMatcher.find()) {
            receiptEnd = cutoffMatcher.start();
        }

        for (int i = 0; i < nonOverlapping.size(); i++) {
            LabelSpan current = nonOverlapping.get(i);
            int valStart = current.end();
            int valEnd = (i + 1 < nonOverlapping.size())
                    ? nonOverlapping.get(i + 1).start()
                    : receiptEnd;
            if (valEnd <= valStart) {
                continue;
            }
            String rawVal = ascii.substring(valStart, valEnd)
                    .replaceAll("^[\\s:\\-/]+", "")
                    .replaceAll("\\s+", " ")
                    .trim();
            if (!rawVal.isBlank()) {
                result.put(current.key(), rawVal);
            }
        }
        return result;
    }

    private String buildStructuredReceipt(Map<String, String> fields) {
        if (fields.size() < 2) {
            return null;
        }
        List<String> lines = new ArrayList<>();
        appendFieldLine(lines, "transDateTime", fields.get("transDateTime"));
        appendFieldLine(lines, "orderNumber", fields.get("orderNumber"));
        appendFieldLine(lines, "debitAccount", fields.get("debitAccount"));
        appendFieldLine(lines, "remitterName", fields.get("remitterName"));
        appendFieldLine(lines, "creditAccount", fields.get("creditAccount"));
        appendFieldLine(lines, "beneficiaryName", fields.get("beneficiaryName"));
        appendFieldLine(lines, "beneficiaryBank", fields.get("beneficiaryBank"));
        appendFieldLine(lines, "amountText", fields.get("amountText"));

        String chargeCode = fields.get("chargeCode");
        if (chargeCode != null && !chargeCode.isBlank()) {
            appendFieldLine(lines, "chargeCode", chargeCode);
        }

        String feeBlock = fields.get("chargeAmountBlock");
        if (feeBlock != null && !feeBlock.isBlank()) {
            List<String> feeTokens = new ArrayList<>();
            Matcher m = VND_TOKEN_PATTERN.matcher(feeBlock);
            while (m.find() && feeTokens.size() < 3) {
                feeTokens.add(m.group(1) + " VND");
            }
            if (!feeTokens.isEmpty()) {
                appendFieldLine(lines, "chargeAmount", feeTokens.get(0));
            }
            if (feeTokens.size() > 1) {
                appendFieldLine(lines, "netIncome", feeTokens.get(1));
            }
            if (feeTokens.size() > 2) {
                appendFieldLine(lines, "vatAmount", feeTokens.get(2));
            }
        }

        appendFieldLine(lines, "detailsOfPayment", fields.get("detailsOfPayment"));
        return lines.isEmpty() ? null : String.join("\n", lines);
    }

    private void appendFieldLine(List<String> lines, String key, String value) {
        if (value != null && !value.isBlank()) {
            lines.add(key + ": " + value.replace("\n", " ").replace("\r", " ").trim());
        }
    }

    private String stripBoilerplate(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        Matcher m = BOILERPLATE_CUTOFF_PATTERN.matcher(text);
        if (m.find() && m.start() > 0) {
            return text.substring(0, m.start()).replaceAll("[\\s\\-]+$", "").trim();
        }
        return text.trim();
    }

    private int findFirstRefSeparator(String refTail) {
        int spaceIdx = refTail.indexOf(' ');
        int dotIdx = refTail.indexOf('.');
        if (spaceIdx < 0) return dotIdx;
        if (dotIdx < 0) return spaceIdx;
        return Math.min(spaceIdx, dotIdx);
    }
}

