package com.github.fahad_charolia.pulseHook.tenant.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.domain.enums.TenantTier;
import lombok.Builder;
import lombok.Getter;

import java.time.OffsetDateTime;

@Getter
@Builder
public class TenantResponse {

    @JsonProperty("tenant_id")
    private String tenantId;

    @JsonProperty("name")
    private String name;

    @JsonProperty("tier")
    private TenantTier tier;

    // Safe to expose — lets a tenant confirm which key is currently active
    // without ever revealing the secret. Cannot be used to authenticate.
    @JsonProperty("api_key_prefix")
    private String apiKeyPrefix;

    @JsonProperty("created_at")
    private OffsetDateTime createdAt;

    public static TenantResponse from(Tenant tenant) {
        return TenantResponse.builder()
                .tenantId(tenant.getTenantId())
                .name(tenant.getName())
                .tier(tenant.getTier())
                .apiKeyPrefix(tenant.getApiKeyPrefix())
                .createdAt(tenant.getCreatedAt())
                .build();
    }
}
