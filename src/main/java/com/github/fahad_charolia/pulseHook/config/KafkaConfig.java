package com.github.fahad_charolia.pulseHook.config;

import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.kafka.autoconfigure.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * Kafka wiring.
 * <p>
 * The producer, consumer and KafkaTemplate beans come from Spring Boot's auto-configuration, so EVERYTHING under
 * {@code spring.kafka.*} works: bootstrap servers, SASL/SSL ({@code security.protocol}, {@code sasl.jaas.config} ...),
 * {@code consumer.auto-offset-reset}, {@code listener.concurrency}, {@code listener.ack-mode} and so on.
 * (Earlier versions built their own config maps and silently ignored all of that.)
 * <p>
 * Only PulseHook-specific pieces live here: the AdminClient used by the health check, the topic definitions and
 * the named listener container factory used by the workers.
 */
@Configuration
@RequiredArgsConstructor
public class KafkaConfig {

    private final PulseHookProperties properties;

    @Bean(destroyMethod = "close")
    public AdminClient adminClient(KafkaAdmin kafkaAdmin) {
        return AdminClient.create(kafkaAdmin.getConfigurationProperties());
    }

    // Topics are declared as beans: Spring's KafkaAdmin creates the missing ones at startup. Partitions decide how
    // many consumers can work in parallel (across all instances), so they are configurable. Existing topics are
    // never modified down; set pulsehook.kafka.create-topics=false if the cluster owner manages topics.
    @Bean
    @ConditionalOnProperty(prefix = "pulsehook.kafka", name = "create-topics", havingValue = "true", matchIfMissing = true)
    public NewTopic webhookEventsTopic() {
        PulseHookProperties.Kafka kafka = properties.getKafka();
        return TopicBuilder.name(kafka.getTopic())
                .partitions(kafka.getPartitions())
                .replicas(kafka.getReplicationFactor())
                .build();
    }

    @Bean
    @ConditionalOnProperty(prefix = "pulsehook.kafka", name = "create-topics", havingValue = "true", matchIfMissing = true)
    public NewTopic webhookEventsDlqTopic() {
        PulseHookProperties.Kafka kafka = properties.getKafka();
        return TopicBuilder.name(kafka.getDlqTopic())
                .partitions(kafka.getDlqPartitions())
                .replicas(kafka.getReplicationFactor())
                .build();
    }

    // Same container factory Boot would build (honours spring.kafka.listener.* and spring.kafka.consumer.*),
    // only registered under the name the @KafkaListener methods refer to.
    @Bean
    @SuppressWarnings({"unchecked", "rawtypes"})
    public ConcurrentKafkaListenerContainerFactory<String, WebhookEventMessage> webhookKafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
            ConsumerFactory<Object, Object> consumerFactory) {
        ConcurrentKafkaListenerContainerFactory<Object, Object> factory = new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure(factory, consumerFactory);
        return (ConcurrentKafkaListenerContainerFactory) factory;
    }

}
