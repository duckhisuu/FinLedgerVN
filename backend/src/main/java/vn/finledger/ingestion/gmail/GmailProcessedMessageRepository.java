package vn.finledger.ingestion.gmail;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface GmailProcessedMessageRepository extends JpaRepository<GmailProcessedMessage, UUID> {
    boolean existsByUserIdAndGmailMessageId(UUID userId, String gmailMessageId);
}
