package com.ordersystem.shared.kafka;

import com.ordersystem.shared.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.ExponentialBackOff;

import java.util.ArrayList;
import java.util.List;

/**
 * Kafka setup shared by all services.
 */
@Configuration
@EnableScheduling // needed for the OutboxPublisher's @Scheduled method
public class MessagingConfig {

    private static final Logger log = LoggerFactory.getLogger(MessagingConfig.class);

    /**
     * Creates the topics on startup if they don't exist yet.
     * 3 partitions each, so up to 3 consumer instances per service can share the work.
     * Every topic also gets a "-dlt" (dead letter topic) twin.
     */
    @Bean
    public KafkaAdmin.NewTopics sagaTopics(@Value("${messaging.topic-partitions:3}") int partitions) {
        List<NewTopic> topics = new ArrayList<>();
        for (String name : Topics.ALL) {
            topics.add(TopicBuilder.name(name).partitions(partitions).replicas(1).build());
            topics.add(TopicBuilder.name(name + Topics.DEAD_LETTER_SUFFIX).partitions(partitions).replicas(1).build());
        }
        return new KafkaAdmin.NewTopics(topics.toArray(NewTopic[]::new));
    }

    /**
     * What happens when a @KafkaListener throws:
     *   - retry with exponential backoff (0.5s, 1s, 2s, 4s ...) for up to ~15 seconds
     *   - if it still fails, publish the message to "<topic>-dlt" and move on
     *
     * Without this the default is 10 quick retries and then the message is just
     * logged and skipped, which means silently losing it. The DLT keeps the
     * message around so someone can look at it and replay it.
     *
     * Spring Boot picks this bean up automatically and plugs it into every listener.
     */
    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> template) {
        // By default the recoverer sends to "<original topic>-dlt", on the same partition
        // number. That's why every DLT is created with the same partition count above.
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template);

        ExponentialBackOff backOff = new ExponentialBackOff(500L, 2.0);
        backOff.setMaxInterval(5_000L);
        backOff.setMaxElapsedTime(15_000L);

        DefaultErrorHandler handler = new DefaultErrorHandler((record, ex) -> {
            log.error("Giving up on message from {} (offset {}), sending to DLT: {}",
                    record.topic(), record.offset(), ex.getMessage());
            recoverer.accept(record, ex);
        }, backOff);

        // No point retrying a message that can never be parsed.
        handler.addNotRetryableExceptions(PoisonMessageException.class);
        return handler;
    }
}
