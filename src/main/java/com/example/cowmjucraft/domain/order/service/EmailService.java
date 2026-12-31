package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import jakarta.mail.internet.InternetAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailService {

    private static final String SUBJECT_PREFIX = "[명지공방] ";
    private static final String AUTO_CANCEL_NOTE =
            "이미 입금하셨다면 명지공방 공식 채널로 문의해 주세요. 구매를 원하시면 새로 주문해 주세요.";
    private static final String AUTO_CANCEL_WARNING = "기한까지 입금이 확인되지 않으면 주문이 자동 취소됩니다.";
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_FORMATTER =
            DateTimeFormatter.ofPattern("M월 d일(E)", Locale.KOREAN);
    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy년 M월 d일(E) HH:mm", Locale.KOREAN);

    private final JavaMailSender mailSender;
    private final TemplateEngine templateEngine;

    @Value("${mail.from}")
    private String from;

    @Value("${mail.from-name:CowMjuCraft}")
    private String fromName;

    @Value("${app.order-auto-cancel.enabled:false}")
    private boolean autoCancelEnabled;

    @Value("${app.order-auto-cancel.deadline-from:}")
    private String autoCancelDeadlineFrom;

    public void sendOrderMail(MailOutboxMessage message, OrderMailContent content) {
        try {
            MailCopy copy = resolveCopy(message, content);

            Context context = new Context();
            context.setVariable("label", copy.label());
            context.setVariable("sentence", copy.sentence());
            context.setVariable("note", copy.note());
            context.setVariable("eventTimeLabel", copy.eventTimeLabel());
            context.setVariable("eventTime", formatDateTime(message.eventAt()));
            context.setVariable("reason", message.reason());
            context.setVariable("buyerName", message.buyerName());
            context.setVariable("orderNo", message.orderNo());
            context.setVariable("viewUrl", message.viewUrl());
            context.setVariable("depositRequired", isDepositRequired(message, content));
            context.setVariable("depositDeadline", formatDateTime(message.depositDeadline()));
            context.setVariable("trackingInformation", trackingInformation(message, content));
            context.setVariable("order", content);
            String html = templateEngine.process("mail/order-email-template", context);

            send(message.recipient(), SUBJECT_PREFIX + copy.subject(), plainText(message, content, copy), html,
                    message.orderNo());
        } catch (OrderException exception) {
            throw exception;
        } catch (Exception exception) {
            log.error("주문 메일 생성 실패: to={}, orderNo={}, eventType={}",
                    maskEmail(message.recipient()), message.orderNo(), message.eventType(), exception);
            throw new OrderException(OrderErrorType.EMAIL_SEND_FAILED);
        }
    }

    private MailCopy resolveCopy(MailOutboxMessage message, OrderMailContent content) {
        return switch (message.eventType()) {
            case ORDER_VIEW_LINK -> isDepositRequired(message, content)
                    ? new MailCopy(
                            "주문이 접수되었습니다. " + message.depositDeadline().format(DATE_FORMATTER) + "까지 입금해 주세요",
                            "주문 접수",
                            "주문이 접수되었습니다.",
                            "입금이 확인되면 메일로 다시 알려드리겠습니다.",
                            null)
                    // 이메일 정정은 입금이 끝났거나 취소된 주문에도 이 메일을 다시 보낸다.
                    : new MailCopy("주문 내역을 안내해 드립니다", "주문 내역", "주문 내역입니다.", null, null);
            case DEPOSIT_REMINDER -> new MailCopy(
                    "오늘 " + message.depositDeadline().format(TIME_FORMATTER) + "까지 입금해 주세요",
                    "입금 안내",
                    "주문이 입금 대기 중입니다.",
                    (isAutoCancelTarget(message.depositDeadline()) ? AUTO_CANCEL_WARNING + " " : "")
                            + "이미 입금하셨다면 확인 중이니 이 메일은 무시해 주세요.",
                    null);
            case DISPATCHED -> new MailCopy(
                    "상품이 발송되었습니다", "발송 안내", "상품이 발송되었습니다.", null, null);
            case PAID_CONFIRMED -> new MailCopy(
                    "입금이 확인되었습니다", "입금 확인", "입금이 확인되었습니다.", null, "확인 일시");
            case CANCELED -> new MailCopy(
                    "주문이 취소되었습니다", "주문 취소", "주문이 취소되었습니다.",
                    OrderAutoCancelService.AUTO_CANCEL_REASON.equals(message.reason()) ? AUTO_CANCEL_NOTE : null,
                    "취소 일시");
            case REFUND_REQUESTED -> new MailCopy(
                    "환불 요청이 접수되었습니다", "환불 접수", "환불 요청이 접수되었습니다.",
                    "환불이 완료되면 메일로 다시 알려드리겠습니다.", "접수 일시");
            case REFUNDED -> new MailCopy(
                    "환불이 완료되었습니다", "환불 완료", "환불이 완료되었습니다.", null, "환불 일시");
        };
    }

    private boolean isDepositRequired(MailOutboxMessage message, OrderMailContent content) {
        return (message.eventType() == MailOutboxEventType.ORDER_VIEW_LINK
                || message.eventType() == MailOutboxEventType.DEPOSIT_REMINDER)
                && message.depositDeadline() != null
                && content.status() == OrderStatus.PENDING_DEPOSIT;
    }

    /** 운송장은 발송 안내 메일에만 넣는다. */
    private String trackingInformation(MailOutboxMessage message, OrderMailContent content) {
        return message.eventType() == MailOutboxEventType.DISPATCHED ? content.trackingInformation() : null;
    }

    /** 자동 취소는 기본으로 꺼져 있다. 실제로 취소될 주문에만 취소를 예고한다. */
    private boolean isAutoCancelTarget(LocalDateTime depositDeadline) {
        return autoCancelEnabled
                && (!StringUtils.hasText(autoCancelDeadlineFrom)
                || !depositDeadline.isBefore(LocalDateTime.parse(autoCancelDeadlineFrom.trim())));
    }

    /** HTML을 표시하지 못하는 메일 앱이 보여 줄 본문. 템플릿과 같은 정보를 담는다. */
    private String plainText(MailOutboxMessage message, OrderMailContent content, MailCopy copy) {
        boolean depositRequired = isDepositRequired(message, content);
        List<String> lines = new ArrayList<>();
        lines.add("명지공방");
        lines.add("");
        lines.add((StringUtils.hasText(message.buyerName()) ? message.buyerName() : "고객")
                + " 님의 " + copy.sentence());
        lines.add("");
        lines.add("주문번호: " + message.orderNo());
        lines.add("상품 정보:");
        for (OrderMailContent.Item item : content.items()) {
            lines.add("- " + item.name()
                    + (StringUtils.hasText(item.options()) ? " (" + item.options() + ")" : "")
                    + ", 수량: " + item.quantity() + "개");
        }
        lines.add((depositRequired ? "입금 금액: " : "주문 금액: ") + formatAmount(content.finalAmount())
                + (content.shippingFee() > 0 ? " (배송비 " + formatAmount(content.shippingFee()) + " 포함)" : ""));
        if (depositRequired) {
            if (StringUtils.hasText(content.paymentInformation())) {
                lines.add("입금 계좌: " + content.paymentInformation());
            }
            lines.add("입금자명: " + content.depositorName());
            lines.add("입금 기한: " + formatDateTime(message.depositDeadline()) + "까지");
        }
        if (StringUtils.hasText(trackingInformation(message, content))) {
            lines.add("운송장: " + content.trackingInformation());
        }
        if (copy.eventTimeLabel() != null) {
            lines.add(copy.eventTimeLabel() + ": " + formatDateTime(message.eventAt()));
        }
        if (StringUtils.hasText(message.reason())) {
            lines.add("사유: " + message.reason());
        }
        lines.add("");
        if (copy.note() != null) {
            lines.add(copy.note());
        }
        lines.add("주문 상세 정보는 주문 조회에서 확인하실 수 있습니다.");
        lines.add("주문 조회: " + message.viewUrl());
        lines.add("");
        lines.add("이 메일은 발신 전용입니다. 문의는 명지공방 공식 채널로 해 주세요.");
        return String.join("\n", lines);
    }

    private void send(String to, String subject, String text, String html, String orderNo) {
        try {
            var message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setFrom(new InternetAddress(from, fromName, StandardCharsets.UTF_8.name()));
            helper.setText(text, html);
            mailSender.send(message);
        } catch (Exception exception) {
            log.error("메일 발송 실패: to={}, orderNo={}", maskEmail(to), orderNo, exception);
            throw new OrderException(OrderErrorType.EMAIL_SEND_FAILED);
        }
    }

    /**
     * 메일 발송 실패는 SMTP 장애 시 대량으로 발생할 수 있어, 로그 저장소에 수신자 주소가
     * 평문으로 쌓이지 않도록 로컬 파트의 첫 글자만 남기고 마스킹한다.
     */
    static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return "(없음)";
        }
        String trimmed = email.trim();
        int atIndex = trimmed.lastIndexOf('@');
        if (atIndex <= 0) {
            return "***";
        }
        return trimmed.charAt(0) + "***" + trimmed.substring(atIndex);
    }

    private String formatAmount(int amount) {
        return String.format(Locale.KOREA, "%,d원", amount);
    }

    private String formatDateTime(LocalDateTime dateTime) {
        if (dateTime == null) {
            return "-";
        }
        return dateTime.format(DATE_TIME_FORMATTER);
    }

    /**
     * @param sentence "{구매자} 님의" 뒤에 이어지는 문장
     * @param note     정보 박스 아래 안내. 없으면 null이다.
     */
    private record MailCopy(String subject, String label, String sentence, String note, String eventTimeLabel) {
    }
}
