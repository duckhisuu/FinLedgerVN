package vn.finledger.ingestion;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vn.finledger.ingestion.dedup.MultiSourceIngestionService;
import vn.finledger.ingestion.domain.BankAccountMapping;
import vn.finledger.ingestion.dto.QuickImportSummaryResponse;
import vn.finledger.ingestion.dto.QuickPasteSyncRequest;
import vn.finledger.ingestion.parsers.BankStatementImportParser;
import vn.finledger.ingestion.parsers.MoMoWalletParserPlugin;
import vn.finledger.ingestion.parsers.ParsedBalanceEvent;
import vn.finledger.ingestion.parsers.TransferDirection;
import vn.finledger.ingestion.parsers.VietcombankParserPlugin;
import vn.finledger.ingestion.repository.BankAccountMappingRepository;
import vn.finledger.ingestion.service.ConnectedSourceService;
import vn.finledger.ingestion.service.QuickBankImportService;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuickBankImportAndStatementParserTest {

    private BankStatementImportParser statementParser;
    private QuickBankImportService quickImportService;

    @Mock
    private BankAccountMappingRepository mappingRepository;
    @Mock
    private ConnectedSourceService connectedSourceService;
    @Mock
    private MultiSourceIngestionService multiSourceIngestionService;

    @BeforeEach
    void setUp() {
        statementParser = new BankStatementImportParser();
        quickImportService = new QuickBankImportService(
                List.of(new VietcombankParserPlugin(), new MoMoWalletParserPlugin()),
                statementParser,
                mappingRepository,
                connectedSourceService,
                multiSourceIngestionService
        );
    }

    @Test
    @DisplayName("1. Parses VCB Digibank CSV with BOM, account preamble, chronological sort & MoMo internal transfer")
    void parsesVcbCsvStatement() {
        String csv = "\uFEFF"
                + "NGAN HANG TMCP NGOAI THUONG VIET NAM - VIETCOMBANK\n"
                + "Số tài khoản:,0011001988888\n"
                + "STT,Ngày GD,Số CT,Số tiền ghi nợ,Số tiền ghi có,Số dư,Nội dung giao dịch\n"
                + "1,15/11/2026 10:30:00,FT992002,\"500,000\",,\"11,950,000\",ECOM.MOMO.Nap tien vi MoMo\n"
                + "2,13/11/2026 09:00:00,FT991001,\"55,000\",,\"12,450,000\",An trua bun cha\n"
                + "3,14/11/2026 18:15:00,FT991555,,\"2,000,000\",\"12,450,000\",Luong thuong thang 11\n";

        BankStatementImportParser.StatementParseResult result = statementParser.parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)),
                "sao_ke_vcb.csv",
                "AUTO"
        );

        assertThat(result.detectedProvider()).isEqualTo("VCB");
        assertThat(result.detectedAccountNumber()).isEqualTo("0011001988888");
        assertThat(result.events()).hasSize(3);

        // Chronological: Nov 13 -> Nov 14 -> Nov 15
        ParsedBalanceEvent first = result.events().get(0);
        assertThat(first.transferDirection()).isEqualTo(TransferDirection.OUT);
        assertThat(first.amount()).isEqualByComparingTo(new BigDecimal("55000.0000"));
        assertThat(first.extractedReferenceCode()).isEqualTo("FT991001");

        ParsedBalanceEvent second = result.events().get(1);
        assertThat(second.transferDirection()).isEqualTo(TransferDirection.IN);
        assertThat(second.amount()).isEqualByComparingTo(new BigDecimal("2000000.0000"));

        ParsedBalanceEvent third = result.events().get(2);
        assertThat(third.transferDirection()).isEqualTo(TransferDirection.OUT);
        assertThat(third.amount()).isEqualByComparingTo(new BigDecimal("500000.0000"));
        assertThat(third.linkedBankTransfer()).isTrue();
        assertThat(third.counterpartyProviderCode()).isEqualTo("MOMO");
    }

    @Test
    @DisplayName("2. Parses pure-JDK XLSX workbook with sparse cells, sharedStrings, and Excel serial dates")
    void parsesMinimalXlsxWorkbook() throws Exception {
        byte[] xlsxBytes = buildSyntheticXlsx();

        BankStatementImportParser.StatementParseResult result = statementParser.parse(
                new ByteArrayInputStream(xlsxBytes),
                "vcb_statement.xlsx",
                "VCB"
        );

        assertThat(result.detectedProvider()).isEqualTo("VCB");
        assertThat(result.events()).hasSize(1);
        ParsedBalanceEvent ev = result.events().get(0);
        assertThat(ev.transferDirection()).isEqualTo(TransferDirection.OUT);
        assertThat(ev.amount()).isEqualByComparingTo(new BigDecimal("125000.0000"));
        assertThat(ev.runningBalanceAfterTx()).isEqualByComparingTo(new BigDecimal("5875000.0000"));
        assertThat(ev.rawDescription()).isEqualTo("Thanh toan Circle K");
        assertThat(ev.extractedReferenceCode()).isEqualTo("FT888123");
    }

    @Test
    @DisplayName("3. Generates deterministic yet non-colliding ref codes for MoMo CSV without reference column")
    void generatesDeterministicNonCollidingRefsForMoMoCsv() {
        String csv = "Thời gian,Loại giao dịch,Số tiền,Số dư ví,Lời nhắn\n"
                + "20/11/2026 08:15:00,Thanh toán,-35.000 đ,465.000 đ,Cà phê sáng\n"
                + "20/11/2026 08:15:00,Thanh toán,-35.000 đ,430.000 đ,Cà phê sáng\n";

        BankStatementImportParser.StatementParseResult firstRun = statementParser.parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)),
                "momo_lichsu.csv",
                "MOMO"
        );
        BankStatementImportParser.StatementParseResult secondRun = statementParser.parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)),
                "momo_lichsu.csv",
                "MOMO"
        );

        assertThat(firstRun.events()).hasSize(2);
        String ref1 = firstRun.events().get(0).extractedReferenceCode();
        String ref2 = firstRun.events().get(1).extractedReferenceCode();
        assertThat(ref1).startsWith("STMT-");
        assertThat(ref2).startsWith("STMT-").isNotEqualTo(ref1);
        assertThat(secondRun.events().get(0).extractedReferenceCode()).isEqualTo(ref1);
        assertThat(secondRun.events().get(1).extractedReferenceCode()).isEqualTo(ref2);
    }

    @Test
    @DisplayName("4. Quick-paste preview splits multi-line VCB & MoMo alerts without mutating ledger")
    void quickPastePreviewSplitsMultiAlerts() {
        UUID userId = UUID.randomUUID();
        when(mappingRepository.findByUserIdAndProviderCodeAndAccountIdentifier(userId, "VCB", "0011001988888"))
                .thenReturn(Optional.of(BankAccountMapping.builder().providerCode("VCB").accountIdentifier("0011001988888").build()));
        when(mappingRepository.findFirstByUserIdAndProviderCodeOrderByCreatedAtAsc(userId, "MOMO"))
                .thenReturn(Optional.empty());

        String multiText = """
                Số dư TK VCB 0011001988888 thay đổi -55,000 VND lúc 13-11-2026 14:20:10. Số dư 12,450,000 VND. Ref MBVCB.73829102.091234.An trua bun cha
                Bạn vừa thanh toán 45.000đ cho CIRCLE K VIETNAM. Mã GD: 68291048291. Số dư ví: 320.000đ. Nội dung: Mua nuoc ngot
                SD TK 0011001988888 +500,000VND luc 13-11-2026 16:00:00. SD 12,950,000VND. Ref FT555111.Thuong du an
                """;

        QuickImportSummaryResponse preview = quickImportService.importQuickPaste(userId, QuickPasteSyncRequest.builder()
                .rawText(multiText)
                .providerHint("AUTO")
                .previewOnly(true)
                .autoCreateSource(true)
                .build());

        assertThat(preview.isPreviewOnly()).isTrue();
        assertThat(preview.getReadyCount()).isEqualTo(3);
        assertThat(preview.getUnparsedCount()).isZero();
        assertThat(preview.getTotalOutAmount()).isEqualByComparingTo(new BigDecimal("100000.0000"));
        assertThat(preview.getTotalInAmount()).isEqualByComparingTo(new BigDecimal("500000.0000"));
        verifyNoInteractions(multiSourceIngestionService, connectedSourceService);
    }

    private byte[] buildSyntheticXlsx() throws Exception {
        String sharedStrings = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="7" uniqueCount="7">
                  <si><t>Ngày GD</t></si>
                  <si><t>Số CT</t></si>
                  <si><t>Ghi nợ</t></si>
                  <si><t>Ghi có</t></si>
                  <si><t>Số dư</t></si>
                  <si><t>Nội dung</t></si>
                  <si><t>Thanh toan Circle K</t></si>
                </sst>
                """;

        // Row 1 header, Row 2 data (with D2 omitted intentionally to test sparse alignment!)
        String sheet1 = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1" t="s"><v>0</v></c>
                      <c r="B1" t="s"><v>1</v></c>
                      <c r="C1" t="s"><v>2</v></c>
                      <c r="D1" t="s"><v>3</v></c>
                      <c r="E1" t="s"><v>4</v></c>
                      <c r="F1" t="s"><v>5</v></c>
                    </row>
                    <row r="2">
                      <c r="A2"><v>46341.5</v></c>
                      <c r="B2" t="inlineStr"><is><t>FT888123</t></is></c>
                      <c r="C2"><v>125000</v></c>
                      <c r="E2"><v>5875000</v></c>
                      <c r="F2" t="s"><v>6</v></c>
                    </row>
                  </sheetData>
                </worksheet>
                """;

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry("xl/sharedStrings.xml"));
            zos.write(sharedStrings.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            zos.write(sheet1.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }
}
