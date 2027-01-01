package com.example.trainsservice.service.messaging;

import com.example.trainsservice.model.OutboxEvent;
import com.example.trainsservice.repository.OutboxEventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.apache.kafka.clients.producer.ProducerRecord;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxPollerServiceAdditionalTest {

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @InjectMocks
    private OutboxPollerService outboxPollerService;

    @Test
    void publishToKafka_success_setsSent() {
        OutboxEvent event = event(0, 3);
        when(outboxEventRepository.findStuckProcessingEvents(ArgumentMatchers.any())).thenReturn(Collections.emptyList());
        when(outboxEventRepository.fetchNextPendingEventsForProcessing(10)).thenReturn(List.of(event));
        when(outboxEventRepository.markProcessing(ArgumentMatchers.anyList(), ArgumentMatchers.any())).thenReturn(1);
        when(kafkaTemplate.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(outboxEventRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        outboxPollerService.pollOutbox();

        verify(outboxEventRepository, atLeastOnce()).save(any());
        assertEquals(OutboxEvent.Status.SENT, event.getStatus());
        assertNull(event.getNextAttemptAt());
    }

    @Test
    void publishToKafka_failure_schedulesBackoffRetry() {
        OutboxEvent event = event(0, 3);
        when(outboxEventRepository.findStuckProcessingEvents(ArgumentMatchers.any())).thenReturn(Collections.emptyList());
        when(outboxEventRepository.fetchNextPendingEventsForProcessing(10)).thenReturn(List.of(event));
        when(outboxEventRepository.markProcessing(ArgumentMatchers.anyList(), ArgumentMatchers.any())).thenReturn(1);
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker unavailable")));
        when(outboxEventRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        outboxPollerService.pollOutbox();

        assertEquals(OutboxEvent.Status.PENDING, event.getStatus());
        assertEquals(1, event.getRetryCount());
        assertNotNull(event.getNextAttemptAt());
        assertNull(event.getProcessedAt());
        assertTrue(event.getErrorMessage().contains("broker unavailable"));
        verify(kafkaTemplate, never()).send(any(ProducerRecord.class));
    }

    @Test
    void exhaustedRetriesPublishToKafkaDeadLetterTopic() {
        OutboxEvent event = event(2, 3);
        when(outboxEventRepository.findStuckProcessingEvents(ArgumentMatchers.any())).thenReturn(Collections.emptyList());
        when(outboxEventRepository.fetchNextPendingEventsForProcessing(10)).thenReturn(List.of(event));
        when(outboxEventRepository.markProcessing(ArgumentMatchers.anyList(), ArgumentMatchers.any())).thenReturn(1);
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker unavailable")));
        doReturn(CompletableFuture.completedFuture(null)).when(kafkaTemplate).send(any(ProducerRecord.class));
        when(outboxEventRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        outboxPollerService.pollOutbox();

        assertEquals(OutboxEvent.Status.DEAD_LETTER, event.getStatus());
        assertEquals(3, event.getRetryCount());
        assertNotNull(event.getProcessedAt());
        assertNull(event.getNextAttemptAt());
        verify(kafkaTemplate).send(any(ProducerRecord.class));
    }

    @Test
    void failedDeadLetterPublishRemainsPendingAndDoesNotResendOriginalEvent() {
        OutboxEvent event = event(3, 3);
        when(outboxEventRepository.findStuckProcessingEvents(ArgumentMatchers.any())).thenReturn(Collections.emptyList());
        when(outboxEventRepository.fetchNextPendingEventsForProcessing(10)).thenReturn(List.of(event));
        when(outboxEventRepository.markProcessing(ArgumentMatchers.anyList(), ArgumentMatchers.any())).thenReturn(1);
        doReturn(CompletableFuture.failedFuture(new RuntimeException("dlt unavailable")))
                .when(kafkaTemplate).send(any(ProducerRecord.class));
        when(outboxEventRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        outboxPollerService.pollOutbox();

        verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());
        assertEquals(OutboxEvent.Status.PENDING, event.getStatus());
        assertEquals(3, event.getRetryCount());
        assertNotNull(event.getNextAttemptAt());
        assertNull(event.getProcessedAt());
        assertTrue(event.getErrorMessage().contains("dlt unavailable"));
    }

    @Test
    void resetStuckProcessingEvents_resetsFieldsAndMakesEventImmediatelyDue() {
        OutboxEvent stuck = event(1, 3);
        stuck.setStatus(OutboxEvent.Status.PROCESSING);
        stuck.setProcessedAt(LocalDateTime.now().minusHours(1));
        stuck.setErrorMessage("err");

        when(outboxEventRepository.findStuckProcessingEvents(ArgumentMatchers.any())).thenReturn(List.of(stuck));
        when(outboxEventRepository.fetchNextPendingEventsForProcessing(10)).thenReturn(Collections.emptyList());
        when(outboxEventRepository.saveAll(any())).thenReturn(List.of(stuck));

        outboxPollerService.pollOutbox();

        assertEquals(OutboxEvent.Status.PENDING, stuck.getStatus());
        assertNull(stuck.getProcessedAt());
        assertNotNull(stuck.getNextAttemptAt());
        verify(outboxEventRepository).saveAll(any());
    }

    private OutboxEvent event(int retryCount, int maxRetries) {
        OutboxEvent event = new OutboxEvent();
        event.setId(UUID.randomUUID());
        event.setTopic("topic");
        event.setKey("key");
        event.setPayload("payload");
        event.setStatus(OutboxEvent.Status.PENDING);
        event.setRetryCount(retryCount);
        event.setMaxRetries(maxRetries);
        return event;
    }
}
