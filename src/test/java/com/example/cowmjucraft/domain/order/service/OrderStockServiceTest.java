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
import com.example.cowmjucraft.domain.item.repository.ItemOptionGroupRepository;
import com.example.cowmjucraft.domain.item.repository.ItemOptionValueRepository;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateItemRequestDto;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderItem;
import com.example.cowmjucraft.domain.order.entity.OrderItemOption;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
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
    @Mock
    private ItemOptionGroupRepository itemOptionGroupRepository;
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
                itemOptionValueRepository,
                itemOptionGroupRepository
        );
        order = order();
    }

    // ---- 주문 생성: 잠금 ----

    @Test
    void lockForNewOrder_상품을먼저id순으로잠그고_그다음옵션값을id순으로잠근다() {
        // given — 주문서가 상품 5, 상품 2 순서이고 옵션값은 300, 200 순서로 골랐다
        List<OrderCreateItemRequestDto> items = List.of(
                new OrderCreateItemRequestDto(5L, 1, List.of(300L, 200L)),
                new OrderCreateItemRequestDto(2L, 1, null),
                new OrderCreateItemRequestDto(5L, 2, List.of(200L))
        );

        // when
        orderStockService.lockForNewOrder(items);

        // then
        InOrder inOrder = inOrder(projectItemRepository, itemOptionValueRepository);
        inOrder.verify(projectItemRepository).findAllByIdInForUpdate(idsCaptor.capture());
        assertThat(idsCaptor.getValue()).containsExactly(2L, 5L);
        inOrder.verify(itemOptionValueRepository).findAllByIdInForUpdate(idsCaptor.capture());
        assertThat(idsCaptor.getValue()).containsExactly(200L, 300L);
    }

    @Test
    void lockForNewOrder_형식이잘못된줄은건너뛰고_잠글것이없으면조회하지않는다() {
        // given — 검증은 가격 계산이 하므로 여기서는 예외를 내지 않는다
        List<OrderCreateItemRequestDto> items = new ArrayList<>();
        items.add(null);
        items.add(new OrderCreateItemRequestDto(null, 1, List.of(200L)));

        // when
        orderStockService.lockForNewOrder(items);
        orderStockService.lockForNewOrder(null);

        // then
        verifyNoInteractions(projectItemRepository, itemOptionValueRepository);
    }

    // ---- 주문 생성: 차감 ----

    @Test
    void deductOnOrderCreated_일반상품_상품재고를주문수량만큼줄인다() {
        // given
        ProjectItem item = normalItem(1L, 10);

        // when
        orderStockService.deductOnOrderCreated(List.of(line(item, 3)));

        // then
        assertThat(item.getStockQty()).isEqualTo(7);
    }

    @Test
    void deductOnOrderCreated_재고부족_INSUFFICIENT_STOCK이고재고는그대로다() {
        // given
        ProjectItem item = normalItem(1L, 2);

        // when & then
        assertOrderError(
                () -> orderStockService.deductOnOrderCreated(List.of(line(item, 3))),
                OrderErrorType.INSUFFICIENT_STOCK
        );
        assertThat(item.getStockQty()).isEqualTo(2);
    }

    @Test
    void deductOnOrderCreated_필수옵션상품_옵션값재고만줄인다() {
        // given — 상품 재고가 비어 있고 옵션값으로 재고를 관리한다
        ProjectItem item = normalItem(1L, null);
        ItemOptionValue black = optionValue(item, 200L, 10);

        // when
        orderStockService.deductOnOrderCreated(List.of(line(item, 2, black)));

        // then
        assertThat(black.getStockQty()).isEqualTo(8);
        assertThat(item.getStockQty()).isNull();
    }

    @Test
    void deductOnOrderCreated_선택옵션을고른주문_상품재고와옵션값재고를둘다줄인다() {
        // given — 상품 재고도 있고, 고른 선택 옵션값에도 수량이 잡혀 있다
        ProjectItem item = normalItem(1L, 100);
        ItemOptionValue engraving = optionValue(item, 200L, 10);

        // when
        orderStockService.deductOnOrderCreated(List.of(line(item, 2, engraving)));

        // then
        assertThat(item.getStockQty()).isEqualTo(98);
        assertThat(engraving.getStockQty()).isEqualTo(8);
    }

    @Test
    void deductOnOrderCreated_필수옵션상품에옛상품재고가남아있어도_상품재고는쓰지않는다() {
        // given — 필수 옵션 그룹을 만든 뒤 상품을 다시 저장하지 않아 상품 재고 0이 남아 있다
        ProjectItem item = normalItem(1L, 0);
        ItemOptionValue black = optionValue(item, 200L, 10);
        when(itemOptionGroupRepository.findItemIdsWithRequiredGroup(any())).thenReturn(Set.of(1L));

        // when — 남은 숫자 0 때문에 주문이 막히면 안 된다
        orderStockService.deductOnOrderCreated(List.of(line(item, 2, black)));

        // then
        assertThat(black.getStockQty()).isEqualTo(8);
        assertThat(item.getStockQty()).isZero();
    }

    @Test
    void deductOnOrderCreated_무제한옵션값_차감하지않는다() {
        // given
        ProjectItem item = normalItem(1L, null);
        ItemOptionValue unlimited = optionValue(item, 200L, null);

        // when
        orderStockService.deductOnOrderCreated(List.of(line(item, 5, unlimited)));

        // then
        assertThat(unlimited.getStockQty()).isNull();
    }

    @Test
    void deductOnOrderCreated_같은상품이여러줄에나뉘어합계가재고를넘으면_INSUFFICIENT_STOCK() {
        // given — 줄 하나씩은 재고 5 안쪽이지만 합치면 6이다
        ProjectItem item = normalItem(1L, 5);
        ItemOptionValue black = optionValue(item, 200L, null);
        ItemOptionValue white = optionValue(item, 201L, null);

        // when & then
        assertOrderError(
                () -> orderStockService.deductOnOrderCreated(List.of(line(item, 3, black), line(item, 3, white))),
                OrderErrorType.INSUFFICIENT_STOCK
        );
    }

    @Test
    void deductOnOrderCreated_같은옵션값이여러줄에나뉘어합계가재고를넘으면_INSUFFICIENT_STOCK() {
        // given — 색상 블랙(재고 5)을 사이즈만 달리해 3개씩 두 줄 담았다
        ProjectItem item = normalItem(1L, null);
        ItemOptionValue black = optionValue(item, 200L, 5);
        ItemOptionValue small = optionValue(item, 300L, null);
        ItemOptionValue large = optionValue(item, 301L, null);

        // when & then
        assertOrderError(
                () -> orderStockService.deductOnOrderCreated(
                        List.of(line(item, 3, black, small), line(item, 3, black, large))
                ),
                OrderErrorType.INSUFFICIENT_STOCK
        );
    }

    @Test
    void deductOnOrderCreated_공동구매_달성수량도재고도바꾸지않는다() {
        // given
        ProjectItem item = groupbuyItem(1L, 100, 40);

        // when
        orderStockService.deductOnOrderCreated(List.of(line(item, 3)));

        // then — 입금이 확인돼야 달성으로 친다
        assertThat(item.getFundedQty()).isEqualTo(40);
        assertThat(item.getStockQty()).isNull();
    }

    // ---- 입금 확인 ----

    @Test
    void applyOnPaymentConfirmed_생성때차감한일반상품주문_재고를다시줄이지않는다() {
        // given — 주문 생성 때 10에서 7로 이미 줄었다
        ProjectItem item = normalItem(1L, 7);
        givenOrderItems(orderItem(item, 3));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when
        orderStockService.applyOnPaymentConfirmed(ORDER_ID, true);

        // then
        assertThat(item.getStockQty()).isEqualTo(7);
    }

    @Test
    void applyOnPaymentConfirmed_공동구매_달성수량을늘리고목표를넘겨도허용한다() {
        // given
        ProjectItem item = groupbuyItem(1L, 100, 98);
        givenOrderItems(orderItem(item, 3));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when
        orderStockService.applyOnPaymentConfirmed(ORDER_ID, true);

        // then
        assertThat(item.getFundedQty()).isEqualTo(101);
        assertThat(item.getStockQty()).isNull();
    }

    @Test
    void applyOnPaymentConfirmed_차감전에만들어진주문_입금확인때재고를줄인다() {
        // given — 재고 차감이 입금 확인 시점이던 때 만들어진 주문
        ProjectItem item = normalItem(1L, 100);
        ItemOptionValue engraving = optionValue(item, 200L, 10);
        OrderItem orderItem = orderItem(item, 2);
        givenOrderItems(orderItem);
        givenOptions(new OrderItemOption(orderItem, engraving, "각인", "추가", 500));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));
        when(itemOptionValueRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(engraving));

        // when
        orderStockService.applyOnPaymentConfirmed(ORDER_ID, false);

        // then
        assertThat(item.getStockQty()).isEqualTo(98);
        assertThat(engraving.getStockQty()).isEqualTo(8);
    }

    @Test
    void applyOnPaymentConfirmed_차감전에만들어진주문이재고부족_INSUFFICIENT_STOCK() {
        // given
        ProjectItem item = normalItem(1L, 2);
        givenOrderItems(orderItem(item, 3));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when & then
        assertOrderError(
                () -> orderStockService.applyOnPaymentConfirmed(ORDER_ID, false),
                OrderErrorType.INSUFFICIENT_STOCK
        );
        assertThat(item.getStockQty()).isEqualTo(2);
    }

    @Test
    void applyOnPaymentConfirmed_차감전에만들어진주문인데재고정보없음_STOCK_INFO_MISSING() {
        // given
        ProjectItem item = normalItem(1L, null);
        givenOrderItems(orderItem(item, 1));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when & then
        assertOrderError(
                () -> orderStockService.applyOnPaymentConfirmed(ORDER_ID, false),
                OrderErrorType.STOCK_INFO_MISSING
        );
    }

    @Test
    void applyOnPaymentConfirmed_주문항목없음_ORDER_ITEMS_EMPTY() {
        // given
        when(orderItemRepository.findAllByOrderIdOrderByProjectItemIdAsc(ORDER_ID)).thenReturn(List.of());

        // when & then
        assertOrderError(
                () -> orderStockService.applyOnPaymentConfirmed(ORDER_ID, true),
                OrderErrorType.ORDER_ITEMS_EMPTY
        );
        verifyNoInteractions(projectItemRepository, itemOptionValueRepository);
    }

    @Test
    void applyOnPaymentConfirmed_잠근결과에상품이없음_ITEM_NOT_FOUND() {
        // given — 주문 항목은 있는데 상품 행이 조회되지 않는다
        givenOrderItems(orderItem(normalItem(1L, 10), 1));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of());

        // when & then
        assertOrderError(
                () -> orderStockService.applyOnPaymentConfirmed(ORDER_ID, true),
                OrderErrorType.ITEM_NOT_FOUND
        );
    }

    @Test
    void applyOnPaymentConfirmed_상품을먼저id순으로잠그고_그다음옵션값을id순으로잠근다() {
        // given — 주문 항목이 상품 5, 상품 2 순서로 들어오고 옵션값은 300, 200 순서로 골랐다
        ProjectItem item5 = normalItem(5L, null);
        ProjectItem item2 = normalItem(2L, 10);
        ItemOptionValue value300 = optionValue(item5, 300L, 10);
        ItemOptionValue value200 = optionValue(item5, 200L, 10);
        OrderItem optionLine = orderItem(item5, 1);
        OrderItem plainLine = orderItem(item2, 1);
        givenOrderItems(optionLine, plainLine);
        givenOptions(
                new OrderItemOption(optionLine, value300, "사이즈", "L", 0),
                new OrderItemOption(optionLine, value200, "색상", "블랙", 0)
        );
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item2, item5));
        when(itemOptionValueRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(value200, value300));

        // when
        orderStockService.applyOnPaymentConfirmed(ORDER_ID, true);

        // then — 락 순서: 상품 → 옵션값, 각각 id 오름차순
        InOrder inOrder = inOrder(projectItemRepository, itemOptionValueRepository);
        inOrder.verify(projectItemRepository).findAllByIdInForUpdate(idsCaptor.capture());
        assertThat(idsCaptor.getValue()).containsExactly(2L, 5L);
        inOrder.verify(itemOptionValueRepository).findAllByIdInForUpdate(idsCaptor.capture());
        assertThat(idsCaptor.getValue()).containsExactly(200L, 300L);
    }

    // ---- 입금 전 취소: 복구 ----

    @Test
    void restoreOnCanceled_일반상품_차감했던상품재고를되돌린다() {
        // given
        ProjectItem item = normalItem(1L, 7);
        givenOrderItems(orderItem(item, 3));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when
        orderStockService.restoreOnCanceled(ORDER_ID);

        // then
        assertThat(item.getStockQty()).isEqualTo(10);
    }

    @Test
    void restoreOnCanceled_옵션을고른주문_주문당시고른옵션값과상품재고에되돌린다() {
        // given
        ProjectItem item = normalItem(1L, 98);
        ItemOptionValue engraving = optionValue(item, 200L, 8);
        ItemOptionValue unlimited = optionValue(item, 201L, null);
        OrderItem orderItem = orderItem(item, 2);
        givenOrderItems(orderItem);
        givenOptions(
                new OrderItemOption(orderItem, engraving, "각인", "추가", 500),
                new OrderItemOption(orderItem, unlimited, "포장", "선물 포장", 0)
        );
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));
        when(itemOptionValueRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(engraving, unlimited));

        // when
        orderStockService.restoreOnCanceled(ORDER_ID);

        // then — 무제한 옵션값은 되돌릴 숫자가 없다
        assertThat(item.getStockQty()).isEqualTo(100);
        assertThat(engraving.getStockQty()).isEqualTo(10);
        assertThat(unlimited.getStockQty()).isNull();
    }

    @Test
    void restoreOnCanceled_필수옵션상품_상품재고는비어있는채로두고옵션값만되돌린다() {
        // given
        ProjectItem item = normalItem(1L, null);
        ItemOptionValue black = optionValue(item, 200L, 8);
        OrderItem orderItem = orderItem(item, 2);
        givenOrderItems(orderItem);
        givenOptions(new OrderItemOption(orderItem, black, "색상", "블랙", 0));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));
        when(itemOptionValueRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(black));

        // when
        orderStockService.restoreOnCanceled(ORDER_ID);

        // then
        assertThat(item.getStockQty()).isNull();
        assertThat(black.getStockQty()).isEqualTo(10);
    }

    @Test
    void restoreOnCanceled_필수옵션상품에옛상품재고가남아있어도_상품재고는건드리지않는다() {
        // given
        ProjectItem item = normalItem(1L, 0);
        ItemOptionValue black = optionValue(item, 200L, 8);
        OrderItem orderItem = orderItem(item, 2);
        givenOrderItems(orderItem);
        givenOptions(new OrderItemOption(orderItem, black, "색상", "블랙", 0));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));
        when(itemOptionValueRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(black));
        when(itemOptionGroupRepository.findItemIdsWithRequiredGroup(any())).thenReturn(Set.of(1L));

        // when
        orderStockService.restoreOnCanceled(ORDER_ID);

        // then
        assertThat(item.getStockQty()).isZero();
        assertThat(black.getStockQty()).isEqualTo(10);
    }

    @Test
    void restoreOnCanceled_공동구매_입금전이라달성수량을건드리지않는다() {
        // given
        ProjectItem item = groupbuyItem(1L, 100, 40);
        givenOrderItems(orderItem(item, 3));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when
        orderStockService.restoreOnCanceled(ORDER_ID);

        // then
        assertThat(item.getFundedQty()).isEqualTo(40);
        assertThat(item.getStockQty()).isNull();
    }

    @Test
    void restoreOnCanceled_주문항목없음_ORDER_ITEMS_EMPTY() {
        // given
        when(orderItemRepository.findAllByOrderIdOrderByProjectItemIdAsc(ORDER_ID)).thenReturn(List.of());

        // when & then
        assertOrderError(() -> orderStockService.restoreOnCanceled(ORDER_ID), OrderErrorType.ORDER_ITEMS_EMPTY);
    }

    // ---- 환불 완료: 복구 ----

    @Test
    void restoreOnRefunded_일반상품_상품재고와고른옵션값재고를되돌린다() {
        // given
        ProjectItem item = normalItem(1L, 98);
        ItemOptionValue engraving = optionValue(item, 200L, 8);
        OrderItem orderItem = orderItem(item, 2);
        givenOrderItems(orderItem);
        givenOptions(new OrderItemOption(orderItem, engraving, "각인", "추가", 500));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));
        when(itemOptionValueRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(engraving));

        // when
        orderStockService.restoreOnRefunded(ORDER_ID, true);

        // then
        assertThat(item.getStockQty()).isEqualTo(100);
        assertThat(engraving.getStockQty()).isEqualTo(10);
    }

    @Test
    void restoreOnRefunded_공동구매_입금확인때늘린달성수량을줄인다() {
        // given
        ProjectItem item = groupbuyItem(1L, 100, 40);
        givenOrderItems(orderItem(item, 3));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when
        orderStockService.restoreOnRefunded(ORDER_ID, true);

        // then
        assertThat(item.getFundedQty()).isEqualTo(37);
        assertThat(item.getStockQty()).isNull();
    }

    @Test
    void restoreOnRefunded_공동구매달성수량이주문수량보다적으면_0에서멈춘다() {
        // given — 관리자가 달성 수량을 손으로 낮춰 두었다
        ProjectItem item = groupbuyItem(1L, 100, 2);
        givenOrderItems(orderItem(item, 3));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(item));

        // when
        orderStockService.restoreOnRefunded(ORDER_ID, true);

        // then
        assertThat(item.getFundedQty()).isZero();
    }

    @Test
    void restoreOnRefunded_재고차감기록이없는주문_일반재고는그대로두고달성수량만줄인다() {
        // given
        ProjectItem normal = normalItem(1L, 10);
        ProjectItem groupbuy = groupbuyItem(2L, 100, 40);
        givenOrderItems(orderItem(normal, 3), orderItem(groupbuy, 3));
        when(projectItemRepository.findAllByIdInForUpdate(any())).thenReturn(List.of(normal, groupbuy));

        // when
        orderStockService.restoreOnRefunded(ORDER_ID, false);

        // then
        assertThat(normal.getStockQty()).isEqualTo(10);
        assertThat(groupbuy.getFundedQty()).isEqualTo(37);
    }

    @Test
    void restoreOnRefunded_주문항목없음_ORDER_ITEMS_EMPTY() {
        // given
        when(orderItemRepository.findAllByOrderIdOrderByProjectItemIdAsc(ORDER_ID)).thenReturn(List.of());

        // when & then
        assertOrderError(() -> orderStockService.restoreOnRefunded(ORDER_ID, true), OrderErrorType.ORDER_ITEMS_EMPTY);
    }

    // ---- 일괄 처리용 잠금 ----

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

    private void givenOptions(OrderItemOption... options) {
        when(orderItemOptionRepository.findByOrderItemIdIn(any())).thenReturn(List.of(options));
    }

    private OrderPricingService.PriceLine line(ProjectItem item, int quantity, ItemOptionValue... selectedOptions) {
        return new OrderPricingService.PriceLine(item, List.of(selectedOptions), quantity, 10_000, 10_000 * quantity);
    }

    private void assertOrderError(ThrowingCallable call, OrderErrorType expected) {
        assertThatThrownBy(call)
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(expected);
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
