package com.github.fahad_charolia.pulseHook.tenant.service;

import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.dto.CreateTenantRequest;
import com.github.fahad_charolia.pulseHook.tenant.dto.CreateTenantResponse;
import com.github.fahad_charolia.pulseHook.tenant.dto.TenantResponse;
import com.github.fahad_charolia.pulseHook.common.exception.ApiException;
import com.github.fahad_charolia.pulseHook.tenant.repository.TenantRepository;
import com.github.fahad_charolia.pulseHook.security.ApiKeyGenerator;
import com.github.fahad_charolia.pulseHook.common.util.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.github.fahad_charolia.pulseHook.security.TenantAuthenticator;

@Service
@RequiredArgsConstructor
@Slf4j
public class TenantOnboardingService {

    private final TenantRepository tenantRepository;
    private final ApiKeyGenerator apiKeyGenerator;
    private final SnowflakeIdGenerator snowflakeIdGenerator;
    private final TenantAuthenticator tenantAuthenticator;

    @Transactional
    public CreateTenantResponse createTenant(CreateTenantRequest request) {
        if (tenantRepository.existsByName(request.getName())) {
            throw new ApiException("CONFLICT", "A tenant named '" + request.getName() + "' already exists", 409);
        }

        ApiKeyGenerator.GeneratedApiKey generated = generateUniqueKey(request.getEnvironment());

        Tenant tenant = new Tenant();
        tenant.setTenantId("tn_" + snowflakeIdGenerator.nextId());
        tenant.setName(request.getName());
        tenant.setTier(request.getTier());
        tenant.setApiKeyHash(generated.hash());
        tenant.setApiKeyPrefix(generated.prefix());

        tenant = tenantRepository.save(tenant);

        log.info("Tenant onboarded: tenantId={} name={} tier={}", tenant.getTenantId(), tenant.getName(), tenant.getTier());

        return CreateTenantResponse.from(tenant, generated.fullKey());
    }

    @Transactional
    public CreateTenantResponse rotateApiKey(String tenantId, String environment) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ApiException("NOT_FOUND", "Tenant not found", 404));

        ApiKeyGenerator.GeneratedApiKey generated = generateUniqueKey(environment);

        // Overwrites the hash/prefix immediately — the old key stops working
        // the instant this commits. With a single-hash-per-tenant schema
        // there's no dual-active-key window. If you need zero-downtime
        // rotation later, that means moving to a separate api_keys table
        // (tenant_id, key_prefix, key_hash, revoked_at) supporting multiple
        // active keys per tenant — a bigger change, worth its own migration.
        tenant.setApiKeyHash(generated.hash());
        tenant.setApiKeyPrefix(generated.prefix());
        tenant = tenantRepository.save(tenant);

        // Drop cached verifications of the old key on this instance once the rotation is committed.
        // Other instances stop accepting it within pulsehook.auth.cache-ttl.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    tenantAuthenticator.invalidateAll();
                }
            });
        } else {
            tenantAuthenticator.invalidateAll();
        }

        log.info("API key rotated: tenantId={}", tenantId);

        return CreateTenantResponse.from(tenant, generated.fullKey());
    }

    public TenantResponse getTenant(String tenantId) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ApiException("NOT_FOUND", "Tenant not found", 404));
        return TenantResponse.from(tenant);
    }

    // 62^12 possible prefixes makes collision astronomically unlikely, but
    // the DB's unique constraint is the real guarantee — retry on collision
    // rather than trusting randomness alone.
    private ApiKeyGenerator.GeneratedApiKey generateUniqueKey(String environment) {
        for (int i = 0; i < 5; i++) {
            ApiKeyGenerator.GeneratedApiKey candidate = apiKeyGenerator.generate(environment);
            if (tenantRepository.findByApiKeyPrefix(candidate.prefix()).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to generate a unique API key prefix after 5 attempts");
    }
}