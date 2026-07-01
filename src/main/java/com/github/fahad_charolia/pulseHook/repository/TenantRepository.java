package com.github.fahad_charolia.pulseHook.repository;

import com.github.fahad_charolia.pulseHook.domain.Tenant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface TenantRepository extends JpaRepository<Tenant, String> {

    Optional<Tenant> findByApiKeyPrefix(String apiKeyPrefix);

}
