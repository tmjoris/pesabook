package com.pesabook.ratelimit

import com.pesabook.security.Scopes
import com.pesabook.security.TokenIssuer
import com.pesabook.support.ContainerSpec
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.test.context.TestPropertySource

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = ['pesabook.rate-limit.per-minute=5'])
class RateLimitIntegrationSpec extends ContainerSpec {

    @LocalServerPort
    int port

    @Autowired
    TestRestTemplate rest

    @Autowired
    TokenIssuer tokens

    private def get(String client) {
        def headers = new HttpHeaders()
        headers.setBearerAuth(tokens.issue(client, [Scopes.READ]))
        rest.exchange("http://localhost:${port}/v1/accounts/${UUID.randomUUID()}", HttpMethod.GET,
                new HttpEntity<>(headers), String)
    }

    def "the sixth request in a minute is refused with Retry-After, and only for that client"() {
        given:
        def noisy = 'noisy-' + UUID.randomUUID()
        def quiet = 'quiet-' + UUID.randomUUID()

        when:
        def responses = (1..6).collect { get(noisy) }
        def other = get(quiet)

        then: "the first five reach the API, which rejects the unknown account with 422"
        responses.take(5)*.statusCode*.value() == [422] * 5

        and:
        def limited = responses.last()
        limited.statusCode.value() == 429
        limited.headers.getFirst('Retry-After').toInteger() in 1..60
        limited.body.contains('rate_limited')

        and: "a different client has its own allowance"
        other.statusCode.value() == 422
        other.headers.getFirst('RateLimit-Remaining') == '4'
    }
}
