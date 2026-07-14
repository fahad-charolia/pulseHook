package com.github.fahad_charolia.pulseHook.common.context;

import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import org.springframework.stereotype.Component;

@Component
public class TenantContext {

    // Each request thread gets its own tenant
    private static final ThreadLocal<Tenant> CURRENT = new ThreadLocal<>();

    public static void setCurrentTenant(Tenant tenant) {
        CURRENT.set(tenant);
    }

    public static Tenant getCurrentTenant() {
        return CURRENT.get();
    }

    // CRITICAL: always clear in the filter's finally block
    // Spring Boot uses an embedded Tomcat server by default
    // when the spring-boot-starter-web dependency is present,
    // which handles incoming HTTP requests via a thread-per-request model.
    // This model utilizes a reusable pool of worker threads to process requests concurrently,
    // avoiding the high overhead of creating new threads for every individual request.
    // So, to avoid serving a stale tenant to the next request on this thread
    public static void clear() {
        CURRENT.remove();
    }

}
