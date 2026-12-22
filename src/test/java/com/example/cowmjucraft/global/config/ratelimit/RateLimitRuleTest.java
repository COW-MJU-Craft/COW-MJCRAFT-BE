package com.example.cowmjucraft.global.config.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RateLimitRuleTest {

    @Test
    void matches_정확히같은경로_참() {
        // given & when & then
        assertThat(RateLimitRule.CUSTOMER_CREDENTIAL.matches("/api/customers/orders")).isTrue();
    }

    @Test
    void matches_하위경로_참() {
        // given — 주문 상세는 /api/customers/orders/{orderId} 형태의 하위 경로다
        // when & then
        assertThat(RateLimitRule.CUSTOMER_CREDENTIAL.matches("/api/customers/orders/42")).isTrue();
    }

    @Test
    void matches_접두사만같고세그먼트가다른경로_거짓() {
        // given — /api/orders/lookup 규칙이 /api/orders/lookup-id/availability를 삼키면 안 된다
        // when & then
        assertThat(RateLimitRule.ORDER_LOOKUP.matches("/api/orders/lookup-id/availability")).isFalse();
    }

    @Test
    void matches_무관한경로_거짓() {
        // given & when & then
        assertThat(RateLimitRule.CUSTOMER_CREDENTIAL.matches("/api/projects")).isFalse();
    }

    @Test
    void matches_주문번호찾기코드발송경로_발송규칙이확인규칙보다먼저매칭된다() {
        // given — 필터는 선언 순서대로 처음 매칭되는 규칙을 쓴다
        String path = "/api/orders/find/email-code";

        // when
        RateLimitRule first = java.util.Arrays.stream(RateLimitRule.values())
                .filter(rule -> rule.matches(path))
                .findFirst()
                .orElseThrow();

        // then — 발송은 성공까지 모두 세는 규칙이어야 한다
        assertThat(first).isEqualTo(RateLimitRule.ORDER_FIND_EMAIL_CODE);
        assertThat(first.isCountOnlyFailures()).isFalse();
    }

    @Test
    void matches_주문번호찾기확인과상세경로_실패만세는규칙에매칭된다() {
        // given & when & then
        assertThat(RateLimitRule.ORDER_FIND.matches("/api/orders/find/verify")).isTrue();
        assertThat(RateLimitRule.ORDER_FIND.matches("/api/orders/find/20261222a7k3q9")).isTrue();
        assertThat(RateLimitRule.ORDER_FIND.isCountOnlyFailures()).isTrue();
        assertThat(RateLimitRule.ORDER_LOOKUP.matches("/api/orders/find/verify")).isFalse();
    }
}
