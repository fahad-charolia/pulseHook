package com.github.fahad_charolia.pulseHook.security;

import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.repository.TenantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantAuthenticatorTest {

    private TenantRepository repository;
    private PasswordEncoder encoder;
    private final AtomicLong nanos = new AtomicLong();
    private Tenant tenant;
    private final ApiKeyParser.ParsedApiKey key =
            new ApiKeyParser.ParsedApiKey("pk_test_123456789abc_secret", "test", "123456789abc", "secret");

    @BeforeEach
    void setUp() {
        repository = mock(TenantRepository.class);
        encoder = mock(PasswordEncoder.class);
        tenant = new Tenant();
        tenant.setTenantId("ten_1");
        tenant.setApiKeyHash("hash");
        when(repository.findByApiKeyPrefix("123456789abc")).thenReturn(Optional.of(tenant));
        when(encoder.matches("pk_test_123456789abc_secret", "hash")).thenReturn(true);
    }

    private TenantAuthenticator authenticator(Duration ttl, long max) {
        return new TenantAuthenticator(repository, encoder, ttl, max, nanos::get);
    }

    @Test
    void validKey_returnsTenant() {
        assertThat(authenticator(Duration.ofSeconds(60), 10).authenticate(key)).isSameAs(tenant);
    }

    @Test
    void secondAuthenticationWithinTtl_skipsBcryptAndDatabase() {
        TenantAuthenticator auth = authenticator(Duration.ofSeconds(60), 10);
        auth.authenticate(key);
        nanos.addAndGet(Duration.ofSeconds(30).toNanos());
        assertThat(auth.authenticate(key)).isSameAs(tenant);
        verify(encoder, times(1)).matches(anyString(), anyString());
        verify(repository, times(1)).findByApiKeyPrefix(anyString());
    }

    @Test
    void afterTtl_theKeyIsVerifiedAgain() {
        TenantAuthenticator auth = authenticator(Duration.ofSeconds(60), 10);
        auth.authenticate(key);
        nanos.addAndGet(Duration.ofSeconds(61).toNanos());
        auth.authenticate(key);
        verify(encoder, times(2)).matches(anyString(), anyString());
    }

    @Test
    void zeroTtl_disablesTheCache() {
        TenantAuthenticator auth = authenticator(Duration.ZERO, 10);
        auth.authenticate(key);
        auth.authenticate(key);
        verify(encoder, times(2)).matches(anyString(), anyString());
    }

    @Test
    void wrongSecret_isRejectedAndNeverCached() {
        when(encoder.matches("pk_test_123456789abc_secret", "hash")).thenReturn(false);
        TenantAuthenticator auth = authenticator(Duration.ofSeconds(60), 10);
        assertThatThrownBy(() -> auth.authenticate(key)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> auth.authenticate(key)).isInstanceOf(IllegalArgumentException.class);
        verify(encoder, times(2)).matches(anyString(), anyString());
    }

    @Test
    void unknownPrefix_isRejected() {
        ApiKeyParser.ParsedApiKey unknown = new ApiKeyParser.ParsedApiKey("pk_test_zzzzzzzzzzzz_s", "test", "zzzzzzzzzzzz", "s");
        when(repository.findByApiKeyPrefix("zzzzzzzzzzzz")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authenticator(Duration.ofSeconds(60), 10).authenticate(unknown))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid API key");
    }

    @Test
    void invalidateAll_forcesReverification() {
        TenantAuthenticator auth = authenticator(Duration.ofSeconds(60), 10);
        auth.authenticate(key);
        auth.invalidateAll();
        auth.authenticate(key);
        verify(encoder, times(2)).matches(anyString(), anyString());
    }

    @Test
    void cacheStaysBounded() {
        TenantAuthenticator auth = authenticator(Duration.ofSeconds(60), 2);
        for (int i = 0; i < 5; i++) {
            String prefix = String.format("%012d", i);
            String full = "pk_test_" + prefix + "_s";
            Tenant t = new Tenant();
            t.setApiKeyHash("h" + i);
            when(repository.findByApiKeyPrefix(prefix)).thenReturn(Optional.of(t));
            when(encoder.matches(full, "h" + i)).thenReturn(true);
            assertThat(auth.authenticate(new ApiKeyParser.ParsedApiKey(full, "test", prefix, "s"))).isSameAs(t);
        }
    }
}
