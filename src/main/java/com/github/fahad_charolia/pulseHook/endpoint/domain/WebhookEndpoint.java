package com.github.fahad_charolia.pulseHook.endpoint.domain;

import com.github.fahad_charolia.pulseHook.common.util.JsonNodeConverter;
import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import io.hypersistence.utils.hibernate.type.json.JsonBinaryType;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.Type;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "webhook_endpoints")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class WebhookEndpoint {

    @Id
    @Column(name = "endpoint_id")
    private String endpointId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tenant_id", nullable = false)
    private Tenant tenant;

    @Column(name = "url", nullable = false, columnDefinition = "TEXT")
    private String url;

    @Column(name = "signing_secret", nullable = false)
    private String signingSecret;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "event_types", columnDefinition = "TEXT[]", nullable = false)
    private List<String> eventTypes;

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @Column(name = "retry_policy", nullable = false, columnDefinition = "jsonb")
    @Type(JsonBinaryType.class)
    @Convert(converter = JsonNodeConverter.class)
    private JsonNode retryPolicy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @OneToMany(mappedBy = "endpoint", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<DeliveryAttempt> deliveryAttempts = new ArrayList<>();

}
