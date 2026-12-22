package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.global.config.AppProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * "주문번호 찾기"에서 이메일 인증을 통과한 사람에게 주는 임시 토큰.
 *
 * <p>인증한 이메일과 만료 시각에 서명만 한 값이라 DB에 저장하지 않는다.
 * 유효 시간이 짧고({@code app.order-find-token-ttl-minutes}) 그 이메일의 주문만 열 수 있다.
 * 서명 키는 인증 코드와 같은 서버 비밀값을 쓰되, 용도 구분용 접두어를 붙여
 * 코드 해시와 값이 겹치지 않게 한다.
 */
@Service
@RequiredArgsConstructor
public class OrderFindTokenService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String PURPOSE = "order-find:v1:";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final AppProperties appProperties;

    public String issue(String normalizedEmail, Instant now) {
        long expiresAt = now.plus(ttl()).getEpochSecond();
        String payload = expiresAt + ":" + normalizedEmail;
        return ENCODER.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + "." + sign(payload);
    }

    public long ttlSeconds() {
        return ttl().toSeconds();
    }

    /**
     * 토큰을 검증하고 인증된 이메일을 돌려준다.
     *
     * @throws OrderException 토큰이 없거나, 변조됐거나, 만료된 경우. 사유를 구분하지 않는다.
     */
    public String verify(String token, Instant now) {
        if (token == null || token.isBlank()) {
            throw invalid();
        }
        String[] parts = token.trim().split("\\.", -1);
        if (parts.length != 2) {
            throw invalid();
        }

        String payload;
        try {
            payload = new String(DECODER.decode(parts[0]), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
        if (!MessageDigest.isEqual(
                sign(payload).getBytes(StandardCharsets.UTF_8),
                parts[1].getBytes(StandardCharsets.UTF_8)
        )) {
            throw invalid();
        }

        int separator = payload.indexOf(':');
        if (separator <= 0) {
            throw invalid();
        }
        long expiresAt;
        try {
            expiresAt = Long.parseLong(payload.substring(0, separator));
        } catch (NumberFormatException exception) {
            throw invalid();
        }
        if (now.getEpochSecond() >= expiresAt) {
            throw invalid();
        }
        return payload.substring(separator + 1);
    }

    private Duration ttl() {
        return Duration.ofMinutes(appProperties.getOrderFindTokenTtlMinutes());
    }

    private String sign(String payload) {
        String secret = appProperties.getCustomerCodePepper();
        if (secret == null || secret.isBlank()) {
            throw new OrderException(OrderErrorType.TOKEN_HASH_FAILED, "app.customer-code-pepper 미설정");
        }
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return ENCODER.encodeToString(mac.doFinal((PURPOSE + payload).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new OrderException(OrderErrorType.TOKEN_HASH_FAILED);
        }
    }

    private OrderException invalid() {
        return new OrderException(OrderErrorType.INVALID_FIND_TOKEN);
    }
}
