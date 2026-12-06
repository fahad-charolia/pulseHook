package com.github.fahad_charolia.pulseHook.integration;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.TopicDescription;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** The topics are created from pulsehook.kafka.* (3 partitions in the test profile). */
class KafkaTopicsIT extends BaseIntegrationTest {

    @Autowired
    private AdminClient adminClient;

    @Test
    void topicsExistWithConfiguredPartitionCounts() throws Exception {
        Map<String, TopicDescription> topics = adminClient
                .describeTopics(List.of("webhook-events", "webhook-events.DLQ"))
                .allTopicNames().get(10, TimeUnit.SECONDS);

        assertThat(topics.get("webhook-events").partitions()).hasSize(3);
        assertThat(topics.get("webhook-events.DLQ").partitions()).hasSize(1);
    }
}
