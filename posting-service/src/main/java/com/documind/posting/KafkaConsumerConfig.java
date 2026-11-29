package com.documind.posting;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KafkaConsumerConfig {

    public static final String TOPIC = "doc.validated";
    public static final String DLT = "doc.validated-dlt";

    @Bean
    public NewTopic deadLetterTopic() {
        return TopicBuilder.name(DLT).partitions(1).replicas(1).build();
    }

    /**
     * Retry a failed record 3 times (1s apart), then publish it to doc.validated-dlt.
     * The container's manual ack still only commits the offset on successful processing.
     */
    @Bean
    public DefaultErrorHandler errorHandler(KafkaTemplate<Object, Object> template) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template,
                (record, ex) -> new TopicPartition(record.topic() + "-dlt", record.partition()));
        return new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 2L)); // 2 retries = 3 attempts
    }
}
