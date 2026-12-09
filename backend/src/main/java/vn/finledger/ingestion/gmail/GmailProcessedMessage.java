package vn.finledger.ingestion.gmail;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "gmail_processed_messages")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GmailProcessedMessage {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "gmail_message_id", nullable = false, length = 128)
    private String gmailMessageId;

    @Column(name = "provider_code", length = 32)
    private String providerCode;

    @Column(name = "ingestion_status", nullable = false, length = 64)
    private String ingestionStatus;

    @Column(name = "journal_entry_id")
    private UUID journalEntryId;

    @Column(name = "processed_at", nullable = false, updatable = false)
    private Instant processedAt;

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID();
        if (processedAt == null) processedAt = Instant.now();
    }
}
