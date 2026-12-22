package com.example.cowmjucraft.global.config.ratelimit;

import com.example.cowmjucraft.global.response.ApiResult;
import com.example.cowmjucraft.global.response.type.CommonErrorType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.CorsProcessor;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 인증·조회 엔드포인트의 요청 횟수를 제한한다.
 *
 * <p>대부분의 규칙은 <b>실패한 요청만</b> 센다. 공유 IP(캠퍼스 와이파이, 캐리어 NAT)
 * 환경에서 정상 사용자가 서로의 한도를 잠식하지 않게 하기 위해서다.
 * 정상 사용자는 비밀번호를 맞히므로 카운터를 거의 소모하지 않는다.
 *
 * <p>같은 이유로, 대상이 있는 규칙(주문 조회·관리자 로그인 등)은 엄격한 한도를 "IP + 대상"별로 센다.
 * 한 사람이 자기 주문번호를 여러 번 틀려도 같은 IP의 다른 사람은 잠기지 않는다.
 */
@Slf4j
@RequiredArgsConstructor
public class RateLimitFilter extends OncePerRequestFilter {

    private static final int MAX_BODY_BYTES = 16 * 1024;

    private final RateLimitProperties properties;
    private final RateLimitService rateLimitService;
    private final ObjectMapper objectMapper;
    private final CorsConfigurationSource corsConfigurationSource;
    private final CorsProcessor corsProcessor = new DefaultCorsProcessor();

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (!properties.isEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        // 브라우저의 사전 요청(preflight)은 실제 시도가 아니다. 여기서 막으면 본 요청의 429도 전달되지 않는다.
        if (CorsUtils.isPreFlightRequest(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        RateLimitRule rule = resolveRule(request);
        if (rule == null) {
            filterChain.doFilter(request, response);
            return;
        }

        // getRemoteAddr()는 server.forward-headers-strategy 설정에 의해
        // X-Forwarded-For의 실제 클라이언트 IP로 해석된다.
        String clientKey = request.getRemoteAddr();

        // 대상별로 세는 규칙은 본문에서 대상(주문번호·아이디)을 꺼낸다. 본문을 한 번 읽으므로
        // 컨트롤러가 다시 읽을 수 있게 래퍼로 바꿔 넘긴다.
        HttpServletRequest forwarded = request;
        String target = null;
        if (rule.hasTarget()) {
            CachedBodyRequest cached = cacheBody(request);
            if (cached != null) {
                forwarded = cached;
                target = extractTarget(cached.body(), rule.getTargetField());
            }
        }

        if (!rateLimitService.hasCapacity(rule, clientKey, target)) {
            log.warn("요청 제한 초과: rule={}, path={}", rule.getKey(), request.getRequestURI());
            writeTooManyRequests(request, response, rule, clientKey, target);
            return;
        }

        filterChain.doFilter(forwarded, response);

        int status = response.getStatus();
        if (shouldConsume(rule, status)) {
            rateLimitService.consume(rule, clientKey, target);
        } else if (rule.isCountOnlyFailures() && status >= 200 && status < 300) {
            // 맞혔다 — 그 대상의 실패 기록과 잠금 이력을 지운다.
            rateLimitService.clearTarget(rule, clientKey, target);
        }
    }

    /**
     * 본문이 작은 JSON일 때만 미리 읽는다. 길이를 모르거나 큰 본문은 건드리지 않는다 —
     * 그 경우 대상 없이(빈 대상으로) 세므로 제한이 느슨해지지는 않는다.
     */
    private CachedBodyRequest cacheBody(HttpServletRequest request) throws IOException {
        int length = request.getContentLength();
        String contentType = request.getContentType();
        if (length <= 0 || length > MAX_BODY_BYTES
                || contentType == null || !contentType.toLowerCase(Locale.ROOT).contains("json")) {
            return null;
        }
        return new CachedBodyRequest(request, request.getInputStream().readNBytes(length));
    }

    private String extractTarget(byte[] body, String field) {
        try {
            JsonNode value = objectMapper.readTree(body).get(field);
            return value != null && value.isValueNode() ? value.asText() : null;
        } catch (IOException | RuntimeException e) {
            // 깨진 본문은 컨트롤러가 400/422로 처리한다. 여기서는 대상을 모르는 것으로 둔다.
            return null;
        }
    }

    private RateLimitRule resolveRule(HttpServletRequest request) {
        String path = request.getRequestURI();
        return Arrays.stream(RateLimitRule.values())
                .filter(rule -> rule.matches(path))
                .findFirst()
                .orElse(null);
    }

    /**
     * 실패만 세는 규칙에서는 인증 실패(401)와 대상 없음(404)만 카운트한다.
     * 400·422 같은 입력 형식 오류는 자격증명 추측이 아니므로 세지 않는다.
     */
    private boolean shouldConsume(RateLimitRule rule, int status) {
        if (!rule.isCountOnlyFailures()) {
            return true;
        }
        return status == 401 || status == 404;
    }

    private void writeTooManyRequests(
            HttpServletRequest request,
            HttpServletResponse response,
            RateLimitRule rule,
            String clientKey,
            String target
    ) throws IOException {
        // 이 필터는 Security의 CORS 처리보다 앞에서 응답을 끝내므로 CORS 헤더를 직접 붙인다.
        // 없으면 브라우저가 429와 Retry-After를 읽지 못한다. 허용되지 않은 출처면 403으로 끝난다.
        if (!corsProcessor.processRequest(corsConfigurationSource.getCorsConfiguration(request), request, response)) {
            return;
        }
        response.setStatus(CommonErrorType.TOO_MANY_REQUESTS.getHttpStatusCode());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(rateLimitService.retryAfterSeconds(rule, clientKey, target)));
        objectMapper.writeValue(
                response.getWriter(),
                ApiResult.error(CommonErrorType.TOO_MANY_REQUESTS)
        );
    }
}
