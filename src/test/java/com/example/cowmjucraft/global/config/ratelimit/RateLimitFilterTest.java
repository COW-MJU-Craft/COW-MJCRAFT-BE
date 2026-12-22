package com.example.cowmjucraft.global.config.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cowmjucraft.global.config.CorsConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RateLimitFilterTest {

    private static final String CLIENT_IP = "203.0.113.7";

    private RateLimitProperties properties;
    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        properties = new RateLimitProperties();
        properties.setRules(Map.of(
                RateLimitRule.ADMIN_LOGIN.getKey(), limit(3, Duration.ofMinutes(10)),
                RateLimitRule.LOOKUP_ID_AVAILABILITY.getKey(), limit(3, Duration.ofMinutes(1)),
                RateLimitRule.CUSTOMER_CREDENTIAL.getKey(), limit(3, Duration.ofMinutes(1)),
                RateLimitRule.ORDER_LOOKUP.getKey(), limit(2, Duration.ofMinutes(3))
        ));
        filter = new RateLimitFilter(
                properties,
                new RateLimitService(properties),
                new ObjectMapper(),
                new CorsConfig().corsConfigurationSource()
        );
    }

    @Test
    void doFilter_로그인성공반복_제한되지않음() throws Exception {
        // given — 실패만 세는 규칙이므로 성공은 카운터를 쓰지 않는다
        FilterChain success = (req, res) -> ((MockHttpServletResponse) res).setStatus(200);

        // when
        for (int i = 0; i < 10; i++) {
            call("/api/admin/login", success);
        }

        // then
        assertThat(call("/api/admin/login", success).getStatus()).isEqualTo(200);
    }

    @Test
    void doFilter_로그인실패반복_한도초과시429() throws Exception {
        // given
        FilterChain unauthorized = (req, res) -> ((MockHttpServletResponse) res).setStatus(401);

        // when — capacity 3 소진
        for (int i = 0; i < 3; i++) {
            assertThat(call("/api/admin/login", unauthorized).getStatus()).isEqualTo(401);
        }

        // then
        MockHttpServletResponse blocked = call("/api/admin/login", unauthorized);
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isEqualTo("600");
        assertThat(blocked.getContentAsString()).contains("요청 횟수가 초과되었습니다.");
    }

    @Test
    void doFilter_입력형식오류는_카운트하지않음() throws Exception {
        // given — 400은 자격증명 추측이 아니다
        FilterChain badRequest = (req, res) -> ((MockHttpServletResponse) res).setStatus(400);

        // when
        for (int i = 0; i < 10; i++) {
            call("/api/admin/login", badRequest);
        }

        // then
        assertThat(call("/api/admin/login", badRequest).getStatus()).isEqualTo(400);
    }

    @Test
    void doFilter_중복확인은_성공응답도카운트() throws Exception {
        // given — 성공 응답 자체가 ID 존재 여부를 노출하므로 전부 센다
        FilterChain success = (req, res) -> ((MockHttpServletResponse) res).setStatus(200);

        // when
        for (int i = 0; i < 3; i++) {
            assertThat(call("/api/orders/lookup-id/availability", success).getStatus()).isEqualTo(200);
        }

        // then
        assertThat(call("/api/orders/lookup-id/availability", success).getStatus()).isEqualTo(429);
    }

    @Test
    void doFilter_주문상세_하위경로도_실패반복시429() throws Exception {
        // given — /api/customers/orders/{orderId} 는 CUSTOMER_CREDENTIAL 규칙의 하위 경로다
        FilterChain unauthorized = (req, res) -> ((MockHttpServletResponse) res).setStatus(401);

        // when — capacity 3 소진
        for (int i = 0; i < 3; i++) {
            assertThat(call("/api/customers/orders/42", unauthorized).getStatus()).isEqualTo(401);
        }

        // then — IP 단위 제한이 상세 조회에도 걸린다
        assertThat(call("/api/customers/orders/42", unauthorized).getStatus()).isEqualTo(429);
    }

    @Test
    void doFilter_제한대상아닌경로_통과() throws Exception {
        // given
        FilterChain unauthorized = (req, res) -> ((MockHttpServletResponse) res).setStatus(401);

        // when — 401을 반복해도 제한 대상이 아니면 통과한다
        for (int i = 0; i < 20; i++) {
            call("/api/projects", unauthorized);
        }

        // then
        assertThat(call("/api/projects", unauthorized).getStatus()).isEqualTo(401);
    }

    @Test
    void doFilter_비활성화되면_제한하지않음() throws Exception {
        // given
        properties.setEnabled(false);
        FilterChain unauthorized = (req, res) -> ((MockHttpServletResponse) res).setStatus(401);

        // when
        for (int i = 0; i < 10; i++) {
            call("/api/admin/login", unauthorized);
        }

        // then
        assertThat(call("/api/admin/login", unauthorized).getStatus()).isEqualTo(401);
    }

    @Test
    void doFilter_허용된출처의429_CORS헤더와RetryAfter노출() throws Exception {
        // given — 브라우저는 CORS 헤더가 없으면 429 응답을 읽지 못한다
        FilterChain unauthorized = (req, res) -> ((MockHttpServletResponse) res).setStatus(401);
        for (int i = 0; i < 3; i++) {
            call("/api/admin/login", unauthorized);
        }

        // when
        MockHttpServletResponse blocked = callFrom("POST", "/api/admin/login", "https://mju-craft.shop", unauthorized);

        // then
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Access-Control-Allow-Origin")).isEqualTo("https://mju-craft.shop");
        assertThat(blocked.getHeader("Access-Control-Expose-Headers")).contains("Retry-After");
        assertThat(blocked.getHeader("Retry-After")).isEqualTo("600");
    }

    @Test
    void doFilter_허용되지않은출처의요청_CORS헤더없이거절() throws Exception {
        // given
        FilterChain unauthorized = (req, res) -> ((MockHttpServletResponse) res).setStatus(401);
        for (int i = 0; i < 3; i++) {
            call("/api/admin/login", unauthorized);
        }

        // when
        MockHttpServletResponse blocked = callFrom("POST", "/api/admin/login", "https://evil.example", unauthorized);

        // then
        assertThat(blocked.getStatus()).isEqualTo(403);
        assertThat(blocked.getHeader("Access-Control-Allow-Origin")).isNull();
    }

    @Test
    void doFilter_잠금중사전요청_막지않고통과() throws Exception {
        // given — 사전 요청(preflight)이 막히면 본 요청의 429도 브라우저에 전달되지 않는다
        FilterChain unauthorized = (req, res) -> ((MockHttpServletResponse) res).setStatus(401);
        for (int i = 0; i < 3; i++) {
            call("/api/admin/login", unauthorized);
        }
        FilterChain preflightOk = (req, res) -> ((MockHttpServletResponse) res).setStatus(200);

        // when
        MockHttpServletRequest preflight = new MockHttpServletRequest("OPTIONS", "/api/admin/login");
        preflight.setRemoteAddr(CLIENT_IP);
        preflight.addHeader("Origin", "https://mju-craft.shop");
        preflight.addHeader("Access-Control-Request-Method", "POST");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(preflight, response, preflightOk);

        // then
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void doFilter_사전요청은_전부세는규칙에서도카운트하지않음() throws Exception {
        // given
        FilterChain ok = (req, res) -> ((MockHttpServletResponse) res).setStatus(200);

        // when — 사전 요청을 한도보다 많이 보낸다
        for (int i = 0; i < 5; i++) {
            MockHttpServletRequest preflight = new MockHttpServletRequest("OPTIONS", "/api/orders/lookup-id/availability");
            preflight.setRemoteAddr(CLIENT_IP);
            preflight.addHeader("Origin", "https://mju-craft.shop");
            preflight.addHeader("Access-Control-Request-Method", "GET");
            filter.doFilter(preflight, new MockHttpServletResponse(), ok);
        }

        // then — 본 요청은 여전히 통과한다
        assertThat(call("/api/orders/lookup-id/availability", ok).getStatus()).isEqualTo(200);
    }

    @Test
    void doFilter_같은주문번호만잠기고_같은IP의다른주문번호는통과() throws Exception {
        // given — 한 사람이 자기 주문번호를 한도(2회)만큼 틀렸다
        FilterChain notFound = (req, res) -> ((MockHttpServletResponse) res).setStatus(404);
        callJson("/api/orders/lookup", lookupBody("20261222aaaaaa"), notFound);
        callJson("/api/orders/lookup", lookupBody("20261222aaaaaa"), notFound);

        // when
        MockHttpServletResponse sameOrder = callJson("/api/orders/lookup", lookupBody("20261222aaaaaa"), notFound);
        MockHttpServletResponse otherOrder = callJson("/api/orders/lookup", lookupBody("20261222bbbbbb"), notFound);

        // then — 같은 IP지만 다른 주문번호 조회는 막히지 않는다
        assertThat(sameOrder.getStatus()).isEqualTo(429);
        assertThat(otherOrder.getStatus()).isEqualTo(404);
    }

    @Test
    void doFilter_대상을읽은뒤에도_컨트롤러가본문을그대로읽음() throws Exception {
        // given
        String body = lookupBody("20261222aaaaaa");
        String[] seen = new String[1];
        FilterChain readsBody = (req, res) -> {
            seen[0] = new String(req.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            ((MockHttpServletResponse) res).setStatus(200);
        };

        // when
        callJson("/api/orders/lookup", body, readsBody);

        // then
        assertThat(seen[0]).isEqualTo(body);
    }

    @Test
    void doFilter_깨진본문_대상없이세고통과시킴() throws Exception {
        // given — 형식이 깨진 본문은 컨트롤러가 처리한다. 필터가 먼저 터지면 안 된다
        FilterChain badRequest = (req, res) -> ((MockHttpServletResponse) res).setStatus(400);

        // when
        MockHttpServletResponse response = callJson("/api/orders/lookup", "{not json", badRequest);

        // then
        assertThat(response.getStatus()).isEqualTo(400);
    }

    @Test
    void doFilter_틀리다가맞히면_실패기록초기화() throws Exception {
        // given — 한도(2회) 직전까지 한 번 틀리고, 그다음에 맞힌다
        FilterChain notFound = (req, res) -> ((MockHttpServletResponse) res).setStatus(404);
        FilterChain ok = (req, res) -> ((MockHttpServletResponse) res).setStatus(200);
        callJson("/api/orders/lookup", lookupBody("20261222aaaaaa"), notFound);
        callJson("/api/orders/lookup", lookupBody("20261222aaaaaa"), ok);

        // when — 다시 한 번 틀린다
        callJson("/api/orders/lookup", lookupBody("20261222aaaaaa"), notFound);

        // then — 앞의 실패가 지워져 아직 잠기지 않는다
        assertThat(callJson("/api/orders/lookup", lookupBody("20261222aaaaaa"), ok).getStatus()).isEqualTo(200);
    }

    private String lookupBody(String orderNo) {
        return "{\"buyerName\":\"홍길동\",\"orderNo\":\"" + orderNo + "\",\"phoneLast4\":\"0000\"}";
    }

    private MockHttpServletResponse callJson(String path, String body, FilterChain chain) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr(CLIENT_IP);
        request.setContentType("application/json");
        request.setContent(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private MockHttpServletResponse callFrom(String method, String path, String origin, FilterChain chain)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(CLIENT_IP);
        request.setScheme("https");
        request.setServerName("api.mju-craft.shop");
        request.setServerPort(443);
        request.addHeader("Origin", origin);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private MockHttpServletResponse call(String path, FilterChain chain) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr(CLIENT_IP);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private RateLimitProperties.Limit limit(int capacity, Duration window) {
        RateLimitProperties.Limit limit = new RateLimitProperties.Limit();
        limit.setCapacity(capacity);
        limit.setWindow(window);
        return limit;
    }
}
