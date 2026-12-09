package vn.finledger.ingestion.gmail;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;

@Value
@Builder
public class GmailSyncRunResultDto {
    int fetchedCount;
    int processedCount;
    int duplicateCount;
    int skippedCount;
    Instant syncedAt;
    String message;
}
