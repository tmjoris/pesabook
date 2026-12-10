package com.pesabook.security

import com.nimbusds.jose.jwk.source.ImmutableSecret
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import org.springframework.web.server.ResponseStatusException
import spock.lang.Specification

import java.time.Instant

class TokenSpec extends Specification {

    def config = new SecurityConfig()
    def key = config.jwtKey('a-secret-that-is-at-least-32-bytes-long')
    def decoder = config.jwtDecoder(key)
    def issuer = new TokenIssuer(config.jwtEncoder(key))

    def "a token this service issued is accepted, with its subject and scopes"() {
        when:
        def jwt = decoder.decode(issuer.issue('reviewer-1', [Scopes.READ, Scopes.REVIEW]))

        then:
        jwt.subject == 'reviewer-1'
        jwt.getClaimAsString('scope') == 'payments:read payments:review'
    }

    def "a token signed with another secret is refused"() {
        given:
        def other = new SecurityConfig().jwtKey('some-other-secret-also-32-bytes-long!')
        def forged = new TokenIssuer(config.jwtEncoder(other)).issue('mallory', Scopes.ALL)

        when:
        decoder.decode(forged)

        then:
        thrown(JwtException)
    }

    def "a token meant for another audience or issuer is refused"() {
        given:
        def encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key))
        def claims = JwtClaimsSet.builder()
                .issuer(iss).audience([aud]).subject('someone')
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
                .claim('scope', Scopes.WRITE).build()
        def token = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).tokenValue

        when:
        decoder.decode(token)

        then:
        thrown(JwtException)

        where:
        iss                   | aud
        'someone-else'        | SecurityConfig.AUDIENCE
        SecurityConfig.ISSUER | 'another-api'
    }

    def "an expired token is refused"() {
        given:
        def encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key))
        def claims = JwtClaimsSet.builder()
                .issuer(SecurityConfig.ISSUER).audience([SecurityConfig.AUDIENCE]).subject('someone')
                .issuedAt(Instant.now().minusSeconds(3600)).expiresAt(Instant.now().minusSeconds(600))
                .claim('scope', Scopes.WRITE).build()
        def token = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).tokenValue

        when:
        decoder.decode(token)

        then:
        thrown(JwtException)
    }

    def "a secret too short for HS256 stops startup"() {
        when:
        config.jwtKey('short')

        then:
        thrown(IllegalStateException)
    }

    def "the sandbox token endpoint is a 404 unless switched on"() {
        given:
        def controller = new DemoTokenController(issuer, false)

        when:
        controller.issue(new DemoTokenController.TokenRequest('alice', [Scopes.READ] as Set))

        then:
        def e = thrown(ResponseStatusException)
        e.statusCode.value() == 404
    }
}
