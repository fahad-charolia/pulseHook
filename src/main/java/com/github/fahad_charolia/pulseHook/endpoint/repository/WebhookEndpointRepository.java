package com.github.fahad_charolia.pulseHook.endpoint.repository;

import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface WebhookEndpointRepository extends JpaRepository<WebhookEndpoint, String> {

    boolean existsByTenantAndUrl(Tenant tenant, String url);

    Optional<WebhookEndpoint> findByEndpointIdAndTenantTenantId(String endpointId, String tenantId);

    Optional<WebhookEndpoint> findByEndpointIdAndTenantTenantIdAndIsActiveTrue(String endpointId, String tenantId);

    List<WebhookEndpoint> findByTenantTenantIdAndIsActiveTrue(String tenantId);

    boolean existsByEndpointIdAndTenantTenantId(String endpointId, String tenantId);

}
