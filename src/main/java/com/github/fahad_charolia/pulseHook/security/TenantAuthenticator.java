package com.github.fahad_charolia.pulseHook.security;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.repository.TenantRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Verifies API keys. bcrypt is deliberately slow (~50-100 ms), so successful verifications are cached for a short
 * time, keyed by a SHA-256 of the full key (the raw key is never stored). Failures are never cached, so a guessing
 * attacker always pays the bcrypt cost. Consequence of caching: a revoked key / changed tier is seen by an
 * instance at most {@code pulsehook.auth.cache-ttl} later.
 */
@Service
public class TenantAuthenticator {

    private record CachedAuth(Tenant tenant, long expiresAtNanos) { }

    private final TenantRepository tenantRepository;
    private final PasswordEncoder passwordEncoder;
    private final long ttlNanos;
    private final long maxSize;
    private final LongSupplier nanoClock;
    private final Map<String, CachedAuth> cache = new ConcurrentHashMap<>();

    @Autowired
    public TenantAuthenticator(TenantRepository tenantRepository, PasswordEncoder passwordEncoder, PulseHookProperties properties) {
        this(tenantRepository, passwordEncoder,
                properties.getAuth().getCacheTtl(), properties.getAuth().getCacheMaxSize(), System::nanoTime);
    }

    // Test seam: controllable clock.
    TenantAuthenticator(TenantRepository tenantRepository, PasswordEncoder passwordEncoder,
                        Duration ttl, long maxSize, LongSupplier nanoClock) {
        this.tenantRepository = tenantRepository;
        this.passwordEncoder = passwordEncoder;
        this.ttlNanos = ttl.toNanos();
        this.maxSize = maxSize;
        this.nanoClock = nanoClock;
    }

    public Tenant authenticate(ApiKeyParser.ParsedApiKey apiKey) {
        String cacheKey = ttlNanos > 0 ? sha256(apiKey.fullKey()) : null;

        if (cacheKey != null) {
            CachedAuth hit = cache.get(cacheKey);
            if (hit != null) {
                if (nanoClock.getAsLong() - hit.expiresAtNanos() < 0) return hit.tenant();
                cache.remove(cacheKey, hit);
            }
        }

        Optional<Tenant> optionalTenant = tenantRepository.findByApiKeyPrefix(apiKey.prefix());
        Tenant tenant = optionalTenant
                .filter(t -> passwordEncoder.matches(apiKey.fullKey(), t.getApiKeyHash()))
                .orElseThrow(() -> new IllegalArgumentException("Invalid API key"));

        if (cacheKey != null) {
            if (cache.size() >= maxSize) evictExpiredOrClear();
            cache.put(cacheKey, new CachedAuth(tenant, nanoClock.getAsLong() + ttlNanos));
        }
        return tenant;
    }

    /** Drop everything (e.g. after an admin rotates a key). */
    public void invalidateAll() {
        cache.clear();
    }

    private void evictExpiredOrClear() {
        long now = nanoClock.getAsLong();
        cache.values().removeIf(c -> now - c.expiresAtNanos() >= 0);
        if (cache.size() >= maxSize) cache.clear(); // still full: cheap, safe fallback (entries are re-verified)
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
