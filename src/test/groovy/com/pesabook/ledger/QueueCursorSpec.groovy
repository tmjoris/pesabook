package com.pesabook.ledger

import spock.lang.Specification

import java.time.Instant

class QueueCursorSpec extends Specification {

    def "a cursor survives the round trip, down to the microsecond"() {
        given:
        def cursor = new QueueCursor(Instant.parse('2026-12-11T09:15:30.123456Z'), UUID.randomUUID())

        expect:
        QueueCursor.decode(cursor.encode()) == cursor
    }

    def "a cursor the API did not issue is a 400, not a 500"() {
        when:
        QueueCursor.decode(token)

        then:
        thrown(IllegalArgumentException)

        where:
        token << ['', 'not-base64!', Base64.urlEncoder.encodeToString('yesterday|nobody'.bytes)]
    }
}
