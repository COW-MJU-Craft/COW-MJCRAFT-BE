package com.example.cowmjucraft.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.cowmjucraft.domain.item.dto.request.AdminItemFundedQtyAdjustRequestDto;
import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.service.AdminItemStockService;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.order.service.AdminOrderPaymentService;
import com.example.cowmjucraft.domain.order.service.AdminOrderQueryService;
import com.example.cowmjucraft.domain.order.service.AdminOrderRefundService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.support.StockTestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 이슈 #214 — 환불이 끝나면 재고와 공동구매 달성 수량이 돌아오는지 실제 DB에서 확인한다.
 */
@SpringBootTest
class RefundStockRestoreIntegrationTest {

    @Autowired
    private StockTestFixtures fixtures;
    @Autowired
    private AdminOrderPaymentService adminOrderPaymentService;
    @Autowired
    private AdminOrderQueryService adminOrderQueryService;
    @Autowired
    private AdminOrderRefundService adminOrderRefundService;
    @Autowired
    private AdminItemStockService adminItemStockService;
    @Autowired
    private OrderRepository orderRepository;

    @BeforeEach
    void setUp() {
        fixtures.ensureOrderPolicy();
    }

    @Test
    void confirmRefund_환불요청때는그대로이고_환불완료때재고가돌아온다() {
        // given — 재고 10, 3개 주문이 입금 확인됐다
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        Long orderId = paidOrder(fixtures.order(fixtures.line(item, 3)));

        // when — 환불 요청
        adminOrderQueryService.cancelOrder(orderId, "환불 요청");

        // then — 아직 환불이 끝나지 않았으므로 재고를 풀지 않는다
        assertThat(fixtures.stock(item)).isEqualTo(7);

        // when — 환불 완료
        adminOrderRefundService.confirmRefund(orderId);

        // then
        assertThat(fixtures.stock(item)).isEqualTo(10);
        assertThat(orderRepository.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.REFUNDED);
    }

    @Test
    void confirmRefund_이미환불완료된주문을다시처리해도_재고가두번돌아오지않는다() {
        // given
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        Long orderId = refundRequestedOrder(fixtures.order(fixtures.line(item, 3)));
        adminOrderRefundService.confirmRefund(orderId);

        // when & then
        assertThatThrownBy(() -> adminOrderRefundService.confirmRefund(orderId))
                .isInstanceOf(OrderException.class);
        assertThat(fixtures.stock(item)).isEqualTo(10);
    }

    @Test
    void confirmRefund_돌아온재고는_다시주문할수있다() {
        // given — 재고 3개가 전부 팔렸다
        ProjectItem item = fixtures.normalItem(fixtures.project(), 3);
        Long orderId = refundRequestedOrder(fixtures.order(fixtures.line(item, 3)));
        assertThatThrownBy(() -> fixtures.order(fixtures.line(item, 1))).isInstanceOf(OrderException.class);

        // when
        adminOrderRefundService.confirmRefund(orderId);

        // then
        fixtures.order(fixtures.line(item, 2));
        assertThat(fixtures.stock(item)).isEqualTo(1);
    }

    @Test
    void confirmRefund_옵션을고른주문은_주문당시고른옵션값과상품재고에되돌린다() {
        // given — 필수 옵션 상품(옵션값 재고 5)과, 선택 옵션이 있는 상품(상품 재고 10, 각인 재고 4)
        Project project = fixtures.project();
        ProjectItem requiredOptionItem = fixtures.normalItem(project, null);
        ItemOptionValue black = fixtures.optionValue(requiredOptionItem, true, 5);
        ItemOptionValue white = fixtures.optionValue(requiredOptionItem, false, 5);
        ProjectItem optionalOptionItem = fixtures.normalItem(project, 10);
        ItemOptionValue engraving = fixtures.optionValue(optionalOptionItem, false, 4);
        Long orderId = refundRequestedOrder(fixtures.order(
                fixtures.line(requiredOptionItem, 2, black),
                fixtures.line(optionalOptionItem, 3, engraving)
        ));
        assertThat(fixtures.optionStock(black)).isEqualTo(3);
        assertThat(fixtures.stock(optionalOptionItem)).isEqualTo(7);
        assertThat(fixtures.optionStock(engraving)).isEqualTo(1);

        // when
        adminOrderRefundService.confirmRefund(orderId);

        // then — 고르지 않은 옵션값(white)은 그대로다
        assertThat(fixtures.optionStock(black)).isEqualTo(5);
        assertThat(fixtures.optionStock(white)).isEqualTo(5);
        assertThat(fixtures.stock(requiredOptionItem)).isNull();
        assertThat(fixtures.stock(optionalOptionItem)).isEqualTo(10);
        assertThat(fixtures.optionStock(engraving)).isEqualTo(4);
    }

    @Test
    void confirmRefund_공동구매는_달성수량이환불완료때줄어든다() {
        // given — 두 주문(3개, 4개)이 입금 확인돼 달성 수량 7
        ProjectItem groupbuy = fixtures.groupbuyItem(fixtures.project(), 100);
        Long refunded = paidOrder(fixtures.order(fixtures.line(groupbuy, 3)));
        paidOrder(fixtures.order(fixtures.line(groupbuy, 4)));
        assertThat(fixtures.funded(groupbuy)).isEqualTo(7);

        // when — 환불 요청만으로는 줄지 않는다
        adminOrderQueryService.cancelOrder(refunded, "환불 요청");
        assertThat(fixtures.funded(groupbuy)).isEqualTo(7);
        adminOrderRefundService.confirmRefund(refunded);

        // then
        assertThat(fixtures.funded(groupbuy)).isEqualTo(4);
        assertThat(fixtures.stock(groupbuy)).isNull();
    }

    @Test
    void confirmRefund_관리자가달성수량을낮춰둔공동구매도_0아래로내려가지않는다() {
        // given — 달성 수량 3인 상태에서 관리자가 손으로 2를 뺐다
        ProjectItem groupbuy = fixtures.groupbuyItem(fixtures.project(), 100);
        Long orderId = refundRequestedOrder(fixtures.order(fixtures.line(groupbuy, 3)));
        adminItemStockService.adjustFundedQty(groupbuy.getId(), new AdminItemFundedQtyAdjustRequestDto(-2));
        assertThat(fixtures.funded(groupbuy)).isEqualTo(1);

        // when
        adminOrderRefundService.confirmRefund(orderId);

        // then
        assertThat(fixtures.funded(groupbuy)).isZero();
    }

    @Test
    void confirmRefund_차감전에만들어져입금확인때재고를줄인주문도_환불하면돌아온다() {
        // given — 배포 전에 만들어진 주문이 배포 후 입금 확인되며 재고를 줄였다
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        Long orderId = refundRequestedOrder(fixtures.legacyOrder(fixtures.line(item, 3)));
        assertThat(fixtures.stock(item)).isEqualTo(7);

        // when
        adminOrderRefundService.confirmRefund(orderId);

        // then
        assertThat(fixtures.stock(item)).isEqualTo(10);
    }

    private Long paidOrder(Long orderId) {
        adminOrderPaymentService.confirmPaid(orderId);
        return orderId;
    }

    private Long refundRequestedOrder(Long orderId) {
        paidOrder(orderId);
        adminOrderQueryService.cancelOrder(orderId, "환불 요청");
        return orderId;
    }
}
