package vn.finledger.ingestion.gmail;

public record GmailTokenResponse(
        String accessToken,
        String refreshToken,
        long expiresInSeconds,
        String scope
) {
}
