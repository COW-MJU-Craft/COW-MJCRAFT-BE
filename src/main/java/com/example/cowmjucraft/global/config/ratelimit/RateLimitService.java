package com.example.cowmjucraft.global.config.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 규칙 + 클라이언트 키 단위로 토큰 버킷을 관리한다.
 *
 * <p>실패만 세는 규칙(로그인·조회처럼 추측을 막는 규칙)은 한도를 모두 쓰면 그 시점부터
 * window 동안 잠그고, 잠금이 끝나면 한도를 한꺼번에 되돌린다. 한도를 다 쓰기 전에는 시간이 지나며
 * 조금씩 회복되어, 가끔 틀리는 정상 사용자는 잠기지 않는다.
 *
 * <p>성공까지 모두 세는 규칙(코드 발송·견적처럼 호출량을 고르게 하는 규칙)은 잠그지 않고 조금씩 회복시킨다.
 * 클라이언트 키가 IP라, 같은 와이파이를 쓰는 정상 사용자들이 한 사람 때문에 통째로 막히면 안 되기 때문이다.
 *
 * <p>어느 쪽이든 안내하는 대기 시간(Retry-After)은 실제로 다시 요청할 수 있게 되는 시간이다.
 *
 * <p>단일 인스턴스 전제의 인메모리 구현이다. 스케일아웃 시에는 인스턴스별로
 * 카운터가 분리되므로 공유 저장소(Redis) 기반으로 교체해야 한다.
 */
@Slf4j
@Service
public class RateLimitService {

    private final RateLimitProperties properties;
    private final Clock clock;
    private final Map<String, Entry> buckets = new ConcurrentHashMap<>();

    @Autowired
    public RateLimitService(RateLimitProperties properties) {
        this(properties, Clock.systemUTC());
    }

    RateLimitService(RateLimitProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** 토큰을 소모하지 않고 남은 여유가 있는지만 확인한다. */
    public boolean hasCapacity(RateLimitRule rule, String clientKey) {
        RateLimitProperties.Limit limit = properties.limitFor(rule);
        if (limit == null) {
            return true;
        }
        Entry entry = entry(rule, clientKey, limit);
        synchronized (entry) {
            if (entry.isBlocked(clock.instant())) {
                return false;
            }
            if (entry.blockedUntil != null) {
                // 잠금이 끝났다 — 한도를 한꺼번에 되돌린다.
                entry.reset(newBucket(limit));
            }
            return entry.bucket.getAvailableTokens() > 0;
        }
    }

    /** 토큰 하나를 소모한다. 실패만 세는 규칙은 마지막 토큰을 쓰면 window 동안 잠근다. */
    public void consume(RateLimitRule rule, String clientKey) {
        RateLimitProperties.Limit limit = properties.limitFor(rule);
        if (limit == null) {
            return;
        }
        Entry entry = entry(rule, clientKey, limit);
        synchronized (entry) {
            Instant now = clock.instant();
            if (entry.isBlocked(now)) {
                return;
            }
            entry.bucket.tryConsume(1);
            if (rule.isCountOnlyFailures() && entry.bucket.getAvailableTokens() <= 0) {
                entry.blockedUntil = now.plus(limit.getWindow());
            }
        }
    }

    /** 제한에 걸렸을 때 클라이언트에게 안내할 재시도 대기 시간(초). 실제 남은 잠금 시간이다. */
    public long retryAfterSeconds(RateLimitRule rule, String clientKey) {
        RateLimitProperties.Limit limit = properties.limitFor(rule);
        if (limit == null) {
            return 60L;
        }
        Entry entry = buckets.get(rule.getKey() + '|' + clientKey);
        Instant blockedUntil = entry == null ? null : entry.blockedUntil;
        if (blockedUntil == null) {
            if (entry == null) {
                return Math.max(1L, limit.getWindow().toSeconds());
            }
            // 잠금 없이 조금씩 회복되는 규칙 — 다음 토큰이 돌아올 때까지의 시간
            long nanos = entry.bucket.estimateAbilityToConsume(1).getNanosToWaitForRefill();
            return Math.max(1L, (nanos + 999_999_999L) / 1_000_000_000L);
        }
        long remainingMillis = Duration.between(clock.instant(), blockedUntil).toMillis();
        return Math.max(1L, (remainingMillis + 999) / 1000);
    }

    private Entry entry(RateLimitRule rule, String clientKey, RateLimitProperties.Limit limit) {
        Entry entry = buckets.computeIfAbsent(
                rule.getKey() + '|' + clientKey,
                ignored -> new Entry(newBucket(limit))
        );
        entry.touch();
        return entry;
    }

    private Bucket newBucket(RateLimitProperties.Limit limit) {
        return Bucket.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(limit.getCapacity())
                        .refillGreedy(limit.getCapacity(), limit.getWindow())
                        .build())
                .build();
    }

    /**
     * 유휴 버킷을 정리한다. 클라이언트 키가 IP 단위라 방치하면 메모리가 계속 늘어난다.
     */
    @Scheduled(fixedDelayString = "${app.rate-limit.eviction-interval-ms:600000}")
    public void evictIdleBuckets() {
        Duration idleEviction = properties.getIdleEviction();
        Instant threshold = Instant.now().minus(idleEviction);

        int before = buckets.size();
        buckets.entrySet().removeIf(entry -> entry.getValue().lastAccessedAt().isBefore(threshold));
        int removed = before - buckets.size();

        if (removed > 0) {
            log.debug("요청 제한 버킷 정리: 제거={}, 잔여={}", removed, buckets.size());
        }
    }

    private static final class Entry {

        private Bucket bucket;
        private volatile Instant blockedUntil;
        private volatile Instant lastAccessedAt;

        private Entry(Bucket bucket) {
            this.bucket = bucket;
            this.lastAccessedAt = Instant.now();
        }

        private boolean isBlocked(Instant now) {
            return blockedUntil != null && now.isBefore(blockedUntil);
        }

        private void reset(Bucket freshBucket) {
            this.bucket = freshBucket;
            this.blockedUntil = null;
        }

        private Instant lastAccessedAt() {
            return lastAccessedAt;
        }

        private void touch() {
            this.lastAccessedAt = Instant.now();
        }
    }
}
