package com.example.cowmjucraft.domain.recruit.service.admin;

import com.example.cowmjucraft.domain.recruit.dto.admin.response.ApplicationAccessResponseDto;
import com.example.cowmjucraft.domain.recruit.exception.RecruitErrorType;
import com.example.cowmjucraft.domain.recruit.exception.RecruitException;
import com.example.cowmjucraft.global.config.jwt.JwtProperties;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Date;
import java.util.HexFormat;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import javax.crypto.Mac;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class ApplicationAccessService {

    private static final Duration ACCESS_DURATION = Duration.ofMinutes(10);
    private final String pin;
    private final SecretKey key;
    private final Clock clock;
    // shortcut: 단일 서버 기준이다. 재시작 시 횟수가 초기화되므로 다중 서버 전환 시 공유 저장소로 옮긴다.
    private final Bucket attempts = Bucket.builder()
            .addLimit(Bandwidth.builder().capacity(5).refillIntervally(5, Duration.ofMinutes(10)).build())
            .build();

    @Autowired
    public ApplicationAccessService(
            @Value("${ADMIN_APPLICATION_PIN:}") String pin,
            JwtProperties jwtProperties
    ) {
        this(pin, jwtProperties, Clock.systemUTC());
    }

    ApplicationAccessService(String pin, JwtProperties jwtProperties, Clock clock) {
        // Ignore whitespace accidentally added when pasting the deployment value.
        this.pin = pin == null ? "" : pin.strip();
        this.clock = clock;
        // PIN 변경 시 기존 열람 토큰도 무효화하며, 로그인 JWT와 서명 키를 분리한다.
        this.key = Keys.hmacShaKeyFor(mac(
                Decoders.BASE64URL.decode(jwtProperties.getSecret()),
                "application-access:" + this.pin
        ));
    }

    public ApplicationAccessResponseDto unlock(String candidate, String authorization) {
        requireConfigured();
        String session = fingerprint(authorization);
        // 공유 PIN이므로 IP·계정을 바꿔도 같은 한도를 적용하고, 병렬 시도도 원자적으로 제한한다.
        if (!attempts.tryConsume(1)) {
            throw new RecruitException(RecruitErrorType.APPLICATION_ACCESS_LIMITED);
        }
        if (candidate == null || !MessageDigest.isEqual(bytes(pin), bytes(candidate.strip()))) {
            throw new RecruitException(RecruitErrorType.APPLICATION_ACCESS_INVALID_PIN);
        }
        attempts.addTokens(1);
        var now = clock.instant();
        var expiresAt = now.plus(ACCESS_DURATION);
        String token = Jwts.builder()
                .claim("purpose", "application-access")
                .claim("session", session)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        return new ApplicationAccessResponseDto(token, expiresAt);
    }

    public void requireAccess(String authorization, String token) {
        requireConfigured();
        if (token == null || token.isBlank() || token.length() > 2048) {
            throw new RecruitException(RecruitErrorType.APPLICATION_ACCESS_REQUIRED);
        }
        try {
            var claims = Jwts.parser().verifyWith(key)
                    .clock(() -> Date.from(clock.instant()))
                    .require("purpose", "application-access")
                    .require("session", fingerprint(authorization))
                    .build().parseSignedClaims(token).getPayload();
            if (claims.getExpiration() == null || !claims.getExpiration().after(Date.from(clock.instant()))) {
                throw new RecruitException(RecruitErrorType.APPLICATION_ACCESS_REQUIRED);
            }
        } catch (JwtException | IllegalArgumentException exception) {
            throw new RecruitException(RecruitErrorType.APPLICATION_ACCESS_REQUIRED);
        }
    }

    private void requireConfigured() {
        if (pin.isEmpty()) {
            throw new RecruitException(RecruitErrorType.APPLICATION_ACCESS_NOT_CONFIGURED);
        }
    }

    private String fingerprint(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ") || authorization.length() <= 7) {
            throw new RecruitException(RecruitErrorType.APPLICATION_ACCESS_REQUIRED);
        }
        return HexFormat.of().formatHex(mac(key.getEncoded(), authorization));
    }

    private static byte[] mac(byte[] secret, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(bytes(value));
        } catch (java.security.GeneralSecurityException exception) {
            throw new RecruitException(RecruitErrorType.APPLICATION_ACCESS_NOT_CONFIGURED);
        }
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
