package com.github.fahad_charolia.pulseHook.service;

import com.github.fahad_charolia.pulseHook.domain.Tenant;
import com.github.fahad_charolia.pulseHook.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.dto.RegisterEndpointRequest;
import com.github.fahad_charolia.pulseHook.dto.RegisterEndpointResponse;
import com.github.fahad_charolia.pulseHook.exception.ApiException;
import com.github.fahad_charolia.pulseHook.repository.WebhookEndpointRepository;
import com.github.fahad_charolia.pulseHook.util.SigningSecretGenerator;
import com.github.fahad_charolia.pulseHook.util.SnowflakeIdGenerator;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

@RequiredArgsConstructor
public class EndpointService {

    private final WebhookEndpointRepository webhookEndpointRepository;
    private final SnowflakeIdGenerator snowflakeIdGenerator;
    private final SigningSecretGenerator signingSecretGenerator;
    private final ObjectMapper objectMapper;

    @Transactional
    public WebhookEndpoint registerEndpoint(Tenant tenant, RegisterEndpointRequest request) {

        if(webhookEndpointRepository.existsByTenantAndUrl(tenant, request.getUrl())) {
            throw new ApiException("DUPLICATE_ENDPOINT", "URL already registered: " + request.getUrl(), 409);
        }

        WebhookEndpoint webhookEndpoint = new WebhookEndpoint();
        webhookEndpoint.setEndpointId("ep_" + snowflakeIdGenerator.nextId());
        webhookEndpoint.setTenant(tenant);
        webhookEndpoint.setUrl(request.getUrl());
        webhookEndpoint.setEventTypes(List.of(request.getEventTypes().toArray(new String[0])));
        webhookEndpoint.setActive(true);
        webhookEndpoint.setSigningSecret(signingSecretGenerator.generateSigningSecret());

        // Build retry policy JSON
        RegisterEndpointRequest.RetryPolicyDto retryPolicyDto =
                request.getRetryPolicy() != null ? request.getRetryPolicy() : new RegisterEndpointRequest.RetryPolicyDto();
        webhookEndpoint.setRetryPolicy(objectMapper.writeValueAsString(retryPolicyDto));

        return webhookEndpointRepository.save(webhookEndpoint);
    }

    public List<WebhookEndpoint> getActiveWebhooksByTenantId(Tenant tenantId) {
        return webhookEndpointRepository.findByTenantIdAndIsActiveTrue(tenantId.getTenantId());
    }

    @Transactional
    public void deactivateEndpoint(Tenant tenant, String webhookEndpointId) {
        WebhookEndpoint webhookEndpoint = webhookEndpointRepository
                .findByEndpointIdAndTenantId(webhookEndpointId, tenant.getTenantId())
                .orElseThrow(() -> new ApiException("NOT_FOUND", "Endpoint not found", 404));
        webhookEndpoint.setActive(false);
        // @Transactional auto-flushes the dirty entity — no explicit save() needed
    }

}
