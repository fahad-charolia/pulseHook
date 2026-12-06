package com.github.fahad_charolia.pulseHook.observability;

import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.common.util.NodeIdAllocator;
import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.TopicDescription;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.apache.kafka.common.Node;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
public class PulseHookHealthIndicator implements HealthIndicator{

    private final StringRedisTemplate stringRedisTemplate;
    private final AdminClient adminClient;
    private final WebhookEventRepository eventRepository;
    private final PulseHookProperties properties;
    private final NodeIdAllocator nodeIdAllocator;

    @Override
    public Health health() {
        Health.Builder builder = Health.up();
        boolean healthy = true;

        // Redis ping
        Map<String, Object> redisDetails = new HashMap<>();
        try {
            RedisConnectionFactory connectionFactory = stringRedisTemplate.getConnectionFactory();

            if(connectionFactory != null) {
                // try-with-resources: the connection was never closed before, leaking one per health check.
                try (RedisConnection connection = connectionFactory.getConnection()) {
                    String pong = connection.ping();

                    if ("PONG".equalsIgnoreCase(pong)) {
                        redisDetails.put("status", "UP");
                    } else {
                        redisDetails.put("status", "DOWN");
                        healthy = false;
                    }
                }
            }
        } catch (Exception ex) {
            redisDetails.put("status", "DOWN");
            redisDetails.put("error", ex.getMessage());
            healthy = false;
        }
        builder.withDetail("redis", redisDetails);

        // Kafka - application readiness (topics exists or not)
        Map<String, Object> kafkaDetails = new HashMap<>();
        try {
            String clusterId = adminClient.describeCluster()
                    .clusterId()
                    .get(3, TimeUnit.SECONDS);

            Collection<Node> brokers = adminClient.describeCluster()
                    .nodes()
                    .get(3, TimeUnit.SECONDS);

            Map<String, TopicDescription> topics =
                    adminClient.describeTopics(List.of(properties.getKafka().getTopic(), properties.getKafka().getDlqTopic()))
                            .allTopicNames()
                            .get(3, TimeUnit.SECONDS);

            kafkaDetails.put("status", "UP");
            kafkaDetails.put("clusterId", clusterId);
            kafkaDetails.put("brokerCount", brokers.size());
            kafkaDetails.put("topics", topics.keySet());

        } catch (Exception ex) {
            kafkaDetails.put("status", "DOWN");
            kafkaDetails.put("error", ex.getMessage());

            healthy = false;
        }
        builder.withDetail("kafka", kafkaDetails);

        // Pending events backlog alert
        Map<String, Object> applicationDetails = new HashMap<>();

        long pendingEvents = eventRepository.countByStatus(EventStatus.PENDING);
        applicationDetails.put("pendingEvents", pendingEvents);
        applicationDetails.put("nodeId", nodeIdAllocator.nodeId());
        applicationDetails.put("nodeIdSource", nodeIdAllocator.source().name());
        if (pendingEvents > 10_000) {
            applicationDetails.put("pending_events_warning", "High pending event backlog: " + pendingEvents);
        }

        builder.withDetail("application", applicationDetails);

        return healthy ? builder.build() : builder.down().build();
    }

}
