package com.github.fahad_charolia.pulseHook.delivery;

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

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class DeliveryLogController {

    private final EventService eventService;
    private final DeliveryAttemptService attemptService;
    private final EndpointService endpointService;
    private final CircuitBreakerManager circuitBreakerManager;

    @GetMapping("/events/{eventId}/attempts")
    public List<DeliveryAttemptResponse> getAttempts(@PathVariable String eventId){
        assertEventBelongsToTenant(eventId);
        return attemptService.getAttempts(eventId)
                .stream()
                .map(DeliveryAttemptResponse::from)
                .toList();
    }

    @GetMapping("/endpoints/{endpointId}/circuit")
    public CircuitBreakerStatusResponse getCircuitState(@PathVariable String endpointId) {
        assertEndpointBelongsToTenant(endpointId);
        String state = circuitBreakerManager.getState(endpointId);
        return new CircuitBreakerStatusResponse(endpointId, state);
    }

    @PostMapping("/endpoints/{endpointId}/circuit/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetCircuit(@PathVariable String endpointId) {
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
