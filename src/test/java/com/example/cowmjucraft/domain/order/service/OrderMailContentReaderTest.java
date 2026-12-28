package com.example.cowmjucraft.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderCompletePage;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillment;
import com.example.cowmjucraft.domain.order.entity.OrderItem;
import com.example.cowmjucraft.domain.order.entity.OrderItemOption;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderCompletePageRepository;
import com.example.cowmjucraft.domain.order.repository.OrderFulfillmentRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderMailContentReaderTest {

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderItemRepository orderItemRepository;
    @Mock
    private OrderItemOptionRepository orderItemOptionRepository;
    @Mock
    private OrderCompletePageRepository orderCompletePageRepository;
    @Mock
    private OrderFulfillmentRepository orderFulfillmentRepository;
    @InjectMocks
    private OrderMailContentReader reader;

    @Test
    void read_옵션있는주문_옵션을한줄로묶고계좌안내를담는다() {
        // given
        Order order = pendingOrder();
        OrderItem item = mock(OrderItem.class);
        given(item.getId()).willReturn(5L);
        given(item.getItemNameSnapshot()).willReturn("후드티");
        given(item.getQuantity()).willReturn(2);
        OrderItemOption color = option(item, "색상", "네이비");
        OrderItemOption size = option(item, "사이즈", "L");
        given(orderRepository.findById(10L)).willReturn(Optional.of(order));
        given(orderItemRepository.findAllByOrderIdOrderByProjectItemIdAsc(10L)).willReturn(List.of(item));
        given(orderItemOptionRepository.findByOrderItemIdIn(List.of(5L))).willReturn(List.of(color, size));
        given(orderCompletePageRepository.findFirstByOrderByIdAsc())
                .willReturn(Optional.of(new OrderCompletePage("제목", "설명", "국민은행 123")));

        OrderFulfillment fulfillment = mock(OrderFulfillment.class);
        given(fulfillment.getTrackingInformation()).willReturn("CJ대한통운 1234");
        given(orderFulfillmentRepository.findById(10L)).willReturn(Optional.of(fulfillment));

        // when
        OrderMailContent content = reader.read(10L);

        // then
        assertThat(content.items()).containsExactly(
                new OrderMailContent.Item("후드티", "색상: 네이비, 사이즈: L", 2));
        assertThat(content.status()).isEqualTo(OrderStatus.PENDING_DEPOSIT);
        assertThat(content.finalAmount()).isEqualTo(27000);
        assertThat(content.paymentInformation()).isEqualTo("국민은행 123");
        assertThat(content.trackingInformation()).isEqualTo("CJ대한통운 1234");
    }

    @Test
    void read_계좌안내미등록_예외없이비워둔다() {
        // given
        Order order = pendingOrder();
        given(orderRepository.findById(10L)).willReturn(Optional.of(order));
        given(orderCompletePageRepository.findFirstByOrderByIdAsc()).willReturn(Optional.empty());

        // when & then
        assertThat(reader.read(10L).paymentInformation()).isNull();
    }

    @Test
    void read_주문없음_OrderException발생() {
        // given
        given(orderRepository.findById(10L)).willReturn(Optional.empty());

        // when & then
        assertThatThrownBy(() -> reader.read(10L)).isInstanceOf(OrderException.class);
    }

    private Order pendingOrder() {
        Order order = mock(Order.class);
        given(order.getStatus()).willReturn(OrderStatus.PENDING_DEPOSIT);
        given(order.getShippingFee()).willReturn(3000);
        given(order.getFinalAmount()).willReturn(27000);
        given(order.getDepositorName()).willReturn("홍길동");
        return order;
    }

    private OrderItemOption option(OrderItem item, String group, String value) {
        OrderItemOption option = mock(OrderItemOption.class);
        given(option.getOrderItem()).willReturn(item);
        given(option.getOptionGroupNameSnapshot()).willReturn(group);
        given(option.getOptionValueNameSnapshot()).willReturn(value);
        return option;
    }
}
