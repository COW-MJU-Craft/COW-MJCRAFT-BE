package com.example.cowmjucraft.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.example.cowmjucraft.domain.customer.exception.CustomerErrorType;
import com.example.cowmjucraft.domain.customer.exception.CustomerException;
import com.example.cowmjucraft.domain.customer.service.CustomerEmailCodeService;
import com.example.cowmjucraft.domain.order.dto.response.OrderDetailResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.OrderFindVerifyResponseDto;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import com.example.cowmjucraft.domain.order.entity.OrderItem;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderLookupServiceTest {

    private static final Long ORDER_ID = 7L;
    private static final String ORDER_NO = "20261222a7k3q9";
    private static final String EMAIL = "hong@example.com";

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderBuyerRepository orderBuyerRepository;
    @Mock
    private OrderItemRepository orderItemRepository;
    @Mock
    private OrderDetailQueryService orderDetailQueryService;
    @Mock
    private CustomerEmailCodeService customerEmailCodeService;
    @Mock
    private OrderFindTokenService orderFindTokenService;

    @InjectMocks
    private OrderLookupService orderLookupService;

    @Mock
    private Order order;
    @Mock
    private OrderBuyer buyer;
    @Mock
    private OrderDetailResponseDto detail;

    private void givenOrderWithBuyer(String name, String phone) {
        given(order.getId()).willReturn(ORDER_ID);
        given(orderRepository.findAllByOrderNoIn(any())).willReturn(List.of(order));
        given(orderBuyerRepository.findById(ORDER_ID)).willReturn(Optional.of(buyer));
        given(buyer.getName()).willReturn(name);
        org.mockito.Mockito.lenient().when(buyer.getPhone()).thenReturn(phone);
    }

    @ParameterizedTest
    @CsvSource({
            "홍길동, 20261222a7k3q9, 5678",
            "' 홍 길동 ', ' 20261222A7K3Q9 ', 5678",
    })
    void lookup_이름주문번호전화번호뒷4자리일치_주문상세를돌려준다(String name, String orderNo, String last4) {
        // given — 전화번호는 하이픈이 섞여 저장돼 있다
        givenOrderWithBuyer("홍길동", "010-1234-5678");
        given(orderDetailQueryService.getByOrderId(ORDER_ID)).willReturn(detail);

        // when
        OrderDetailResponseDto response = orderLookupService.lookup(name, orderNo, last4);

        // then — 주문번호는 대소문자 후보 둘 다로 찾는다
        assertThat(response).isSameAs(detail);
        then(orderRepository).should().findAllByOrderNoIn(List.of("20261222a7k3q9", "20261222A7K3Q9"));
    }

    @ParameterizedTest
    @CsvSource({
            "김철수, 5678",
            "홍길동, 0000",
    })
    void lookup_이름또는전화번호불일치_사유구분없이ORDER_LOOKUP_NOT_MATCHED(String name, String last4) {
        // given
        givenOrderWithBuyer("홍길동", "010-1234-5678");

        // when & then
        assertThatThrownBy(() -> orderLookupService.lookup(name, ORDER_NO, last4))
                .isInstanceOf(OrderException.class)
                .extracting(e -> ((OrderException) e).getErrorCode())
                .isEqualTo(OrderErrorType.ORDER_LOOKUP_NOT_MATCHED);
        then(orderDetailQueryService).should(never()).getByOrderId(any());
    }

    @Test
    void lookup_없는주문번호_ORDER_LOOKUP_NOT_MATCHED() {
        // given
        given(orderRepository.findAllByOrderNoIn(any())).willReturn(List.of());

        // when & then — 주문번호가 틀린 것과 이름이 틀린 것은 같은 응답이다
        assertThatThrownBy(() -> orderLookupService.lookup("홍길동", "20261222zzzzzz", "5678"))
                .isInstanceOf(OrderException.class)
                .extracting(e -> ((OrderException) e).getErrorCode())
                .isEqualTo(OrderErrorType.ORDER_LOOKUP_NOT_MATCHED);
    }

    @Test
    void sendFindCode_주문여부를확인하지않고_코드발급을요청한다() {
        // given & when
        orderLookupService.sendFindCode(EMAIL, "127.0.0.1");

        // then — 주문이 있는지 보고 갈라지면 응답으로 주문 여부가 드러난다
        then(customerEmailCodeService).should().issue(EMAIL, "127.0.0.1");
        then(orderBuyerRepository).shouldHaveNoInteractions();
    }

    @Test
    void verifyFindCode_코드일치_최신순주문목록과임시토큰을돌려준다() {
        // given — 주문 두 건, 최신 주문이 뒤에 조회돼도 앞으로 정렬된다
        Order older = orderMock(1L, "20261201aaaaaa", LocalDateTime.of(2026, 12, 1, 10, 0), OrderStatus.DELIVERED);
        Order newer = orderMock(2L, ORDER_NO, LocalDateTime.of(2026, 12, 22, 10, 0), OrderStatus.PENDING_DEPOSIT);
        OrderBuyer olderBuyer = org.mockito.Mockito.mock(OrderBuyer.class);
        OrderBuyer newerBuyer = org.mockito.Mockito.mock(OrderBuyer.class);
        given(olderBuyer.getOrder()).willReturn(older);
        given(newerBuyer.getOrder()).willReturn(newer);
        given(orderBuyerRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of(olderBuyer, newerBuyer));
        List<OrderItem> items = List.of(
                itemMock(older, "엽서"), itemMock(newer, "머그컵"), itemMock(newer, "키링")
        );
        given(orderItemRepository.findAllByOrderIdInOrderByOrderIdAndProjectItemId(List.of(2L, 1L)))
                .willReturn(items);
        given(orderFindTokenService.issue(eq(EMAIL), any(Instant.class))).willReturn("find-token");
        given(orderFindTokenService.ttlSeconds()).willReturn(600L);

        // when — 이메일은 정규화해서 쓴다
        OrderFindVerifyResponseDto response = orderLookupService.verifyFindCode("  Hong@Example.com ", "123456");

        // then
        then(customerEmailCodeService).should().verifyAndConsume(eq(EMAIL), eq("123456"), any());
        assertThat(response.accessToken()).isEqualTo("find-token");
        assertThat(response.expiresInSeconds()).isEqualTo(600);
        assertThat(response.orders()).extracting(OrderFindVerifyResponseDto.OrderSummary::orderNo)
                .containsExactly(ORDER_NO, "20261201aaaaaa");
        assertThat(response.orders().get(0).itemSummary()).isEqualTo("머그컵 외 1건");
        assertThat(response.orders().get(0).status()).isEqualTo("PENDING_DEPOSIT");
        assertThat(response.orders().get(1).itemSummary()).isEqualTo("엽서");
    }

    @Test
    void verifyFindCode_주문이없는이메일_빈목록과토큰을돌려준다() {
        // given
        given(orderBuyerRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of());
        given(orderFindTokenService.issue(eq(EMAIL), any(Instant.class))).willReturn("find-token");

        // when
        OrderFindVerifyResponseDto response = orderLookupService.verifyFindCode(EMAIL, "123456");

        // then
        assertThat(response.orders()).isEmpty();
        then(orderItemRepository).shouldHaveNoInteractions();
    }

    @Test
    void verifyFindCode_코드불일치_주문을조회하지않고예외를그대로올린다() {
        // given
        willThrow(new CustomerException(CustomerErrorType.INVALID_EMAIL_CODE))
                .given(customerEmailCodeService).verifyAndConsume(eq(EMAIL), eq("000000"), any());

        // when & then
        assertThatThrownBy(() -> orderLookupService.verifyFindCode(EMAIL, "000000"))
                .isInstanceOf(CustomerException.class);
        then(orderBuyerRepository).shouldHaveNoInteractions();
        then(orderFindTokenService).shouldHaveNoInteractions();
    }

    @Test
    void getByFindToken_토큰이메일의주문_주문상세를돌려준다() {
        // given — 주문자 이메일은 입력한 대소문자 그대로 저장돼 있다
        given(orderFindTokenService.verify(eq("find-token"), any(Instant.class))).willReturn(EMAIL);
        given(order.getId()).willReturn(ORDER_ID);
        given(orderRepository.findAllByOrderNoIn(any())).willReturn(List.of(order));
        given(orderBuyerRepository.findById(ORDER_ID)).willReturn(Optional.of(buyer));
        given(buyer.getEmail()).willReturn("Hong@Example.com");
        given(orderDetailQueryService.getByOrderId(ORDER_ID)).willReturn(detail);

        // when
        OrderDetailResponseDto response = orderLookupService.getByFindToken("find-token", ORDER_NO);

        // then
        assertThat(response).isSameAs(detail);
    }

    @Test
    void getByFindToken_남의이메일로한주문_ORDER_LOOKUP_NOT_MATCHED() {
        // given
        given(orderFindTokenService.verify(eq("find-token"), any(Instant.class))).willReturn(EMAIL);
        given(order.getId()).willReturn(ORDER_ID);
        given(orderRepository.findAllByOrderNoIn(any())).willReturn(List.of(order));
        given(orderBuyerRepository.findById(ORDER_ID)).willReturn(Optional.of(buyer));
        given(buyer.getEmail()).willReturn("other@example.com");

        // when & then — 주문이 있어도 없는 것과 똑같이 답한다
        assertThatThrownBy(() -> orderLookupService.getByFindToken("find-token", ORDER_NO))
                .isInstanceOf(OrderException.class)
                .extracting(e -> ((OrderException) e).getErrorCode())
                .isEqualTo(OrderErrorType.ORDER_LOOKUP_NOT_MATCHED);
        then(orderDetailQueryService).should(never()).getByOrderId(any());
    }

    @Test
    void getByFindToken_토큰이유효하지않음_주문을조회하지않는다() {
        // given
        given(orderFindTokenService.verify(eq("bad"), any(Instant.class)))
                .willThrow(new OrderException(OrderErrorType.INVALID_FIND_TOKEN));

        // when & then
        assertThatThrownBy(() -> orderLookupService.getByFindToken("bad", ORDER_NO))
                .isInstanceOf(OrderException.class)
                .extracting(e -> ((OrderException) e).getErrorCode())
                .isEqualTo(OrderErrorType.INVALID_FIND_TOKEN);
        then(orderRepository).shouldHaveNoInteractions();
    }

    private Order orderMock(Long id, String orderNo, LocalDateTime createdAt, OrderStatus status) {
        Order mock = org.mockito.Mockito.mock(Order.class);
        given(mock.getId()).willReturn(id);
        given(mock.getOrderNo()).willReturn(orderNo);
        given(mock.getCreatedAt()).willReturn(createdAt);
        given(mock.getStatus()).willReturn(status);
        return mock;
    }

    private OrderItem itemMock(Order owner, String name) {
        OrderItem item = org.mockito.Mockito.mock(OrderItem.class);
        given(item.getOrder()).willReturn(owner);
        org.mockito.Mockito.lenient().when(item.getItemNameSnapshot()).thenReturn(name);
        return item;
    }
}
