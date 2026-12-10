package com.pesabook.events;

import com.pesabook.ledger.Transfer;

import java.time.Instant;
import java.util.UUID;

/**
 * What other services hear about a transfer: one event each time it lands in
 * a state, so a notifier or a reconciliation job never has to poll this API.
 */
public record TransferEvent(UUID eventId,
                            String type,
                            UUID transferId,
                            String status,
                            UUID sourceAccount,
                            UUID targetAccount,
                            long amountMinor,
                            String currency,
                            UUID reverses,
                            String reviewedBy,
                            Instant occurredAt) {

    public static TransferEvent of(Transfer transfer) {
        String type = transfer.isReversal()
                ? "transfer.reversed"
                : "transfer." + transfer.getStatus().name().toLowerCase();
        return new TransferEvent(UUID.randomUUID(), type, transfer.getId(),
                transfer.getStatus().name(), transfer.getSourceAccount(), transfer.getTargetAccount(),
                transfer.getAmountMinor(), transfer.getCurrency(), transfer.getReverses(),
                transfer.getReviewedBy(), Instant.now());
    }
}
