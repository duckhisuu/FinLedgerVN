package vn.finledger.ingestion.gmail;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;
import vn.finledger.ingestion.dedup.MultiSourceIngestionResult;
import vn.finledger.ingestion.dedup.MultiSourceIngestionService;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class GmailOAuthSyncService {

    private static final String GMAIL_READONLY_SCOPE = "https://www.googleapis.com/auth/gmail.readonly";
    private static final String BANK_MAIL_FILTER =
            "(from:vietcombank.com.vn OR from:vcbdigibank OR from:momo.vn OR from:mservice.com.vn)";
    private static final int MAX_MESSAGES_PER_SYNC = 25;

    private final GmailSyncConnectionRepository connectionRepository;
    private final GmailProcessedMessageRepository processedMessageRepository;
    private final GmailTokenCryptoService cryptoService;
    private final GmailApiClient gmailApiClient;
    private final MultiSourceIngestionService multiSourceIngestionService;

    @Value("${finledger.gmail.client-id:}")
    private String clientId;

    @Value("${finledger.gmail.client-secret:}")
    private String clientSecret;

    @Value("${finledger.gmail.redirect-uri:https://finledger-backend-production.up.railway.app/api/v1/ingestion/gmail/callback}")
    private String redirectUri;

    @Value("${finledger.gmail.poll-enabled:true}")
    private boolean pollEnabled;

    public boolean isOAuthConfigured() {
        return clientId != null && !clientId.isBlank()
                && clientSecret != null && !clientSecret.isBlank();
    }

    public String getRedirectUri() {
        return redirectUri;
    }

    @Transactional(readOnly = true)
    public GmailSyncStatusDto getStatus(UUID userId) {
        Optional<GmailSyncConnection> connOpt = connectionRepository.findByUserId(userId);
        if (connOpt.isEmpty()) {
            return GmailSyncStatusDto.builder()
                    .oauthConfigured(isOAuthConfigured())
                    .connected(false)
                    .syncEnabled(false)
                    .redirectUri(redirectUri)
                    .build();
        }
        GmailSyncConnection conn = connOpt.get();
        return GmailSyncStatusDto.builder()
                .oauthConfigured(isOAuthConfigured())
                .connected(true)
                .gmailEmail(conn.getGmailEmail())
                .syncEnabled(conn.isSyncEnabled())
                .lastSyncedAt(conn.getLastSyncedAt())
                .lastSyncStatus(conn.getLastSyncStatus())
                .lastSyncMessage(conn.getLastSyncMessage())
                .totalEmailsSynced(conn.getTotalEmailsSynced())
                .redirectUri(redirectUri)
                .build();
    }

    public String buildAuthorizationUrl(UUID userId) {
        if (!isOAuthConfigured()) {
            throw new IllegalStateException(
                    "Máy chủ chưa cấu hình Google OAuth (GOOGLE_CLIENT_ID / GOOGLE_CLIENT_SECRET)."
            );
        }
        String state = cryptoService.createSignedState(userId);
        return UriComponentsBuilder.fromHttpUrl("https://accounts.google.com/o/oauth2/v2/auth")
                .queryParam("client_id", clientId.trim())
                .queryParam("redirect_uri", redirectUri.trim())
                .queryParam("response_type", "code")
                .queryParam("scope", GMAIL_READONLY_SCOPE)
                .queryParam("access_type", "offline")
                .queryParam("prompt", "consent")
                .queryParam("include_granted_scopes", "true")
                .queryParam("state", state)
                .encode(StandardCharsets.UTF_8)
                .toUriString();
    }

    @Transactional
    public GmailSyncStatusDto handleOAuthCallback(String code, String state) {
        if (!isOAuthConfigured()) {
            throw new IllegalStateException("Chưa cấu hình Google OAuth trên máy chủ.");
        }
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã xác thực authorization code từ Google.");
        }
        UUID userId = cryptoService.verifyAndExtractUserId(state);

        GmailTokenResponse tokenRes = gmailApiClient.exchangeAuthorizationCode(
                code.trim(),
                clientId.trim(),
                clientSecret.trim(),
                redirectUri.trim()
        );
        String gmailEmail = gmailApiClient.fetchUserEmail(tokenRes.accessToken());

        GmailSyncConnection conn = connectionRepository.findByUserId(userId)
                .orElseGet(() -> GmailSyncConnection.builder()
                        .id(UUID.randomUUID())
                        .userId(userId)
                        .build());

        String encryptedRefresh = tokenRes.refreshToken() != null && !tokenRes.refreshToken().isBlank()
                ? cryptoService.encrypt(tokenRes.refreshToken())
                : conn.getEncryptedRefreshToken();

        if (encryptedRefresh == null || encryptedRefresh.isBlank()) {
            throw new IllegalStateException("Google chưa cấp refresh token. Vui lòng thử kết nối lại.");
        }

        conn.setGmailEmail(gmailEmail);
        conn.setEncryptedAccessToken(cryptoService.encrypt(tokenRes.accessToken()));
        conn.setEncryptedRefreshToken(encryptedRefresh);
        conn.setTokenExpiresAt(Instant.now().plusSeconds(Math.max(60L, tokenRes.expiresInSeconds())));
        conn.setSyncEnabled(true);
        conn.setLastSyncStatus("CONNECTED");
        conn.setLastSyncMessage("Đã liên kết Gmail thành công (" + gmailEmail + ")");
        connectionRepository.save(conn);

        try {
            syncUserMailbox(userId);
        } catch (Exception e) {
            log.warn("Initial Gmail sync failed after linking userId={}: {}", userId, e.getMessage());
        }

        return getStatus(userId);
    }

    public GmailSyncRunResultDto syncUserMailbox(UUID userId) {
        if (!isOAuthConfigured()) {
            throw new IllegalStateException("Máy chủ chưa cấu hình Google OAuth.");
        }
        GmailSyncConnection conn = connectionRepository.findByUserId(userId)
                .orElseThrow(() -> new IllegalStateException("Bạn chưa kết nối Gmail."));

        String accessToken;
        try {
            accessToken = ensureValidAccessToken(conn);
        } catch (GmailReauthRequiredException e) {
            markReauthRequired(conn, e.getMessage());
            throw e;
        }

        String timeFilter = conn.getLastSyncedAt() != null
                ? "after:" + Math.max(0L, conn.getLastSyncedAt().getEpochSecond() - 600L)
                : "newer_than:30d";
        String query = BANK_MAIL_FILTER + " " + timeFilter;

        List<String> messageIds;
        try {
            messageIds = gmailApiClient.listMessageIds(accessToken, query, MAX_MESSAGES_PER_SYNC);
        } catch (GmailReauthRequiredException e) {
            // Force one refresh retry in case cached access token expired early
            accessToken = forceRefreshAccessToken(conn);
            messageIds = gmailApiClient.listMessageIds(accessToken, query, MAX_MESSAGES_PER_SYNC);
        }

        int processedCount = 0;
        int duplicateCount = 0;
        int skippedCount = 0;

        // Iterate from oldest to newest so running balances update chronologically
        for (int i = messageIds.size() - 1; i >= 0; i--) {
            String msgId = messageIds.get(i);
            if (processedMessageRepository.existsByUserIdAndGmailMessageId(userId, msgId)) {
                duplicateCount++;
                continue;
            }

            try {
                GmailMessageContent mail = gmailApiClient.fetchMessage(accessToken, msgId);
                Optional<MultiSourceIngestionResult> resOpt = multiSourceIngestionService.ingestGmailAlertForUser(
                        userId,
                        mail.from(),
                        mail.subject(),
                        mail.bodyText(),
                        mail.receivedAt()
                );

                if (resOpt.isPresent()) {
                    MultiSourceIngestionResult res = resOpt.get();
                    boolean isDup = "MERGED_DUPLICATE".equals(res.getStatus());
                    if (isDup) duplicateCount++;
                    else processedCount++;

                    processedMessageRepository.save(GmailProcessedMessage.builder()
                            .userId(userId)
                            .gmailMessageId(msgId)
                            .providerCode(res.getProviderCode())
                            .ingestionStatus(res.getStatus())
                            .journalEntryId(res.getJournalEntryId())
                            .build());
                } else {
                    skippedCount++;
                    processedMessageRepository.save(GmailProcessedMessage.builder()
                            .userId(userId)
                            .gmailMessageId(msgId)
                            .ingestionStatus("SKIPPED_NON_TRANSACTIONAL")
                            .build());
                }
            } catch (Exception ex) {
                log.warn("Error processing Gmail messageId={} for userId={}: {}", msgId, userId, ex.getMessage());
                skippedCount++;
            }
        }

        Instant now = Instant.now();
        conn.setLastSyncedAt(now);
        conn.setLastSyncStatus("OK");
        String summary = processedCount > 0
                ? "Đã đồng bộ " + processedCount + " giao dịch mới từ Gmail"
                : "Đã kiểm tra Gmail — không có giao dịch mới";
        conn.setLastSyncMessage(summary);
        conn.setTotalEmailsSynced(conn.getTotalEmailsSynced() + processedCount);
        connectionRepository.save(conn);

        return GmailSyncRunResultDto.builder()
                .fetchedCount(messageIds.size())
                .processedCount(processedCount)
                .duplicateCount(duplicateCount)
                .skippedCount(skippedCount)
                .syncedAt(now)
                .message(summary)
                .build();
    }

    @Transactional
    public void disconnect(UUID userId) {
        Optional<GmailSyncConnection> connOpt = connectionRepository.findByUserId(userId);
        if (connOpt.isEmpty()) {
            return;
        }
        GmailSyncConnection conn = connOpt.get();
        try {
            String tokenToRevoke = cryptoService.decrypt(conn.getEncryptedRefreshToken());
            if (tokenToRevoke == null || tokenToRevoke.isBlank()) {
                tokenToRevoke = cryptoService.decrypt(conn.getEncryptedAccessToken());
            }
            gmailApiClient.revokeToken(tokenToRevoke);
        } catch (Exception e) {
            log.debug("Ignoring token decryption/revoke failure during disconnect: {}", e.getMessage());
        }
        connectionRepository.delete(conn);
    }

    @Scheduled(fixedDelayString = "${finledger.gmail.poll-interval-ms:120000}", initialDelay = 30000)
    public void pollAllActiveConnections() {
        if (!pollEnabled || !isOAuthConfigured()) {
            return;
        }
        List<GmailSyncConnection> activeConnections = connectionRepository.findBySyncEnabledTrue();
        for (GmailSyncConnection conn : activeConnections) {
            try {
                syncUserMailbox(conn.getUserId());
            } catch (GmailReauthRequiredException e) {
                log.warn("Gmail re-auth required for userId={}: {}", conn.getUserId(), e.getMessage());
            } catch (Exception e) {
                log.warn("Background Gmail poll error for userId={}: {}", conn.getUserId(), e.getMessage());
            }
        }
    }

    private String ensureValidAccessToken(GmailSyncConnection conn) {
        String existing = cryptoService.decrypt(conn.getEncryptedAccessToken());
        if (existing != null
                && !existing.isBlank()
                && conn.getTokenExpiresAt() != null
                && conn.getTokenExpiresAt().isAfter(Instant.now().plusSeconds(60))) {
            return existing;
        }
        return forceRefreshAccessToken(conn);
    }

    private String forceRefreshAccessToken(GmailSyncConnection conn) {
        String refreshToken = cryptoService.decrypt(conn.getEncryptedRefreshToken());
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new GmailReauthRequiredException("Thiếu refresh token Gmail. Vui lòng kết nối lại.");
        }
        GmailTokenResponse refreshed = gmailApiClient.refreshAccessToken(
                refreshToken,
                clientId.trim(),
                clientSecret.trim()
        );
        conn.setEncryptedAccessToken(cryptoService.encrypt(refreshed.accessToken()));
        conn.setTokenExpiresAt(Instant.now().plusSeconds(Math.max(60L, refreshed.expiresInSeconds())));
        connectionRepository.save(conn);
        return refreshed.accessToken();
    }

    private void markReauthRequired(GmailSyncConnection conn, String reason) {
        conn.setSyncEnabled(false);
        conn.setLastSyncStatus("REAUTH_REQUIRED");
        conn.setLastSyncMessage(reason);
        connectionRepository.save(conn);
    }
}
