package vn.finledger.ingestion.gmail;

import java.time.Instant;

public record GmailMessageContent(
        String messageId,
        String from,
        String subject,
        String bodyText,
        Instant receivedAt
) {
}
