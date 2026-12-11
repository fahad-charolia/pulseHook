package com.github.fahad_charolia.pulseHook.dlq;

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
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.event.service.EventService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.web.PagedModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Dead-letter queue", description = "Events that were delivered unsuccessfully for good: retries exhausted or a permanent failure.")
@SecurityRequirement(name = OpenApiConfig.TENANT_API_KEY)
@ApiResponse(responseCode = "401", description = "Missing, malformed or unknown API key", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
@RestController
@RequestMapping("/api/v1/dlq")
@RequiredArgsConstructor
public class DlqController {

    private final EventService eventService;

    @Operation(summary = "List dead-lettered events", description = "Pages through this tenant's dead-lettered events. Use `POST /api/v1/events/{eventId}/retry` to replay one.")
    @ApiResponse(responseCode = "200", description = "One page of dead-lettered events", content = @Content(schema = @Schema(implementation = DlqPage.class)))
    @GetMapping
    public PagedModel<DlqEventResponse> listDlq(
            @Parameter(description = "Zero-based page number") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size") @RequestParam(defaultValue = "20") int size
    ) {
        Tenant tenant = TenantContext.getCurrentTenant();
        Page<DlqEventResponse> result = eventService.getEventsByTenantAndStatus(tenant, EventStatus.DEAD_LETTERED, page, size)
                .map(DlqEventResponse::from);

        return new PagedModel<>(result);
    }

}
