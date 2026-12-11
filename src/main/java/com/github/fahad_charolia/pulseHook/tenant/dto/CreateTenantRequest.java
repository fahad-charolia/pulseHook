package com.github.fahad_charolia.pulseHook.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.github.fahad_charolia.pulseHook.tenant.domain.enums.TenantTier;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;

@Getter
public class CreateTenantRequest {

    @NotBlank
    @Size(max = 100)
    @Schema(description = "Display name of the tenant", example = "acme")
    private String name;

    @JsonSetter(nulls = Nulls.SKIP)
    @Schema(description = "Sets the rate limit: FREE 100/min, PRO 10,000/min, ENTERPRISE unlimited (defaults, configurable)", defaultValue = "FREE")
    private TenantTier tier = TenantTier.FREE;

    @JsonSetter(nulls = Nulls.SKIP)
    @Pattern(regexp = "live|test", message = "environment must be 'live' or 'test'")
    @Schema(description = "Environment of the first API key", allowableValues = {"live", "test"}, defaultValue = "test")
    private String environment = "test";

}