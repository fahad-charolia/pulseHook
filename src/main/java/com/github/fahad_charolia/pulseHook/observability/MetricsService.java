package com.github.fahad_charolia.pulseHook.observability;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.delivery.dto.DeliveryResult;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import jakarta.persistence.Tuple;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@Service
@RequiredArgsConstructor
public class MetricsService {

    private final MeterRegistry meterRegistry;
    private final WebhookEventRepository eventRepository;
    private final PulseHookProperties properties;

    // Gauges hold only a WEAK reference to the object they read, and a gauge keeps the object it was
    // first registered with. So we keep one strongly-referenced AtomicLong per tenant and update it.
    private final Map<String, AtomicLong> pendingByTenant = new ConcurrentHashMap<>();

    // Called by DeliveryWorker after every HTTP delivery attempt
    public void recordDeliveryAttempt(String endpointId, String tenantId, DeliveryResult result) {
        Counter.builder("pulsehook.delivery.attempts")
                .tags(tenantTag(tenantId))
                .tag("status", result.toAttemptStatus().toString().toLowerCase())
                .register(meterRegistry)
                .increment();

        if (result.getResponseTimeMs() != null) {
            Timer.builder("pulsehook.delivery.latency")
                    .tags(tenantTag(tenantId))
                    .tags(endpointTag(endpointId))
                    .register(meterRegistry)
                    .record(result.getResponseTimeMs(), TimeUnit.MILLISECONDS);
        }
    }

    // Called by DeliveryWorker when circuit is OPEN (fast fail)
    public void recordCircuitOpenFastFail(String endpointId, String tenantId) {
        Counter.builder("pulsehook.circuit.fastfails")
                .tags(tenantTag(tenantId))
                .tags(endpointTag(endpointId))
                .register(meterRegistry)
                .increment();
    }

    // Per-tenant / per-endpoint tags are optional: every distinct value creates a new time series in Prometheus.
    private Tags tenantTag(String tenantId) {
        return properties.getMetrics().isTenantTag() ? Tags.of(Tag.of("tenant_id", tenantId)) : Tags.empty();
    }

    private Tags endpointTag(String endpointId) {
        return properties.getMetrics().isEndpointTag() ? Tags.of(Tag.of("endpoint_id", endpointId)) : Tags.empty();
    }

    // Gauge refreshed periodically by @Scheduled — shows live queue depth per tenant
    @Scheduled(fixedDelayString = "${pulsehook.metrics.queue-gauge-refresh-seconds:60}", timeUnit = TimeUnit.SECONDS)
    public void refreshQueueGauges() {
        List<Tuple> pendingCounts = eventRepository.countPendingByTenant();
        // With the tenant tag disabled all tenants collapse into one series (key "all").
        boolean perTenant = properties.getMetrics().isTenantTag();
        Map<String, Long> totals = new java.util.HashMap<>();
        pendingCounts.forEach(tuple -> totals.merge(
                perTenant ? tuple.get("tenantId", String.class) : "all",
                tuple.get("count", Long.class), Long::sum));

        totals.forEach((id, count) -> pendingByTenant.computeIfAbsent(id, key -> {
            AtomicLong value = new AtomicLong();
            Gauge.builder("pulsehook.queue.pending", value, AtomicLong::doubleValue)
                    .tags(perTenant ? Tags.of(Tag.of("tenant_id", key)) : Tags.empty())
                    .register(meterRegistry);
            return value;
        }).set(count));

        // Tenants whose backlog drained are no longer in the query result: report 0, not the stale count.
        pendingByTenant.forEach((id, value) -> { if (!totals.containsKey(id)) value.set(0); });
    }

}
