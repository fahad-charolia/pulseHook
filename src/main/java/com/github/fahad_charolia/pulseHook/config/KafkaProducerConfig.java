package com.github.fahad_charolia.pulseHook.config;

import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.serializer.JacksonJsonSerializer;

import java.util.HashMap;
import java.util.Map;

@Configuration
public class KafkaProducerConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String bootstrapServers;

    // Blueprint for constructing raw producers working on partitionKey of type String and payload type of WebhookEventMessage
    //    String: Defines the data type of the Kafka Partition Key (which will be the tenant_id to guarantee ordering per tenant).
    //    WebhookEventMessage: Defines the data type of the actual Message Payload.
    @Bean
    public ProducerFactory<String, WebhookEventMessage> producerFactory() {

        Map<String, Object> config = new HashMap<>();

        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, JacksonJsonSerializer.class);

        // Idempotent producer: broker deduplicates retried sends within a session.
        // Requires acks=all and retries > 0 (both set automatically when enabled).
        config.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);

        // Wait for all in-sync replicas to acknowledge — prevents message loss
        config.put(ProducerConfig.ACKS_CONFIG, "all");

        // Batch settings for throughput
        config.put(ProducerConfig.LINGER_MS_CONFIG,   5);    // wait 5ms to batch
        config.put(ProducerConfig.BATCH_SIZE_CONFIG,  16384); // 16KB batch

        return new DefaultKafkaProducerFactory<>(config);
    }

    @Bean
    public KafkaTemplate<String, WebhookEventMessage> kafkaTemplate() {
        return new KafkaTemplate<>(producerFactory());
    }

}
