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
public class CreateTenantResponse {

    @JsonProperty("tenant_id")
    @Schema(example = "tn_59616195366215680")
    private String tenantId;

    @JsonProperty("name")
    private String name;

    @JsonProperty("tier")
    private TenantTier tier;

    // Plaintext, shown exactly once. Never persisted, never retrievable again
    // after this response — only the bcrypt hash lives in the DB from here on.
    @JsonProperty("api_key")
    @Schema(description = "The tenant API key, shown ONLY in this response. Send it as `Authorization: Bearer <key>`.", example = "pk_live_abc123def456_...")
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
