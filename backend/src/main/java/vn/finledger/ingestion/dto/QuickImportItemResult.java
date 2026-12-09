package vn.finledger.ingestion.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QuickImportItemResult {
    private String status; // READY | PROCESSED | MERGED_DUPLICATE | INTERNAL_TRANSFER_CREATED | INTERNAL_TRANSFER_LINKED | UNLINKED_SOURCE | UNPARSED | ERROR
    private String providerCode;
    private String transferDirection; // IN | OUT
    private BigDecimal amount;
    private BigDecimal runningBalanceAfterTx;
    private String description;
    private String referenceCode;
    private Instant occurredAt;
    private boolean linkedBankTransfer;
    private String targetCategoryName;
    private UUID journalEntryId;
    private String sourcesMerged;
    private String rawExcerpt;
    private String message;
}
