package com.github.fahad_charolia.pulseHook.config;

import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.support.serializer.JacksonJsonDeserializer;

import java.util.HashMap;
import java.util.Map;

@Configuration
public class KafkaConsumerConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String bootstrapServers;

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
