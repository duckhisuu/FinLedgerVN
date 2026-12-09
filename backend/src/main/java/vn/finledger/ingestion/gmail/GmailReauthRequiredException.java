package vn.finledger.ingestion.gmail;

public class GmailReauthRequiredException extends RuntimeException {
    public GmailReauthRequiredException(String message) {
        super(message);
    }

    public GmailReauthRequiredException(String message, Throwable cause) {
        super(message, cause);
    }
}
