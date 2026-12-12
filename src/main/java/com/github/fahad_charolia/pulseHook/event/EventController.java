package com.github.fahad_charolia.pulseHook.event;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import com.github.fahad_charolia.pulseHook.common.exception.GlobalExceptionHandler;
import com.github.fahad_charolia.pulseHook.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.github.fahad_charolia.pulseHook.common.context.TenantContext;
import com.github.fahad_charolia.pulseHook.event.dto.EventResponse;
import com.github.fahad_charolia.pulseHook.event.dto.PublishEventResponse;
import com.github.fahad_charolia.pulseHook.ratelimit.RateLimitStatus;
import com.github.fahad_charolia.pulseHook.event.service.EventService;
import com.github.fahad_charolia.pulseHook.ratelimit.RateLimitService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.github.fahad_charolia.pulseHook.event.dto.PublishEventRequest;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;


@Tag(name = "Events", description = "Publish events and read their status.")
@SecurityRequirement(name = OpenApiConfig.TENANT_API_KEY)
@ApiResponse(responseCode = "401", description = "Missing, malformed or unknown API key", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
@RestController
@RequestMapping("/api/v1/events")
@RequiredArgsConstructor
public class EventController {

    private final EventService eventService;
    private final RateLimitService  rateLimitService;

    @Operation(summary = "Publish an event",
            description = """
                    Accepts an event and delivers it to every active endpoint of your tenant that subscribes to the \
                    event type. Delivery is asynchronous and at-least-once.

                    The `idempotencyKey` is remembered per tenant: sending the same key again returns `200` with the \
                    original `event_id` and `"duplicate": true`, and the event is not delivered twice.""")
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "New event accepted",
                    content = @Content(schema = @Schema(implementation = PublishEventResponse.class))),
            @ApiResponse(responseCode = "200", description = "Duplicate idempotency key: the original event is returned",
                    content = @Content(schema = @Schema(implementation = PublishEventResponse.class))),
            @ApiResponse(responseCode = "429", description = "Rate limit exceeded; see the Retry-After and X-RateLimit-* headers",
                    content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
    })
    @PostMapping
    public ResponseEntity<PublishEventResponse> publishEvent(@RequestBody @Valid PublishEventRequest req) {

        Tenant tenant = TenantContext.getCurrentTenant();
        RateLimitStatus rl = rateLimitService.checkLimit(tenant);
        PublishEventResponse resp = eventService.ingest(tenant, req);

        // 202 for new events, 200 for idempotent duplicates
        HttpStatus status = resp.isDuplicate() ? HttpStatus.OK : HttpStatus.ACCEPTED;
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
        if (rl.limit() >= 0) {
            builder.header("X-RateLimit-Limit", String.valueOf(rl.limit()))
                    .header("X-RateLimit-Remaining", String.valueOf(rl.remaining()))
                    .header("X-RateLimit-Reset", String.valueOf(rl.resetEpochSeconds()));
        }
        return builder.body(resp);
    }

    @Operation(summary = "Get an event",
            description = "Returns the event, its current status and every delivery attempt made so far.")
    @ApiResponse(responseCode = "404", description = "No such event for this tenant", content = @Content(schema = @Schema(implementation = GlobalExceptionHandler.ErrorResponse.class)))
    @ApiResponse(responseCode = "200", description = "OK", content = @Content(schema = @Schema(implementation = EventResponse.class)))
    @GetMapping("/{eventId}")
    public ResponseEntity<EventResponse> getEvent(@Parameter(description = "Event id returned when it was published", example = "evt_59616196360265728") @PathVariable String eventId) {
        Tenant tenant = TenantContext.getCurrentTenant();
        EventResponse resp = EventResponse.from(eventService.getEventById(tenant, eventId));
        return ResponseEntity.ok(resp);
    }

}
