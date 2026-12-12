package com.github.fahad_charolia.pulseHook.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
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
    @Schema(example = "tn_59616195366215680")
    private String tenantId;

    @JsonProperty("name")
    private String name;

    @JsonProperty("tier")
    private TenantTier tier;

    // Safe to expose — lets a tenant confirm which key is currently active
    // without ever revealing the secret. Cannot be used to authenticate.
    @JsonProperty("api_key_prefix")
    @Schema(description = "Identifies the current key without revealing it. Cannot be used to authenticate.")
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
