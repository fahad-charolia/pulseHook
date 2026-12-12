package com.github.fahad_charolia.pulseHook.tenant;

import com.github.fahad_charolia.pulseHook.common.exception.GlobalExceptionHandler;
import com.github.fahad_charolia.pulseHook.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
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

@Tag(name = "Tenant administration", description = "Operator-only routes: create tenants and rotate their API keys. Authenticated with the admin token, not an API key.")
@SecurityRequirement(name = OpenApiConfig.ADMIN_TOKEN)
@ApiResponse(responseCode = "401", description = "Invalid or missing admin token", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
@RestController
@RequestMapping("/api/v1/internal/admin/tenants")
@RequiredArgsConstructor
@Validated
public class TenantAdminController {

    private final TenantOnboardingService onboardingService;

    @Operation(summary = "Create a tenant", description = "Creates a tenant and returns its API key **once**. The tier sets the rate limit (FREE, PRO, ENTERPRISE).")
    @ApiResponse(responseCode = "201", description = "Tenant created", content = @Content(schema = @Schema(implementation = CreateTenantResponse.class)))
    @PostMapping
    public ResponseEntity<CreateTenantResponse> createTenant(@RequestBody @Valid CreateTenantRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(onboardingService.createTenant(req));
    }

    @Operation(summary = "Get a tenant", description = "Returns the tenant and the prefix of its current API key (never the key itself).")
    @ApiResponse(responseCode = "404", description = "No such tenant", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
    @ApiResponse(responseCode = "200", description = "OK", content = @Content(schema = @Schema(implementation = TenantResponse.class)))
    @GetMapping("/{tenantId}")
    public TenantResponse getTenant(@Parameter(description = "Tenant id", example = "tn_59616195366215680") @PathVariable String tenantId) {
        return onboardingService.getTenant(tenantId);
    }

    @Operation(summary = "Rotate a tenant's API key", description = "Issues a new key (shown once). The old key stops working immediately on this instance and within the cache lifetime (60 s by default) on others.")
    @ApiResponse(responseCode = "404", description = "No such tenant", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
    @ApiResponse(responseCode = "200", description = "New API key (shown once)", content = @Content(schema = @Schema(implementation = CreateTenantResponse.class)))
    @PostMapping("/{tenantId}/api-key/rotate")
    public CreateTenantResponse rotateApiKey(
            @Parameter(description = "Tenant id", example = "tn_59616195366215680") @PathVariable String tenantId,
            @Parameter(description = "Key environment: `live` or `test`") @RequestParam(defaultValue = "test")
            @Pattern(
                    regexp = "^(live|test)$",
                    message = "Environment must be either 'live' or 'test'"
            )
            String environment
    ) {
        return onboardingService.rotateApiKey(tenantId, environment);
    }
}