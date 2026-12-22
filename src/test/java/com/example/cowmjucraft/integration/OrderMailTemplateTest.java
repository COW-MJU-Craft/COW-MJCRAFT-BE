package com.example.cowmjucraft.integration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/**
 * 이슈 #230 — 메일이 토큰 링크 대신 주문번호와 조회 화면 주소를 안내하는지 실제 템플릿을 렌더링해 확인한다.
 */
@SpringBootTest
class OrderMailTemplateTest {

    private static final String ORDER_NO = "20261222a7k3q9";
    private static final String LOOKUP_URL = "https://mju-craft.shop/lookup#orderNo=" + ORDER_NO;

    @Autowired
    private TemplateEngine templateEngine;

    @Test
    void 주문접수메일_주문번호와조회화면주소가들어가고토큰링크는없다() {
        // given
        Context context = new Context();
        context.setVariable("buyerName", "홍길동");
        context.setVariable("orderNo", ORDER_NO);
        context.setVariable("viewUrl", LOOKUP_URL);
        context.setVariable("depositDeadline", "2026-12-23 23:59:59");

        // when
        String html = templateEngine.process("mail/order-email-template", context);

        // then
        assertThat(html).contains(ORDER_NO, "홍길동", "2026-12-23 23:59:59", "href=\"" + LOOKUP_URL + "\"");
        assertThat(html).doesNotContain("token=");
    }

    @Test
    void 주문상태메일_주문번호와조회화면주소가들어가고토큰링크는없다() {
        // given
        Context context = new Context();
        context.setVariable("buyerName", "홍길동");
        context.setVariable("orderNo", ORDER_NO);
        context.setVariable("statusCode", "결제확정");
        context.setVariable("statusLabel", "결제 완료");
        context.setVariable("reason", null);
        context.setVariable("eventTimeLabel", "결제 시각");
        context.setVariable("eventTime", "2026-12-22 10:00:00");
        context.setVariable("viewUrl", LOOKUP_URL);

        // when
        String html = templateEngine.process("mail/order-status-email-template", context);

        // then
        assertThat(html).contains(ORDER_NO, "결제 완료", "href=\"" + LOOKUP_URL + "\"");
        assertThat(html).doesNotContain("token=");
    }
}
