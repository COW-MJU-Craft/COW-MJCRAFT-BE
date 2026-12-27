package com.example.cowmjucraft.domain.order.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MailOutboxDeliveryServiceTest {

    @Mock
    private OrderMailContentReader orderMailContentReader;

    @Mock
    private EmailService emailService;

    @InjectMocks
    private MailOutboxDeliveryService service;

    private final MailOutboxMessage message = new MailOutboxMessage(
            1L, "claim-token", 1, MailOutboxEventType.REFUND_REQUESTED, 10L,
            "buyer@example.com", "홍길동", "ORD-001", "https://example.com/lookup",
            "단순 변심", LocalDateTime.of(2026, 7, 14, 12, 0), null
    );

    @Test
    void deliver_주문있음_발송시점의주문내용으로메일발송() {
        // given
        OrderMailContent content = new OrderMailContent(
                OrderStatus.REFUND_REQUESTED, List.of(), 0, 12000, "홍길동", null);
        given(orderMailContentReader.read(10L)).willReturn(content);

        // when
        service.deliver(message);

        // then
        then(emailService).should().sendOrderMail(message, content);
    }

    @Test
    void deliver_주문없음_예외를전파하고발송하지않음() {
        // given
        given(orderMailContentReader.read(10L)).willThrow(new OrderException(OrderErrorType.ORDER_NOT_FOUND));

        // when & then
        assertThatThrownBy(() -> service.deliver(message)).isInstanceOf(OrderException.class);
        then(emailService).shouldHaveNoInteractions();
    }
}
