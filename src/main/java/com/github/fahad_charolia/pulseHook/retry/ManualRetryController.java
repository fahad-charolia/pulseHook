package com.github.fahad_charolia.pulseHook.retry;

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

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class ManualRetryController {

    private final ManualRetryService retryService;

    @PostMapping("/events/{eventId}/retry")
    public ResponseEntity<ManualRetryResponse> retry(@PathVariable String eventId) {
        Tenant tenant = TenantContext.getCurrentTenant();
        return ResponseEntity.accepted()
                .body(retryService.retry(eventId, tenant));
    }
}
