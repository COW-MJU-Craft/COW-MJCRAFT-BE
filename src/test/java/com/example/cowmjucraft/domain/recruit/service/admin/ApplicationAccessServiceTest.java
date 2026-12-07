package com.example.cowmjucraft.domain.recruit.service.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.cowmjucraft.domain.recruit.exception.RecruitErrorType;
import com.example.cowmjucraft.domain.recruit.exception.RecruitException;
import com.example.cowmjucraft.global.config.jwt.JwtProperties;
import com.example.cowmjucraft.global.config.jwt.JwtTokenProvider;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

class ApplicationAccessServiceTest {

    private static final String PIN = "073951";
    private static final String LOGIN = "Bearer current-admin-session";

    private JwtProperties properties() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(Base64.getUrlEncoder().withoutPadding()
                .encodeToString("application-access-service-test-secret".getBytes(StandardCharsets.UTF_8)));
        properties.setAccessExpirationSeconds(3600);
        properties.setRefreshExpirationSeconds(7200);
        return properties;
    }

    @Test
    void unlock_앞자리가0인정상비밀번호_현재로그인에10분열람허용() {
        // given
        Clock clock = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC);
        var service = new ApplicationAccessService(PIN, properties(), clock);
        // when
        var grant = service.unlock(PIN, LOGIN);
        // then
        assertThat(grant.expiresAt()).isEqualTo(clock.instant().plusSeconds(600));
        assertThatCode(() -> service.requireAccess(LOGIN, grant.token())).doesNotThrowAnyException();
        assertThat(new JwtTokenProvider(properties()).validateAccessToken(grant.token())).isFalse();
    }

    @Test
    void unlock_미설정이나공백뿐인서버설정_열람차단() {
        for (String configured : new String[]{null, "", " \t\r\n"}) {
            // given
            var service = new ApplicationAccessService(configured, properties());
            // when & then
            assertThatThrownBy(() -> service.unlock(PIN, LOGIN))
                    .isInstanceOfSatisfying(RecruitException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(RecruitErrorType.APPLICATION_ACCESS_NOT_CONFIGURED));
            assertThatThrownBy(() -> service.requireAccess(LOGIN, "any-token"))
                    .isInstanceOfSatisfying(RecruitException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(RecruitErrorType.APPLICATION_ACCESS_NOT_CONFIGURED));
        }
    }

    @Test
    void unlock_설정값과입력의앞뒤공백을제거하고기존비밀번호유지() {
        var service = new ApplicationAccessService(" " + PIN + "\r\n", properties());
        var grant = service.unlock("\t" + PIN + " ", LOGIN);
        assertThatCode(() -> service.requireAccess(LOGIN, grant.token())).doesNotThrowAnyException();
    }

    @Test
    void unlock_성공은실패한도를소모하지않고실패5회후에는차단() {
        // given
        var service = new ApplicationAccessService(PIN, properties());
        // when & then
        for (int index = 0; index < 10; index++) service.unlock(PIN, LOGIN);
        for (int index = 0; index < 5; index++) {
            assertThatThrownBy(() -> service.unlock("999999", LOGIN))
                    .isInstanceOfSatisfying(RecruitException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(RecruitErrorType.APPLICATION_ACCESS_INVALID_PIN));
        }
        assertThatThrownBy(() -> service.unlock(PIN, "Bearer another-login"))
                .isInstanceOfSatisfying(RecruitException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(RecruitErrorType.APPLICATION_ACCESS_LIMITED));
    }

    @Test
    void unlock_병렬비밀번호추측_5회만검증하고나머지차단() throws Exception {
        // given
        var service = new ApplicationAccessService(PIN, properties());
        var calls = new ArrayList<Callable<RecruitErrorType>>();
        for (int index = 0; index < 20; index++) calls.add(() -> {
            try {
                service.unlock("999999", LOGIN);
                return null;
            } catch (RecruitException error) {
                return (RecruitErrorType) error.getErrorCode();
            }
        });
        // when
        var errors = new ArrayList<RecruitErrorType>();
        try (var executor = Executors.newFixedThreadPool(20)) {
            for (var result : executor.invokeAll(calls)) errors.add(result.get());
        }
        // then
        assertThat(errors.stream().filter(error -> error == RecruitErrorType.APPLICATION_ACCESS_INVALID_PIN)).hasSize(5);
        assertThat(errors.stream().filter(error -> error == RecruitErrorType.APPLICATION_ACCESS_LIMITED)).hasSize(15);
    }

    @Test
    void requireAccess_다른로그인이나위조토큰_거부() {
        // given
        var service = new ApplicationAccessService(PIN, properties());
        String grant = service.unlock(PIN, LOGIN).token();
        // when & then
        assertThatThrownBy(() -> service.requireAccess("Bearer other-session", grant)).isInstanceOf(RecruitException.class);
        assertThatThrownBy(() -> service.requireAccess(LOGIN, grant.substring(0, grant.lastIndexOf('.') + 1) + "invalid"))
                .isInstanceOf(RecruitException.class);
        assertThatThrownBy(() -> service.requireAccess(LOGIN, new JwtTokenProvider(properties()).generateAdminAccessToken("admin")))
                .isInstanceOf(RecruitException.class);
        assertThatThrownBy(() -> service.requireAccess(LOGIN, null)).isInstanceOf(RecruitException.class);
        assertThatThrownBy(() -> service.unlock(PIN, null)).isInstanceOf(RecruitException.class);
    }

    @Test
    void requireAccess_10분경과_정확한만료시점부터거부() {
        // given
        var clock = new MutableClock();
        var service = new ApplicationAccessService(PIN, properties(), clock);
        String grant = service.unlock(PIN, LOGIN).token();
        // when
        clock.now = clock.now.plusSeconds(599);
        // then
        assertThatCode(() -> service.requireAccess(LOGIN, grant)).doesNotThrowAnyException();
        clock.now = clock.now.plusSeconds(1);
        assertThatThrownBy(() -> service.requireAccess(LOGIN, grant)).isInstanceOf(RecruitException.class);
    }

    @Test
    void requireAccess_비밀번호변경_이전열람토큰거부() {
        // given
        var service = new ApplicationAccessService(PIN, properties());
        String grant = service.unlock(PIN, LOGIN).token();
        var rotated = new ApplicationAccessService("379510", properties());
        // when & then
        assertThatThrownBy(() -> rotated.requireAccess(LOGIN, grant)).isInstanceOf(RecruitException.class);
    }

    private static class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-01T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
