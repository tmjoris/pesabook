package com.pesabook.ratelimit

import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.core.StringRedisTemplate
import spock.lang.Specification

class RateLimiterSpec extends Specification {

    def redis = Mock(StringRedisTemplate)
    def limiter = new RateLimiter(redis, 3)

    def "requests up to the limit are allowed and counted down"() {
        given:
        redis.execute(_, ['pesabook:rate:sub:alice'], '60') >> [count, 42L]

        when:
        def decision = limiter.check('sub:alice')

        then:
        decision.allowed() == allowed
        decision.remaining() == remaining
        decision.retryAfterSeconds() == 42

        where:
        count || allowed | remaining
        1L    || true    | 2
        3L    || true    | 0
        4L    || false   | 0
    }

    def "if Redis is down the request is let through"() {
        given:
        redis.execute(*_) >> { throw new RedisConnectionFailureException('down') }

        expect:
        limiter.check('sub:alice').allowed()
    }
}
