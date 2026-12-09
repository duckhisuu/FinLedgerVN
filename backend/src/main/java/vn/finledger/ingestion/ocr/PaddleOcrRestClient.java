package vn.finledger.ingestion.ocr;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Collections;
import java.util.List;

/**
 * REST client connecting to the internal Python PaddleOCR micro-worker.
 */
@Slf4j
@Component
public class PaddleOcrRestClient implements OcrVisionClient {

    private final RestClient restClient;
    private final String ocrWorkerUrl;

    public PaddleOcrRestClient(
            @Value("${ocr.worker.url:http://localhost:8081}") String ocrWorkerUrl) {
        String normalizedUrl = normalizeOcrWorkerUrl(ocrWorkerUrl);
        this.ocrWorkerUrl = normalizedUrl;
        log.info("Configured OCR worker endpoint: {}", this.ocrWorkerUrl);

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(30));
        requestFactory.setReadTimeout(Duration.ofSeconds(120));

        this.restClient = RestClient.builder()
                .baseUrl(normalizedUrl)
                .requestFactory(requestFactory)
                .build();
    }

    static String normalizeOcrWorkerUrl(String rawUrl) {
        String normalized = rawUrl != null ? rawUrl.trim().replaceAll("/+$", "") : "";
        if (normalized.isEmpty()) {
            return "http://localhost:8081";
        }
        if (normalized.startsWith("http://") || normalized.startsWith("https://")) {
            return normalized;
        }
        // Render Blueprint `fromService: property: host` injects a bare service slug like "finledger-ocr-worker"
        // (without `.onrender.com` or port). Resolve bare non-localhost slugs to their public Render HTTPS URL.
        if (!normalized.contains(".") && !normalized.contains(":") && !normalized.equalsIgnoreCase("localhost")) {
            return "https://" + normalized + ".onrender.com";
        }
        return "https://" + normalized;
    }

    @Override
    public List<OcrTextBox> extractTextBoxes(byte[] imageBytes, String filename) {
        if (imageBytes == null || imageBytes.length == 0) {
            return Collections.emptyList();
        }

        int maxAttempts = 2;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
                ByteArrayResource resource = new ByteArrayResource(imageBytes) {
                    @Override
                    public String getFilename() {
                        return filename != null ? filename : "receipt.jpg";
                    }
                };
                body.add("file", resource);

                List<OcrTextBox> response = restClient.post()
                        .uri("/predict")
                        .contentType(MediaType.MULTIPART_FORM_DATA)
                        .body(body)
                        .retrieve()
                        .body(new ParameterizedTypeReference<List<OcrTextBox>>() {});

                return response != null ? response : Collections.emptyList();
            } catch (Exception e) {
                log.warn("Failed to call OCR worker at {} (attempt {}/{}): {}.",
                        ocrWorkerUrl, attempt, maxAttempts, e.getMessage());
                if (attempt < maxAttempts) {
                    try {
                        Thread.sleep(3000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(
                                "Dịch vụ quét hóa đơn (OCR) hiện tạm thời không phản hồi. Vui lòng thử lại sau vài giây hoặc nhập giao dịch thủ công.",
                                ie);
                    }
                    continue;
                }
                throw new RuntimeException(
                        "Dịch vụ quét hóa đơn (OCR) hiện tạm thời không phản hồi. Vui lòng thử lại sau vài giây hoặc nhập giao dịch thủ công.",
                        e);
            }
        }
        return Collections.emptyList();
    }
}
