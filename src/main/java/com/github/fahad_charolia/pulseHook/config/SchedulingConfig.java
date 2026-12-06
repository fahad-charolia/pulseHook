package com.github.fahad_charolia.pulseHook.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Switches every @Scheduled job (retry scheduler, stuck-event recovery, queue gauges) on or off.
 * Set {@code pulsehook.scheduling.enabled=false} on API-only instances; the jobs are cluster-safe either
 * way (advisory locks), so running them on every instance is also fine.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "pulsehook.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
