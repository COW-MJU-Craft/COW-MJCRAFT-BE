package com.example.cowmjucraft.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.order.service.AdminOrderPaymentService;
import com.example.cowmjucraft.domain.order.service.AdminOrderQueryService;
import com.example.cowmjucraft.domain.order.service.OrderAutoCancelService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.support.StockTestFixtures;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 이슈 #213 — 재고를 주문 생성 때 잡아 초과 주문을 막고, 입금 전 취소 때 되돌리는 흐름을 실제 DB에서 확인한다.
 */
@SpringBootTest
class OrderStockFlowIntegrationTest {

    @Autowired
    private StockTestFixtures fixtures;
    @Autowired
    private AdminOrderPaymentService adminOrderPaymentService;
    @Autowired
    private AdminOrderQueryService adminOrderQueryService;
    @Autowired
    private OrderAutoCancelService orderAutoCancelService;
    @Autowired
    private OrderRepository orderRepository;

    @BeforeEach
    void setUp() {
        fixtures.ensureOrderPolicy();
    }

    @Test
    void createOrder_재고가3개인상품을2개씩두번주문하면_두번째주문은거절된다() {
        // given
        ProjectItem item = fixtures.normalItem(fixtures.project(), 3);

        // when — 첫 주문은 입금 전이다
        Long first = fixtures.order(fixtures.line(item, 2));

        // then — 입금 전이어도 재고는 이미 잡혀 있어, 남은 1개를 넘는 주문은 받지 않는다
        assertThat(fixtures.stock(item)).isEqualTo(1);
        assertThatThrownBy(() -> fixtures.order(fixtures.line(item, 2)))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.INSUFFICIENT_STOCK);
        assertThat(fixtures.stock(item)).isEqualTo(1);
        assertThat(order(first).getStockDeductedAt()).isNotNull();
    }

    @Test
    void confirmPaid_주문생성때줄인재고를_입금확인때다시줄이지않는다() {
        // given
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        Long orderId = fixtures.order(fixtures.line(item, 3));
        LocalDateTime deductedAtCreation = order(orderId).getStockDeductedAt();

        // when
        adminOrderPaymentService.confirmPaid(orderId);

        // then
        assertThat(fixtures.stock(item)).isEqualTo(7);
        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(order(orderId).getStockDeductedAt()).isEqualTo(deductedAtCreation);
    }

    @Test
    void cancelOrder_입금전취소하면재고가돌아오고_다시취소해도두번돌아오지않는다() {
        // given
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        Long orderId = fixtures.order(fixtures.line(item, 3));
        assertThat(fixtures.stock(item)).isEqualTo(7);

        // when
        adminOrderQueryService.cancelOrder(orderId, "단순 변심");

        // then
        assertThat(fixtures.stock(item)).isEqualTo(10);
        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.CANCELED);
        assertThatThrownBy(() -> adminOrderQueryService.cancelOrder(orderId, "다시 취소"))
                .isInstanceOf(OrderException.class);
        assertThat(fixtures.stock(item)).isEqualTo(10);
    }

    @Test
    void cancelIfExpired_입금기한이지나자동취소되면_재고가돌아온다() {
        // given
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        Long orderId = fixtures.order(fixtures.line(item, 4));
        LocalDateTime afterDeadline = order(orderId).getDepositDeadline().plusMinutes(1);

        // when
        boolean canceled = orderAutoCancelService.cancelIfExpired(orderId, afterDeadline);

        // then
        assertThat(canceled).isTrue();
        assertThat(fixtures.stock(item)).isEqualTo(10);
        // 이미 취소된 주문은 다시 돌려도 재고를 한 번 더 되돌리지 않는다
        assertThat(orderAutoCancelService.cancelIfExpired(orderId, afterDeadline)).isFalse();
        assertThat(fixtures.stock(item)).isEqualTo(10);
    }

    @Test
    void createOrder_필수옵션상품은옵션값재고를줄이고_취소하면그옵션값에되돌린다() {
        // given — 상품 재고는 비어 있고 옵션값으로 재고를 관리한다
        ProjectItem item = fixtures.normalItem(fixtures.project(), null);
        ItemOptionValue black = fixtures.optionValue(item, true, 5);

        // when
        Long orderId = fixtures.order(fixtures.line(item, 2, black));

        // then
        assertThat(fixtures.optionStock(black)).isEqualTo(3);
        assertThat(fixtures.stock(item)).isNull();
        assertThatThrownBy(() -> fixtures.order(fixtures.line(item, 4, black)))
                .isInstanceOf(OrderException.class);

        // when
        adminOrderQueryService.cancelOrder(orderId, null);

        // then
        assertThat(fixtures.optionStock(black)).isEqualTo(5);
        assertThat(fixtures.stock(item)).isNull();
    }

    @Test
    void createOrder_필수옵션상품에옛상품재고0이남아있어도_옵션값재고로주문을받는다() {
        // given — 재고 0인 상품에 필수 옵션 그룹을 붙였다. 상품을 다시 저장하기 전이라 상품 재고 0이 남아 있다.
        ProjectItem item = fixtures.normalItem(fixtures.project(), 0);
        ItemOptionValue black = fixtures.optionValue(item, true, 5);

        // when
        fixtures.order(fixtures.line(item, 2, black));

        // then
        assertThat(fixtures.optionStock(black)).isEqualTo(3);
        assertThat(fixtures.stock(item)).isZero();
    }

    @Test
    void createOrder_선택옵션을고른주문은_상품재고와옵션값재고를둘다줄이고둘다되돌린다() {
        // given — 상품 재고 10, 선택 옵션(각인) 재고 4, 무제한 선택 옵션(포장)
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        ItemOptionValue engraving = fixtures.optionValue(item, false, 4);
        ItemOptionValue wrapping = fixtures.optionValue(item, false, null);

        // when — 옵션 없이 1개, 각인+포장으로 3개
        fixtures.order(fixtures.line(item, 1));
        Long withOptions = fixtures.order(fixtures.line(item, 3, engraving, wrapping));

        // then — 옵션을 골라도 상품 재고가 줄어든다
        assertThat(fixtures.stock(item)).isEqualTo(6);
        assertThat(fixtures.optionStock(engraving)).isEqualTo(1);
        assertThat(fixtures.optionStock(wrapping)).isNull();

        // when
        adminOrderQueryService.cancelOrder(withOptions, null);

        // then
        assertThat(fixtures.stock(item)).isEqualTo(9);
        assertThat(fixtures.optionStock(engraving)).isEqualTo(4);
        assertThat(fixtures.optionStock(wrapping)).isNull();
    }

    @Test
    void createOrder_여러상품중하나라도재고가부족하면_앞선상품의차감도함께취소된다() {
        // given
        Project project = fixtures.project();
        ProjectItem enough = fixtures.normalItem(project, 10);
        ProjectItem shortage = fixtures.normalItem(project, 1);

        // when & then
        assertThatThrownBy(() -> fixtures.order(fixtures.line(enough, 5), fixtures.line(shortage, 2)))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.INSUFFICIENT_STOCK);
        assertThat(fixtures.stock(enough)).isEqualTo(10);
        assertThat(fixtures.stock(shortage)).isEqualTo(1);
    }

    @Test
    void 공동구매는주문생성과입금전취소에서_달성수량이바뀌지않고_입금확인때늘어난다() {
        // given
        ProjectItem groupbuy = fixtures.groupbuyItem(fixtures.project(), 100);

        // when
        Long canceled = fixtures.order(fixtures.line(groupbuy, 2));
        Long paid = fixtures.order(fixtures.line(groupbuy, 3));

        // then — 주문만으로는 달성으로 치지 않는다
        assertThat(fixtures.funded(groupbuy)).isZero();

        // when
        adminOrderQueryService.cancelOrder(canceled, null);
        adminOrderPaymentService.confirmPaid(paid);

        // then
        assertThat(fixtures.funded(groupbuy)).isEqualTo(3);
        assertThat(fixtures.stock(groupbuy)).isNull();
    }

    @Test
    void confirmPaid_차감전에만들어진주문은_입금확인때재고를줄인다() {
        // given — 배포 전에 만들어져 재고를 아직 줄이지 않은 입금 대기 주문
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        Long orderId = fixtures.legacyOrder(fixtures.line(item, 3));
        assertThat(fixtures.stock(item)).isEqualTo(10);
        assertThat(order(orderId).getStockDeductedAt()).isNull();

        // when
        adminOrderPaymentService.confirmPaid(orderId);

        // then
        assertThat(fixtures.stock(item)).isEqualTo(7);
        assertThat(order(orderId).getStockDeductedAt()).isNotNull();
    }

    @Test
    void confirmPaid_차감전에만들어진주문이재고부족이면_거절하고입금대기로남는다() {
        // given — 배포 전 주문 두 건이 재고 3개를 2개씩 나눠 갖고 있다
        ProjectItem item = fixtures.normalItem(fixtures.project(), 3);
        Long first = fixtures.legacyOrder(fixtures.line(item, 2));
        Long second = fixtures.legacyOrder(fixtures.line(item, 2));
        adminOrderPaymentService.confirmPaid(first);

        // when & then
        assertThatThrownBy(() -> adminOrderPaymentService.confirmPaid(second))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.INSUFFICIENT_STOCK);
        assertThat(fixtures.stock(item)).isEqualTo(1);
        assertThat(order(second).getStatus()).isEqualTo(OrderStatus.PENDING_DEPOSIT);
    }

    @Test
    void cancelOrder_차감전에만들어진입금대기주문은_줄인재고가없으므로되돌리지않는다() {
        // given
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        Long orderId = fixtures.legacyOrder(fixtures.line(item, 3));

        // when
        adminOrderQueryService.cancelOrder(orderId, null);

        // then — 되돌리면 재고가 13으로 부풀어 오른다
        assertThat(fixtures.stock(item)).isEqualTo(10);
    }

    private Order order(Long orderId) {
        return orderRepository.findById(orderId).orElseThrow();
    }
}
