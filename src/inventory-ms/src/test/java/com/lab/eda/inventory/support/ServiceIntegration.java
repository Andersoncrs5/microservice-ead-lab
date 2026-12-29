package com.lab.eda.inventory.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Starts the whole service against real Postgres and Kafka containers, shared by the classes that use it. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = "outbox.publisher.fixed-delay-ms=200")
@Import({PostgresTestConfiguration.class, KafkaTestConfiguration.class})
public @interface ServiceIntegration {}
