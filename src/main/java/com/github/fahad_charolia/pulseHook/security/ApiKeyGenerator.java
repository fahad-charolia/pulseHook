package com.github.fahad_charolia.pulseHook.security;

import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;

@Component
@RequiredArgsConstructor
public class ApiKeyGenerator {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final int SECRET_LENGTH = 32;

    private final PasswordEncoder passwordEncoder;

    public GeneratedApiKey generate(String environment) {
        String prefix = randomAlphanumeric(ApiKeyParser.PREFIX_LENGTH);
        String secret = randomAlphanumeric(SECRET_LENGTH);
        String fullKey = ApiKeyParser.API_KEY_PREFIX + "_" + environment + "_" + prefix + "_" + secret;
        String hash = passwordEncoder.encode(fullKey);
        return new GeneratedApiKey(fullKey, prefix, hash);
    }

    private String randomAlphanumeric(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(ALPHANUMERIC.charAt(RANDOM.nextInt(ALPHANUMERIC.length())));
        }
        return sb.toString();
    }

    public record GeneratedApiKey(String fullKey, String prefix, String hash) {}
}