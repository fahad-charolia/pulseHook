package com.github.fahad_charolia.pulseHook.tenant.repository;

import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface TenantRepository extends JpaRepository<Tenant, String> {

    Optional<Tenant> findByApiKeyPrefix(String apiKeyPrefix);

    boolean existsByName(String name);

}
