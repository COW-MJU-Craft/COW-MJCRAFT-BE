package com.example.cowmjucraft.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 주문 조회를 여러 번 틀려 잠겼을 때, 브라우저가 그 응답을 읽을 수 있는지 실제 필터 순서 그대로 검증한다.
 * 요청 제한 필터가 Security의 CORS 처리보다 앞에 있어, 헤더를 직접 붙이지 않으면 429가 브라우저에 전달되지 않는다.
 */
@SpringBootTest(properties = {
        "app.rate-limit.rules.order-lookup.capacity=2",
        "app.rate-limit.rules.order-lookup.window=PT3M"
})
@AutoConfigureMockMvc
class RateLimitCorsIntegrationTest {

    private static final String ORIGIN = "https://mju-craft.shop";
    private static final String BODY = """
            {"buyerName":"없는사람","orderNo":"20200101zzzzzz","phoneLast4":"0000"}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void lookup_한도초과_429에CORS헤더와RetryAfter포함_사전요청은통과() throws Exception {
        // given — 없는 주문을 2회 조회해 한도를 모두 쓴다
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/api/orders/lookup")
                            .header("Origin", ORIGIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(BODY))
                    .andExpect(status().isNotFound());
        }

        // when & then — 잠긴 응답을 브라우저가 읽을 수 있어야 한다
        mockMvc.perform(post("/api/orders/lookup")
                        .header("Origin", ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Access-Control-Allow-Origin", ORIGIN))
                .andExpect(header().string("Access-Control-Expose-Headers", Matchers.containsString("Retry-After")))
                .andExpect(header().string("Retry-After", "180"))
                .andExpect(jsonPath("$.httpStatusCode").value(429));

        // 잠긴 동안에도 사전 요청은 막히지 않는다
        mockMvc.perform(options("/api/orders/lookup")
                        .header("Origin", ORIGIN)
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", ORIGIN));
    }
}
