package com.example.cowmjucraft.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

import com.example.cowmjucraft.domain.customer.service.CustomerCodeMailSender;
import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.service.EmailService;
import com.example.cowmjucraft.domain.order.service.MailOutboxMessage;
import com.example.cowmjucraft.domain.order.service.OrderAutoCancelService;
import com.example.cowmjucraft.domain.order.service.OrderMailContent;
import com.example.cowmjucraft.global.config.AppProperties;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.thymeleaf.TemplateEngine;

/**
 * 실제 템플릿을 렌더링해 고객이 받는 제목과 본문을 확인한다. SMTP 전송만 막는다.
 */
@SpringBootTest
class OrderMailTemplateTest {

    private static final String ORDER_NO = "20261222a7k3q9";
    // 이슈 #230 — 메일은 토큰 링크 대신 조회 화면 주소를 안내한다.
    private static final String LOOKUP_URL = "https://mju-craft.shop/lookup#orderNo=" + ORDER_NO;
    private static final String ACCOUNT = "국민은행 123456-78-901234";

    private static final String TRACKING = "CJ대한통운 1234-5678";

    @Autowired
    private TemplateEngine templateEngine;

    @Autowired
    private AppProperties appProperties;

    // 빈으로 바꿔치기하면 별도 컨텍스트가 떠서 공유 H2를 건드리므로 직접 조립한다.
    private final JavaMailSender mailSender = mock(JavaMailSender.class);
    private EmailService emailService;
    private CustomerCodeMailSender customerCodeMailSender;
    private MimeMessage sent;

    @BeforeEach
    void setUp() {
        sent = new MimeMessage(Session.getInstance(new Properties()));
        given(mailSender.createMimeMessage()).willReturn(sent);
        emailService = new EmailService(mailSender, templateEngine);
        customerCodeMailSender = new CustomerCodeMailSender(mailSender, templateEngine, appProperties);
        for (Object sender : List.of(emailService, customerCodeMailSender)) {
            ReflectionTestUtils.setField(sender, "from", "test@test.com");
            ReflectionTestUtils.setField(sender, "fromName", "명지공방");
        }
    }

    @Test
    void 주문접수메일_입금대기_입금정보와주문내역을안내한다() throws Exception {
        // when
        emailService.sendOrderMail(
                message(MailOutboxEventType.ORDER_VIEW_LINK, null), content(OrderStatus.PENDING_DEPOSIT, ACCOUNT));

        // then
        then(mailSender).should().send(sent);
        assertThat(sent.getSubject()).isEqualTo("[명지공방] 주문이 접수되었습니다. 12월 23일(수)까지 입금해 주세요");
        assertThat(html(sent)).contains(
                "홍길동 님의 주문이 접수되었습니다.", ORDER_NO, "href=\"" + LOOKUP_URL + "\"",
                "입금 계좌", ACCOUNT, "김입금", "27,000원", "2026년 12월 23일(수) 23:59까지",
                "후드티", "색상: 네이비", "수량: 2개", "배송비 3,000원 포함");
        assertThat(html(sent)).doesNotContain("token=", "사유");
        assertThat(text(sent)).contains(
                "홍길동 님의 주문이 접수되었습니다.", "주문번호: " + ORDER_NO, "주문 조회: " + LOOKUP_URL,
                "- 후드티 (색상: 네이비), 수량: 2개", "입금 금액: 27,000원 (배송비 3,000원 포함)",
                "입금 계좌: " + ACCOUNT, "입금자명: 김입금", "입금 기한: 2026년 12월 23일(수) 23:59까지",
                "입금이 확인되면 메일로 다시 알려드리겠습니다.");
        assertThat(text(sent)).doesNotContain("<", "token=", "사유");
    }

    @Test
    void 주문접수메일_계좌안내미등록_계좌줄만뺀다() throws Exception {
        // when
        emailService.sendOrderMail(
                message(MailOutboxEventType.ORDER_VIEW_LINK, null), content(OrderStatus.PENDING_DEPOSIT, null));

        // then
        assertThat(html(sent)).contains("입금 금액").doesNotContain("입금 계좌");
        assertThat(text(sent)).contains("입금 금액").doesNotContain("입금 계좌", "null");
    }

