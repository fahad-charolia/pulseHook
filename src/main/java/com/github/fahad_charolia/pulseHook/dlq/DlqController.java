package com.github.fahad_charolia.pulseHook.dlq;

import com.github.fahad_charolia.pulseHook.common.context.TenantContext;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.event.service.EventService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/dlq")
@RequiredArgsConstructor
public class DlqController {

    private final EventService eventService;

    @GetMapping
    public Page<DlqEventResponse> listDlq(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        Tenant tenant = TenantContext.getCurrentTenant();
        return eventService.getEventsByTenantAndStatus(tenant, EventStatus.DEAD_LETTERED, page, size)
                .map(DlqEventResponse::from);
    }

}
