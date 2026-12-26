package com.example.cowmjucraft.domain.item.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.cowmjucraft.domain.item.dto.request.AdminItemFundedQtyAdjustRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemOptionValueStockAdjustRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemStockAdjustRequestDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminItemFundedQtyResponseDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminItemOptionValueStockResponseDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminItemStockResponseDto;
import com.example.cowmjucraft.domain.item.entity.ItemOptionGroup;
import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.exception.ItemErrorType;
import com.example.cowmjucraft.domain.item.exception.ItemException;
import com.example.cowmjucraft.domain.item.repository.ItemOptionGroupRepository;
import com.example.cowmjucraft.domain.item.repository.ItemOptionValueRepository;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AdminItemStockServiceTest {

    private static final Long ITEM_ID = 1L;
    private static final Long GROUP_ID = 10L;
    private static final Long VALUE_ID = 100L;

    @Mock
    private ProjectItemRepository projectItemRepository;
    @Mock
    private ItemOptionGroupRepository itemOptionGroupRepository;
    @Mock
    private ItemOptionValueRepository itemOptionValueRepository;

    private AdminItemStockService adminItemStockService;

    @BeforeEach
    void setUp() {
        adminItemStockService = new AdminItemStockService(
                projectItemRepository,
                itemOptionGroupRepository,
                itemOptionValueRepository
        );
    }

    // ---- 상품 재고 ----

    @Test
    void adjustStock_증가_현재재고에더한값을돌려준다() {
        // given
        ProjectItem item = normalItem(10);
        when(projectItemRepository.findByIdForUpdate(ITEM_ID)).thenReturn(Optional.of(item));

        // when
        AdminItemStockResponseDto response = adminItemStockService.adjustStock(ITEM_ID, new AdminItemStockAdjustRequestDto(5));

        // then
        assertThat(item.getStockQty()).isEqualTo(15);
        assertThat(response.itemId()).isEqualTo(ITEM_ID);
        assertThat(response.stockQty()).isEqualTo(15);
    }

    @Test
    void adjustStock_감소_0까지는허용한다() {
        // given
        ProjectItem item = normalItem(3);
        when(projectItemRepository.findByIdForUpdate(ITEM_ID)).thenReturn(Optional.of(item));

        // when
        AdminItemStockResponseDto response = adminItemStockService.adjustStock(ITEM_ID, new AdminItemStockAdjustRequestDto(-3));

        // then
        assertThat(response.stockQty()).isZero();
    }

    @Test
    void adjustStock_결과가음수_STOCK_BELOW_ZERO이고재고는그대로다() {
        // given
        ProjectItem item = normalItem(3);
        when(projectItemRepository.findByIdForUpdate(ITEM_ID)).thenReturn(Optional.of(item));

        // when & then
        assertItemError(
                () -> adminItemStockService.adjustStock(ITEM_ID, new AdminItemStockAdjustRequestDto(-4)),
                ItemErrorType.STOCK_BELOW_ZERO
        );
        assertThat(item.getStockQty()).isEqualTo(3);
    }

    @Test
    void adjustStock_delta가0_INVALID_STOCK_ADJUST_REQUEST이고상품을잠그지않는다() {
        // when & then
        assertItemError(
                () -> adminItemStockService.adjustStock(ITEM_ID, new AdminItemStockAdjustRequestDto(0)),
                ItemErrorType.INVALID_STOCK_ADJUST_REQUEST
        );
        verify(projectItemRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void adjustStock_공동구매상품_STOCK_ADJUST_NOT_SUPPORTED() {
        // given
        when(projectItemRepository.findByIdForUpdate(ITEM_ID)).thenReturn(Optional.of(groupbuyItem(40)));

        // when & then
        assertItemError(
                () -> adminItemStockService.adjustStock(ITEM_ID, new AdminItemStockAdjustRequestDto(1)),
                ItemErrorType.STOCK_ADJUST_NOT_SUPPORTED
        );
    }

    @Test
    void adjustStock_필수옵션상품_재고는옵션값단위라STOCK_ADJUST_NOT_SUPPORTED() {
        // given
        ProjectItem item = normalItem(null);
        when(projectItemRepository.findByIdForUpdate(ITEM_ID)).thenReturn(Optional.of(item));
        when(itemOptionGroupRepository.existsByItemIdAndRequiredTrue(ITEM_ID)).thenReturn(true);

        // when & then
        assertItemError(
                () -> adminItemStockService.adjustStock(ITEM_ID, new AdminItemStockAdjustRequestDto(1)),
                ItemErrorType.STOCK_ADJUST_NOT_SUPPORTED
        );
        assertThat(item.getStockQty()).isNull();
    }

    @Test
    void adjustStock_디지털저널_STOCK_ADJUST_NOT_SUPPORTED() {
        // given
        ProjectItem item = normalItem(null);
        ReflectionTestUtils.setField(item, "itemType", ItemType.DIGITAL_JOURNAL);
        when(projectItemRepository.findByIdForUpdate(ITEM_ID)).thenReturn(Optional.of(item));

        // when & then
        assertItemError(
                () -> adminItemStockService.adjustStock(ITEM_ID, new AdminItemStockAdjustRequestDto(1)),
                ItemErrorType.STOCK_ADJUST_NOT_SUPPORTED
        );
    }

    @Test
    void adjustStock_삭제된상품_ITEM_NOT_FOUND() {
        // given
        ProjectItem item = normalItem(10);
        item.softDelete(LocalDateTime.now());
        when(projectItemRepository.findByIdForUpdate(ITEM_ID)).thenReturn(Optional.of(item));

        // when & then
        assertItemError(
                () -> adminItemStockService.adjustStock(ITEM_ID, new AdminItemStockAdjustRequestDto(1)),
                ItemErrorType.ITEM_NOT_FOUND
        );
    }

    // ---- 공동구매 달성 수량 ----

    @Test
    void adjustFundedQty_현장결제분반영_달성수량이늘어난다() {
        // given
        ProjectItem item = groupbuyItem(40);
        when(projectItemRepository.findByIdForUpdate(ITEM_ID)).thenReturn(Optional.of(item));

        // when
        AdminItemFundedQtyResponseDto response =
                adminItemStockService.adjustFundedQty(ITEM_ID, new AdminItemFundedQtyAdjustRequestDto(10));

        // then
        assertThat(item.getFundedQty()).isEqualTo(50);
        assertThat(response.fundedQty()).isEqualTo(50);
    }

    @Test
    void adjustFundedQty_일반판매상품_STOCK_ADJUST_NOT_SUPPORTED() {
        // given
        when(projectItemRepository.findByIdForUpdate(ITEM_ID)).thenReturn(Optional.of(normalItem(10)));

        // when & then
        assertItemError(
                () -> adminItemStockService.adjustFundedQty(ITEM_ID, new AdminItemFundedQtyAdjustRequestDto(1)),
                ItemErrorType.STOCK_ADJUST_NOT_SUPPORTED
        );
    }

    @Test
    void adjustFundedQty_결과가음수_STOCK_BELOW_ZERO() {
        // given
        ProjectItem item = groupbuyItem(2);
        when(projectItemRepository.findByIdForUpdate(ITEM_ID)).thenReturn(Optional.of(item));

        // when & then
        assertItemError(
                () -> adminItemStockService.adjustFundedQty(ITEM_ID, new AdminItemFundedQtyAdjustRequestDto(-3)),
                ItemErrorType.STOCK_BELOW_ZERO
        );
        assertThat(item.getFundedQty()).isEqualTo(2);
    }

    // ---- 옵션값 재고 ----

    @Test
    void adjustOptionValueStock_delta_수량지정옵션값의재고를증감한다() {
        // given
        ItemOptionValue value = givenOptionValue(8);

        // when
        AdminItemOptionValueStockResponseDto response = adjustOptionValue(5, null);

        // then
        assertThat(value.getStockQty()).isEqualTo(13);
        assertThat(response.valueId()).isEqualTo(VALUE_ID);
        assertThat(response.stockQty()).isEqualTo(13);
    }

    @Test
    void adjustOptionValueStock_무제한옵션값에delta_STOCK_ADJUST_NOT_SUPPORTED() {
        // given
        ItemOptionValue value = givenOptionValue(null);

        // when & then
        assertItemError(() -> adjustOptionValue(5, null), ItemErrorType.STOCK_ADJUST_NOT_SUPPORTED);
        assertThat(value.getStockQty()).isNull();
    }

    @Test
    void adjustOptionValueStock_결과가음수_STOCK_BELOW_ZERO() {
        // given
        ItemOptionValue value = givenOptionValue(2);

        // when & then
        assertItemError(() -> adjustOptionValue(-3, null), ItemErrorType.STOCK_BELOW_ZERO);
        assertThat(value.getStockQty()).isEqualTo(2);
    }

    @Test
    void adjustOptionValueStock_unlimitedTrue_무제한으로전환한다() {
        // given
        ItemOptionValue value = givenOptionValue(8);

        // when
        AdminItemOptionValueStockResponseDto response = adjustOptionValue(null, true);

        // then
        assertThat(value.getStockQty()).isNull();
        assertThat(response.stockQty()).isNull();
    }

    @Test
    void adjustOptionValueStock_unlimitedFalse_무제한이면0에서시작한다() {
        // given
        ItemOptionValue value = givenOptionValue(null);

        // when
        AdminItemOptionValueStockResponseDto response = adjustOptionValue(null, false);

        // then
        assertThat(value.getStockQty()).isZero();
        assertThat(response.stockQty()).isZero();
    }

    @Test
    void adjustOptionValueStock_unlimitedFalse_이미수량지정이면재고를그대로둔다() {
        // given
        ItemOptionValue value = givenOptionValue(8);

        // when
        adjustOptionValue(null, false);

        // then
        assertThat(value.getStockQty()).isEqualTo(8);
    }

    @Test
    void adjustOptionValueStock_delta와unlimited를둘다보냄_INVALID_STOCK_ADJUST_REQUEST() {
        // when & then
        assertItemError(() -> adjustOptionValue(5, true), ItemErrorType.INVALID_STOCK_ADJUST_REQUEST);
        verify(itemOptionValueRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void adjustOptionValueStock_delta와unlimited가둘다없음_INVALID_STOCK_ADJUST_REQUEST() {
        // when & then
        assertItemError(() -> adjustOptionValue(null, null), ItemErrorType.INVALID_STOCK_ADJUST_REQUEST);
    }

    @Test
    void adjustOptionValueStock_다른상품의옵션그룹_OPTION_GROUP_NOT_BELONG_TO_ITEM() {
        // given
        ProjectItem otherItem = normalItem(10);
        ReflectionTestUtils.setField(otherItem, "id", 2L);
        when(itemOptionGroupRepository.findById(GROUP_ID)).thenReturn(Optional.of(group(otherItem, GROUP_ID)));

        // when & then
        assertItemError(() -> adjustOptionValue(5, null), ItemErrorType.OPTION_GROUP_NOT_BELONG_TO_ITEM);
        verify(itemOptionValueRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void adjustOptionValueStock_다른그룹의옵션값_OPTION_VALUE_NOT_BELONG_TO_GROUP() {
        // given
        ProjectItem item = normalItem(null);
        ItemOptionValue valueOfOtherGroup = new ItemOptionValue(group(item, 11L), "블랙", 0, 8, 0);
        ReflectionTestUtils.setField(valueOfOtherGroup, "id", VALUE_ID);
        when(itemOptionGroupRepository.findById(GROUP_ID)).thenReturn(Optional.of(group(item, GROUP_ID)));
        when(itemOptionValueRepository.findByIdForUpdate(VALUE_ID)).thenReturn(Optional.of(valueOfOtherGroup));

        // when & then
        assertItemError(() -> adjustOptionValue(5, null), ItemErrorType.OPTION_VALUE_NOT_BELONG_TO_GROUP);
        assertThat(valueOfOtherGroup.getStockQty()).isEqualTo(8);
    }

    private AdminItemOptionValueStockResponseDto adjustOptionValue(Integer delta, Boolean unlimited) {
        return adminItemStockService.adjustOptionValueStock(
                ITEM_ID, GROUP_ID, VALUE_ID, new AdminItemOptionValueStockAdjustRequestDto(delta, unlimited)
        );
    }

    private ItemOptionValue givenOptionValue(Integer stockQty) {
        ItemOptionGroup group = group(normalItem(null), GROUP_ID);
        ItemOptionValue value = new ItemOptionValue(group, "블랙", 0, stockQty, 0);
        ReflectionTestUtils.setField(value, "id", VALUE_ID);
        when(itemOptionGroupRepository.findById(GROUP_ID)).thenReturn(Optional.of(group));
        when(itemOptionValueRepository.findByIdForUpdate(VALUE_ID)).thenReturn(Optional.of(value));
        return value;
    }

    private void assertItemError(ThrowingCallable call, ItemErrorType expected) {
        assertThatThrownBy(call)
                .isInstanceOf(ItemException.class)
                .extracting(exception -> ((ItemException) exception).getErrorCode())
                .isEqualTo(expected);
    }

    private ItemOptionGroup group(ProjectItem item, Long id) {
        ItemOptionGroup group = new ItemOptionGroup(item, "색상", true, 0);
        ReflectionTestUtils.setField(group, "id", id);
        return group;
    }

    private ProjectItem normalItem(Integer stockQty) {
        ProjectItem item = new ProjectItem(
                null, "머그컵", "summary", "description", 12_000,
                ItemSaleType.NORMAL, ItemStatus.OPEN, ItemType.PHYSICAL, "thumb.png",
                null, null, null, stockQty
        );
        ReflectionTestUtils.setField(item, "id", ITEM_ID);
        return item;
    }

    private ProjectItem groupbuyItem(int fundedQty) {
        ProjectItem item = new ProjectItem(
                null, "공동구매 상품", "summary", "description", 10_000,
                ItemSaleType.GROUPBUY, ItemStatus.OPEN, ItemType.PHYSICAL, "thumb.png",
                null, 100, fundedQty, null
        );
        ReflectionTestUtils.setField(item, "id", ITEM_ID);
        return item;
    }
}
