package vn.finledger.ingestion.gmail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

@Slf4j
@Component
public class GoogleGmailRestClient implements GmailApiClient {

    private static final String OAUTH_TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String OAUTH_REVOKE_URL = "https://oauth2.googleapis.com/revoke";
    private static final String GMAIL_PROFILE_URL = "https://gmail.googleapis.com/gmail/v1/users/me/profile";
    private static final String GMAIL_MESSAGES_URL = "https://gmail.googleapis.com/gmail/v1/users/me/messages";

    private static final Pattern STYLE_SCRIPT_PATTERN = Pattern.compile(
            "(?is)<(style|script|head)[^>]*>.*?</\\1>"
    );
    private static final Pattern BLOCK_BREAK_PATTERN = Pattern.compile(
            "(?is)</?(?:br|p|div|tr|li|h[1-6]|table)[^>]*>"
    );
    private static final Pattern CELL_SEPARATOR_PATTERN = Pattern.compile("(?is)</t[dh]>");
    private static final Pattern ALL_TAGS_PATTERN = Pattern.compile("(?s)<[^>]+>");

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    public GoogleGmailRestClient(RestTemplateBuilder restTemplateBuilder, ObjectMapper objectMapper) {
        this.restTemplate = restTemplateBuilder
                .setConnectTimeout(Duration.ofSeconds(10))
                .setReadTimeout(Duration.ofSeconds(20))
                .build();
        this.objectMapper = objectMapper;
    }

