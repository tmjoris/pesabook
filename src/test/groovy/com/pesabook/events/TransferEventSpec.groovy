package com.pesabook.events

import com.pesabook.ledger.Transfer
import com.pesabook.ledger.TransferStatus
import com.pesabook.risk.RiskDecision
import spock.lang.Specification

class TransferEventSpec extends Specification {

    def "the event type says what happened to the transfer"() {
        given:
        def transfer = new Transfer(UUID.randomUUID(), UUID.randomUUID(), 2_500, 'KES',
                status, RiskDecision.ALLOW, reverses)

        expect:
        TransferEvent.of(transfer).type() == type

        where:
        status                          | reverses          || type
        TransferStatus.POSTED           | null              || 'transfer.posted'
        TransferStatus.HELD_FOR_REVIEW  | null              || 'transfer.held_for_review'
        TransferStatus.BLOCKED          | null              || 'transfer.blocked'
        TransferStatus.REFUSED          | null              || 'transfer.refused'
        TransferStatus.POSTED           | UUID.randomUUID() || 'transfer.reversed'
    }

    def "every event gets its own id, so a consumer can drop a repeat"() {
        given:
        def transfer = new Transfer(UUID.randomUUID(), UUID.randomUUID(), 2_500, 'KES',
                TransferStatus.POSTED, RiskDecision.ALLOW, null)

        expect:
        TransferEvent.of(transfer).eventId() != TransferEvent.of(transfer).eventId()
    }
}
