package vn.finledger.ingestion.gmail;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GmailSyncConnectionRepository extends JpaRepository<GmailSyncConnection, UUID> {
    Optional<GmailSyncConnection> findByUserId(UUID userId);

    List<GmailSyncConnection> findBySyncEnabledTrue();
}
