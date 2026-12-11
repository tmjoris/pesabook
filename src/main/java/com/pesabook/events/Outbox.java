package com.pesabook.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pesabook.api.ApiError;
import com.pesabook.api.dto.TransferResponse;
import com.pesabook.ledger.Transfer;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

// Serialised by hand rather than returned from a controller, so a native image
// would otherwise not know to keep their accessors.
@RegisterReflectionForBinding({TransferEvent.class, TransferResponse.class, ApiError.class})
@Component
public class Outbox {

    private final OutboxRepository events;
    private final ObjectMapper json;

    public Outbox(OutboxRepository events, ObjectMapper json) {
        this.events = events;
        this.json = json;
    }

    /**
     * Records that a transfer reached a state. MANDATORY, because an event
     * written outside the transfer's own transaction is exactly the gap the
     * outbox exists to close.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Transfer transfer) {
        TransferEvent event = TransferEvent.of(transfer);
        try {
            events.save(new OutboxEvent(event.eventId(), transfer.getId(), event.type(),
                    json.writeValueAsString(event)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise " + event.type(), e);
        }
    }
}
