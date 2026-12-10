package com.pesabook.events

import com.fasterxml.jackson.databind.ObjectMapper
import com.pesabook.api.PaymentService
import com.pesabook.api.dto.DecisionRequest
import com.pesabook.api.dto.TransferRequest
import com.pesabook.ledger.LedgerService
import com.pesabook.support.ContainerSpec
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.serialization.StringDeserializer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.testcontainers.kafka.KafkaContainer
import spock.util.concurrent.PollingConditions

import java.time.Duration

/**
 * Transfers, the outbox and a real Kafka broker together.
 */
@SpringBootTest
@TestPropertySource(properties = [
        'pesabook.outbox.relay.enabled=true',
        'pesabook.outbox.relay.interval-ms=200',
        'pesabook.risk.amount.review-minor=1000000',
        'pesabook.risk.new-recipient.review-minor=500000'
])
class OutboxIntegrationSpec extends ContainerSpec {

    static final KafkaContainer KAFKA = new KafkaContainer('apache/kafka:3.8.0')

    static {
        KAFKA.start()
    }

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add('spring.kafka.bootstrap-servers', KAFKA::getBootstrapServers)
    }

    @Autowired
    PaymentService payments

    @Autowired
    LedgerService ledger

    @Autowired
    OutboxRepository outbox

    @Autowired
    ObjectMapper json

    private KafkaConsumer<String, String> consumer() {
        def consumer = new KafkaConsumer<String, String>([
                (ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG): KAFKA.bootstrapServers,
                (ConsumerConfig.GROUP_ID_CONFIG)         : 'spec-' + UUID.randomUUID(),
                (ConsumerConfig.AUTO_OFFSET_RESET_CONFIG): 'earliest'
        ], new StringDeserializer(), new StringDeserializer())
        consumer.subscribe(['pesabook.transfers'])
        consumer
    }

    private List<Map> eventsFor(KafkaConsumer<String, String> consumer, UUID transferId, int wanted) {
        def found = []
        def deadline = System.currentTimeMillis() + 30_000
        while (found.size() < wanted && System.currentTimeMillis() < deadline) {
            consumer.poll(Duration.ofMillis(500)).each {
                if (it.key() == transferId.toString()) found << json.readValue(it.value(), Map)
            }
        }
        found
    }

    def "a posted transfer is published to Kafka, keyed by the transfer"() {
        given:
        def alice = ledger.openAccount('alice-' + UUID.randomUUID(), 'KES')
        def bob = ledger.openAccount('bob-' + UUID.randomUUID(), 'KES')
        ledger.fundFromExternal(alice.id, 100_000, 'KES')
        def consumer = consumer()

        when:
        def transfer = payments.transfer(new TransferRequest(alice.id, bob.id, 2_500, 'KES'))
        def events = eventsFor(consumer, transfer.id(), 1)

        then:
        events*.type == ['transfer.posted']
        events[0].amountMinor == 2_500
        events[0].sourceAccount == alice.id.toString()

        and: "the outbox row is marked as sent"
        new PollingConditions(timeout: 10).eventually {
            outbox.findByAggregateIdOrderByCreatedAt(transfer.id()).every { it.publishedAt != null }
        }

        cleanup:
        consumer?.close()
    }

    def "a held transfer that is then approved arrives as two events, in order"() {
        given:
        def alice = ledger.openAccount('alice-' + UUID.randomUUID(), 'KES')
        def bob = ledger.openAccount('bob-' + UUID.randomUUID(), 'KES')
        ledger.fundFromExternal(alice.id, 5_000_000, 'KES')
        def consumer = consumer()

        when:
        def held = payments.transfer(new TransferRequest(alice.id, bob.id, 1_000_000, 'KES'))
        payments.decide(held.id(), new DecisionRequest('APPROVE', 'called the sender'), 'reviewer-1')
        def events = eventsFor(consumer, held.id(), 2)

        then:
        events*.type == ['transfer.held_for_review', 'transfer.posted']
        events[1].reviewedBy == 'reviewer-1'

        cleanup:
        consumer?.close()
    }
}
