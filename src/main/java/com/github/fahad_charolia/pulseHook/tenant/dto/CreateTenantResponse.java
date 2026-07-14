package com.github.fahad_charolia.pulseHook.tenant.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.domain.enums.TenantTier;
import lombok.Builder;
import lombok.Getter;

import java.time.OffsetDateTime;

@Getter
@Builder
public class CreateTenantResponse {

    @JsonProperty("tenant_id")
    private String tenantId;

    @JsonProperty("name")
    private String name;

    @JsonProperty("tier")
    private TenantTier tier;

    // Plaintext, shown exactly once. Never persisted, never retrievable again
    // after this response — only the bcrypt hash lives in the DB from here on.
    @JsonProperty("api_key")
    private String apiKey;

    @JsonProperty("created_at")
    private OffsetDateTime createdAt;

    public static CreateTenantResponse from(Tenant tenant, String rawApiKey) {
        return CreateTenantResponse.builder()
                .tenantId(tenant.getTenantId())
                .name(tenant.getName())
                .tier(tenant.getTier())
                .apiKey(rawApiKey)
                .createdAt(tenant.getCreatedAt())
                .build();
    }

}
