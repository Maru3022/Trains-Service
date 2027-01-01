package com.example.trainsservice.service.messaging;

import com.example.trainsservice.model.OutboxEvent;
import com.example.trainsservice.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.mockito.Mockito.*;

class OutboxPollerServiceTest {

    @Mock
    private OutboxEventRepository repository;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private OutboxPollerService poller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        poller = new OutboxPollerService(repository, kafkaTemplate);
    }

    @Test
    void pollOutbox_noEvents_noPublish() {
        when(repository.findStuckProcessingEvents(any())).thenReturn(List.of());
        when(repository.fetchNextPendingEventsForProcessing(10)).thenReturn(List.of());
        poller.pollOutbox();
        verify(repository).fetchNextPendingEventsForProcessing(10);
        verifyNoMoreInteractions(kafkaTemplate);
    }

    @Test
    void pollOutbox_withEvent_publishesAndSaves() {
        OutboxEvent event = new OutboxEvent();
        event.setId(UUID.randomUUID());
        event.setTopic("topic");
        event.setKey("k");
        event.setPayload("p");
        event.setRetryCount(0);
        event.setMaxRetries(3);

        when(repository.findStuckProcessingEvents(any())).thenReturn(List.of());
        when(repository.fetchNextPendingEventsForProcessing(10)).thenReturn(List.of(event));
        when(repository.markProcessing(any(), any(LocalDateTime.class))).thenReturn(1);
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        poller.pollOutbox();

        verify(kafkaTemplate).send("topic", "k", "p");
        verify(repository, atLeastOnce()).save(any(OutboxEvent.class));
    }
}
