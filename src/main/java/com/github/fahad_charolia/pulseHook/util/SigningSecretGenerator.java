package com.github.fahad_charolia.pulseHook.util;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;

@Component
public class SigningSecretGenerator {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Integer SECRET_LENGTH = 32; // 32 bytes for a strong secret
    private static final String SECRET_PREFIX = "whsec_";


    public String generateSigningSecret() {
        byte[] secretBytes = new byte[SECRET_LENGTH];
        RANDOM.nextBytes(secretBytes);
        return SECRET_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
    }

}
