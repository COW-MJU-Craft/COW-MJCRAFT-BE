package com.example.cowmjucraft.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.global.config.AppProperties;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class OrderFindTokenServiceTest {

    private static final String EMAIL = "hong@example.com";
    private static final Instant NOW = Instant.parse("2026-12-22T01:00:00Z");

    private AppProperties props;
    private OrderFindTokenService service;

    @BeforeEach
    void setUp() {
        props = new AppProperties();
        props.setCustomerCodePepper("test-only-pepper");
        props.setOrderFindTokenTtlMinutes(10);
        service = new OrderFindTokenService(props);
    }

    @Test
    void verify_유효시간안의토큰_인증한이메일을돌려준다() {
        // given
        String token = service.issue(EMAIL, NOW);

        // when
        String email = service.verify(token, NOW.plusSeconds(599));

        // then
        assertThat(email).isEqualTo(EMAIL);
        assertThat(service.ttlSeconds()).isEqualTo(600);
    }

    @Test
    void verify_유효시간이지난토큰_INVALID_FIND_TOKEN() {
        // given
        String token = service.issue(EMAIL, NOW);

        // when & then — 정확히 만료 시각부터 막는다
        assertThatThrownBy(() -> service.verify(token, NOW.plusSeconds(600)))
                .isInstanceOf(OrderException.class)
                .extracting(e -> ((OrderException) e).getErrorCode())
                .isEqualTo(OrderErrorType.INVALID_FIND_TOKEN);
    }

    @Test
    void verify_이메일을바꿔치기한토큰_INVALID_FIND_TOKEN() {
        // given — 내용만 남의 이메일로 바꾸고 서명은 그대로 둔다
        String token = service.issue(EMAIL, NOW);
        String signature = token.substring(token.indexOf('.') + 1);
        String forgedPayload = (NOW.plusSeconds(600).getEpochSecond()) + ":victim@example.com";
        String forged = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(forgedPayload.getBytes(StandardCharsets.UTF_8)) + "." + signature;

        // when & then
        assertThatThrownBy(() -> service.verify(forged, NOW))
                .isInstanceOf(OrderException.class)
                .extracting(e -> ((OrderException) e).getErrorCode())
                .isEqualTo(OrderErrorType.INVALID_FIND_TOKEN);
    }

    @Test
    void verify_다른서버비밀값으로서명한토큰_INVALID_FIND_TOKEN() {
        // given
        AppProperties otherProps = new AppProperties();
        otherProps.setCustomerCodePepper("another-pepper");
        otherProps.setOrderFindTokenTtlMinutes(10);
        String token = new OrderFindTokenService(otherProps).issue(EMAIL, NOW);

        // when & then
        assertThatThrownBy(() -> service.verify(token, NOW))
                .isInstanceOf(OrderException.class)
                .extracting(e -> ((OrderException) e).getErrorCode())
                .isEqualTo(OrderErrorType.INVALID_FIND_TOKEN);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "no-dot", "a.b.c", "!!!.sig", "bm8tY29sb24.sig"})
    void verify_형식이깨진토큰_INVALID_FIND_TOKEN(String token) {
        // given & when & then
        assertThatThrownBy(() -> service.verify(token, NOW))
                .isInstanceOf(OrderException.class)
                .extracting(e -> ((OrderException) e).getErrorCode())
                .isEqualTo(OrderErrorType.INVALID_FIND_TOKEN);
    }

    @Test
    void issue_서버비밀값미설정_TOKEN_HASH_FAILED() {
        // given
        props.setCustomerCodePepper(" ");

        // when & then
        assertThatThrownBy(() -> service.issue(EMAIL, NOW))
                .isInstanceOf(OrderException.class)
                .extracting(e -> ((OrderException) e).getErrorCode())
                .isEqualTo(OrderErrorType.TOKEN_HASH_FAILED);
    }
}
