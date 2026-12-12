package com.github.fahad_charolia.pulseHook.retry;

import com.github.fahad_charolia.pulseHook.common.exception.GlobalExceptionHandler;
import com.github.fahad_charolia.pulseHook.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.github.fahad_charolia.pulseHook.common.context.TenantContext;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.retry.dto.ManualRetryResponse;
import com.github.fahad_charolia.pulseHook.retry.service.ManualRetryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Events", description = "Publish events and read their status.")
@SecurityRequirement(name = OpenApiConfig.TENANT_API_KEY)
@ApiResponse(responseCode = "401", description = "Missing, malformed or unknown API key", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class ManualRetryController {

    private final ManualRetryService retryService;

    @Operation(summary = "Retry an event now", description = "Replays the failed deliveries of an event immediately, without waiting for the next scheduled retry.")
    @ApiResponse(responseCode = "202", description = "Retry queued", content = @Content(schema = @Schema(implementation = ManualRetryResponse.class)))
    @ApiResponse(responseCode = "404", description = "No such event for this tenant", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
    @PostMapping("/events/{eventId}/retry")
    public ResponseEntity<ManualRetryResponse> retry(@Parameter(description = "Event id", example = "evt_59616196360265728") @PathVariable String eventId) {
        Tenant tenant = TenantContext.getCurrentTenant();
        return ResponseEntity.accepted()
                .body(retryService.retry(eventId, tenant));
    }
}
