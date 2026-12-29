package com.lab.eda.notification.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Starts the whole service against real Postgres, Kafka and Mailpit containers, shared by the classes that use it. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest
@Import({PostgresTestConfiguration.class, KafkaTestConfiguration.class, MailpitTestConfiguration.class})
public @interface ServiceIntegration {}
