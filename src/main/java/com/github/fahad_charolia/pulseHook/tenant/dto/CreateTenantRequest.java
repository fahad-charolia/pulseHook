package com.github.fahad_charolia.pulseHook.tenant.dto;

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
    private String name;

    @JsonSetter(nulls = Nulls.SKIP)
    private TenantTier tier = TenantTier.FREE;

    @JsonSetter(nulls = Nulls.SKIP)
    @Pattern(regexp = "live|test", message = "environment must be 'live' or 'test'")
    private String environment = "test";

}