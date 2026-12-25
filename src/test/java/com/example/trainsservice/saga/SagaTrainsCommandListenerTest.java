package com.example.trainsservice.saga;

import com.example.trainsservice.model.Train;
import com.example.trainsservice.repository.TrainRepository;
import com.example.trainsservice.service.messaging.OutboxEventService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.kafka.support.Acknowledgment;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SagaTrainsCommandListenerTest {

    @Mock
    private TrainRepository trainRepository;

    @Mock
    private OutboxEventService outboxEventService;
    @Mock
    private ObjectMapper objectMapper;
    @Mock
    private SagaCommandInbox commandInbox;

    @Mock
    private Acknowledgment ack;

    private SagaTrainsCommandListener listener;

    @BeforeEach
    void setUp() throws Exception {
        MockitoAnnotations.openMocks(this);
        listener = new SagaTrainsCommandListener(
                trainRepository, outboxEventService, objectMapper, commandInbox);
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");
        when(commandInbox.claim(any(), eq("TRAINS")))
                .thenReturn(new SagaCommandInbox.Claim(false, false, null));
    }

    @Test
    void onCommand_execute_missingUserId_publishesFailedAndAcks() {
        SagaCommandEvent ev = new SagaCommandEvent();
        ev.setSagaId("saga-1");
        ev.setStatus("EXECUTE");
        ev.setData(null);

        listener.onCommand(ev, ack);

        verify(outboxEventService).saveEvent(any());
        verify(ack).acknowledge();
    }

    @Test
    void onCommand_execute_existingTrain_publishesSuccessAndAcks() {
        SagaCommandEvent ev = new SagaCommandEvent();
        ev.setSagaId("saga-2");
        ev.setStatus("EXECUTE");
        ev.setData(Map.of("userId", "user-1"));

        Train t = new Train();
        t.setId(42L);
        when(trainRepository.findByUserIdAndCategory("user-1", "PERSONAL_CABINET")).thenReturn(Optional.of(t));

        listener.onCommand(ev, ack);

        verify(trainRepository, never()).save(any());
        verify(outboxEventService).saveEvent(any());
        verify(ack).acknowledge();
    }

    @Test
    void onCommand_execute_createsTrain_whenMissing() {
        SagaCommandEvent ev = new SagaCommandEvent();
        ev.setSagaId("saga-3");
        ev.setStatus("EXECUTE");
        ev.setData(Map.of("userId", "user-2"));

        when(trainRepository.findByUserIdAndCategory("user-2", "PERSONAL_CABINET")).thenReturn(Optional.empty());
        when(trainRepository.save(any())).thenAnswer(inv -> {
            Train tt = inv.getArgument(0);
            tt.setId(100L);
            return tt;
        });

        listener.onCommand(ev, ack);

        verify(trainRepository).save(any());
        verify(outboxEventService).saveEvent(any());
        verify(ack).acknowledge();
    }

    @Test
    void onCommand_rollback_deletesTrainAndPublishes() {
        SagaCommandEvent ev = new SagaCommandEvent();
        ev.setSagaId("saga-4");
        ev.setStatus("ROLLBACK");
        ev.setData(Map.of("trainId", "55"));

        listener.onCommand(ev, ack);

        verify(trainRepository).deleteById(55L);
        verify(outboxEventService).saveEvent(any());
    }

    @Test
    void temporalCompensationDeletesOnlyTrainCreatedByExecuteCommand() throws Exception {
        SagaCommandEvent ev = new SagaCommandEvent();
        ev.setEventId("event-rollback");
        ev.setSagaId("saga-5");
        ev.setStep("TRAINS");
        ev.setStatus("ROLLBACK");
        ev.setCommandId("saga-5:TRAINS:ROLLBACK");
        ev.setOperation("COMPENSATE");
        ev.setEventVersion(1);
        ev.setData(Map.of());
        when(commandInbox.claim(ev, "TRAINS"))
                .thenReturn(new SagaCommandInbox.Claim(true, false, null));
        SagaResponseEvent executed = new SagaResponseEvent();
        executed.setData(Map.of("created", true, "trainId", 77L));
        when(commandInbox.findResponse("saga-5:TRAINS:EXECUTE")).thenReturn("{stored}");
        when(objectMapper.readValue("{stored}", SagaResponseEvent.class)).thenReturn(executed);

        listener.onCommand(ev, ack);

        verify(trainRepository).deleteById(77L);
        verify(commandInbox).complete(eq(ev.getCommandId()), any());
        verify(ack).acknowledge();
    }

    @Test
    void temporalCompensationKeepsPreexistingTrain() throws Exception {
        SagaCommandEvent ev = new SagaCommandEvent();
        ev.setEventId("event-rollback");
        ev.setSagaId("saga-6");
        ev.setStep("TRAINS");
        ev.setStatus("ROLLBACK");
        ev.setCommandId("saga-6:TRAINS:ROLLBACK");
        ev.setOperation("COMPENSATE");
        ev.setEventVersion(1);
        ev.setData(Map.of());
        when(commandInbox.claim(ev, "TRAINS"))
                .thenReturn(new SagaCommandInbox.Claim(true, false, null));
        SagaResponseEvent executed = new SagaResponseEvent();
        executed.setData(Map.of("created", false, "trainId", 88L));
        when(commandInbox.findResponse("saga-6:TRAINS:EXECUTE")).thenReturn("{stored}");
        when(objectMapper.readValue("{stored}", SagaResponseEvent.class)).thenReturn(executed);

        listener.onCommand(ev, ack);

        verify(trainRepository, never()).deleteById(anyLong());
        verify(outboxEventService).saveEvent(any());
        verify(ack).acknowledge();
    }
}
