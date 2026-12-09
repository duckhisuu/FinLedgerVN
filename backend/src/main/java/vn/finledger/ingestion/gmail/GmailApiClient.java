package vn.finledger.ingestion.gmail;

import java.util.List;

public interface GmailApiClient {

    GmailTokenResponse exchangeAuthorizationCode(String code, String clientId, String clientSecret, String redirectUri);

    GmailTokenResponse refreshAccessToken(String refreshToken, String clientId, String clientSecret);

    String fetchUserEmail(String accessToken);

    List<String> listMessageIds(String accessToken, String query, int maxResults);

    GmailMessageContent fetchMessage(String accessToken, String messageId);

    void revokeToken(String token);
}
