package com.github.fahad_charolia.pulseHook.endpoint.service;

import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.endpoint.dto.RegisterEndpointRequest;
import com.github.fahad_charolia.pulseHook.common.exception.ApiException;
import com.github.fahad_charolia.pulseHook.endpoint.repository.WebhookEndpointRepository;
import com.github.fahad_charolia.pulseHook.security.SigningSecretGenerator;
import com.github.fahad_charolia.pulseHook.common.util.SnowflakeIdGenerator;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import com.github.fahad_charolia.pulseHook.security.ssrf.EndpointUrlValidator;

import java.util.List;

@RequiredArgsConstructor
@Service
public class EndpointService {

    private final WebhookEndpointRepository endpointRepository;
    private final SnowflakeIdGenerator snowflakeIdGenerator;
    private final SigningSecretGenerator signingSecretGenerator;
    private final ObjectMapper objectMapper;
    private final EndpointUrlValidator urlValidator;

    @Transactional
    public WebhookEndpoint registerEndpoint(Tenant tenant, RegisterEndpointRequest request) {

        // SSRF guard: refuse URLs that point at internal / private / metadata addresses.
        urlValidator.problemWith(request.getUrl()).ifPresent(problem -> {
            throw new ApiException("INVALID_ENDPOINT_URL", problem, 400);
        });

        if(endpointRepository.existsByTenantAndUrl(tenant, request.getUrl())) {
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
        webhookEndpoint.setRetryPolicy(objectMapper.valueToTree(retryPolicyDto));

        return endpointRepository.save(webhookEndpoint);
    }

    public List<WebhookEndpoint> getActiveWebhooksByTenantId(Tenant tenantId) {
        return endpointRepository.findByTenantTenantIdAndIsActiveTrue(tenantId.getTenantId());
    }

    @Transactional
    public void deactivateEndpoint(Tenant tenant, String webhookEndpointId) {
        WebhookEndpoint webhookEndpoint = endpointRepository
                .findByEndpointIdAndTenantTenantId(webhookEndpointId, tenant.getTenantId())
                .orElseThrow(() -> new ApiException("NOT_FOUND", "Endpoint not found", 404));
        webhookEndpoint.setActive(false);
        // @Transactional auto-flushes the dirty entity — no explicit save() needed
    }

    public boolean checkEndpointBelongsToTenant(String endpointId, Tenant tenant) {
        String tenantId = tenant.getTenantId();
        return endpointRepository.existsByEndpointIdAndTenantTenantId(endpointId, tenantId);
    }

}
