package com.github.fahad_charolia.pulseHook.controller;

import com.github.fahad_charolia.pulseHook.context.TenantContext;
import com.github.fahad_charolia.pulseHook.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.dto.PublishEventResponse;
import com.github.fahad_charolia.pulseHook.service.EventService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.github.fahad_charolia.pulseHook.dto.PublishEventRequest;
import com.github.fahad_charolia.pulseHook.domain.Tenant;


@RestController(value = "/events")
@RequiredArgsConstructor
public class EventController {

    private final EventService eventService;

    @PostMapping
    public ResponseEntity<PublishEventResponse> publishEvent(@RequestBody @Valid PublishEventRequest req) {

        Tenant tenant = TenantContext.getCurrentTenant();
        PublishEventResponse resp = eventService.ingest(tenant, req);

        // 202 for new events, 200 for idempotent duplicates
        HttpStatus status = resp.isDuplicate() ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(resp);
    }

    @GetMapping("/{eventId}")
    public ResponseEntity<WebhookEvent> getEvent(@PathVariable String eventId){
        Tenant tenant = TenantContext.getCurrentTenant();
        WebhookEvent event = eventService.getEventById(tenant, eventId);
        return ResponseEntity.ok(event);
    }

}
