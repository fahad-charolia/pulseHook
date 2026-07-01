package com.github.fahad_charolia.pulseHook.security;

import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class ApiKeyParser {

    public static final String AUTHORIZATION_HEADER = "Authorization";
    public static final String BEARER_PREFIX = "Bearer ";

    public static final String API_KEY_PREFIX = "pk";
    public static final String LIVE_ENVIRONMENT = "live";
    public static final String TEST_ENVIRONMENT = "test";

    public static final int PREFIX_LENGTH = 12;

    private static final Pattern API_KEY_PATTERN =
            Pattern.compile("^pk_(live|test)_([A-Za-z0-9]{12})_(.+)$");

    public ParsedApiKey parse(String authorizationHeader) {

        if (authorizationHeader == null) {
            throw new IllegalArgumentException("Missing Authorization header");
        }

        if (!authorizationHeader.startsWith(BEARER_PREFIX)) {
            throw new IllegalArgumentException("Invalid Authorization header");
        }

        String apiKey = authorizationHeader.substring(BEARER_PREFIX.length()).trim();

        Matcher matcher = API_KEY_PATTERN.matcher(apiKey);

        if (!matcher.matches()) {
            throw new IllegalArgumentException("Malformed API key");
        }

        return new ParsedApiKey(
                apiKey,
                matcher.group(1),
                matcher.group(2),
                matcher.group(3)
        );
    }

    public record ParsedApiKey(
            String fullKey,
            String environment,
            String prefix,
            String secret
    ) {
    }
}