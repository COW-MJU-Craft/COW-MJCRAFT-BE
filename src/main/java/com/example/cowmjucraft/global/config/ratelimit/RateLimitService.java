package com.example.cowmjucraft.global.config.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
 * <p>대상(주문번호·로그인 아이디)이 있는 규칙은 엄격한 한도를 "IP + 대상"별로 세고,
 * IP 전체에는 넉넉한 상한만 둔다. 같은 IP를 쓰는 다른 사람의 실수로 잠기지 않게 하기 위해서다.
 *
 * <p>어느 쪽이든 안내하는 대기 시간(Retry-After)은 실제로 다시 요청할 수 있게 되는 시간이다.
 *
 * <p>단일 인스턴스 전제의 인메모리 구현이다. 스케일아웃 시에는 인스턴스별로
 * 카운터가 분리되므로 공유 저장소(Redis) 기반으로 교체해야 한다.
 */
@Slf4j
@Service
public class RateLimitService {

    private static final int MAX_TARGET_LENGTH = 100;

    /** 같은 대상이 1·2·3번째(이후 계속) 잠길 때 window에 곱하는 배수. */
    private static final int[] LOCK_MULTIPLIERS = {1, 5, 20};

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

    /** 대상 없이 IP만으로 세는 규칙용. */
    public boolean hasCapacity(RateLimitRule rule, String clientKey) {
        return hasCapacity(rule, clientKey, null);
    }

    public void consume(RateLimitRule rule, String clientKey) {
        consume(rule, clientKey, null);
    }

    public long retryAfterSeconds(RateLimitRule rule, String clientKey) {
        return retryAfterSeconds(rule, clientKey, null);
    }

    /**
     * 토큰을 소모하지 않고 남은 여유가 있는지만 확인한다.
     *
     * @param target 시도 대상(주문번호·로그인 아이디 등). 대상별로 세지 않는 규칙이면 {@code null}
     */
    public boolean hasCapacity(RateLimitRule rule, String clientKey, String target) {
        RateLimitProperties.Limit limit = properties.limitFor(rule);
        if (limit == null) {
            return true;
        }
        for (Scope scope : scopes(rule, clientKey, target, limit)) {
            if (!hasCapacity(scope)) {
                return false;
            }
        }
        return true;
    }

    /** 토큰 하나를 소모한다. 실패만 세는 규칙은 마지막 토큰을 쓰면 window 동안 잠근다. */
    public void consume(RateLimitRule rule, String clientKey, String target) {
        RateLimitProperties.Limit limit = properties.limitFor(rule);
        if (limit == null) {
            return;
        }
        for (Scope scope : scopes(rule, clientKey, target, limit)) {
            consume(rule, scope);
        }
    }

    /** 제한에 걸렸을 때 클라이언트에게 안내할 재시도 대기 시간(초). 실제로 다시 요청할 수 있게 되는 시간이다. */
    public long retryAfterSeconds(RateLimitRule rule, String clientKey, String target) {
        RateLimitProperties.Limit limit = properties.limitFor(rule);
        if (limit == null) {
            return 60L;
        }
        long longest = 0L;
        for (Scope scope : scopes(rule, clientKey, target, limit)) {
            if (!hasCapacity(scope)) {
                longest = Math.max(longest, retryAfterSeconds(scope));
            }
        }
        return longest > 0L ? longest : Math.max(1L, limit.getWindow().toSeconds());
    }

    /**
     * 이 요청이 통과해야 하는 버킷들.
     *
     * <p>대상별로 세는 규칙은 "IP + 대상" 버킷(엄격)과 IP 전체 버킷(넉넉) 두 개를 본다.
     * 그 외 규칙은 IP 버킷 하나다.
     */
    private List<Scope> scopes(RateLimitRule rule, String clientKey, String target, RateLimitProperties.Limit limit) {
        String base = rule.getKey() + '|' + clientKey;
        if (!rule.hasTarget()) {
            return List.of(new Scope(base, limit.getCapacity(), limit.getWindow(), false));
        }
        List<Scope> scopes = new ArrayList<>(2);
        scopes.add(new Scope(targetKey(rule, clientKey, target), limit.getCapacity(), limit.getWindow(), true));
        if (limit.getIpCapacity() != null) {
            scopes.add(new Scope(base + "|ip", limit.getIpCapacity(), limit.getWindow(), false));
        }
        return scopes;
    }

    private String targetKey(RateLimitRule rule, String clientKey, String target) {
        return rule.getKey() + '|' + clientKey + "|t:" + normalizeTarget(target);
    }

    /** 대소문자·공백만 다른 값이 서로 다른 버킷으로 갈리지 않게 하고, 키 길이를 제한한다. */
    private String normalizeTarget(String target) {
        if (target == null) {
            return "";
        }
        String normalized = target.trim().toLowerCase(Locale.ROOT);
        return normalized.length() > MAX_TARGET_LENGTH ? normalized.substring(0, MAX_TARGET_LENGTH) : normalized;
    }

    private boolean hasCapacity(Scope scope) {
        Entry entry = entry(scope);
        synchronized (entry) {
            if (entry.isBlocked(clock.instant())) {
                return false;
            }
            if (entry.blockedUntil != null) {
                // 잠금이 끝났다 — 한도를 한꺼번에 되돌린다.
                entry.reset(newBucket(scope));
            }
            return entry.bucket.getAvailableTokens() > 0;
        }
    }

