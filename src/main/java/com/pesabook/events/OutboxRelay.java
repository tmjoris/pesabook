package com.pesabook.events;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Moves events from the outbox table to Kafka.
 *
 * A batch is sent in one go and only marked published once Kafka has
 * acknowledged every record in it. If anything fails the transaction rolls
 * back, the rows stay unsent and the next tick tries again. That makes
 * delivery at least once: a consumer can see an event twice and should use
 * the event-id header to ignore the repeat.
 *
 * The record key is the transfer id, so every event for one transfer lands on
 * the same partition and is read in the order it happened.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "pesabook.outbox.relay.enabled", havingValue = "true")
public class OutboxRelay {

    private final OutboxRepository events;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;
    private final int batchSize;

    public OutboxRelay(OutboxRepository events, KafkaTemplate<String, String> kafka,
                       @Value("${pesabook.outbox.topic}") String topic,
                       @Value("${pesabook.outbox.relay.batch-size:100}") int batchSize) {
        this.events = events;
        this.kafka = kafka;
        this.topic = topic;
        this.batchSize = batchSize;
    }

    @Bean
    NewTopic transfersTopic() {
        return new NewTopic(topic, 3, (short) 1);
    }

    @Scheduled(fixedDelayString = "${pesabook.outbox.relay.interval-ms:500}")
    @Transactional
    public int publishBatch() throws Exception {
        List<OutboxEvent> batch = events.lockNextBatch(batchSize);
        List<CompletableFuture<SendResult<String, String>>> sent = new ArrayList<>(batch.size());
        for (OutboxEvent event : batch) {
            var record = new ProducerRecord<>(topic, event.getAggregateId().toString(), event.getPayload());
            record.headers().add("event-id", event.getId().toString().getBytes(StandardCharsets.UTF_8));
            record.headers().add("event-type", event.getEventType().getBytes(StandardCharsets.UTF_8));
            sent.add(kafka.send(record));
        }
        CompletableFuture.allOf(sent.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
        batch.forEach(OutboxEvent::markPublished);
        return batch.size();
    }
}
