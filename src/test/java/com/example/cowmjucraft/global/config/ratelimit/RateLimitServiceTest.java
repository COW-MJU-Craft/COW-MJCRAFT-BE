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
                RateLimitRule.ORDER_QUOTE.getKey(), limit(3, Duration.ofMinutes(1)),
                RateLimitRule.ORDER_LOOKUP.getKey(), limit(2, Duration.ofMinutes(3), 5)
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
        // given — CUSTOMER_ENROLL은 rules에 없다
        for (int i = 0; i < 100; i++) {
            rateLimitService.consume(RateLimitRule.CUSTOMER_ENROLL, "1.1.1.1");
        }

        // when & then
        assertThat(rateLimitService.hasCapacity(RateLimitRule.CUSTOMER_ENROLL, "1.1.1.1")).isTrue();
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
    void hasCapacity_같은IP다른대상_서로잠기지않음() {
        // given — 같은 와이파이(같은 IP)에서 한 사람이 자기 주문번호를 한도만큼 틀렸다
        rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa");
        rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa");

        // when & then — 그 주문번호만 잠기고, 같은 IP의 다른 주문번호 조회는 그대로 된다
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa")).isFalse();
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222bbbbbb")).isTrue();
        assertThat(rateLimitService.retryAfterSeconds(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa"))
                .isEqualTo(180);
    }

    @Test
    void hasCapacity_대소문자와공백만다른대상_같은대상으로취급() {
        // given
        rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222AAAAAA");
        rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", " 20261222aaaaaa ");

        // when & then — 표기만 바꿔 한도를 피할 수 없다
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa")).isFalse();
    }

    @Test
    void hasCapacity_대상을바꿔가며실패_IP전체상한에서잠금() {
        // given — 주문번호를 매번 바꿔 대상별 한도(2회)를 피하면서 5회 실패한다
        for (int i = 0; i < 5; i++) {
            rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaa" + i);
        }

        // when & then — IP 전체 상한(5회)에 걸려 처음 보는 주문번호도 막힌다. 다른 IP는 영향이 없다
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222zzzzzz")).isFalse();
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ORDER_LOOKUP, "2.2.2.2", "20261222zzzzzz")).isTrue();
    }

    @Test
    void consume_같은대상이반복해서잠김_잠금시간이3분_15분_1시간으로늘어남() {
        // given & when — 1번째 잠금
        failTwice("20261222aaaaaa");
        long first = rateLimitService.retryAfterSeconds(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa");

        // 2번째 잠금
        clock.advance(Duration.ofMinutes(3));
        failTwice("20261222aaaaaa");
        long second = rateLimitService.retryAfterSeconds(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa");

        // 3번째·4번째 잠금 — 상한(1시간)에서 멈춘다
        clock.advance(Duration.ofMinutes(15));
        failTwice("20261222aaaaaa");
        long third = rateLimitService.retryAfterSeconds(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa");
        clock.advance(Duration.ofHours(1));
        failTwice("20261222aaaaaa");
        long fourth = rateLimitService.retryAfterSeconds(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa");

        // then
        assertThat(first).isEqualTo(180);
        assertThat(second).isEqualTo(900);
        assertThat(third).isEqualTo(3600);
        assertThat(fourth).isEqualTo(3600);
    }

    @Test
    void consume_다른대상의잠금이력_서로영향없음() {
        // given — 한 주문번호가 두 번 잠겼다
        failTwice("20261222aaaaaa");
        clock.advance(Duration.ofMinutes(3));
        failTwice("20261222aaaaaa");

        // when — 같은 IP의 다른 주문번호가 처음 잠긴다
        failTwice("20261222bbbbbb");

        // then — 처음 잠긴 것이므로 3분이다
        assertThat(rateLimitService.retryAfterSeconds(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222bbbbbb"))
                .isEqualTo(180);
    }

    @Test
    void clearTarget_성공하면_실패기록과잠금이력초기화() {
        // given — 한 번 잠겼다 풀렸고, 다시 한 번 틀렸다
        failTwice("20261222aaaaaa");
        clock.advance(Duration.ofMinutes(3));
        rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa");

        // when — 이번에는 맞혔다
        rateLimitService.clearTarget(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa");

        // then — 한도가 전부 돌아오고, 다음에 잠겨도 처음처럼 3분이다
        rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa");
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa")).isTrue();
        rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa");
        assertThat(rateLimitService.retryAfterSeconds(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa"))
                .isEqualTo(180);
    }

    @Test
    void consume_IP전체상한의잠금_반복해도늘어나지않음() {
        // given — 대상을 바꿔 가며 IP 전체 상한(5회)에 두 번 걸린다
        for (int i = 0; i < 5; i++) {
            rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "first" + i);
        }
        clock.advance(Duration.ofMinutes(3));
        for (int i = 0; i < 5; i++) {
            rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "second" + i);
        }

        // when & then — 같은 IP의 정상 사용자들을 길게 막지 않도록 계속 3분이다
        assertThat(rateLimitService.retryAfterSeconds(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222zzzzzz"))
                .isEqualTo(180);
    }

    @Test
    void evictIdleBuckets_잠겼던버킷은_유휴기준이지나도유지() {
        // given — 한 번 잠긴 뒤 유휴 기준을 0으로 둔다
        failTwice("20261222aaaaaa");
        properties.setIdleEviction(Duration.ZERO);

        // when
        rateLimitService.evictIdleBuckets();

        // then — 잠금이 풀리지 않는다
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa")).isFalse();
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
    void evictIdleBuckets_잠기지않은유휴버킷제거후_카운터초기화() {
        // given — 한도(3회) 직전까지 2회 썼지만 잠기지는 않았다
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");

        // when — 유휴 기준을 0으로 두어 즉시 제거 대상이 되게 한다
        properties.setIdleEviction(Duration.ZERO);
        rateLimitService.evictIdleBuckets();

        // then — 카운터가 지워져, 2회를 더 써도 여유가 남는다
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        rateLimitService.consume(RateLimitRule.ADMIN_LOGIN, "1.1.1.1");
        assertThat(rateLimitService.hasCapacity(RateLimitRule.ADMIN_LOGIN, "1.1.1.1")).isTrue();
    }

    @Test
    void evictIdleBuckets_잠금이력기억시간이지난버킷_제거() {
        // given — 잠긴 뒤, 잠금이 끝나고 기억 시간(24시간)도 지났다
        failTwice("20261222aaaaaa");
        clock.advance(Duration.ofMinutes(3).plus(Duration.ofHours(24)));
        properties.setIdleEviction(Duration.ZERO);

        // when
        rateLimitService.evictIdleBuckets();

        // then — 이력이 지워져, 다시 잠겨도 처음처럼 3분이다
        failTwice("20261222aaaaaa");
        assertThat(rateLimitService.retryAfterSeconds(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", "20261222aaaaaa"))
                .isEqualTo(180);
    }

    private void failTwice(String orderNo) {
        // hasCapacity가 끝난 잠금을 풀어 준다 — 필터가 매 요청마다 먼저 부르는 순서 그대로다
        rateLimitService.hasCapacity(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", orderNo);
        rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", orderNo);
        rateLimitService.consume(RateLimitRule.ORDER_LOOKUP, "1.1.1.1", orderNo);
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

    private RateLimitProperties.Limit limit(int capacity, Duration window, int ipCapacity) {
        RateLimitProperties.Limit limit = limit(capacity, window);
        limit.setIpCapacity(ipCapacity);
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
