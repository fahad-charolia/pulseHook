package com.github.fahad_charolia.pulseHook.delivery.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.binary.Hex;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

import static com.github.fahad_charolia.pulseHook.security.SigningSecretGenerator.SECRET_PREFIX;

@Service
@Slf4j
public class HmacSigningService {

    // X-PulseHook-Signature: t=1699000000,v1=abc123def456...
    // t = unix timestamp (seconds), v1 = hex-encoded HMAC-SHA256
    public String buildSignatureHeader(String signingSecret, String requestBody, String timestamp) {
        String signedPayload = timestamp + "." + requestBody;
        String signature = hmacSha256Hex(signingSecret, signedPayload);
        return "t=" + timestamp + ",v1=" + signature;
    }

    private String hmacSha256Hex(String secret, String data) {
        try {
            String encodedSecret = secret.substring(SECRET_PREFIX.length());
            byte[] decodedSecret = Base64.getUrlDecoder().decode(encodedSecret);
            SecretKeySpec secretKeySpec = new SecretKeySpec(decodedSecret, "HmacSHA256");

            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(secretKeySpec);

            byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Hex.encodeHexString(hash);
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new RuntimeException("HMAC-SHA256 signing failed", ex);
        }
    }

    // For customers to verify on their side (include in docs / SDK):
    //
    //   String timestamp = header.split(",")[0].split("=")[1];
    //   String receivedSig = header.split(",")[1].split("=")[1];
    //   String signed = timestamp + "." + rawBody;
    //   String expected = hmacSha256Hex(signingSecret, signed);
    //   boolean valid = MessageDigest.isEqual(
    //       expected.getBytes(), receivedSig.getBytes());  ← constant-time!
    //   if (!valid) return 400;
    //   if (Math.abs(Instant.now().getEpochSecond() - Long.parseLong(timestamp)) > 300)
    //       return 400;  // replay attack — timestamp > 5 minutes old

}
