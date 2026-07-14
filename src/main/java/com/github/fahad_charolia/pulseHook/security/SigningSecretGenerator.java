package com.github.fahad_charolia.pulseHook.security;

import org.springframework.stereotype.Component;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

@Component
public class SigningSecretGenerator {

    private static final KeyGenerator HMAC_SHA256_KEY_GENERATOR;
    private static final String SECRET_PREFIX = "whsec_";

    static {
        try{
            HMAC_SHA256_KEY_GENERATOR = KeyGenerator.getInstance("HmacSHA256");
        } catch (NoSuchAlgorithmException e){
            throw new ExceptionInInitializerError(e);
        }
    }

    public String generateSigningSecret() {
        SecretKey secretKey = HMAC_SHA256_KEY_GENERATOR.generateKey();
        byte[] secretBytes = secretKey.getEncoded();
        return SECRET_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
    }

}
