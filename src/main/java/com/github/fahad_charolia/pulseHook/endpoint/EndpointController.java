package com.github.fahad_charolia.pulseHook.endpoint;

import com.github.fahad_charolia.pulseHook.common.context.TenantContext;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.endpoint.dto.EndpointSummaryResponse;
import com.github.fahad_charolia.pulseHook.endpoint.dto.RegisterEndpointRequest;
import com.github.fahad_charolia.pulseHook.endpoint.dto.RegisterEndpointResponse;
import com.github.fahad_charolia.pulseHook.endpoint.service.EndpointService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;

import java.util.List;

@RequiredArgsConstructor
@RestController(value = "/endpoints")
public class EndpointController {

    private final EndpointService endpointService;

    @PostMapping
    public ResponseEntity<RegisterEndpointResponse> registerEndpoint(@RequestBody @Valid RegisterEndpointRequest request){
        Tenant tenant = TenantContext.getCurrentTenant();

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(RegisterEndpointResponse.from(endpointService.registerEndpoint(tenant, request)));
    }

    @GetMapping
    public List<EndpointSummaryResponse> getEndpoints(){
        Tenant tenant = TenantContext.getCurrentTenant();
        return endpointService.getActiveWebhooksByTenantId(tenant)
                .stream()
                .map(EndpointSummaryResponse::from)
                .toList();
    }

    @DeleteMapping("/{endpointId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivateEndpoint(@PathVariable String endpointId){
        Tenant tenant = TenantContext.getCurrentTenant();
        endpointService.deactivateEndpoint(tenant, endpointId);
    }

}