    private void consume(RateLimitRule rule, Scope scope) {
        Entry entry = entry(scope);
        synchronized (entry) {
            Instant now = clock.instant();
            if (entry.isBlocked(now)) {
                return;
            }
            entry.bucket.tryConsume(1);
            if (rule.isCountOnlyFailures() && entry.bucket.getAvailableTokens() <= 0) {
                entry.blockedUntil = now.plus(lockDuration(scope, entry.strikes));
                entry.lastLockEndsAt = entry.blockedUntil;
                entry.strikes++;
            }
        }
    }

    /**
     * 잠금 시간. 대상별 버킷은 같은 대상이 반복해서 잠길수록 길어진다 (휴대폰 잠금 화면과 같은 방식).
     * window가 3분이면 3분 → 15분 → 1시간. 끈질기게 찍어 맞히는 시도를 하루 수십 회로 줄인다.
     *
     * <p>IP 전체 버킷은 늘리지 않는다 — 같은 IP를 쓰는 정상 사용자들이 길게 막히면 안 된다.
     */
    private Duration lockDuration(Scope scope, int strikes) {
        if (!scope.escalates()) {
            return scope.window();
        }
        int step = Math.min(strikes, LOCK_MULTIPLIERS.length - 1);
        Duration escalated = scope.window().multipliedBy(LOCK_MULTIPLIERS[step]);
        Duration cap = properties.getMaxLock().compareTo(scope.window()) > 0 ? properties.getMaxLock() : scope.window();
        return escalated.compareTo(cap) > 0 ? cap : escalated;
    }

    /**
     * 성공했을 때 그 대상의 실패 기록과 잠금 이력을 지운다. 비밀번호를 맞히면 잠금 화면이 초기화되는 것과 같다.
     * 대상별로 세지 않는 규칙에서는 아무 일도 하지 않는다.
     */
    public void clearTarget(RateLimitRule rule, String clientKey, String target) {
        if (rule.hasTarget() && properties.limitFor(rule) != null) {
            buckets.remove(targetKey(rule, clientKey, target));
        }
    }

    private long retryAfterSeconds(Scope scope) {
        Entry entry = entry(scope);
        Instant blockedUntil = entry.blockedUntil;
        if (blockedUntil == null) {
            // 잠금 없이 조금씩 회복되는 규칙 — 다음 토큰이 돌아올 때까지의 시간
            long nanos = entry.bucket.estimateAbilityToConsume(1).getNanosToWaitForRefill();
            return Math.max(1L, (nanos + 999_999_999L) / 1_000_000_000L);
        }
        long remainingMillis = Duration.between(clock.instant(), blockedUntil).toMillis();
        return Math.max(1L, (remainingMillis + 999) / 1000);
    }

    private Entry entry(Scope scope) {
        Entry entry = buckets.computeIfAbsent(scope.key(), ignored -> new Entry(newBucket(scope)));
        entry.touch();
        return entry;
    }

    private Bucket newBucket(Scope scope) {
        return Bucket.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(scope.capacity())
                        .refillGreedy(scope.capacity(), scope.window())
                        .build())
                .build();
    }

    /** @param escalates 반복해서 잠길 때 잠금 시간을 늘릴지 여부 */
    private record Scope(String key, int capacity, Duration window, boolean escalates) {
    }

    /**
     * 유휴 버킷을 정리한다. 클라이언트 키가 IP 단위라 방치하면 메모리가 계속 늘어난다.
     * 잠겨 있는 버킷과 최근에 잠겼던 버킷은 남긴다 — 지우면 잠금이 풀리고 잠금 이력이 사라진다.
     */
    @Scheduled(fixedDelayString = "${app.rate-limit.eviction-interval-ms:600000}")
    public void evictIdleBuckets() {
        Duration idleEviction = properties.getIdleEviction();
        Instant threshold = Instant.now().minus(idleEviction);
        Instant now = clock.instant();
        Duration lockMemory = properties.getLockMemory();

        int before = buckets.size();
        buckets.entrySet().removeIf(entry -> entry.getValue().lastAccessedAt().isBefore(threshold)
                && !entry.getValue().remembersLock(now, lockMemory));
        int removed = before - buckets.size();

        if (removed > 0) {
            log.debug("요청 제한 버킷 정리: 제거={}, 잔여={}", removed, buckets.size());
        }
    }

    private static final class Entry {

        private Bucket bucket;
        private volatile Instant blockedUntil;
        /** 지금까지 잠긴 횟수. 성공하거나 기록이 지워지면 0으로 돌아간다. */
        private int strikes;
        /** 가장 최근 잠금이 끝나는(끝난) 시각. 잠금이 풀려도 지우지 않는다. */
        private volatile Instant lastLockEndsAt;
        private volatile Instant lastAccessedAt;

        private Entry(Bucket bucket) {
            this.bucket = bucket;
            this.lastAccessedAt = Instant.now();
        }

        private boolean isBlocked(Instant now) {
            return blockedUntil != null && now.isBefore(blockedUntil);
        }

        /** 잠겨 있거나, 잠금이 풀린 지 memory가 지나지 않았으면 true. */
        private boolean remembersLock(Instant now, Duration memory) {
            Instant until = lastLockEndsAt;
            return until != null && now.isBefore(until.plus(memory));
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
