package vn.finledger.ingestion;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vn.finledger.ingestion.dedup.MultiSourceIngestionResult;
import vn.finledger.ingestion.dedup.MultiSourceIngestionService;
import vn.finledger.ingestion.gmail.*;
import vn.finledger.ingestion.parsers.IngestionChannel;
import vn.finledger.ingestion.parsers.MoMoWalletParserPlugin;
import vn.finledger.ingestion.parsers.ParsedBalanceEvent;
import vn.finledger.ingestion.parsers.TransferDirection;
import vn.finledger.ingestion.parsers.VietcombankParserPlugin;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GmailOAuthSyncUnitTest {

    @Test
    @DisplayName("GmailTokenCryptoService encrypts/decrypts AES-256-GCM tokens and verifies HMAC OAuth state")
    void testCryptoRoundTripAndSignedState() {
        GmailTokenCryptoService crypto = new GmailTokenCryptoService(
                "unit_test_encryption_key_2026",
                "fallback_jwt_secret"
        );

        String refreshToken = "1//0gFakeGoogleRefreshToken_xyz123";
        String encrypted = crypto.encrypt(refreshToken);
        assertThat(encrypted).isNotBlank().isNotEqualTo(refreshToken);
        assertThat(crypto.decrypt(encrypted)).isEqualTo(refreshToken);

        UUID userId = UUID.randomUUID();
        String state = crypto.createSignedState(userId);
        assertThat(crypto.verifyAndExtractUserId(state)).isEqualTo(userId);

        assertThatThrownBy(() -> crypto.verifyAndExtractUserId(state + "tampered"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("GoogleGmailRestClient extracts clean readable text from HTML VCB Digibank email")
    void testHtmlToPlainTextConversion() {
        String html = """
                <html><head><style>.t{color:red}</style></head>
                <body>
                  <div>Kính chào Quý khách,</div>
                  <table>
                    <tr><td>Tài khoản trích nợ</td><td>0011001988888</td></tr>
                    <tr><td>Số tiền</td><td>150,000 VND</td></tr>
                    <tr><td>Mã giao dịch</td><td>FT2632019922</td></tr>
                    <tr><td>Nội dung chuyển tiền</td><td>TRA TIEN CA PHE</td></tr>
                  </table>
                </body></html>
                """;

        String plain = GoogleGmailRestClient.extractPlainTextFromHtml(html);
        assertThat(plain)
                .doesNotContain("color:red")
                .contains("Tài khoản trích nợ 0011001988888")
                .contains("150,000 VND")
                .contains("FT2632019922");

        VietcombankParserPlugin vcbPlugin = new VietcombankParserPlugin();
        Optional<ParsedBalanceEvent> parsedOpt = vcbPlugin.parse(
                "VCBDigibank@info.vietcombank.com.vn",
                "Biên lai chuyển tiền",
                plain,
                IngestionChannel.EMAIL,
                Instant.now()
        );
        assertThat(parsedOpt).isPresent();
        ParsedBalanceEvent ev = parsedOpt.get();
        assertThat(ev.accountIdentifier()).isEqualTo("0011001988888");
        assertThat(ev.transferDirection()).isEqualTo(TransferDirection.OUT);
        assertThat(ev.amount()).isEqualByComparingTo(new BigDecimal("150000"));
        assertThat(ev.extractedReferenceCode()).isEqualTo("FT2632019922");
    }

    @Test
    @DisplayName("GmailOAuthSyncService refreshes expired token, syncs new alerts, and skips already processed emails")
    void testSyncUserMailboxEndToEnd() {
        UUID userId = UUID.randomUUID();

        GmailSyncConnectionRepository connRepo = mock(GmailSyncConnectionRepository.class);
        GmailProcessedMessageRepository processedRepo = mock(GmailProcessedMessageRepository.class);
        GmailTokenCryptoService crypto = new GmailTokenCryptoService("enc_key", "jwt_key");
        GmailApiClient apiClient = mock(GmailApiClient.class);
        MultiSourceIngestionService ingestionService = mock(MultiSourceIngestionService.class);

        GmailOAuthSyncService service = new GmailOAuthSyncService(
                connRepo,
                processedRepo,
                crypto,
                apiClient,
                ingestionService
        );
        ReflectionTestUtils.setField(service, "clientId", "google-client-id.apps.googleusercontent.com");
        ReflectionTestUtils.setField(service, "clientSecret", "google-client-secret");
        ReflectionTestUtils.setField(service, "redirectUri", "https://api.example.com/callback");
        ReflectionTestUtils.setField(service, "pollEnabled", true);

        GmailSyncConnection conn = GmailSyncConnection.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .gmailEmail("user@gmail.com")
                .encryptedAccessToken(crypto.encrypt("expired_access"))
                .encryptedRefreshToken(crypto.encrypt("valid_refresh"))
                .tokenExpiresAt(Instant.now().minusSeconds(300))
                .syncEnabled(true)
                .totalEmailsSynced(2)
                .build();

        when(connRepo.findByUserId(userId)).thenReturn(Optional.of(conn));
        when(apiClient.refreshAccessToken("valid_refresh", "google-client-id.apps.googleusercontent.com", "google-client-secret"))
                .thenReturn(new GmailTokenResponse("fresh_access", null, 3600, "https://www.googleapis.com/auth/gmail.readonly"));
        when(apiClient.listMessageIds(eq("fresh_access"), anyString(), eq(25)))
                .thenReturn(List.of("msg-new-tx", "msg-promo", "msg-old-already-done"));

        when(processedRepo.existsByUserIdAndGmailMessageId(userId, "msg-old-already-done")).thenReturn(true);
        when(processedRepo.existsByUserIdAndGmailMessageId(userId, "msg-promo")).thenReturn(false);
        when(processedRepo.existsByUserIdAndGmailMessageId(userId, "msg-new-tx")).thenReturn(false);

        when(apiClient.fetchMessage("fresh_access", "msg-promo"))
                .thenReturn(new GmailMessageContent("msg-promo", "VCBDigibank@vietcombank.com.vn", "Khuyến mãi", "Ưu đãi mở thẻ tín dụng", Instant.now()));
        when(apiClient.fetchMessage("fresh_access", "msg-new-tx"))
                .thenReturn(new GmailMessageContent("msg-new-tx", "no-reply@momo.vn", "Biên lai MoMo", "Bạn vừa thanh toán 45.000đ cho CIRCLE K. Mã GD: 68291048291", Instant.now()));

        when(ingestionService.ingestGmailAlertForUser(eq(userId), anyString(), anyString(), contains("Ưu đãi"), any()))
                .thenReturn(Optional.empty());
        when(ingestionService.ingestGmailAlertForUser(eq(userId), anyString(), anyString(), contains("45.000đ"), any()))
                .thenReturn(Optional.of(MultiSourceIngestionResult.builder()
                        .status("PROCESSED")
                        .providerCode("MOMO")
                        .journalEntryId(UUID.randomUUID())
                        .build()));

        GmailSyncRunResultDto result = service.syncUserMailbox(userId);

        assertThat(result.getFetchedCount()).isEqualTo(3);
        assertThat(result.getProcessedCount()).isEqualTo(1);
        assertThat(result.getDuplicateCount()).isEqualTo(1);
        assertThat(result.getSkippedCount()).isEqualTo(1);
        assertThat(conn.getTotalEmailsSynced()).isEqualTo(3);
        assertThat(conn.getLastSyncStatus()).isEqualTo("OK");

        verify(apiClient, never()).fetchMessage("fresh_access", "msg-old-already-done");
        verify(processedRepo, times(2)).save(any(GmailProcessedMessage.class));
        verify(connRepo, atLeast(2)).save(conn);
    }

    @Test
    @DisplayName("Real bilingual VCB Digibank 'Biên lai chuyển tiền qua tài khoản' HTML email is owned by VCB as OUT and never hijacked by MoMo")
    void testBilingualVcbReceiptEmailNotMisclassifiedAsMoMo() {
        String html = """
                <html><body>
                  <div>Biên lai chuyển tiền qua tài khoản / Transaction Receipt</div>
                  <table>
                    <tr><td>Tài khoản nguồn<br/>Debit Account</td><td>0011001988888</td></tr>
                    <tr><td>Tài khoản nhận<br/>Credit Account</td><td>0987654321</td></tr>
                    <tr><td>Người nhận<br/>Beneficiary</td><td>NGUYEN VAN B MOMO</td></tr>
                    <tr><td>Số tiền<br/>Amount</td><td>60,000 VND</td></tr>
                    <tr><td>Số tiền phí<br/>Charge Amount</td><td>0 VND</td></tr>
                    <tr><td>Số lệnh giao dịch<br/>Order Number</td><td>9876543210</td></tr>
                    <tr><td>Nội dung chuyển tiền<br/>Details of Payment</td><td>MOMO Chuyen tien an trua</td></tr>
                  </table>
                </body></html>
                """;

        String plain = GoogleGmailRestClient.extractPlainTextFromHtml(html);
        String sender = "VCBDigibank@info.vietcombank.com.vn";
        String subject = "Biên lai chuyển tiền qua tài khoản";

        MoMoWalletParserPlugin momoPlugin = new MoMoWalletParserPlugin();
        assertThat(momoPlugin.supports(sender, subject, plain, IngestionChannel.EMAIL)).isFalse();
        assertThat(momoPlugin.supports(null, subject, plain, IngestionChannel.EMAIL)).isFalse();

        VietcombankParserPlugin vcbPlugin = new VietcombankParserPlugin();
        assertThat(vcbPlugin.supports(sender, subject, plain, IngestionChannel.EMAIL)).isTrue();
        Optional<ParsedBalanceEvent> parsedOpt = vcbPlugin.parse(
                sender,
                subject,
                plain,
                IngestionChannel.EMAIL,
                Instant.now()
        );
        assertThat(parsedOpt).isPresent();
        ParsedBalanceEvent ev = parsedOpt.get();
        assertThat(ev.providerCode()).isEqualTo("VCB");
        assertThat(ev.transferDirection()).isEqualTo(TransferDirection.OUT);
        assertThat(ev.amount()).isEqualByComparingTo(new BigDecimal("60000"));
        assertThat(ev.accountIdentifier()).isEqualTo("0011001988888");
        assertThat(ev.extractedReferenceCode()).isEqualTo("9876543210");
        assertThat(ev.rawDescription()).isEqualTo("MOMO Chuyen tien an trua");
    }

    @Test
    @DisplayName("MoMo promotional marketing email without transactional signals returns empty instead of recording fake transaction")
    void testMoMoPromoEmailSkipped() {
        MoMoWalletParserPlugin momoPlugin = new MoMoWalletParserPlugin();
        Optional<ParsedBalanceEvent> parsed = momoPlugin.parse(
                "no-reply@momo.vn",
                "Ưu đãi đặc biệt từ Ví MoMo",
                "Ưu đãi hoàn tiền 50.000đ cho đơn hàng đầu tiên trong tháng này!",
                IngestionChannel.EMAIL,
                Instant.now()
        );
        assertThat(parsed).isEmpty();
    }

    @Test
    @DisplayName("Flattened VCB Digibank receipt with MomoQR memo extracts structured receipt without disclaimer or MoMo internal transfer false positive")
    void testFlattenedVcbCircleKMomoQrReceipt() {
        String realVcbFlattenedEmail =
                "Bien lai chuyen tien qua tai khoan Payment Receipt "
                        + "Ngay, gio giao dich Trans. Date, Time 09:32 Thu Tu 09/12/2026 "
                        + "So lenh giao dich Order Number 1740826718 "
                        + "Tai khoan nguoi chuyen Debit Account 1031755998 "
                        + "Ten nguoi chuyen tien Remitter's Name PHAM DUC HIEU "
                        + "Tai khoan nguoi huong Credit Account VQRQAOGMK6746 "
                        + "Ten nguoi huong Beneficiary Name CIRCLE K "
                        + "Ten ngan hang huong Beneficiary Bank Name Ngan hang Quan Doi "
                        + "So tien Amount 60,000 VND "
                        + "Loai phi Charge Code Nguoi chuyen tra Exclude "
                        + "So tien phi Charge Amount Net income VAT 0 VND 0 VND 0 VND "
                        + "Noi dung chuyen tien Details of Payment MomoQR "
                        + "Cam on Quy khach da su dung dich vu cua Vietcombank! Thank you for banking with Vietcombank! "
                        + "Luu y : Bien lai chuyen tien nay khong thay cho cac cam ket cua NHTMCP Ngoai Thuong Viet Nam.";

        VietcombankParserPlugin vcbPlugin = new VietcombankParserPlugin();
        ParsedBalanceEvent ev = vcbPlugin.parse(
                "VCBDigibank@info.vietcombank.com.vn",
                "Biên lai chuyển tiền qua tài khoản",
                realVcbFlattenedEmail,
                IngestionChannel.EMAIL,
                Instant.now()
        ).orElseThrow();

        assertThat(ev.providerCode()).isEqualTo("VCB");
        assertThat(ev.transferDirection()).isEqualTo(TransferDirection.OUT);
        assertThat(ev.amount()).isEqualByComparingTo("60000");
        assertThat(ev.accountIdentifier()).isEqualTo("1031755998");
        assertThat(ev.extractedReferenceCode()).isEqualTo("1740826718");
        assertThat(ev.rawDescription()).isEqualTo("MomoQR");
        assertThat(ev.rawDescription()).doesNotContain("Cam on Quy khach");
        assertThat(ev.counterpartyHint()).isEqualTo("CIRCLE K");
        assertThat(ev.linkedBankTransfer()).isFalse();
        assertThat(ev.structuredReceipt())
                .isNotNull()
                .contains("beneficiaryName: CIRCLE K")
                .contains("creditAccount: VQRQAOGMK6746")
                .contains("beneficiaryBank: Ngan hang Quan Doi")
                .contains("remitterName: PHAM DUC HIEU")
                .contains("chargeAmount: 0 VND")
                .doesNotContain("Cam on Quy khach");
    }
}
