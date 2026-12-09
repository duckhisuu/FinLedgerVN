package vn.finledger.ingestion.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QuickImportSummaryResponse {
    private boolean previewOnly;
    private String sourceChannel; // QUICK_PASTE | STATEMENT
    private String detectedProvider;
    private int totalRows;
    private int readyCount;
    private int processedCount;
    private int duplicateCount;
    private int internalTransferCount;
    private int unparsedCount;
    private int errorCount;
    private BigDecimal totalInAmount;
    private BigDecimal totalOutAmount;

    @Builder.Default
    private List<String> autoCreatedSources = new ArrayList<>();

    @Builder.Default
    private List<QuickImportItemResult> items = new ArrayList<>();
}
