package com.example.cowmjucraft.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.cowmjucraft.domain.item.dto.request.AdminItemFundedQtyAdjustRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemOptionValueStockAdjustRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemOptionValueUpdateRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemStockAdjustRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminProjectItemUpdateRequestDto;
import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.exception.ItemErrorType;
import com.example.cowmjucraft.domain.item.exception.ItemException;
import com.example.cowmjucraft.domain.item.service.AdminItemOptionService;
import com.example.cowmjucraft.domain.item.service.AdminItemService;
import com.example.cowmjucraft.domain.item.service.AdminItemStockService;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.order.service.AdminOrderPaymentService;
import com.example.cowmjucraft.domain.order.service.AdminProjectOrderService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.support.StockTestFixtures;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 이슈 #215 — 관리자 수정이 재고를 덮어쓰지 않는지, 재고 조정 API가 증감으로 동작하는지 실제 DB에서 확인한다.
 */
@SpringBootTest
class StockAdjustIntegrationTest {

    @Autowired
    private StockTestFixtures fixtures;
    @Autowired
    private AdminItemService adminItemService;
    @Autowired
    private AdminItemOptionService adminItemOptionService;
    @Autowired
    private AdminItemStockService adminItemStockService;
    @Autowired
    private AdminOrderPaymentService adminOrderPaymentService;
    @Autowired
    private AdminProjectOrderService adminProjectOrderService;
    @Autowired
    private OrderRepository orderRepository;

    @BeforeEach
    void setUp() {
        fixtures.ensureOrderPolicy();
    }

    @Test
    void update_수정화면을열어둔사이결제확정된차감분을_덮어쓰지않는다() {
        // given — 관리자가 재고 10을 보고 수정 화면을 열어 둔 사이, 3개 주문이 결제확정돼 7이 됐다
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        adminOrderPaymentService.confirmPaid(fixtures.order(fixtures.line(item, 3)));
        assertThat(fixtures.stock(item)).isEqualTo(7);

        // when — 관리자가 상품 설명만 고쳐 저장한다 (수정 요청에는 재고가 실려 오지 않는다)
        adminItemService.update(item.getId(), normalUpdateRequest("설명을 고쳤습니다"));

        // then
        assertThat(fixtures.stock(item)).isEqualTo(7);
    }

    @Test
    void adjustStock_증감량으로조정하고_음수가되는조정은거부한다() {
        // given
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);

        // when
        Integer increased = adminItemStockService.adjustStock(item.getId(), new AdminItemStockAdjustRequestDto(5)).stockQty();
        Integer decreased = adminItemStockService.adjustStock(item.getId(), new AdminItemStockAdjustRequestDto(-2)).stockQty();

