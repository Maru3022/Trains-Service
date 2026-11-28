package com.example.trainsservice.saga;

import com.example.trainsservice.model.OutboxEvent;
import com.example.trainsservice.model.Train;
import com.example.trainsservice.repository.TrainRepository;
import com.example.trainsservice.service.messaging.OutboxEventService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class SagaTrainsCommandListener {

    private static final String STEP = "TRAINS";
    private static final String PERSONAL_CABINET = "PERSONAL_CABINET";

    private final TrainRepository trainRepository;
    private final OutboxEventService outboxEventService;
    private final ObjectMapper objectMapper;
    private final SagaCommandInbox commandInbox;

    @KafkaListener(topics = "saga-trains-command", containerFactory = "sagaKafkaListenerContainerFactory",
            groupId = "trains-service-saga")
    @Transactional
    public void onCommand(SagaCommandEvent event, Acknowledgment acknowledgment) {
        log.info("Received saga-trains-command: sagaId={}, status={}", event.getSagaId(), event.getStatus());
        SagaCommandInbox.Claim claim = commandInbox.claim(event, STEP);
        if (claim.duplicate()) {
            publishStoredResponse(event.getSagaId(), claim.responsePayload());
            acknowledgeAfterCommit(acknowledgment);
            return;
        }

        if ("ROLLBACK".equals(event.getStatus())) {
            handleRollback(event, claim.temporal());
            acknowledgeAfterCommit(acknowledgment);
            return;
        }

        if (!"EXECUTE".equals(event.getStatus())) {
            return;
        }

        Map<String, Object> data = event.getData();
        String userId = data != null ? String.valueOf(data.get("userId")) : null;
        if (userId == null || "null".equals(userId)) {
            publishResponse(event, "FAILED", Map.of("reason", "userId missing in payload"));
            acknowledgeAfterCommit(acknowledgment);
            return;
        }

        Optional<Train> existing = trainRepository.findByUserIdAndCategory(userId, PERSONAL_CABINET);
        boolean created = existing.isEmpty();
        Train cabinet = existing.orElseGet(() -> {
            Train t = new Train();
            t.setUserId(userId);
            t.setName("Personal cabinet");
            t.setCategory(PERSONAL_CABINET);
            t.setDurationMinutes(0);
            return trainRepository.save(t);
        });

        Map<String, Object> responseData = new HashMap<>();
        responseData.put("trainId", cabinet.getId());
        responseData.put("created", created);
        publishResponse(event, "SUCCESS", responseData);
        acknowledgeAfterCommit(acknowledgment);
    }

    private void handleRollback(SagaCommandEvent event, boolean temporal) {
        Map<String, Object> data = event.getData();
        Object trainIdRaw = data != null ? data.get("trainId") : null;
        if (temporal) {
            String executedResponse = commandInbox.findResponse(
                    event.getSagaId() + ":" + STEP + ":EXECUTE");
            if (executedResponse != null) {
                try {
                    SagaResponseEvent response = objectMapper.readValue(executedResponse, SagaResponseEvent.class);
                    Map<String, Object> result = response.getData();
                    Object created = result == null ? null : result.get("created");
                    trainIdRaw = result == null || !Boolean.TRUE.equals(created)
                            ? null : result.get("trainId");
                } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                    throw new IllegalStateException("Stored TRAINING outcome is invalid", e);
                }
            } else {
                trainIdRaw = null;
            }
        }
        if (trainIdRaw != null) {
            Long trainId = Long.valueOf(trainIdRaw.toString());
            trainRepository.deleteById(trainId);
            log.info("Personal cabinet {} deleted as compensation for saga {}", trainId, event.getSagaId());
        }
        publishResponse(event, "ROLLBACK_DONE", null);
    }

    private void publishResponse(SagaCommandEvent command, String status, Map<String, Object> data) {
        try {
            SagaResponseEvent response = new SagaResponseEvent();
            response.setEventId(UUID.randomUUID().toString());
            response.setSagaId(command.getSagaId());
            response.setStep(STEP);
            response.setStatus(status);
            response.setData(data);
            response.setCommandId(command.getCommandId());
            response.setOperation(command.getOperation());
            response.setEventVersion(command.getEventVersion());
            response.setErrorCode("FAILED".equals(status) ? "COMMAND_REJECTED" : null);

            String payload = objectMapper.writeValueAsString(response);
            persistResponse(command.getSagaId(), payload);
            if (command.getCommandId() != null) {
                commandInbox.complete(command.getCommandId(), payload);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to persist saga-trains-response", e);
        }
    }

    private void publishStoredResponse(String sagaId, String payload) {
        persistResponse(sagaId, payload);
    }

    private void persistResponse(String sagaId, String payload) {
        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setAggregateType("saga-response");
        outboxEvent.setAggregateId(sagaId);
        outboxEvent.setEventType("SAGA_RESPONSE");
        outboxEvent.setTopic("saga-trains-response");
        outboxEvent.setKey(sagaId);
        outboxEvent.setPayload(payload);
        outboxEventService.saveEvent(outboxEvent);
    }

    private void acknowledgeAfterCommit(Acknowledgment acknowledgment) {
        if (acknowledgment == null) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            acknowledgment.acknowledge();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                acknowledgment.acknowledge();
            }
        });
    }
}