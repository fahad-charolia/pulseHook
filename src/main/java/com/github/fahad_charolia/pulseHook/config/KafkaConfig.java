package com.github.fahad_charolia.pulseHook.config;

import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.support.serializer.JacksonJsonDeserializer;
import org.springframework.kafka.support.serializer.JacksonJsonSerializer;

import java.util.HashMap;
import java.util.Map;

@Configuration
public class KafkaConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String bootstrapServers;

    @Bean(destroyMethod = "close")
    public AdminClient adminClient(KafkaAdmin kafkaAdmin) {
        return AdminClient.create(kafkaAdmin.getConfigurationProperties());
    }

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

    @Bean
    public ConsumerFactory<String, WebhookEventMessage> consumerFactory() {

        Map<String, Object> config = new HashMap<>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, JacksonJsonDeserializer.class);
        config.put(JacksonJsonDeserializer.TRUSTED_PACKAGES, "com.github.fahad_charolia.pulseHook.messaging");

        // CRITICAL: disable auto-commit — we commit manually after DB write
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);

        // On consumer restart, read from the latest committed offset.
        // "earliest" would re-process all historical events — wrong for delivery workers.
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest");

        return new DefaultKafkaConsumerFactory<>(config);
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, WebhookEventMessage> webhookKafkaListenerContainerFactory() {

        ConcurrentKafkaListenerContainerFactory<String, WebhookEventMessage> factory = new ConcurrentKafkaListenerContainerFactory<String, WebhookEventMessage>();
        factory.setConsumerFactory(consumerFactory());

        // MANUAL_IMMEDIATE: ack.acknowledge() commits the offset right away
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);

        // 3 concurrent threads — one per Kafka partition assigned to this instance
        factory.setConcurrency(3);

        return factory;
    }

}