        // then
        assertThat(increased).isEqualTo(15);
        assertThat(decreased).isEqualTo(13);
        assertThatThrownBy(() -> adminItemStockService.adjustStock(item.getId(), new AdminItemStockAdjustRequestDto(-14)))
                .isInstanceOf(ItemException.class)
                .extracting(exception -> ((ItemException) exception).getErrorCode())
                .isEqualTo(ItemErrorType.STOCK_BELOW_ZERO);
        assertThat(fixtures.stock(item)).isEqualTo(13);
    }

    @Test
    void adjustStock_필수옵션상품과공동구매는_상품재고조정을거부한다() {
        // given
        Project project = fixtures.project();
        ProjectItem optionItem = fixtures.normalItem(project, null);
        fixtures.optionValue(optionItem, true, 5);
        ProjectItem groupbuy = fixtures.groupbuyItem(project, 100);

        // when & then
        for (ProjectItem item : List.of(optionItem, groupbuy)) {
            assertThatThrownBy(() -> adminItemStockService.adjustStock(item.getId(), new AdminItemStockAdjustRequestDto(1)))
                    .isInstanceOf(ItemException.class)
                    .extracting(exception -> ((ItemException) exception).getErrorCode())
                    .isEqualTo(ItemErrorType.STOCK_ADJUST_NOT_SUPPORTED);
        }
    }

    @Test
    void adjustFundedQty_입금확인으로쌓인달성수량위에_증감이얹힌다() {
        // given — 사이트 주문 3개가 입금 확인됐다
        ProjectItem groupbuy = fixtures.groupbuyItem(fixtures.project(), 100);
        adminOrderPaymentService.confirmPaid(fixtures.order(fixtures.line(groupbuy, 3)));

        // when — 현장 결제 10개를 반영한다
        Integer adjusted = adminItemStockService
                .adjustFundedQty(groupbuy.getId(), new AdminItemFundedQtyAdjustRequestDto(10)).fundedQty();

        // then
        assertThat(adjusted).isEqualTo(13);
        assertThat(fixtures.funded(groupbuy)).isEqualTo(13);
    }

    @Test
    void updateOptionValue_재고를건드리지않고_재고는조정API로만바뀐다() {
        // given
        ProjectItem item = fixtures.normalItem(fixtures.project(), null);
        ItemOptionValue value = fixtures.optionValue(item, true, 10);
        Long groupId = value.getOptionGroup().getId();
        adminOrderPaymentService.confirmPaid(fixtures.order(fixtures.line(item, 4, value)));
        assertThat(fixtures.optionStock(value)).isEqualTo(6);

        // when — 이름만 고친다
        adminItemOptionService.updateOptionValue(
                item.getId(), groupId, value.getId(), new AdminItemOptionValueUpdateRequestDto("새 이름", 0, 0)
        );

        // then
        assertThat(fixtures.optionStock(value)).isEqualTo(6);

        // when — 무제한으로 바꿨다가 다시 수량 지정으로 돌린 뒤 채운다
        adjustOptionValue(item, groupId, value, null, true);
        assertThat(fixtures.optionStock(value)).isNull();
        adjustOptionValue(item, groupId, value, null, false);
        assertThat(fixtures.optionStock(value)).isZero();
        adjustOptionValue(item, groupId, value, 20, null);

        // then
        assertThat(fixtures.optionStock(value)).isEqualTo(20);
    }

    @Test
    void update_주문이있는상품의판매유형변경은거부하고_주문이없으면허용한다() {
        // given
        Project project = fixtures.project();
        ProjectItem ordered = fixtures.normalItem(project, 10);
        ProjectItem untouched = fixtures.normalItem(project, 10);
        fixtures.order(fixtures.line(ordered, 1));

        // when & then — 주문이 있으면 409
        assertThatThrownBy(() -> adminItemService.update(ordered.getId(), groupbuyUpdateRequest()))
                .isInstanceOf(ItemException.class)
                .extracting(exception -> ((ItemException) exception).getErrorCode())
                .isEqualTo(ItemErrorType.SALE_TYPE_CHANGE_NOT_ALLOWED);
        assertThat(fixtures.stock(ordered)).isEqualTo(10);

        // when — 주문이 없는 상품은 공동구매로 바꿨다가 다시 일반 판매로 돌릴 수 있다
        adminItemService.update(untouched.getId(), groupbuyUpdateRequest());
        assertThat(fixtures.stock(untouched)).isNull();
        assertThat(fixtures.funded(untouched)).isZero();
        adminItemService.update(untouched.getId(), normalUpdateRequest("설명"));

        // then — 일반 판매로 돌아오면 재고는 0에서 시작한다
        assertThat(fixtures.stock(untouched)).isZero();
    }

    @Test
    void advanceOrderStatuses_입금대기주문여러건을일괄결제확정하면_전부차감된다() {
        // given — 주문 두 건이 상품을 서로 반대 순서로 담고 있다
        Project project = fixtures.project();
        ProjectItem first = fixtures.normalItem(project, 10);
        ProjectItem second = fixtures.normalItem(project, 10);
        Long orderA = fixtures.order(fixtures.line(first, 1), fixtures.line(second, 2));
        Long orderB = fixtures.order(fixtures.line(second, 3), fixtures.line(first, 4));

        // when
        adminProjectOrderService.advanceOrderStatuses(project.getId(), List.of(orderA, orderB));

        // then
        assertThat(fixtures.stock(first)).isEqualTo(5);
        assertThat(fixtures.stock(second)).isEqualTo(5);
        assertThat(orderRepository.findById(orderA).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(orderRepository.findById(orderB).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
    }

    private void adjustOptionValue(ProjectItem item, Long groupId, ItemOptionValue value, Integer delta, Boolean unlimited) {
        adminItemStockService.adjustOptionValueStock(
                item.getId(), groupId, value.getId(), new AdminItemOptionValueStockAdjustRequestDto(delta, unlimited)
        );
    }

    private AdminProjectItemUpdateRequestDto normalUpdateRequest(String description) {
        return new AdminProjectItemUpdateRequestDto(
                "일반 상품", "요약", description, 1000,
                ItemSaleType.NORMAL, ItemStatus.OPEN, "thumb.png", null, ItemType.PHYSICAL, null
        );
    }

    private AdminProjectItemUpdateRequestDto groupbuyUpdateRequest() {
        return new AdminProjectItemUpdateRequestDto(
                "일반 상품", "요약", "설명", 1000,
                ItemSaleType.GROUPBUY, ItemStatus.OPEN, "thumb.png", 100, ItemType.PHYSICAL, null
        );
    }
}
