package com.lab.eda.notification.support;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin.NewTopics;
import org.testcontainers.kafka.KafkaContainer;

/** Kafka in the version the lab runs, with the topics of infra/kafka/create-topics.sh. */
@TestConfiguration(proxyBeanMethods = false)
public class KafkaTestConfiguration {

    private static final int PARTITIONS = 3;

    @Bean
    @ServiceConnection
    KafkaContainer kafka() {
        return new KafkaContainer("apache/kafka:4.4.0");
    }

    @Bean
    NewTopics topics() {
        return new NewTopics(
                topic("order-events"),
                topic("inventory-events"),
                topic("payment-events"),
                topic("delivery-events"),
                topic("dead-letters"));
    }

    @Bean
    KafkaProbe kafkaProbe(KafkaContainer kafka) {
        return new KafkaProbe(kafka.getBootstrapServers());
    }

    private static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(PARTITIONS).replicas(1).build();
    }
}