    @ParameterizedTest
    @CsvSource({"PAID", "CANCELED"})
    void 주문접수메일_입금대기아님_입금을요청하지않는다(OrderStatus status) throws Exception {
        // when — 이메일 정정으로 다시 나가는 경우
        emailService.sendOrderMail(message(MailOutboxEventType.ORDER_VIEW_LINK, null), content(status, ACCOUNT));

        // then
        assertThat(sent.getSubject()).isEqualTo("[명지공방] 주문 내역을 안내해 드립니다");
        assertThat(html(sent)).contains(ORDER_NO).doesNotContain("입금", ACCOUNT);
        assertThat(text(sent)).contains(ORDER_NO).doesNotContain("입금", ACCOUNT);
    }

    @ParameterizedTest
    @CsvSource({
            "PAID_CONFIRMED, PAID, 입금이 확인되었습니다",
            "CANCELED, CANCELED, 주문이 취소되었습니다",
            "REFUND_REQUESTED, REFUND_REQUESTED, 환불 요청이 접수되었습니다",
            "REFUNDED, REFUNDED, 환불이 완료되었습니다"
    })
    void 주문상태메일_상태별제목을쓰고계좌는안내하지않는다(
            MailOutboxEventType eventType, OrderStatus status, String title) throws Exception {
        // when
        emailService.sendOrderMail(message(eventType, null), content(status, ACCOUNT));

        // then
        assertThat(sent.getSubject()).isEqualTo("[명지공방] " + title);
        assertThat(html(sent))
                .contains(title, ORDER_NO, "2026년 12월 22일(화) 10:00")
                .doesNotContain(ACCOUNT, "사유", TRACKING);
        assertThat(text(sent))
                .contains(title, ORDER_NO, "일시: 2026년 12월 22일(화) 10:00")
                .doesNotContain(ACCOUNT, "사유", TRACKING);
    }

    @Test
    void 주문취소메일_사유있음_사유를표시한다() throws Exception {
        // when
        emailService.sendOrderMail(
                message(MailOutboxEventType.CANCELED, "단순 변심"), content(OrderStatus.CANCELED, ACCOUNT));

        // then
        assertThat(html(sent)).contains("사유", "단순 변심").doesNotContain("이미 입금하셨다면");
        assertThat(text(sent)).contains("사유: 단순 변심").doesNotContain("이미 입금하셨다면");
    }

    @Test
    void 주문취소메일_자동취소_문의방법과재주문을안내한다() throws Exception {
        // when
        emailService.sendOrderMail(
                message(MailOutboxEventType.CANCELED, OrderAutoCancelService.AUTO_CANCEL_REASON),
                content(OrderStatus.CANCELED, ACCOUNT));

        // then
        String guide = "이미 입금하셨다면 명지공방 공식 채널로 문의해 주세요. 구매를 원하시면 새로 주문해 주세요.";
        assertThat(html(sent)).contains(guide);
        assertThat(text(sent)).contains(guide, "사유: " + OrderAutoCancelService.AUTO_CANCEL_REASON);
    }

    @Test
    void 입금안내메일_자동취소꺼짐_입금정보만안내하고취소를예고하지않는다() throws Exception {
        // when
        emailService.sendOrderMail(
                message(MailOutboxEventType.DEPOSIT_REMINDER, null), content(OrderStatus.PENDING_DEPOSIT, ACCOUNT));

        // then
        assertThat(sent.getSubject()).isEqualTo("[명지공방] 오늘 23:59까지 입금해 주세요");
        for (String body : List.of(html(sent), text(sent))) {
            assertThat(body).contains(
                    "홍길동 님의 주문이 입금 대기 중입니다.", "입금 금액", ACCOUNT, "김입금",
                    "2026년 12월 23일(수) 23:59까지", "이미 입금하셨다면 확인 중이니 이 메일은 무시해 주세요.");
            assertThat(body).doesNotContain("자동 취소");
        }
    }

