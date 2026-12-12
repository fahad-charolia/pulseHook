package com.github.fahad_charolia.pulseHook.endpoint;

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
import com.github.fahad_charolia.pulseHook.common.context.TenantContext;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.endpoint.dto.EndpointSummaryResponse;
import com.github.fahad_charolia.pulseHook.endpoint.dto.RegisterEndpointRequest;
import com.github.fahad_charolia.pulseHook.endpoint.dto.RegisterEndpointResponse;
import com.github.fahad_charolia.pulseHook.endpoint.service.EndpointService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.PathVariable;
import jakarta.validation.Valid;

import java.util.List;

@Tag(name = "Endpoints", description = "Register and manage the webhook URLs that receive your events.")
@SecurityRequirement(name = OpenApiConfig.TENANT_API_KEY)
@ApiResponse(responseCode = "401", description = "Missing, malformed or unknown API key", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
@RestController
@RequestMapping("/api/v1/endpoints")
@RequiredArgsConstructor
public class EndpointController {

    private final EndpointService endpointService;

    @Operation(summary = "Register an endpoint",
            description = """
                    Registers a URL to receive events of the listed types. The response contains the signing secret \
                    **once**: store it, it is never shown again. Every delivery is signed with it (HMAC-SHA256).

                    URLs that point at private or loopback addresses are rejected unless the server allows private \
                    networks (development only).""")
    @ApiResponse(responseCode = "201", description = "Endpoint registered", content = @Content(schema = @Schema(implementation = RegisterEndpointResponse.class)))
    @ApiResponse(responseCode = "400", description = "Invalid request, or the URL is not allowed", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
    @PostMapping
    public ResponseEntity<RegisterEndpointResponse> registerEndpoint(@RequestBody @Valid RegisterEndpointRequest request){
        Tenant tenant = TenantContext.getCurrentTenant();

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(RegisterEndpointResponse.from(endpointService.registerEndpoint(tenant, request)));
    }

    @Operation(summary = "List active endpoints", description = "Lists this tenant's active endpoints. Signing secrets are never returned.")
    @ApiResponse(responseCode = "200", description = "OK", content = @Content(array = @ArraySchema(schema = @Schema(implementation = EndpointSummaryResponse.class))))
    @GetMapping
    public List<EndpointSummaryResponse> getEndpoints(){
        Tenant tenant = TenantContext.getCurrentTenant();
        return endpointService.getActiveWebhooksByTenantId(tenant)
                .stream()
                .map(EndpointSummaryResponse::from)
                .toList();
    }

    @Operation(summary = "Deactivate an endpoint", description = "Stops delivering to this endpoint. Events already delivered stay in the history.")
    @ApiResponse(responseCode = "204", description = "Endpoint deactivated")
    @ApiResponse(responseCode = "404", description = "No such endpoint for this tenant", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
    @DeleteMapping("/{endpointId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivateEndpoint(@Parameter(description = "Endpoint id", example = "ep_59616196158939136") @PathVariable String endpointId){
        Tenant tenant = TenantContext.getCurrentTenant();
        endpointService.deactivateEndpoint(tenant, endpointId);
    }

}
