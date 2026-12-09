package vn.finledger.ingestion.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QuickPasteSyncRequest {

    @NotBlank(message = "Vui lòng dán nội dung tin nhắn biến động số dư.")
    private String rawText;

    private String providerHint;

    private boolean previewOnly;

    @Builder.Default
    private boolean autoCreateSource = true;
}
