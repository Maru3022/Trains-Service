package com.example.trainsservice.service.messaging;

import com.example.trainsservice.model.OutboxEvent;
import com.example.trainsservice.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.kafka.core.KafkaTemplate;
import org.apache.kafka.clients.producer.ProducerRecord;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OutboxPollerServicePublishTest {

    @Mock
    private OutboxEventRepository repository;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private OutboxPollerService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new OutboxPollerService(repository, kafkaTemplate);
    }

    @Test
    void publishToKafka_success_marksSent() {
        OutboxEvent event = event("key", "payload", 0);

        when(repository.findStuckProcessingEvents(any())).thenReturn(Collections.emptyList());
        when(repository.fetchNextPendingEventsForProcessing(10)).thenReturn(List.of(event));
        when(kafkaTemplate.send(eq("topic"), eq("key"), eq("payload")))
                .thenReturn(CompletableFuture.completedFuture(null));

        service.pollOutbox();

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(repository, atLeastOnce()).save(captor.capture());
        OutboxEvent saved = captor.getValue();
        assertEquals(OutboxEvent.Status.SENT, saved.getStatus());
        assertNotNull(saved.getProcessedAt());
        assertNull(saved.getNextAttemptAt());
    }

    @Test
    void publishFailureRetriesAndExhaustedEventIsSentToDlt() {
        OutboxEvent retryable = event("k1", "p1", 0);
        OutboxEvent exhausted = event("k2", "p2", 2);

        when(repository.findStuckProcessingEvents(any())).thenReturn(Collections.emptyList());
        when(repository.fetchNextPendingEventsForProcessing(10)).thenReturn(List.of(retryable, exhausted));
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker unavailable")));
        doReturn(CompletableFuture.completedFuture(null)).when(kafkaTemplate).send(any(ProducerRecord.class));

        service.pollOutbox();

        assertEquals(OutboxEvent.Status.PENDING, retryable.getStatus());
        assertEquals(1, retryable.getRetryCount());
        assertNotNull(retryable.getNextAttemptAt());
        assertEquals(OutboxEvent.Status.DEAD_LETTER, exhausted.getStatus());
        assertEquals(3, exhausted.getRetryCount());
        verify(kafkaTemplate).send(any(ProducerRecord.class));
    }

    @Test
    void resetStuckProcessingEvents_resetsBackToPending() {
        OutboxEvent stuck = event("k", "p", 0);
        stuck.setStatus(OutboxEvent.Status.PROCESSING);
        stuck.setProcessedAt(LocalDateTime.now().minusMinutes(10));
        stuck.setErrorMessage("err");

        when(repository.findStuckProcessingEvents(any())).thenReturn(List.of(stuck));
        when(repository.fetchNextPendingEventsForProcessing(10)).thenReturn(Collections.emptyList());

        service.pollOutbox();

        ArgumentCaptor<List<OutboxEvent>> captor = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAll(captor.capture());
        OutboxEvent reset = captor.getValue().get(0);
        assertEquals(OutboxEvent.Status.PENDING, reset.getStatus());
        assertNull(reset.getProcessedAt());
        assertNotNull(reset.getNextAttemptAt());
    }

    private OutboxEvent event(String key, String payload, int retryCount) {
        OutboxEvent event = new OutboxEvent();
        event.setId(UUID.randomUUID());
        event.setTopic("topic");
        event.setKey(key);
        event.setPayload(payload);
        event.setRetryCount(retryCount);
        event.setMaxRetries(3);
        event.setStatus(OutboxEvent.Status.PENDING);
        return event;
    }
}