    @ParameterizedTest
    @CsvSource({
            "'', true",
            "2026-12-23T00:00:00, true",
            "2026-12-24T00:00:00, false"
    })
    void 입금안내메일_자동취소켜짐_취소대상인주문에만취소를예고한다(String deadlineFrom, boolean warned) throws Exception {
        // given
        ReflectionTestUtils.setField(emailService, "autoCancelEnabled", true);
        ReflectionTestUtils.setField(emailService, "autoCancelDeadlineFrom", deadlineFrom);

        // when
        emailService.sendOrderMail(
                message(MailOutboxEventType.DEPOSIT_REMINDER, null), content(OrderStatus.PENDING_DEPOSIT, ACCOUNT));

        // then
        assertThat(text(sent).contains("기한까지 입금이 확인되지 않으면 주문이 자동 취소됩니다.")).isEqualTo(warned);
        assertThat(html(sent).contains("기한까지 입금이 확인되지 않으면 주문이 자동 취소됩니다.")).isEqualTo(warned);
    }

    @Test
    void 발송안내메일_운송장을글자로안내한다() throws Exception {
        // when
        emailService.sendOrderMail(
                message(MailOutboxEventType.DISPATCHED, null), content(OrderStatus.DELIVERED, ACCOUNT));

        // then
        assertThat(sent.getSubject()).isEqualTo("[명지공방] 상품이 발송되었습니다");
        assertThat(html(sent)).contains("운송장", TRACKING);
        assertThat(text(sent)).contains("운송장: " + TRACKING);
        for (String body : List.of(html(sent), text(sent))) {
            assertThat(body).contains("홍길동 님의 상품이 발송되었습니다.", ORDER_NO, LOOKUP_URL)
                    .doesNotContain(ACCOUNT, "입금", "일시");
        }
    }

    @Test
    void 주문메일_SMTP실패_OrderException발생() {
        // given
        willThrow(new MailSendException("smtp down")).given(mailSender).send(sent);

        // when & then
        assertThatThrownBy(() -> emailService.sendOrderMail(
                message(MailOutboxEventType.PAID_CONFIRMED, null), content(OrderStatus.PAID, ACCOUNT)))
                .isInstanceOf(OrderException.class);
    }

    @Test
    void 인증코드메일_코드와유효시간을안내한다() throws Exception {
        // when
        customerCodeMailSender.send("hong@example.com", "481902");

        // then
        assertThat(sent.getSubject()).isEqualTo("[명지공방] 이메일 인증 코드");
        assertThat(html(sent)).contains("481902", "분 동안 유효합니다");
        assertThat(text(sent)).contains("481902", appProperties.getCustomerCodeTtlMinutes() + "분 동안 유효합니다")
                .doesNotContain("<");
    }

    @Test
    void 인증코드메일_발송실패_예외메시지에주소와코드가없다() {
        // given
        willThrow(new MailSendException("smtp down")).given(mailSender).send(sent);

        // when & then
        assertThatThrownBy(() -> customerCodeMailSender.send("hong@example.com", "481902"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContainingAny("hong@example.com", "481902");
    }

    private MailOutboxMessage message(MailOutboxEventType eventType, String reason) {
        boolean depositMail = eventType == MailOutboxEventType.ORDER_VIEW_LINK
                || eventType == MailOutboxEventType.DEPOSIT_REMINDER;
        return new MailOutboxMessage(
                1L, "claim-token", 1, eventType, 10L, "hong@example.com", "홍길동", ORDER_NO, LOOKUP_URL, reason,
                depositMail ? null : LocalDateTime.of(2026, 12, 22, 10, 0),
                depositMail ? LocalDateTime.of(2026, 12, 23, 23, 59, 59) : null
        );
    }

    private OrderMailContent content(OrderStatus status, String paymentInformation) {
        return new OrderMailContent(
                status,
                List.of(new OrderMailContent.Item("후드티", "색상: 네이비", 2)),
                3000, 27000, "김입금", paymentInformation, TRACKING
        );
    }

    private String html(MimeMessage message) throws Exception {
        return body(message, "text/html");
    }

    private String text(MimeMessage message) throws Exception {
        return body(message, "text/plain");
    }

    private String body(Part part, String mimeType) throws Exception {
        if (part.getContent() instanceof Multipart multipart) {
            StringBuilder body = new StringBuilder();
            for (int i = 0; i < multipart.getCount(); i++) {
                body.append(body(multipart.getBodyPart(i), mimeType));
            }
            return body.toString();
        }
        // 전송 전 메시지는 헤더의 Content-Type이 비어 있어 실제 내용의 형식을 본다.
        return part.getDataHandler().getContentType().startsWith(mimeType) ? part.getContent().toString() : "";
    }
}
