package vn.finledger.ingestion.gmail;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Encrypts OAuth tokens at rest using AES-256-GCM and signs/verifies short-lived OAuth state parameters
 * with HMAC-SHA256 to prevent CSRF and unauthorized account linking.
 */
@Service
public class GmailTokenCryptoService {

    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final long STATE_TTL_SECONDS = 600;

    private final SecretKeySpec aesKey;
    private final byte[] hmacSecret;
    private final SecureRandom secureRandom = new SecureRandom();

    public GmailTokenCryptoService(
            @Value("${finledger.gmail.token-encryption-key:}") String encryptionKey,
            @Value("${finledger.jwt.secret:finledger_vn_personal_finance_jwt_secret_key_2026_production_grade_hmac256}") String jwtSecret) {
        String material = (encryptionKey != null && !encryptionKey.isBlank()) ? encryptionKey : jwtSecret;
        byte[] derivedKey = sha256(material.getBytes(StandardCharsets.UTF_8));
        this.aesKey = new SecretKeySpec(derivedKey, "AES");
        this.hmacSecret = sha256(("oauth-state:" + material).getBytes(StandardCharsets.UTF_8));
    }

    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        try {
            byte[] iv = new byte[GCM_IV_LENGTH];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            ByteBuffer buffer = ByteBuffer.allocate(iv.length + ciphertext.length);
            buffer.put(iv);
            buffer.put(ciphertext);
            return Base64.getEncoder().encodeToString(buffer.array());
        } catch (Exception e) {
            throw new IllegalStateException("Không thể mã hóa OAuth token.", e);
        }
    }

    public String decrypt(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        try {
            byte[] all = Base64.getDecoder().decode(encoded);
            if (all.length <= GCM_IV_LENGTH) {
                throw new IllegalArgumentException("Dữ liệu token mã hóa không hợp lệ.");
            }
            byte[] iv = new byte[GCM_IV_LENGTH];
            byte[] ciphertext = new byte[all.length - GCM_IV_LENGTH];
            System.arraycopy(all, 0, iv, 0, GCM_IV_LENGTH);
            System.arraycopy(all, GCM_IV_LENGTH, ciphertext, 0, ciphertext.length);

            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(ciphertext);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Không thể giải mã OAuth token.", e);
        }
    }

    public String createSignedState(UUID userId) {
        long issuedAt = Instant.now().getEpochSecond();
        String nonce = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String payload = userId + "|" + issuedAt + "|" + nonce;
        String payloadB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String sigB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(hmacSha256(payloadB64.getBytes(StandardCharsets.UTF_8)));
        return payloadB64 + "." + sigB64;
    }

    public UUID verifyAndExtractUserId(String state) {
        if (state == null || !state.contains(".")) {
            throw new IllegalArgumentException("Tham số state OAuth không hợp lệ.");
        }
        String[] parts = state.split("\\.", 2);
        if (parts.length != 2) {
            throw new IllegalArgumentException("Tham số state OAuth không hợp lệ.");
        }
        byte[] expectedSig = hmacSha256(parts[0].getBytes(StandardCharsets.UTF_8));
        byte[] providedSig;
        try {
            providedSig = Base64.getUrlDecoder().decode(parts[1]);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Chữ ký state OAuth không hợp lệ.");
        }
        if (!MessageDigest.isEqual(expectedSig, providedSig)) {
            throw new IllegalArgumentException("Xác thực chữ ký state OAuth thất bại.");
        }

        String payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
        String[] fields = payload.split("\\|");
        if (fields.length != 3) {
            throw new IllegalArgumentException("Định dạng state OAuth không hợp lệ.");
        }
        long issuedAt = Long.parseLong(fields[1]);
        long ageSeconds = Math.abs(Instant.now().getEpochSecond() - issuedAt);
        if (ageSeconds > STATE_TTL_SECONDS) {
            throw new IllegalArgumentException("Phiên kết nối Gmail đã hết hạn. Vui lòng thử lại.");
        }
        return UUID.fromString(fields[0]);
    }

    private byte[] hmacSha256(byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacSecret, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC calculation failed", e);
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
