package com.github.fahad_charolia.pulseHook.tenant;

import com.github.fahad_charolia.pulseHook.tenant.dto.CreateTenantRequest;
import com.github.fahad_charolia.pulseHook.tenant.dto.CreateTenantResponse;
import com.github.fahad_charolia.pulseHook.tenant.dto.TenantResponse;
import com.github.fahad_charolia.pulseHook.tenant.service.TenantOnboardingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/internal/admin/tenants")
@RequiredArgsConstructor
@Validated
public class TenantAdminController {

    private final TenantOnboardingService onboardingService;

    @PostMapping
    public ResponseEntity<CreateTenantResponse> createTenant(@RequestBody @Valid CreateTenantRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(onboardingService.createTenant(req));
    }

    @GetMapping("/{tenantId}")
    public TenantResponse getTenant(@PathVariable String tenantId) {
        return onboardingService.getTenant(tenantId);
    }

    @PostMapping("/{tenantId}/api-key/rotate")
    public CreateTenantResponse rotateApiKey(
            @PathVariable String tenantId,
            @RequestParam(defaultValue = "test")
            @Pattern(
                    regexp = "^(live|test)$",
                    message = "Environment must be either 'live' or 'test'"
            )
            String environment
    ) {
        return onboardingService.rotateApiKey(tenantId, environment);
    }
}