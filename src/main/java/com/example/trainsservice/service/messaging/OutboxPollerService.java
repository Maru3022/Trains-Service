package com.example.trainsservice.service.messaging;

import com.example.trainsservice.model.OutboxEvent;
import com.example.trainsservice.repository.OutboxEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
@Profile("!bench")
@ConditionalOnProperty(name = "spring.task.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPollerService {

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Value("${outbox.dlt-topic:trains.outbox.DLT}")
    private String deadLetterTopic = "trains.outbox.DLT";

    @Value("${outbox.send-timeout-ms:10000}")
    private long sendTimeoutMs = 10_000L;

    @Value("${outbox.retry-base-delay-seconds:5}")
    private long retryBaseDelaySeconds = 5L;

    @Value("${outbox.batch-size:10}")
    private int batchSize = 10;

    @Scheduled(fixedDelayString = "${outbox.poller.interval-ms:1000}")
    @Transactional
    public void pollOutbox() {
        try {
            resetStuckProcessingEvents();
            List<OutboxEvent> events = outboxEventRepository.fetchNextPendingEventsForProcessing(batchSize);
            if (events.isEmpty()) return;

            List<UUID> eventIds = events.stream()
                    .map(OutboxEvent::getId)
                    .collect(Collectors.toList());
            outboxEventRepository.markProcessing(eventIds, LocalDateTime.now());

            for (OutboxEvent event : events) {
                if (event.getRetryCount() != null && event.getRetryCount() >= event.getMaxRetries()) {
                    publishDeadLetter(event);
                } else {
                    publishToKafka(event);
                }
            }
        } catch (Exception e) {
            log.error("Failed to poll outbox events", e);
        }
    }

    private void resetStuckProcessingEvents() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(5);
        List<OutboxEvent> stuckEvents = outboxEventRepository.findStuckProcessingEvents(cutoff);
        if (stuckEvents.isEmpty()) return;

        for (OutboxEvent event : stuckEvents) {
            event.setStatus(OutboxEvent.Status.PENDING);
            event.setProcessedAt(null);
            event.setNextAttemptAt(LocalDateTime.now());
            event.setErrorMessage("Recovered from stale PROCESSING state");
        }
        outboxEventRepository.saveAll(stuckEvents);
        log.warn("Reset {} stuck outbox events back to PENDING", stuckEvents.size());
    }

    private void publishToKafka(OutboxEvent event) {
        kafkaTemplate.send(event.getTopic(), event.getKey(), event.getPayload())
                .whenComplete((result, failure) -> {
                    if (failure == null) {
                        event.setStatus(OutboxEvent.Status.SENT);
                        event.setProcessedAt(LocalDateTime.now());
                        event.setNextAttemptAt(null);
                        event.setErrorMessage(null);
                        outboxEventRepository.save(event);
                        log.info("Outbox event {} sent to topic {}", event.getId(), event.getTopic());
                        return;
                    }

                    int attempts = (event.getRetryCount() == null ? 0 : event.getRetryCount()) + 1;
                    event.setRetryCount(attempts);
                    event.setErrorMessage(safeMessage(failure));
                    if (attempts >= event.getMaxRetries()) {
                        publishDeadLetter(event);
                        return;
                    }

                    long multiplier = 1L << Math.min(attempts - 1, 6);
                    long delay = Math.min(300L, Math.max(1L, retryBaseDelaySeconds) * multiplier);
                    event.setStatus(OutboxEvent.Status.PENDING);
                    event.setProcessedAt(null);
                    event.setNextAttemptAt(LocalDateTime.now().plusSeconds(delay));
                    outboxEventRepository.save(event);
                    log.warn("Outbox event {} failed; retry {}/{} scheduled in {} seconds",
                            event.getId(), attempts, event.getMaxRetries(), delay);
                });
    }

    private void publishDeadLetter(OutboxEvent event) {
        ProducerRecord<String, String> record = new ProducerRecord<>(
                deadLetterTopic, event.getKey(), event.getPayload());
        record.headers().add("outbox-event-id",
                String.valueOf(event.getId()).getBytes(StandardCharsets.UTF_8));
        record.headers().add("original-topic", event.getTopic().getBytes(StandardCharsets.UTF_8));
        record.headers().add("failure-reason",
                safeMessage(event.getErrorMessage()).getBytes(StandardCharsets.UTF_8));

        kafkaTemplate.send(record).whenComplete((result, failure) -> {
            if (failure == null) {
                event.setStatus(OutboxEvent.Status.DEAD_LETTER);
                event.setProcessedAt(LocalDateTime.now());
                event.setNextAttemptAt(null);
                outboxEventRepository.save(event);
                log.error("Outbox event {} exhausted retries and was published to {}", event.getId(), deadLetterTopic);
                return;
            }

            event.setStatus(OutboxEvent.Status.PENDING);
            event.setProcessedAt(null);
            event.setNextAttemptAt(LocalDateTime.now().plusSeconds(Math.max(5L, retryBaseDelaySeconds)));
            event.setErrorMessage("DLT publish failed: " + safeMessage(failure));
            outboxEventRepository.save(event);
            log.error("Could not publish outbox event {} to DLT; DLT publication will be retried",
                    event.getId(), failure);
        });
    }

    private String safeMessage(Throwable failure) {
        String message = failure.getMessage();
        if (message == null || message.isBlank()) return failure.getClass().getSimpleName();
        return message.length() <= 1000 ? message : message.substring(0, 1000);
    }

    private String safeMessage(String message) {
        if (message == null || message.isBlank()) return "Outbox retry budget exhausted";
        return message.length() <= 1000 ? message : message.substring(0, 1000);
    }
}
