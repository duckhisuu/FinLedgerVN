package vn.finledger.ingestion.gmail;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;

@Value
@Builder
public class GmailSyncStatusDto {
    boolean oauthConfigured;
    boolean connected;
    String gmailEmail;
    boolean syncEnabled;
    Instant lastSyncedAt;
    String lastSyncStatus;
    String lastSyncMessage;
    int totalEmailsSynced;
    String redirectUri;
}
