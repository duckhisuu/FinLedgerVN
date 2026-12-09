package vn.finledger.ingestion.ocr;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vn.finledger.ingestion.domain.BankAccountMapping;
import vn.finledger.ingestion.domain.CategorizationRule;
import vn.finledger.ingestion.dto.ReceiptIngestionResponse;
import vn.finledger.ingestion.repository.BankAccountMappingRepository;
import vn.finledger.ingestion.repository.CategorizationRuleRepository;
import vn.finledger.ingestion.security.PiiSanitizer;
import vn.finledger.ingestion.service.LocalTrainableCategorizer;
import vn.finledger.ingestion.service.ReceiptSplitIngestionService;
import vn.finledger.ledger.domain.Account;
import vn.finledger.ledger.domain.AccountType;
import vn.finledger.ledger.dto.JournalEntryResponse;
import vn.finledger.ledger.dto.PostingLegRequest;
import vn.finledger.ledger.dto.RecordTransactionRequest;
import vn.finledger.ledger.repository.AccountRepository;
import vn.finledger.ledger.service.LedgerService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class SpatialReceiptOcrParserTest {

    private SpatialReceiptLayoutParser spatialParser;
    private VietnameseReceiptLineItemExtractor lineItemExtractor;
    private LocalTrainableCategorizer localCategorizer;
    private ReceiptSplitIngestionService splitIngestionService;

    @Mock
    private BankAccountMappingRepository bankAccountMappingRepository;

    @Mock
    private CategorizationRuleRepository categorizationRuleRepository;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private LedgerService ledgerService;

    private final PiiSanitizer piiSanitizer = new PiiSanitizer();

    private UUID bankLedgerAccountId;
    private UUID foodExpenseAccountId;
    private UUID householdExpenseAccountId;
    private UUID suspenseExpenseAccountId;
    private BankAccountMapping mapping;

    @BeforeEach
    void setUp() {
        spatialParser = new SpatialReceiptLayoutParser();
        lineItemExtractor = new VietnameseReceiptLineItemExtractor();
        localCategorizer = new LocalTrainableCategorizer(categorizationRuleRepository, accountRepository);
        splitIngestionService = new ReceiptSplitIngestionService(
                bankAccountMappingRepository,
                localCategorizer,
                ledgerService,
                piiSanitizer
        );

        bankLedgerAccountId = UUID.randomUUID();
        foodExpenseAccountId = UUID.randomUUID();
        householdExpenseAccountId = UUID.randomUUID();
        suspenseExpenseAccountId = UUID.randomUUID();

        mapping = BankAccountMapping.builder()
                .id(UUID.randomUUID())
                .bankAccountNumber("1903666888999")
                .bankName("TCB")
                .ledgerAccountId(bankLedgerAccountId)
                .defaultSuspenseExpenseAccountId(suspenseExpenseAccountId)
                .build();
    }

    @Test
    @DisplayName("Test 1 - Skewed Receipt Y-Clustering: Correctly clusters tilted bounding boxes into horizontal lines")
    void testSkewedReceiptYClustering() {
        // Simulating a receipt photographed at a slight angle where left text and right price
        // drift vertically by 5 to 8 pixels, and OCR returns boxes in scrambled order
        List<OcrTextBox> boxes = new ArrayList<>();

        // Row 1: Item "SUA TUOI VINAMILK 180ML", Qty 2, Price "64.000"
        // yMin/yMax skewed: Box 1 (yCenter=110), Box 2 (yCenter=114), Box 3 (yCenter=117) -> drift of 7px
        OcrTextBox r1b1 = new OcrTextBox("SUA TUOI VINAMILK 180ML", 30, 100, 220, 120, 0.95);
        OcrTextBox r1b2 = new OcrTextBox("2", 240, 104, 255, 124, 0.96);
        OcrTextBox r1b3 = new OcrTextBox("64.000", 290, 107, 360, 127, 0.98);

        // Row 2: Item "BANH MI SANDWICH", Qty 1, Price "25.000"
        // Box 4 (yCenter=155), Box 5 (yCenter=159), Box 6 (yCenter=162) -> drift of 7px
        OcrTextBox r2b1 = new OcrTextBox("BANH MI SANDWICH", 30, 145, 200, 165, 0.94);
        OcrTextBox r2b2 = new OcrTextBox("1", 240, 149, 255, 169, 0.95);
        OcrTextBox r2b3 = new OcrTextBox("25.000", 290, 152, 360, 172, 0.97);

        // Intentionally scramble the input order
        boxes.add(r2b3);
        boxes.add(r1b1);
        boxes.add(r2b1);
        boxes.add(r1b3);
        boxes.add(r2b2);
        boxes.add(r1b2);

        // Run Spatial 2D Parser
        List<ReconstructedReceiptRow> reconstructedRows = spatialParser.parse(boxes);

        // Assertions: 2 coherent rows reconstructed
        assertThat(reconstructedRows).hasSize(2);

        ReconstructedReceiptRow row1 = reconstructedRows.get(0);
        ReconstructedReceiptRow row2 = reconstructedRows.get(1);

        // Assert boxes inside each row are sorted left-to-right by xMin
        assertThat(row1.getBoxes()).containsExactly(r1b1, r1b2, r1b3);
        assertThat(row2.getBoxes()).containsExactly(r2b1, r2b2, r2b3);

        assertThat(row1.getJoinedText()).isEqualTo("SUA TUOI VINAMILK 180ML 2 64.000");
        assertThat(row2.getJoinedText()).isEqualTo("BANH MI SANDWICH 1 25.000");

        // Extract items via lineItemExtractor
        ParsedReceiptResult parsed = lineItemExtractor.extract(reconstructedRows);
        assertThat(parsed.getLineItems()).hasSize(2);

        ReceiptLineItemDto item1 = parsed.getLineItems().get(0);
        assertThat(item1.getProductName()).isEqualTo("SUA TUOI VINAMILK 180ML");
        assertThat(item1.getQuantity()).isEqualByComparingTo(new BigDecimal("2"));
        assertThat(item1.getLineAmount()).isEqualByComparingTo(new BigDecimal("64000"));

        ReceiptLineItemDto item2 = parsed.getLineItems().get(1);
        assertThat(item2.getProductName()).isEqualTo("BANH MI SANDWICH");
        assertThat(item2.getQuantity()).isEqualByComparingTo(new BigDecimal("1"));
        assertThat(item2.getLineAmount()).isEqualByComparingTo(new BigDecimal("25000"));

        assertThat(parsed.getCalculatedSumAmount()).isEqualByComparingTo(new BigDecimal("89000"));
    }

    @Test
    @DisplayName("Test 2 - Two-Line Supermarket Receipt & Footer Filtering (WinMart style with OCR 'O' fix)")
    void testTwoLineSupermarketReceiptAndFooterFiltering() {
        // Simulating WinMart receipt with Header, 3 Two-Line items, and Footer with Tiền khách đưa / Tiền trả lại
        List<OcrTextBox> boxes = new ArrayList<>();

        // Header Rows
        boxes.add(new OcrTextBox("WINMART+ LE DUAN", 40, 20, 250, 40, 0.98));
        boxes.add(new OcrTextBox("Dia chi: 123 Le Duan, Da Nang", 40, 50, 320, 70, 0.95));
        boxes.add(new OcrTextBox("HD: 009283 - Thu Ngan: NV01", 40, 80, 280, 100, 0.92));

        // Item 1 (Two-Line wrapped):
        // Line 1: Name "THIT BA CHI HEO KHAY 500G"
        boxes.add(new OcrTextBox("THIT BA CHI HEO KHAY 500G", 40, 120, 310, 140, 0.99));
        // Line 2: Formula "1 x 120.000 120.000" (with OCR confusion: "120.00O")
        boxes.add(new OcrTextBox("1 x 120.00O 120.00O", 50, 150, 320, 170, 0.96));

        // Item 2 (Two-Line wrapped with decimal quantity):
        // Line 1: Name "CA HOI NA UY FILLET"
        boxes.add(new OcrTextBox("CA HOI NA UY FILLET", 40, 190, 260, 210, 0.97));
        // Line 2: Formula "0.52 kg x 200.000 104.000"
        boxes.add(new OcrTextBox("0.52 kg x 200.000 104.000", 50, 220, 330, 240, 0.98));

        // Item 3 (Two-Line wrapped):
        // Line 1: Name "RAU CAI XANH DALAT 300G"
        boxes.add(new OcrTextBox("RAU CAI XANH DALAT 300G", 40, 260, 290, 280, 0.98));
        // Line 2: Formula "2 x 63.000 126.000"
        boxes.add(new OcrTextBox("2 x 63.000 126.000", 50, 290, 310, 310, 0.97));

        // Footer Rows:
        // Total line: 120.000 + 104.000 + 126.000 = 350.000
        boxes.add(new OcrTextBox("TỔNG CỘNG: 350.000", 40, 340, 320, 360, 0.99));
        // Payment info that must be ignored
        boxes.add(new OcrTextBox("TIỀN KHÁCH ĐƯA: 500.000", 40, 380, 320, 400, 0.95));
        boxes.add(new OcrTextBox("TIỀN TRẢ LẠI: 150.000", 40, 410, 320, 430, 0.94));

        // Spatial grouping
        List<ReconstructedReceiptRow> rows = spatialParser.parse(boxes);

        // State Machine extraction
        ParsedReceiptResult parsed = lineItemExtractor.extract(rows);

        // Assertions: Exactly 3 items extracted
        assertThat(parsed.getLineItems()).hasSize(3);

        ReceiptLineItemDto item1 = parsed.getLineItems().get(0);
        assertThat(item1.getProductName()).isEqualTo("THIT BA CHI HEO KHAY 500G");
        assertThat(item1.getQuantity()).isEqualByComparingTo(new BigDecimal("1"));
        assertThat(item1.getUnitPrice()).isEqualByComparingTo(new BigDecimal("120000"));
        assertThat(item1.getLineAmount()).isEqualByComparingTo(new BigDecimal("120000"));

        ReceiptLineItemDto item2 = parsed.getLineItems().get(1);
        assertThat(item2.getProductName()).isEqualTo("CA HOI NA UY FILLET");
        assertThat(item2.getQuantity()).isEqualByComparingTo(new BigDecimal("0.52"));
        assertThat(item2.getUnitPrice()).isEqualByComparingTo(new BigDecimal("200000"));
        assertThat(item2.getLineAmount()).isEqualByComparingTo(new BigDecimal("104000"));

        ReceiptLineItemDto item3 = parsed.getLineItems().get(2);
        assertThat(item3.getProductName()).isEqualTo("RAU CAI XANH DALAT 300G");
        assertThat(item3.getQuantity()).isEqualByComparingTo(new BigDecimal("2"));
        assertThat(item3.getUnitPrice()).isEqualByComparingTo(new BigDecimal("63000"));
        assertThat(item3.getLineAmount()).isEqualByComparingTo(new BigDecimal("126000"));

        // Verify total amount matches exactly 350.000
        assertThat(parsed.getDetectedTotalAmount()).isEqualByComparingTo(new BigDecimal("350000"));
        assertThat(parsed.getCalculatedSumAmount()).isEqualByComparingTo(new BigDecimal("350000"));

        // Verify that TIEN KHACH DUA (500.000) and TIEN TRA LAI (150.000) were NOT added as line items
        boolean containsPaymentLines = parsed.getLineItems().stream()
                .anyMatch(i -> i.getProductName().contains("KHÁCH ĐƯA") || i.getProductName().contains("TRẢ LẠI"));
        assertThat(containsPaymentLines).isFalse();
    }

    @Test
    @DisplayName("Test 3 - End-to-End OCR to Double-Entry Ledger: Balanced journal entry with algebraic SUM = 0.0000")
    void testEndToEndOcrToDoubleEntryLedger() {
        // Train N-gram Categorizer with food and grocery accounts
        localCategorizer.train("thit ba chi heo", foodExpenseAccountId);
        localCategorizer.train("ca hoi na uy", foodExpenseAccountId);
        localCategorizer.train("rau cai xanh", foodExpenseAccountId);

        when(bankAccountMappingRepository.findByBankAccountNumber("1903666888999"))
                .thenReturn(Optional.of(mapping));

        UUID generatedJournalId = UUID.randomUUID();
        when(ledgerService.recordTransaction(any(RecordTransactionRequest.class)))
                .thenAnswer(invocation -> {
                    RecordTransactionRequest req = invocation.getArgument(0);
                    // Verify double-entry balancing invariant strictly: SUM(legs) must equal 0.0000
                    BigDecimal sum = req.getPostingLegs().stream()
                            .map(PostingLegRequest::getAmount)
                            .reduce(BigDecimal.ZERO, BigDecimal::add)
                            .setScale(4, RoundingMode.HALF_EVEN);

                    assertThat(sum).isEqualByComparingTo(BigDecimal.ZERO.setScale(4));

                    return JournalEntryResponse.builder()
                            .id(generatedJournalId)
                            .transactionDate(req.getTransactionDate())
                            .description(req.getDescription())
                            .referenceId(req.getReferenceId())
                            .build();
                });

        // 1. Raw OCR input boxes from receipt
        List<OcrTextBox> boxes = List.of(
                new OcrTextBox("WINMART+ LE DUAN", 40, 20, 250, 40, 0.98),
                new OcrTextBox("THIT BA CHI HEO KHAY 500G", 40, 120, 310, 140, 0.99),
                new OcrTextBox("1 x 120.000 120.000", 50, 150, 320, 170, 0.96),
                new OcrTextBox("CA HOI NA UY FILLET", 40, 190, 260, 210, 0.97),
                new OcrTextBox("0.52 kg x 200.000 104.000", 50, 220, 330, 240, 0.98),
                new OcrTextBox("RAU CAI XANH DALAT 300G", 40, 260, 290, 280, 0.98),
                new OcrTextBox("2 x 63.000 126.000", 50, 290, 310, 310, 0.97),
                new OcrTextBox("TỔNG CỘNG: 350.000", 40, 340, 320, 360, 0.99)
        );

        // 2. Spatial Layout Parsing
        List<ReconstructedReceiptRow> rows = spatialParser.parse(boxes);

        // 3. Receipt Line Item Extraction
        ParsedReceiptResult parsed = lineItemExtractor.extract(rows);
        assertThat(parsed.getLineItems()).hasSize(3);

        // 4. Ingest into Double-Entry Ledger
        ReceiptIngestionResponse response = splitIngestionService.ingestParsedReceipt(
                "1903666888999",
                parsed,
                new BigDecimal("350000")
        );

        // 5. Verification
        assertThat(response).isNotNull();
        assertThat(response.getJournalEntryId()).isEqualTo(generatedJournalId);
        assertThat(response.getStatus()).isEqualTo("PROCESSED");
        assertThat(response.getTotalPaidAmount()).isEqualByComparingTo(new BigDecimal("350000"));

        // Capture the transaction recorded into LedgerService
        ArgumentCaptor<RecordTransactionRequest> captor = ArgumentCaptor.forClass(RecordTransactionRequest.class);
        verify(ledgerService, times(1)).recordTransaction(captor.capture());

        RecordTransactionRequest capturedReq = captor.getValue();
        List<PostingLegRequest> legs = capturedReq.getPostingLegs();

        // 3 expense legs + 1 bank credit leg = 4 posting legs
        assertThat(legs).hasSize(4);

        // Sum of all legs must equal 0.0000
        BigDecimal algebraicSum = legs.stream()
                .map(PostingLegRequest::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(4, RoundingMode.HALF_EVEN);
        assertThat(algebraicSum).isEqualByComparingTo(BigDecimal.ZERO.setScale(4));

        // Check Bank credit leg: must equal -350000.0000
        PostingLegRequest bankLeg = legs.stream()
                .filter(l -> l.getAccountId().equals(bankLedgerAccountId))
                .findFirst()
                .orElseThrow();
        assertThat(bankLeg.getAmount()).isEqualByComparingTo(new BigDecimal("-350000.0000"));

        // Check Expense debit legs: sum of debits must equal +350000.0000
        BigDecimal expenseDebits = legs.stream()
                .filter(l -> !l.getAccountId().equals(bankLedgerAccountId))
                .map(PostingLegRequest::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(4, RoundingMode.HALF_EVEN);
        assertThat(expenseDebits).isEqualByComparingTo(new BigDecimal("350000.0000"));
    }

    @Test
    @DisplayName("Test 5 - KiotViet POS Receipt: Filters phone number, extracts 3-column items, and separates footer totals")
    void testKiotVietReceiptExtraction() {
        // 36 real OCR text boxes from the user's KiotViet grocery receipt
        List<OcrTextBox> boxes = List.of(
                new OcrTextBox("taphoaa83", 281, 64, 389, 97, 1.00),
                new OcrTextBox("Điên thoai: 0912259491", 221, 88, 452, 142, 0.95),
                new OcrTextBox("Đia chl:--", 285, 79, 389, 113, 0.88),
                new OcrTextBox("HÓA DO'N TAM TÍNH", 221, 132, 456, 181, 0.97),
                new OcrTextBox("Só HD: Hóa đon 7", 249, 161, 431, 200, 0.98),
                new OcrTextBox("Ngày 22 tháng 01 năm 2026", 205, 185, 479, 228, 0.97),
                new OcrTextBox("g: Khách lě", 185, 229, 305, 260, 0.98),
                new OcrTextBox("CCD:", 127, 305, 185, 333, 0.95),
                new OcrTextBox("Don glá", 72, 364, 169, 395, 0.96),
                new OcrTextBox("SL", 376, 374, 411, 400, 1.00),
                new OcrTextBox("Thành tlèn", 470, 377, 588, 411, 0.97),
                new OcrTextBox("Sa Té Tôm Thun Phát 85gr (108c/t)", 72, 400, 490, 445, 0.98),
                new OcrTextBox("9,000", 69, 440, 135, 468, 1.00),
                new OcrTextBox("4", 393, 452, 414, 477, 1.00),
                new OcrTextBox("36,000", 518, 456, 593, 485, 0.98),
                new OcrTextBox("Turo'ng Ót Chin-Su 500Gr (12c/t)", 67, 477, 447, 522, 0.97),
                new OcrTextBox("30,000", 64, 518, 144, 547, 1.00),
                new OcrTextBox("2", 394, 529, 414, 555, 1.00),
                new OcrTextBox("60,000", 521, 535, 597, 563, 1.00),
                new OcrTextBox("Låu Thái Aji-Quick 50Gr (60g/t)", 61, 556, 430, 603, 0.98),
                new OcrTextBox("8,000", 56, 599, 127, 630, 1.00),
                new OcrTextBox("6", 394, 612, 414, 638, 1.00),
                new OcrTextBox("48,000", 521, 615, 600, 645, 1.00),
                new OcrTextBox("Giáy An AL Airline 0001 (14b/t) (DMV)", 57, 640, 508, 690, 0.97),
                new OcrTextBox("28,000", 51, 686, 136, 719, 1.00),
                new OcrTextBox("2", 393, 698, 413, 724, 1.00),
                new OcrTextBox("56,000", 521, 699, 600, 730, 0.94),
                new OcrTextBox("Tồng tin hàng:", 235, 762, 423, 801, 0.97),
                new OcrTextBox("200,000", 507, 771, 595, 800, 1.00),
                new OcrTextBox("Chit khu :", 276, 802, 420, 837, 0.99),
                new OcrTextBox("0", 574, 812, 592, 835, 1.00),
                new OcrTextBox("Tóng thanh toán:", 214, 841, 417, 876, 0.99),
                new OcrTextBox("200,000", 500, 846, 589, 874, 1.00),
                new OcrTextBox("(Hai trăm nghin đng chǎn)", 44, 882, 348, 912, 0.94),
                new OcrTextBox("Quét mà thanh toán", 204, 919, 428, 940, 0.96),
                new OcrTextBox("Căm an và hęn găp lail", 191, 964, 437, 989, 0.85)
        );

        // 1. Spatial Parsing
        List<ReconstructedReceiptRow> rows = spatialParser.parse(boxes);

        // 2. Extractor
        ParsedReceiptResult parsed = lineItemExtractor.extract(rows);

        // 3. Verify exactly 4 products extracted, no phone number and no footer lines
        assertThat(parsed.getLineItems()).hasSize(4);

        ReceiptLineItemDto item1 = parsed.getLineItems().get(0);
        assertThat(item1.getProductName()).contains("Sa Té Tôm");
        assertThat(item1.getQuantity()).isEqualByComparingTo(new BigDecimal("4"));
        assertThat(item1.getUnitPrice()).isEqualByComparingTo(new BigDecimal("9000"));
        assertThat(item1.getLineAmount()).isEqualByComparingTo(new BigDecimal("36000"));

        ReceiptLineItemDto item2 = parsed.getLineItems().get(1);
        assertThat(item2.getProductName()).contains("Chin-Su");
        assertThat(item2.getQuantity()).isEqualByComparingTo(new BigDecimal("2"));
        assertThat(item2.getUnitPrice()).isEqualByComparingTo(new BigDecimal("30000"));
        assertThat(item2.getLineAmount()).isEqualByComparingTo(new BigDecimal("60000"));

        ReceiptLineItemDto item3 = parsed.getLineItems().get(2);
        assertThat(item3.getProductName()).contains("Aji-Quick");
        assertThat(item3.getQuantity()).isEqualByComparingTo(new BigDecimal("6"));
        assertThat(item3.getUnitPrice()).isEqualByComparingTo(new BigDecimal("8000"));
        assertThat(item3.getLineAmount()).isEqualByComparingTo(new BigDecimal("48000"));

        ReceiptLineItemDto item4 = parsed.getLineItems().get(3);
        assertThat(item4.getProductName()).contains("Airline");
        assertThat(item4.getQuantity()).isEqualByComparingTo(new BigDecimal("2"));
        assertThat(item4.getUnitPrice()).isEqualByComparingTo(new BigDecimal("28000"));
        assertThat(item4.getLineAmount()).isEqualByComparingTo(new BigDecimal("56000"));

        // 4. Verify Total & Calculated sum equal 200,000 VND
        assertThat(parsed.getCalculatedSumAmount()).isEqualByComparingTo(new BigDecimal("200000"));
        assertThat(parsed.getDetectedTotalAmount()).isEqualByComparingTo(new BigDecimal("200000"));
    }

    @Test
    @DisplayName("Test 6 - KiotViet Stacked Header Split, Receipt Date Extraction & Full Vietnamese Diacritics")
    void testKiotVietStackedHeaderDateExtractionAndVietnameseDiacritics() {
        List<OcrTextBox> boxes = List.of(
                new OcrTextBox("KiotViet", 240, 20, 420, 50, 0.98),
                new OcrTextBox("taphoaa83", 264, 64, 375, 98, 0.96),
                new OcrTextBox("Địa chỉ: --", 270, 81, 362, 111, 0.94),
                new OcrTextBox("Điện thoại: 0912259491", 206, 98, 439, 138, 0.95),
                new OcrTextBox("HÓA ĐƠN TẠM TÍNH", 206, 136, 446, 178, 0.98),
                new OcrTextBox("Số HĐ: Hóa đơn 7", 235, 164, 421, 198, 0.96),
                new OcrTextBox("gày 22 tháng 01 năm 2026", 193, 189, 470, 226, 0.93),
                new OcrTextBox("Đơn giá", 68, 371, 167, 405, 0.97),
                new OcrTextBox("SL", 370, 370, 410, 401, 0.99),
                new OcrTextBox("Thành tiền", 464, 370, 587, 405, 0.99),
                new OcrTextBox("Sa Tế Tôm Thuận Phát 85gr (108c/t)", 68, 409, 489, 442, 0.97),
                new OcrTextBox("9,000", 65, 449, 135, 479, 0.98),
                new OcrTextBox("4", 392, 449, 412, 474, 0.99),
                new OcrTextBox("36,000", 515, 449, 593, 477, 0.99),
                new OcrTextBox("Tương Ớt Chin-Su 500Gr (12c/t)", 65, 484, 450, 521, 0.97),
                new OcrTextBox("30,000", 62, 525, 149, 557, 0.98),
                new OcrTextBox("2", 394, 527, 418, 553, 0.99),
                new OcrTextBox("60,000", 521, 526, 601, 557, 0.99),
                new OcrTextBox("Lẩu Thái Aji-Quick 50Gr (60g/t)", 62, 565, 435, 601, 0.97),
                new OcrTextBox("8,000", 60, 607, 134, 640, 0.98),
                new OcrTextBox("6", 398, 609, 421, 636, 0.99),
                new OcrTextBox("48,000", 525, 607, 607, 639, 0.99),
                new OcrTextBox("Giấy Ăn AL Airline 0001 (14b/t) (DMV)", 61, 649, 517, 684, 0.98),
                new OcrTextBox("28,000", 56, 693, 146, 728, 0.99),
                new OcrTextBox("2", 399, 694, 422, 721, 0.99),
                new OcrTextBox("56,000", 528, 691, 609, 724, 0.99),
                new OcrTextBox("Tổng thanh toán:", 225, 841, 433, 880, 0.97),
                new OcrTextBox("200,000", 510, 835, 602, 869, 0.99)
        );

        List<ReconstructedReceiptRow> rows = spatialParser.parse(boxes);
        ParsedReceiptResult parsed = lineItemExtractor.extract(rows);

        assertThat(parsed.getMerchantName()).isEqualTo("taphoaa83");
        assertThat(parsed.getReceiptDate()).isEqualTo("2026-01-22");
        assertThat(parsed.getLineItems()).hasSize(4);
        assertThat(parsed.getLineItems().get(0).getProductName()).isEqualTo("Sa Tế Tôm Thuận Phát 85gr (108c/t)");
        assertThat(parsed.getLineItems().get(1).getProductName()).isEqualTo("Tương Ớt Chin-Su 500Gr (12c/t)");
        assertThat(parsed.getLineItems().get(2).getProductName()).isEqualTo("Lẩu Thái Aji-Quick 50Gr (60g/t)");
        assertThat(parsed.getLineItems().get(3).getProductName()).isEqualTo("Giấy Ăn AL Airline 0001 (14b/t) (DMV)");
        assertThat(parsed.getCalculatedSumAmount()).isEqualByComparingTo(new BigDecimal("200000"));
        assertThat(parsed.getDetectedTotalAmount()).isEqualByComparingTo(new BigDecimal("200000"));
    }

    @Test
    @DisplayName("Test 6 - PaddleOcrRestClient normalizes Render bare slug, host, full URL, and local defaults cleanly")
    void testNormalizeOcrWorkerUrl() {
        assertThat(PaddleOcrRestClient.normalizeOcrWorkerUrl("finledger-ocr-worker"))
                .isEqualTo("https://finledger-ocr-worker.onrender.com");
        assertThat(PaddleOcrRestClient.normalizeOcrWorkerUrl("finledger-ocr-worker.onrender.com/"))
                .isEqualTo("https://finledger-ocr-worker.onrender.com");
        assertThat(PaddleOcrRestClient.normalizeOcrWorkerUrl("https://finledger-ocr-worker.onrender.com/"))
                .isEqualTo("https://finledger-ocr-worker.onrender.com");
        assertThat(PaddleOcrRestClient.normalizeOcrWorkerUrl("http://ocr-worker:8081/"))
                .isEqualTo("http://ocr-worker:8081");
        assertThat(PaddleOcrRestClient.normalizeOcrWorkerUrl(""))
                .isEqualTo("http://localhost:8081");
        assertThat(PaddleOcrRestClient.normalizeOcrWorkerUrl(null))
                .isEqualTo("http://localhost:8081");
    }
}
