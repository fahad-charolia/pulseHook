package com.github.fahad_charolia.pulseHook.security.filter;

import com.github.fahad_charolia.pulseHook.common.context.TenantContext;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.security.ApiKeyParser;
import com.github.fahad_charolia.pulseHook.security.TenantAuthenticator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
@RequiredArgsConstructor
public class TenantAuthFilter extends OncePerRequestFilter {

    private final ApiKeyParser apiKeyParser;
    private final TenantAuthenticator tenantAuthenticator;

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull FilterChain filterChain) throws ServletException, IOException {
        try {

            ApiKeyParser.ParsedApiKey apiKey = apiKeyParser.parse(request.getHeader(ApiKeyParser.AUTHORIZATION_HEADER));

            Tenant tenant;
            try {
                tenant = tenantAuthenticator.authenticate(apiKey);
            } catch (DataAccessException ex) {
                // The tenant lookup needs the database. Filters run before the exception handler, so answer here:
                // a temporary outage is 503 (retry later), not an unexplained 500.
                sendUnavailable(response);
                return;
            }

            TenantContext.setCurrentTenant(tenant);

            filterChain.doFilter(request, response);

        } catch (IllegalArgumentException ex) {
            sendUnauthorized(response, ex.getMessage());
        } finally {
            TenantContext.clear();
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/api/v1/internal/admin/");
    }

    private void sendUnavailable(HttpServletResponse response) throws IOException {
        response.setStatus(503);
        response.setHeader("Retry-After", "5");
        response.setContentType("application/json");
        response.getWriter().write("""
            {"error": "SERVICE_UNAVAILABLE", "message": "A required service is temporarily unavailable, please retry shortly"}
            """);
    }

    private void sendUnauthorized(HttpServletResponse response, String msg) throws IOException {
        response.setStatus(401);
        response.setContentType("application/json");
        response.getWriter().write("""
            {"error": "UNAUTHORIZED", "message": "%s"}
            """.formatted(msg));
    }
}
