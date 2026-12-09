package vn.finledger.ingestion.gmail;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponentsBuilder;
import vn.finledger.auth.security.CurrentUserProvider;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api/v1/ingestion/gmail")
@RequiredArgsConstructor
public class GmailSyncController {

    private final GmailOAuthSyncService gmailSyncService;
    private final CurrentUserProvider currentUserProvider;

    @Value("${finledger.frontend.base-url:https://finledger-vn.vercel.app}")
    private String frontendBaseUrl;

    @GetMapping("/status")
    public ResponseEntity<GmailSyncStatusDto> getStatus() {
        UUID userId = currentUserProvider.requireUserId();
        return ResponseEntity.ok(gmailSyncService.getStatus(userId));
    }

    @GetMapping("/auth-url")
    public ResponseEntity<Map<String, String>> getAuthUrl() {
        UUID userId = currentUserProvider.requireUserId();
        String url = gmailSyncService.buildAuthorizationUrl(userId);
        return ResponseEntity.ok(Map.of("authUrl", url));
    }

    @GetMapping("/callback")
    public ResponseEntity<Void> handleCallback(
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "state", required = false) String state,
            @RequestParam(value = "error", required = false) String oauthError) {

        String base = frontendBaseUrl.endsWith("/")
                ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1)
                : frontendBaseUrl;

        if (oauthError != null && !oauthError.isBlank()) {
            URI errUri = UriComponentsBuilder.fromHttpUrl(base + "/connections")
                    .queryParam("gmail", "error")
                    .queryParam("reason", oauthError)
                    .encode(StandardCharsets.UTF_8)
                    .build()
                    .toUri();
            return redirect(errUri);
        }

        try {
            gmailSyncService.handleOAuthCallback(code, state);
            URI okUri = UriComponentsBuilder.fromHttpUrl(base + "/connections")
                    .queryParam("gmail", "connected")
                    .encode(StandardCharsets.UTF_8)
                    .build()
                    .toUri();
            return redirect(okUri);
        } catch (Exception e) {
            log.warn("Gmail OAuth callback error: {}", e.getMessage());
            URI errUri = UriComponentsBuilder.fromHttpUrl(base + "/connections")
                    .queryParam("gmail", "error")
                    .queryParam("reason", e.getMessage() != null ? e.getMessage() : "oauth_failed")
                    .encode(StandardCharsets.UTF_8)
                    .build()
                    .toUri();
            return redirect(errUri);
        }
    }

    @PostMapping("/sync")
    public ResponseEntity<GmailSyncRunResultDto> syncNow() {
        UUID userId = currentUserProvider.requireUserId();
        return ResponseEntity.ok(gmailSyncService.syncUserMailbox(userId));
    }

    @DeleteMapping
    public ResponseEntity<Void> disconnect() {
        UUID userId = currentUserProvider.requireUserId();
        gmailSyncService.disconnect(userId);
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<Void> redirect(URI location) {
        HttpHeaders headers = new HttpHeaders();
        headers.setLocation(location);
        return new ResponseEntity<>(headers, HttpStatus.FOUND);
    }
}
