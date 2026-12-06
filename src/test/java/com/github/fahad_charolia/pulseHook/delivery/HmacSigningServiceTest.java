package com.github.fahad_charolia.pulseHook.delivery;

import com.github.fahad_charolia.pulseHook.delivery.service.HmacSigningService;
import com.github.fahad_charolia.pulseHook.security.SigningSecretGenerator;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

class HmacSigningServiceTest {

    private final HmacSigningService service = new HmacSigningService();
    private final String secret = new SigningSecretGenerator().generateSigningSecret();

    // Independent re-implementation of what a customer would do to verify a webhook.
    private String expectedSignature(String secret, String timestamp, String body) throws Exception {
        byte[] key = Base64.getUrlDecoder().decode(secret.substring(SigningSecretGenerator.SECRET_PREFIX.length()));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void header_hasTimestampAndVersionedSignature() throws Exception {
        String header = service.buildSignatureHeader(secret, "{\"a\":1}", "1700000000");
        assertThat(header).isEqualTo("t=1700000000,v1=" + expectedSignature(secret, "1700000000", "{\"a\":1}"));
    }

    @Test
    void sameInput_sameSignature() {
        assertThat(service.buildSignatureHeader(secret, "body", "1"))
                .isEqualTo(service.buildSignatureHeader(secret, "body", "1"));
    }

    @Test
    void changingBodyTimestampOrSecret_changesSignature() {
        String base = service.buildSignatureHeader(secret, "body", "1");
        assertThat(service.buildSignatureHeader(secret, "body2", "1")).isNotEqualTo(base);
        assertThat(service.buildSignatureHeader(secret, "body", "2").split("v1=")[1]).isNotEqualTo(base.split("v1=")[1]);
        assertThat(service.buildSignatureHeader(new SigningSecretGenerator().generateSigningSecret(), "body", "1")
                .split("v1=")[1]).isNotEqualTo(base.split("v1=")[1]);
    }

    @Test
    void generatedSecrets_arePrefixedAndUnique() {
        SigningSecretGenerator gen = new SigningSecretGenerator();
        String a = gen.generateSigningSecret();
        assertThat(a).startsWith("whsec_");
        assertThat(gen.generateSigningSecret()).isNotEqualTo(a);
    }
}
