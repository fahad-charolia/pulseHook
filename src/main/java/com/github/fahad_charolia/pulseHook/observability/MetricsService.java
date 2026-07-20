package com.github.fahad_charolia.pulseHook.observability;

import com.github.fahad_charolia.pulseHook.delivery.dto.DeliveryResult;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.persistence.Tuple;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class MetricsService {

    private final MeterRegistry meterRegistry;
    private final WebhookEventRepository eventRepository;

    // Called by DeliveryWorker after every HTTP delivery attempt
    public void recordDeliveryAttempt(String endpointId, String tenantId, DeliveryResult result) {
        Counter.builder("pulsehook.delivery.attempts")
                .tag("tenant_id", tenantId)
                .tag("status", result.toAttemptStatus().toString().toLowerCase())
                .register(meterRegistry)
                .increment();

        if (result.getResponseTimeMs() != null) {
            Timer.builder("pulsehook.delivery.latency")
                    .tag("tenant_id", tenantId)
                    .tag("endpoint_id", endpointId)
                    .register(meterRegistry)
                    .record(result.getResponseTimeMs(), TimeUnit.MILLISECONDS);
        }
    }

    // Called by DeliveryWorker when circuit is OPEN (fast fail)
    public void recordCircuitOpenFastFail(String endpointId, String tenantId) {
        Counter.builder("pulsehook.circuit.fastfails")
                .tag("tenant_id",   tenantId)
                .tag("endpoint_id", endpointId)
                .register(meterRegistry)
                .increment();
    }

    // Gauge refreshed every minute by @Scheduled — shows live queue depth per tenant
    @Scheduled(fixedDelay = 60_000)
    public void refreshQueueGauges() {
        List<Tuple> pendingCounts = eventRepository.countPendingByTenant();
        pendingCounts.forEach(tuple ->
                Gauge.builder("pulsehook.queue.pending", tuple.get("count", Long.class), Long::doubleValue)
                        .tag("tenant_id", tuple.get("tenantId", String.class))
                        .register(meterRegistry));
    }

}
