package com.github.fahad_charolia.pulseHook.delivery;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import com.github.fahad_charolia.pulseHook.common.exception.GlobalExceptionHandler;
import com.github.fahad_charolia.pulseHook.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.github.fahad_charolia.pulseHook.circuitbreaker.CircuitBreakerManager;
import com.github.fahad_charolia.pulseHook.common.context.TenantContext;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.common.exception.ApiException;
import com.github.fahad_charolia.pulseHook.circuitbreaker.CircuitBreakerStatusResponse;
import com.github.fahad_charolia.pulseHook.delivery.dto.DeliveryAttemptResponse;
import com.github.fahad_charolia.pulseHook.delivery.service.DeliveryAttemptService;
import com.github.fahad_charolia.pulseHook.endpoint.service.EndpointService;
import com.github.fahad_charolia.pulseHook.event.service.EventService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.List;

@SecurityRequirement(name = OpenApiConfig.TENANT_API_KEY)
@ApiResponse(responseCode = "401", description = "Missing, malformed or unknown API key", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class DeliveryLogController {

    private final EventService eventService;
    private final DeliveryAttemptService attemptService;
    private final EndpointService endpointService;
    private final CircuitBreakerManager circuitBreakerManager;

    @Tag(name = "Events")
    @Operation(summary = "List delivery attempts", description = "Full delivery history of one event: every attempt with its HTTP status, response time and next retry time.")
    @ApiResponse(responseCode = "404", description = "No such event for this tenant", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
    @ApiResponse(responseCode = "200", description = "OK", content = @Content(array = @ArraySchema(schema = @Schema(implementation = DeliveryAttemptResponse.class))))
    @GetMapping("/events/{eventId}/attempts")
    public List<DeliveryAttemptResponse> getAttempts(@Parameter(description = "Event id", example = "evt_59616196360265728") @PathVariable String eventId){
        assertEventBelongsToTenant(eventId);
        return attemptService.getAttempts(eventId)
                .stream()
                .map(DeliveryAttemptResponse::from)
                .toList();
    }

    @Tag(name = "Circuit breaker", description = "Inspect and reset the per-endpoint circuit breaker.")
    @Operation(summary = "Get the circuit state", description = "`CLOSED` (delivering), `OPEN` (failing fast after repeated failures) or `HALF_OPEN` (probing). The state is shared across instances.")
    @ApiResponse(responseCode = "404", description = "No such endpoint for this tenant", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
    @ApiResponse(responseCode = "200", description = "OK", content = @Content(schema = @Schema(implementation = CircuitBreakerStatusResponse.class)))
    @GetMapping("/endpoints/{endpointId}/circuit")
    public CircuitBreakerStatusResponse getCircuitState(@Parameter(description = "Endpoint id", example = "ep_59616196158939136") @PathVariable String endpointId) {
        assertEndpointBelongsToTenant(endpointId);
        String state = circuitBreakerManager.getState(endpointId);
        return new CircuitBreakerStatusResponse(endpointId, state);
    }

    @Tag(name = "Circuit breaker")
    @Operation(summary = "Reset the circuit", description = "Closes the circuit immediately so deliveries to the endpoint resume.")
    @ApiResponse(responseCode = "204", description = "Circuit reset")
    @ApiResponse(responseCode = "404", description = "No such endpoint for this tenant", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
    @PostMapping("/endpoints/{endpointId}/circuit/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetCircuit(@Parameter(description = "Endpoint id", example = "ep_59616196158939136") @PathVariable String endpointId) {
        assertEndpointBelongsToTenant(endpointId);
        circuitBreakerManager.reset(endpointId);
    }

    private void assertEventBelongsToTenant(String eventId){
        Tenant tenant = TenantContext.getCurrentTenant();
        if(!eventService.checkEventBelongsToTenant(eventId, tenant)){
            throw new ApiException("NOT_FOUND", "Event not found", 404);
        }
    }

    private void assertEndpointBelongsToTenant(String endpointId){
        Tenant tenant = TenantContext.getCurrentTenant();
        if(!endpointService.checkEndpointBelongsToTenant(endpointId, tenant)){
            throw new ApiException("NOT_FOUND", "Endpoint not found", 404);
        }
    }

}
