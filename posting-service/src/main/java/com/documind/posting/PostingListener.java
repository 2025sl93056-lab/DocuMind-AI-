package com.documind.posting;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code doc.validated} and writes the final posting record.
 * At-least-once: the offset is committed (ack) only after a successful, idempotent write.
 */
@Component
public class PostingListener {

    private static final Logger log = LoggerFactory.getLogger(PostingListener.class);

    private final PostingRepository repository;

    public PostingListener(PostingRepository repository) {
        this.repository = repository;
    }

    @KafkaListener(topics = KafkaConsumerConfig.TOPIC, groupId = "posting-service")
    public void onDocValidated(DocValidated event, Acknowledgment ack) {
        log.info("Consuming doc.validated for documentId={}", event.documentId());
        // Idempotent upsert: save() with the documentId PK overwrites on redelivery.
        repository.save(new Posting(event.documentId(), String.valueOf(event.fields())));
        ack.acknowledge();
        log.info("Posted record for documentId={}", event.documentId());
    }
}
