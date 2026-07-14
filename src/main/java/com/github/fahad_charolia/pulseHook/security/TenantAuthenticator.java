package com.github.fahad_charolia.pulseHook.security;

import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.repository.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
@RequiredArgsConstructor
public class TenantAuthenticator {

    private final TenantRepository tenantRepository;
    private final PasswordEncoder passwordEncoder;

    public Tenant authenticate(ApiKeyParser.ParsedApiKey apiKey) {

        Optional<Tenant> optionalTenant = tenantRepository.findByApiKeyPrefix(apiKey.prefix());

        return optionalTenant.map(tenant -> {
            if (passwordEncoder.matches(apiKey.fullKey(), tenant.getApiKeyHash())) {
                return tenant;
            } else {
                throw new IllegalArgumentException("Invalid API key");
            }
        }).orElseThrow(() -> new IllegalArgumentException("Invalid API key"));

    }
}