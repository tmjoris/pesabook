package com.pesabook.security

import com.pesabook.support.ContainerSpec
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = ['pesabook.auth.demo-tokens=true'])
class SecurityIntegrationSpec extends ContainerSpec {

    @LocalServerPort
    int port

    @Autowired
    TestRestTemplate rest

    @Autowired
    TokenIssuer tokens

    private def call(HttpMethod method, String path, String token, String body = null) {
        def headers = new HttpHeaders()
        headers.contentType = MediaType.APPLICATION_JSON
        headers.set('Idempotency-Key', UUID.randomUUID().toString())
        if (token) headers.setBearerAuth(token)
        rest.exchange("http://localhost:${port}${path}", method, new HttpEntity<>(body, headers), String)
    }

    def "no token means 401 with the usual error shape"() {
        when:
        def response = call(HttpMethod.GET, "/v1/accounts/${UUID.randomUUID()}", null)

        then:
        response.statusCode.value() == 401
        response.headers.getFirst('WWW-Authenticate').startsWith('Bearer')
        response.body.contains('"error":"unauthenticated"')
    }

    def "a garbage token is 401, not 500"() {
        expect:
        call(HttpMethod.GET, "/v1/accounts/${UUID.randomUUID()}", 'not.a.jwt').statusCode.value() == 401
    }

    def "an unknown path with a good token is still a 404"() {
        expect:
        call(HttpMethod.GET, '/v1/nothing-here', tokens.issue('client', [Scopes.READ])).statusCode.value() == 404
    }

    def "health and the API docs need no token"() {
        expect:
        call(HttpMethod.GET, path, null).statusCode.value() == 200

        where:
        path << ['/actuator/health', '/v3/api-docs']
    }

    def "each endpoint needs its own scope"() {
        given:
        def token = tokens.issue('client', scopes)

        expect:
        call(method, path, token, body).statusCode.value() == status

        where:
        method          | path                                              | body                                     | scopes                          || status
        HttpMethod.POST | '/v1/accounts'                                    | '{"reference":"x-1","currency":"KES"}'   | [Scopes.READ]                   || 403
        HttpMethod.POST | '/v1/accounts'                                    | '{"reference":"x-2","currency":"KES"}'   | [Scopes.WRITE]                  || 201
        HttpMethod.GET  | "/v1/transfers?status=HELD_FOR_REVIEW"            | null                                     | [Scopes.READ, Scopes.WRITE]     || 403
        HttpMethod.GET  | "/v1/transfers?status=HELD_FOR_REVIEW"            | null                                     | [Scopes.REVIEW]                 || 200
        HttpMethod.POST | "/v1/transfers/${UUID.randomUUID()}/decision"     | '{"decision":"APPROVE"}'                 | [Scopes.WRITE]                  || 403
        HttpMethod.POST | "/v1/transfers/${UUID.randomUUID()}/reversals"    | ''                                       | [Scopes.WRITE]                  || 403
        HttpMethod.GET  | "/v1/accounts/${UUID.randomUUID()}"               | null                                     | [Scopes.WRITE]                  || 403
    }

    def "the sandbox endpoint hands out a token the API accepts"() {
        when:
        def issued = call(HttpMethod.POST, '/v1/demo/tokens', null,
                '{"subject":"alice","scopes":["payments:write"]}')
        def token = (issued.body =~ /"accessToken":"([^"]+)"/)[0][1]
        def opened = call(HttpMethod.POST, '/v1/accounts', token,
                '{"reference":"sandbox-' + UUID.randomUUID() + '","currency":"KES"}')

        then:
        issued.statusCode.value() == 201
        opened.statusCode.value() == 201
    }

    def "the sandbox endpoint refuses scopes that do not exist"() {
        expect:
        call(HttpMethod.POST, '/v1/demo/tokens', null,
                '{"subject":"alice","scopes":["admin"]}').statusCode.value() == 400
    }
}
