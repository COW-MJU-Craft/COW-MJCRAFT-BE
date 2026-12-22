package com.example.cowmjucraft.global.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private String publicBaseUrl;
    private String orderViewPath;
    private long orderViewTokenTtlMinutes;

    /** 메일의 "주문 조회" 버튼이 여는 프런트엔드 조회 화면 경로. */
    private String orderLookupPath = "/lookup";

    /** "주문번호 찾기"에서 이메일 인증 후 주는 임시 토큰의 유효 시간(분). */
    private long orderFindTokenTtlMinutes = 10;

    /**
     * 메일 링크에 조회 토큰을 싣는 방식.
     *
     * <p>{@code QUERY}는 {@code ?token=...}으로, 액세스 로그·프록시 로그·Referer 헤더에 토큰이 남는다.
     * {@code FRAGMENT}는 {@code #token=...}으로, fragment는 서버로 전송되지 않아 로그에 남지 않는다.
     *
     * <p>기본값은 기존 동작인 {@code QUERY}다. 프런트엔드가 {@code location.hash}에서 토큰을 읽도록
     * 대응을 마치면 {@code FRAGMENT}로 전환한다.
     */
    private OrderViewTokenDelivery orderViewTokenDelivery = OrderViewTokenDelivery.QUERY;

    /**
     * 이메일 인증 코드 해싱에 쓰는 서버 비밀값(pepper).
     * DB가 통째로 유출돼도 코드 해시만으로는 원본 6자리를 되돌리지 못하게 한다.
     * 절대 커밋하지 않는다 — 환경변수로만 주입한다.
     */
    private String customerCodePepper;

    /** 인증 코드 유효 시간(분). */
    private long customerCodeTtlMinutes = 10;

    /** 같은 이메일로 코드를 다시 받기까지의 최소 간격(초). */
    private long customerCodeResendIntervalSeconds = 60;

    /** 같은 이메일의 24시간 발급 상한. */
    private int customerCodeDailyLimit = 10;

    public enum OrderViewTokenDelivery {
        QUERY,
        FRAGMENT
    }
}
