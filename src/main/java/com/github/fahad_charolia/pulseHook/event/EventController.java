package com.github.fahad_charolia.pulseHook.event;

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


@RestController
@RequestMapping("/api/v1/events")
@RequiredArgsConstructor
public class EventController {

    private final EventService eventService;
    private final RateLimitService  rateLimitService;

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

    @GetMapping("/{eventId}")
    public ResponseEntity<EventResponse> getEvent(@PathVariable String eventId) {
        Tenant tenant = TenantContext.getCurrentTenant();
        EventResponse resp = EventResponse.from(eventService.getEventById(tenant, eventId));
        return ResponseEntity.ok(resp);
    }

}
