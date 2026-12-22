package com.example.cowmjucraft.global.config.ratelimit;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Getter
@Setter
@Validated
@Component
@ConfigurationProperties(prefix = "app.rate-limit")
public class RateLimitProperties {

    /** 요청 제한 전체 on/off. 장애 시 재배포 없이 끌 수 있도록 둔다. */
    private boolean enabled = true;

    /** 사용하지 않는 버킷을 정리하기까지의 유휴 시간. */
    private Duration idleEviction = Duration.ofMinutes(30);

    /** 같은 대상이 반복해서 잠겨 잠금 시간이 늘어날 때의 상한. */
    private Duration maxLock = Duration.ofHours(1);

    /**
     * 잠겼던 기록을 기억하는 시간. 이 시간 안에 같은 대상이 다시 잠기면 잠금 시간이 늘어난다.
     * 그 전에 성공하면 기록은 바로 지워진다.
     */
    private Duration lockMemory = Duration.ofHours(24);

    /** {@link RateLimitRule#getKey()} → 임계값 */
    private Map<String, Limit> rules = new LinkedHashMap<>();

    public Limit limitFor(RateLimitRule rule) {
        return rules.get(rule.getKey());
    }

    @Getter
    @Setter
    public static class Limit {

        @Min(value = 1, message = "capacity must be >= 1")
        private int capacity;

        @NotNull(message = "window must not be null")
        private Duration window;

        /**
         * 대상별로 세는 규칙({@link RateLimitRule#hasTarget()})에서 IP 전체에 거는 넉넉한 상한.
         * 대상을 바꿔 가며 찍는 시도를 막는다. 비우면 IP 전체 상한을 두지 않는다.
         */
        @Min(value = 1, message = "ipCapacity must be >= 1")
        private Integer ipCapacity;
    }
}
