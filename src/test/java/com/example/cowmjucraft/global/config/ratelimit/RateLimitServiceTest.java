package com.example.cowmjucraft.global.config.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RateLimitServiceTest {

    private RateLimitProperties properties;
    private RateLimitService rateLimitService;
    private MutableClock clock;

    @BeforeEach
    void setUp() {
        properties = new RateLimitProperties();
        properties.setRules(Map.of(
                RateLimitRule.ADMIN_LOGIN.getKey(), limit(3, Duration.ofMinutes(10)),
                RateLimitRule.ORDER_QUOTE.getKey(), limit(3, Duration.ofMinutes(1))
        ));
        clock = new MutableClock(Instant.parse("2026-12-22T00:00:00Z"));
        rateLimitService = new RateLimitService(properties, clock);
    }

    @Test
    void hasCapacity_한도내소모_true반환() {
        // given
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");

        // when & then
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isTrue();
    }

    @Test
    void hasCapacity_한도소진_false반환() {
        // given
        for (int i = 0; i < 3; i++) {
            rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        }

        // when & then
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isFalse();
    }

    @Test
    void hasCapacity_클라이언트키가다르면_서로영향없음() {
        // given
        for (int i = 0; i < 3; i++) {
            rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        }

        // when & then
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isFalse();
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ADMIN_LOGIN, "2.2.2.2")).isTrue();
    }

    @Test
    void hasCapacity_설정없는규칙_제한하지않음() {
        // given — ORDER_LOOKUP은 rules에 없다
        for (int i = 0; i < 100; i++) {
            rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1");
        }

        // when & then
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ORDER_LOOKUP, "1.1.1.1")).isTrue();
    }

    @Test
    void hasCapacity_잠금중일부시간경과_여전히false() {
        // given — 한도 3회를 모두 써서 10분 잠금
        exhaust("1.1.1.1");

        // when — 예전 방식이면 토큰 하나가 회복될 시간(10분/3)이 지난다
        clock.advance(Duration.ofMinutes(5));

        // then — 잠금 시간이 끝나기 전에는 풀리지 않는다
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isFalse();
    }

    @Test
    void hasCapacity_잠금시간경과_한도전부복구() {
        // given
        exhaust("1.1.1.1");

        // when
        clock.advance(Duration.ofMinutes(10));

        // then — 한꺼번에 3회가 돌아와, 2회를 더 써도 여유가 남는다
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isTrue();
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isTrue();
    }

    @Test
    void retryAfterSeconds_잠금중_실제남은시간반환() {
        // given
        exhaust("1.1.1.1");
        assertThat(rateLimitService.retryAfterSeconds(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isEqualTo(600);

        // when
        clock.advance(Duration.ofSeconds(450).plusMillis(500));

        // then — 남은 149.5초를 올림한다
        assertThat(rateLimitService.retryAfterSeconds(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isEqualTo(150);
    }

    @Test
    void retryAfterSeconds_잠금중추가시도_잠금시간이늘어나지않음() {
        // given
        exhaust("1.1.1.1");
        clock.advance(Duration.ofMinutes(4));

        // when — 잠긴 동안의 시도는 잠금을 연장하지 않는다
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");

        // then
        assertThat(rateLimitService.retryAfterSeconds(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isEqualTo(360);
    }

    @Test
    void consume_전부세는규칙의한도소진_잠그지않고조금씩회복() {
        // given — ORDER_QUOTE는 성공까지 세는 규칙이다. 같은 IP의 정상 사용자들이 통째로 막히면 안 된다
        for (int i = 0; i < 3; i++) {
            rateLimitService.consume(RateLimitRule.ORDER_QUOTE, "1.1.1.1");
        }

        // when
        long retryAfter = rateLimitService.retryAfterSeconds(RateLimitRule.ORDER_QUOTE, "1.1.1.1");

        // then — window(60초) 전체가 아니라 토큰 하나가 돌아오는 시간(60초/3)만 기다리면 된다
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ORDER_QUOTE, "1.1.1.1")).isFalse();
        assertThat(retryAfter).isBetween(1L, 20L);
    }

    @Test
    void evictIdleBuckets_유휴시간이지나지않은버킷은유지() {
        // given
        properties.setIdleEviction(Duration.ofMinutes(30));
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");

        // when
        rateLimitService.evictIdleBuckets();

        // then — 카운터가 유지되어야 한다
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isFalse();
    }

    @Test
    void evictIdleBuckets_유휴버킷제거후_카운터초기화() {
        // given
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isFalse();

        // when — 유휴 기준을 0으로 두어 즉시 제거 대상이 되게 한다
        properties.setIdleEviction(Duration.ZERO);
        rateLimitService.evictIdleBuckets();

        // then
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isTrue();
    }

    private void exhaust(String clientKey) {
        for (int i = 0; i < 3; i++) {
            rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, clientKey);
        }
    }

    private RateLimitProperties.Limit limit(int capacity, Duration window) {
        RateLimitProperties.Limit limit = new RateLimitProperties.Limit();
        limit.setCapacity(capacity);
        limit.setWindow(window);
        return limit;
    }

    private static final class MutableClock extends Clock {

        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        private void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
