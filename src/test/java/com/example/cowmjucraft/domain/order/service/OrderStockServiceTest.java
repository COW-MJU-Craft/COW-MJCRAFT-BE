package com.example.cowmjucraft.domain.order.service;

import static com.example.cowmjucraft.domain.order.OrderTestFixtures.project;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.cowmjucraft.domain.customer.entity.Customer;
import com.example.cowmjucraft.domain.item.entity.ItemOptionGroup;
import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.repository.ItemOptionValueRepository;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderItem;
import com.example.cowmjucraft.domain.order.entity.OrderItemOption;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class OrderStockServiceTest {

    private static final Long ORDER_ID = 10L;

    @Mock
    private OrderItemRepository orderItemRepository;
    @Mock
    private OrderItemOptionRepository orderItemOptionRepository;
    @Mock
    private ProjectItemRepository projectItemRepository;
    @Mock
    private ItemOptionValueRepository itemOptionValueRepository;
    @Captor
    private ArgumentCaptor<Collection<Long>> idsCaptor;

    private OrderStockService orderStockService;
    private Order order;
    private long orderItemSeq = 900L;

    @BeforeEach
    void setUp() {
        orderStockService = new OrderStockService(
                orderItemRepository,
                orderItemOptionRepository,
                projectItemRepository,
                itemOptionValueRepository
        );
        order = order();
    }

    @Test
    void deductOnPaymentConfirmed_일반상품_상품재고를주문수량만큼줄인다() {
        // given
        ProjectItem item = normalItem(1L, 10);
        givenOrderItems(orderItem(item, 3));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when
        orderStockService.deductOnPaymentConfirmed(ORDER_ID);

        // then
        assertThat(item.getStockQty()).isEqualTo(7);
    }

    @Test
    void deductOnPaymentConfirmed_일반상품재고부족_INSUFFICIENT_STOCK이고재고는그대로다() {
        // given
        ProjectItem item = normalItem(1L, 2);
        givenOrderItems(orderItem(item, 3));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when & then
        assertThatThrownBy(() -> orderStockService.deductOnPaymentConfirmed(ORDER_ID))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.INSUFFICIENT_STOCK);
        assertThat(item.getStockQty()).isEqualTo(2);
    }

    @Test
    void deductOnPaymentConfirmed_일반상품인데재고정보없음_STOCK_INFO_MISSING() {
        // given
        ProjectItem item = normalItem(1L, null);
        givenOrderItems(orderItem(item, 1));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when & then
        assertThatThrownBy(() -> orderStockService.deductOnPaymentConfirmed(ORDER_ID))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.STOCK_INFO_MISSING);
    }

    @Test
    void deductOnPaymentConfirmed_공동구매_달성수량을늘리고목표를넘겨도허용한다() {
        // given
        ProjectItem item = groupbuyItem(1L, 100, 98);
        givenOrderItems(orderItem(item, 3));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when
        orderStockService.deductOnPaymentConfirmed(ORDER_ID);

        // then
        assertThat(item.getFundedQty()).isEqualTo(101);
        assertThat(item.getStockQty()).isNull();
    }

    @Test
    void deductOnPaymentConfirmed_옵션을고른주문_옵션값재고만줄이고상품재고는안건드린다() {
        // given
        ProjectItem item = normalItem(1L, 100);
        ItemOptionValue black = optionValue(item, 200L, 10);
        OrderItem orderItem = orderItem(item, 2);
        givenOrderItems(orderItem);
        when(orderItemOptionRepository.findByOrderItemIdIn(List.of(orderItem.getId())))
                .thenReturn(List.of(new OrderItemOption(orderItem, black, "색상", "블랙", 500)));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));
        when(itemOptionValueRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(black));

        // when
        orderStockService.deductOnPaymentConfirmed(ORDER_ID);

        // then
        assertThat(black.getStockQty()).isEqualTo(8);
        assertThat(item.getStockQty()).isEqualTo(100);
    }

    @Test
    void deductOnPaymentConfirmed_무제한옵션값_차감하지않는다() {
        // given
        ProjectItem item = normalItem(1L, null);
        ItemOptionValue unlimited = optionValue(item, 200L, null);
        OrderItem orderItem = orderItem(item, 5);
        givenOrderItems(orderItem);
        when(orderItemOptionRepository.findByOrderItemIdIn(List.of(orderItem.getId())))
                .thenReturn(List.of(new OrderItemOption(orderItem, unlimited, "각인", "추가", 0)));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));
        when(itemOptionValueRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(unlimited));

        // when
        orderStockService.deductOnPaymentConfirmed(ORDER_ID);

        // then
        assertThat(unlimited.getStockQty()).isNull();
    }

    @Test
    void deductOnPaymentConfirmed_옵션값재고부족_INSUFFICIENT_STOCK() {
        // given
        ProjectItem item = normalItem(1L, null);
        ItemOptionValue black = optionValue(item, 200L, 1);
        OrderItem orderItem = orderItem(item, 2);
        givenOrderItems(orderItem);
        when(orderItemOptionRepository.findByOrderItemIdIn(List.of(orderItem.getId())))
                .thenReturn(List.of(new OrderItemOption(orderItem, black, "색상", "블랙", 500)));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));
        when(itemOptionValueRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(black));

        // when & then
        assertThatThrownBy(() -> orderStockService.deductOnPaymentConfirmed(ORDER_ID))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.INSUFFICIENT_STOCK);
        assertThat(black.getStockQty()).isEqualTo(1);
    }

    @Test
    void deductOnPaymentConfirmed_주문항목없음_ORDER_ITEMS_EMPTY() {
        // given
        when(orderItemRepository.findAllByOrderIdOrderByProjectItemIdAsc(ORDER_ID)).thenReturn(List.of());

        // when & then
        assertThatThrownBy(() -> orderStockService.deductOnPaymentConfirmed(ORDER_ID))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.ORDER_ITEMS_EMPTY);
        verifyNoInteractions(projectItemRepository, itemOptionValueRepository);
    }

    @Test
    void deductOnPaymentConfirmed_잠근결과에상품이없음_ITEM_NOT_FOUND() {
        // given — 주문 항목은 있는데 상품 행이 조회되지 않는다
        ProjectItem item = normalItem(1L, 10);
        givenOrderItems(orderItem(item, 1));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of());

        // when & then
        assertThatThrownBy(() -> orderStockService.deductOnPaymentConfirmed(ORDER_ID))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.ITEM_NOT_FOUND);
    }

    @Test
    void deductOnPaymentConfirmed_상품을먼저id순으로잠그고_그다음옵션값을id순으로잠근다() {
        // given — 주문 항목이 상품 5, 상품 2 순서로 들어오고 옵션값은 300, 200 순서로 골랐다
        ProjectItem item5 = normalItem(5L, null);
        ProjectItem item2 = normalItem(2L, 10);
        ItemOptionValue value300 = optionValue(item5, 300L, 10);
        ItemOptionValue value200 = optionValue(item5, 200L, 10);
        OrderItem optionLine = orderItem(item5, 1);
        OrderItem plainLine = orderItem(item2, 1);
        givenOrderItems(optionLine, plainLine);
        when(orderItemOptionRepository.findByOrderItemIdIn(any())).thenReturn(List.of(
                new OrderItemOption(optionLine, value300, "사이즈", "L", 0),
                new OrderItemOption(optionLine, value200, "색상", "블랙", 0)
        ));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item2, item5));
        when(itemOptionValueRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(value200, value300));

        // when
        orderStockService.deductOnPaymentConfirmed(ORDER_ID);

        // then — 락 순서: 상품 → 옵션값, 각각 id 오름차순
        InOrder inOrder = inOrder(projectItemRepository, itemOptionValueRepository);
        inOrder.verify(projectItemRepository).findAllByIdInForUpdate(idsCaptor.capture());
        assertThat(idsCaptor.getValue()).containsExactly(2L, 5L);
        inOrder.verify(itemOptionValueRepository).findAllByIdInForUpdate(idsCaptor.capture());
        assertThat(idsCaptor.getValue()).containsExactly(200L, 300L);
        assertThat(value200.getStockQty()).isEqualTo(9);
        assertThat(value300.getStockQty()).isEqualTo(9);
        assertThat(item2.getStockQty()).isEqualTo(9);
    }

    @Test
    void lockStockRows_여러주문의상품과옵션값을한번에정렬해잠근다() {
        // given — 주문 두 건이 상품을 서로 반대 순서로 담고 있다
        ProjectItem item1 = normalItem(1L, 10);
        ProjectItem item2 = normalItem(2L, 10);
        ItemOptionValue value = optionValue(item2, 200L, 10);
        OrderItem first = orderItem(item2, 1);
        OrderItem second = orderItem(item1, 1);
        when(orderItemRepository.findAllByOrderIdIn(List.of(10L, 20L))).thenReturn(List.of(first, second));
        when(orderItemOptionRepository.findByOrderItemIdIn(any()))
                .thenReturn(List.of(new OrderItemOption(first, value, "색상", "블랙", 0)));

        // when
        orderStockService.lockStockRows(List.of(10L, 20L));

        // then
        InOrder inOrder = inOrder(projectItemRepository, itemOptionValueRepository);
        inOrder.verify(projectItemRepository).findAllByIdInForUpdate(idsCaptor.capture());
        assertThat(idsCaptor.getValue()).containsExactly(1L, 2L);
        inOrder.verify(itemOptionValueRepository).findAllByIdInForUpdate(idsCaptor.capture());
        assertThat(idsCaptor.getValue()).containsExactly(200L);
    }

    @Test
    void lockStockRows_주문이없으면_아무것도조회하지않는다() {
        // when
        orderStockService.lockStockRows(List.of());

        // then
        verifyNoInteractions(orderItemRepository, projectItemRepository, itemOptionValueRepository);
        verify(orderItemOptionRepository, never()).findByOrderItemIdIn(any());
    }

    private void givenOrderItems(OrderItem... orderItems) {
        when(orderItemRepository.findAllByOrderIdOrderByProjectItemIdAsc(ORDER_ID)).thenReturn(List.of(orderItems));
    }

    private OrderItem orderItem(ProjectItem item, int quantity) {
        OrderItem orderItem = new OrderItem(order, item, quantity, 10_000, 10_000 * quantity, item.getName());
        ReflectionTestUtils.setField(orderItem, "id", orderItemSeq++);
        return orderItem;
    }

    private ProjectItem normalItem(Long id, Integer stockQty) {
        ProjectItem item = new ProjectItem(
                project(1L), "머그컵", "summary", "description", 12_000,
                ItemSaleType.NORMAL, ItemStatus.OPEN, ItemType.PHYSICAL, "thumb.png",
                null, null, null, stockQty
        );
        ReflectionTestUtils.setField(item, "id", id);
        return item;
    }

    private ProjectItem groupbuyItem(Long id, int targetQty, int fundedQty) {
        ProjectItem item = new ProjectItem(
                project(1L), "공동구매 상품", "summary", "description", 10_000,
                ItemSaleType.GROUPBUY, ItemStatus.OPEN, ItemType.PHYSICAL, "thumb.png",
                null, targetQty, fundedQty, null
        );
        ReflectionTestUtils.setField(item, "id", id);
        return item;
    }

    private ItemOptionValue optionValue(ProjectItem item, Long id, Integer stockQty) {
        ItemOptionGroup group = new ItemOptionGroup(item, "옵션", true, 0);
        ItemOptionValue value = new ItemOptionValue(group, "값", 0, stockQty, 0);
        ReflectionTestUtils.setField(value, "id", id);
        return value;
    }

    private Order order() {
        LocalDateTime now = LocalDateTime.now();
        Order created = new Order(
                "ORD-20260505120000-123456",
                new Customer("buyer@mju.ac.kr"),
                project(1L),
                1L,
                OrderStatus.PENDING_DEPOSIT,
                30_000,
                0,
                30_000,
                now.plusDays(1),
                "홍길동",
                true, now, true, now, true, now
        );
        ReflectionTestUtils.setField(created, "id", ORDER_ID);
        return created;
    }
}