    @Override
    public GmailTokenResponse exchangeAuthorizationCode(
            String code,
            String clientId,
            String clientSecret,
            String redirectUri) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("code", code);
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("redirect_uri", redirectUri);
        form.add("grant_type", "authorization_code");
        return postTokenRequest(form, false);
    }

    @Override
    public GmailTokenResponse refreshAccessToken(String refreshToken, String clientId, String clientSecret) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("refresh_token", refreshToken);
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("grant_type", "refresh_token");
        return postTokenRequest(form, true);
    }

    @Override
    public String fetchUserEmail(String accessToken) {
        HttpHeaders headers = bearerHeaders(accessToken);
        try {
            ResponseEntity<String> res = restTemplate.exchange(
                    GMAIL_PROFILE_URL,
                    HttpMethod.GET,
                    new HttpEntity<>(headers),
                    String.class
            );
            JsonNode json = objectMapper.readTree(res.getBody());
            String email = json.path("emailAddress").asText("");
            if (email.isBlank()) {
                throw new IllegalStateException("Google không trả về địa chỉ Gmail.");
            }
            return email.trim();
        } catch (HttpStatusCodeException e) {
            if (e.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                throw new GmailReauthRequiredException("Phiên truy cập Gmail đã hết hạn.", e);
            }
            throw new IllegalStateException("Không thể lấy thông tin Gmail: HTTP " + e.getStatusCode(), e);
        } catch (Exception e) {
            if (e instanceof RuntimeException re) throw re;
            throw new IllegalStateException("Lỗi đọc hồ sơ Gmail.", e);
        }
    }

    @Override
    public List<String> listMessageIds(String accessToken, String query, int maxResults) {
        URI uri = UriComponentsBuilder.fromHttpUrl(GMAIL_MESSAGES_URL)
                .queryParam("q", query)
                .queryParam("maxResults", maxResults)
                .encode(StandardCharsets.UTF_8)
                .build()
                .toUri();
        try {
            ResponseEntity<String> res = restTemplate.exchange(
                    uri,
                    HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(accessToken)),
                    String.class
            );
            JsonNode root = objectMapper.readTree(res.getBody());
            JsonNode messagesNode = root.path("messages");
            List<String> ids = new ArrayList<>();
            if (messagesNode.isArray()) {
                for (JsonNode msg : messagesNode) {
                    String id = msg.path("id").asText("");
                    if (!id.isBlank()) {
                        ids.add(id);
                    }
                }
            }
            return ids;
        } catch (HttpStatusCodeException e) {
            if (e.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                throw new GmailReauthRequiredException("Access token Gmail hết hạn.", e);
            }
            throw new IllegalStateException("Lỗi liệt kê email Gmail: HTTP " + e.getStatusCode(), e);
        } catch (Exception e) {
            if (e instanceof RuntimeException re) throw re;
            throw new IllegalStateException("Lỗi phân tích danh sách email Gmail.", e);
        }
    }

    @Override
    public GmailMessageContent fetchMessage(String accessToken, String messageId) {
        URI uri = UriComponentsBuilder.fromHttpUrl(GMAIL_MESSAGES_URL + "/" + messageId)
                .queryParam("format", "full")
                .encode(StandardCharsets.UTF_8)
                .build()
                .toUri();
        try {
            ResponseEntity<String> res = restTemplate.exchange(
                    uri,
                    HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(accessToken)),
                    String.class
            );
            JsonNode root = objectMapper.readTree(res.getBody());
            JsonNode payload = root.path("payload");

            String from = extractHeader(payload, "From");
            String subject = extractHeader(payload, "Subject");
            long internalDateMs = root.path("internalDate").asLong(0L);
            Instant receivedAt = internalDateMs > 0 ? Instant.ofEpochMilli(internalDateMs) : Instant.now();

            String plainBody = extractBodyByMime(payload, "text/plain");
            if (plainBody == null || plainBody.isBlank()) {
                String htmlBody = extractBodyByMime(payload, "text/html");
                plainBody = extractPlainTextFromHtml(htmlBody);
            }
            if ((plainBody == null || plainBody.isBlank()) && root.hasNonNull("snippet")) {
                plainBody = root.path("snippet").asText("");
            }

            return new GmailMessageContent(
                    messageId,
                    from,
                    subject,
                    plainBody != null ? plainBody.trim() : "",
                    receivedAt
            );
        } catch (HttpStatusCodeException e) {
            if (e.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                throw new GmailReauthRequiredException("Access token Gmail hết hạn.", e);
            }
            throw new IllegalStateException("Lỗi tải chi tiết email Gmail: HTTP " + e.getStatusCode(), e);
        } catch (Exception e) {
            if (e instanceof RuntimeException re) throw re;
            throw new IllegalStateException("Lỗi đọc nội dung email Gmail.", e);
        }
    }

    @Override
    public void revokeToken(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("token", token);
            restTemplate.postForEntity(OAUTH_REVOKE_URL, new HttpEntity<>(form, headers), String.class);
        } catch (Exception e) {
            log.debug("Best-effort Google OAuth token revoke failed: {}", e.getMessage());
        }
    }

    private GmailTokenResponse postTokenRequest(MultiValueMap<String, String> form, boolean isRefresh) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        try {
            ResponseEntity<String> res = restTemplate.postForEntity(
                    OAUTH_TOKEN_URL,
                    new HttpEntity<>(form, headers),
                    String.class
            );
            JsonNode json = objectMapper.readTree(res.getBody());
            String accessToken = json.path("access_token").asText("");
            String refreshToken = json.path("refresh_token").asText("");
            long expiresIn = json.path("expires_in").asLong(3600L);
            String scope = json.path("scope").asText("");
            if (accessToken.isBlank()) {
                throw new IllegalStateException("Google OAuth không trả về access_token.");
            }
            return new GmailTokenResponse(
                    accessToken,
                    refreshToken.isBlank() ? null : refreshToken,
                    expiresIn,
                    scope
            );
        } catch (HttpStatusCodeException e) {
            String body = e.getResponseBodyAsString();
            if (isRefresh && (e.getStatusCode() == HttpStatus.BAD_REQUEST
                    || e.getStatusCode() == HttpStatus.UNAUTHORIZED
                    || body.contains("invalid_grant"))) {
                throw new GmailReauthRequiredException("Quyền đọc Gmail đã bị thu hồi hoặc hết hạn. Vui lòng kết nối lại.", e);
            }
            throw new IllegalStateException("Google OAuth thất bại (" + e.getStatusCode() + "): " + body, e);
        } catch (Exception e) {
            if (e instanceof RuntimeException re) throw re;
            throw new IllegalStateException("Lỗi trao đổi Google OAuth token.", e);
        }
    }

    private HttpHeaders bearerHeaders(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        return headers;
    }

    private String extractHeader(JsonNode payload, String headerName) {
        JsonNode headers = payload.path("headers");
        if (!headers.isArray()) {
            return "";
        }
        for (JsonNode h : headers) {
            if (headerName.equalsIgnoreCase(h.path("name").asText(""))) {
                return h.path("value").asText("");
            }
        }
        return "";
    }

    private String extractBodyByMime(JsonNode part, String targetMimeType) {
        if (part == null || part.isMissingNode()) {
            return null;
        }
        String mimeType = part.path("mimeType").asText("");
        String rawData = part.path("body").path("data").asText("");
        if (targetMimeType.equalsIgnoreCase(mimeType) && !rawData.isBlank()) {
            return decodeBase64Url(rawData);
        }
        JsonNode parts = part.path("parts");
        if (parts.isArray()) {
            for (JsonNode child : parts) {
                String found = extractBodyByMime(child, targetMimeType);
                if (found != null && !found.isBlank()) {
                    return found;
                }
            }
        }
        return null;
    }

    private String decodeBase64Url(String rawData) {
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(rawData.replace('-', '+').replace('_', '/').length() > 0
                    ? rawData.trim()
                    : "");
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            // Fallback with MIME decoder for padded variants
            byte[] bytes = Base64.getMimeDecoder().decode(rawData.replace('-', '+').replace('_', '/'));
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    /**
     * Converts HTML email content (e.g. VCB Digibank table receipts or MoMo receipts) into
     * clean plain text suitable for financial parser plugins.
     */
    public static String extractPlainTextFromHtml(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String clean = STYLE_SCRIPT_PATTERN.matcher(html).replaceAll(" ");
        clean = CELL_SEPARATOR_PATTERN.matcher(clean).replaceAll(" ");
        clean = BLOCK_BREAK_PATTERN.matcher(clean).replaceAll("\n");
        clean = ALL_TAGS_PATTERN.matcher(clean).replaceAll(" ");
        clean = clean
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#273;", "đ")
                .replace("&#272;", "Đ");
        return clean
                .replaceAll("[ \\t\\x0B\\f\\r]+", " ")
                .replaceAll(" *\\n+ *", "\n")
                .trim();
    }
}
