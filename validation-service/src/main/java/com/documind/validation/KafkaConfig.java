package com.documind.validation;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaConfig {

    public static final String TOPIC = "doc.validated";

    /** Auto-create the topic on startup (single partition is enough for the demo). */
    @Bean
    public NewTopic docValidatedTopic() {
        return TopicBuilder.name(TOPIC).partitions(1).replicas(1).build();
    }
}
