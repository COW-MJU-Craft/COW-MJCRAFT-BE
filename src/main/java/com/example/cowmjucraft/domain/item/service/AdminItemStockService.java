package com.example.cowmjucraft.domain.item.service;

import com.example.cowmjucraft.domain.item.dto.request.AdminItemFundedQtyAdjustRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemOptionValueStockAdjustRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemStockAdjustRequestDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminItemFundedQtyResponseDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminItemOptionValueStockResponseDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminItemStockResponseDto;
import com.example.cowmjucraft.domain.item.entity.ItemOptionGroup;
import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.exception.ItemErrorType;
import com.example.cowmjucraft.domain.item.exception.ItemException;
import com.example.cowmjucraft.domain.item.repository.ItemOptionGroupRepository;
import com.example.cowmjucraft.domain.item.repository.ItemOptionValueRepository;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 관리자의 수량 조정. 상품 재고·옵션값 재고·공동구매 달성 수량을 바꾸는 유일한 관리자 경로다.
 *
 * <p>절대값이 아니라 증감량을 받는다 — 관리자가 화면을 열어둔 사이 주문이 들어와도, 그 차감분 위에
 * 증감이 얹힐 뿐 덮어쓰지 않는다. 대상 행은 잠그고 읽는다.
 */
@Service
@RequiredArgsConstructor
public class AdminItemStockService {

    private final ProjectItemRepository projectItemRepository;
    private final ItemOptionGroupRepository itemOptionGroupRepository;
    private final ItemOptionValueRepository itemOptionValueRepository;

    @Transactional
    public AdminItemStockResponseDto adjustStock(Long itemId, AdminItemStockAdjustRequestDto request) {
        int delta = requireNonZeroDelta(request.delta());
        ProjectItem item = findItemForUpdate(itemId);

        // 상품 재고를 쓰는 건 일반 판매 실물 상품 중 필수 옵션이 없는 것뿐이다.
        // 공동구매는 달성 수량으로, 필수 옵션 상품은 옵션값 재고로 관리한다.
        if (item.getItemType() == ItemType.DIGITAL_JOURNAL
                || item.getSaleType() != ItemSaleType.NORMAL
                || itemOptionGroupRepository.existsByItemIdAndRequiredTrue(itemId)) {
            throw new ItemException(ItemErrorType.STOCK_ADJUST_NOT_SUPPORTED, "itemId=" + itemId);
        }

        int adjusted = applyDelta(item.getStockQty() == null ? 0 : item.getStockQty(), delta, "itemId=" + itemId);
        item.updateStockQty(adjusted);
        return new AdminItemStockResponseDto(item.getId(), adjusted);
    }

    @Transactional
    public AdminItemFundedQtyResponseDto adjustFundedQty(Long itemId, AdminItemFundedQtyAdjustRequestDto request) {
        int delta = requireNonZeroDelta(request.delta());
        ProjectItem item = findItemForUpdate(itemId);

        if (item.getSaleType() != ItemSaleType.GROUPBUY) {
            throw new ItemException(ItemErrorType.STOCK_ADJUST_NOT_SUPPORTED, "itemId=" + itemId);
        }

        int adjusted = applyDelta(item.getFundedQty() == null ? 0 : item.getFundedQty(), delta, "itemId=" + itemId);
        item.updateFundedQty(adjusted);
        return new AdminItemFundedQtyResponseDto(item.getId(), adjusted);
    }

    @Transactional
    public AdminItemOptionValueStockResponseDto adjustOptionValueStock(
            Long itemId,
            Long groupId,
            Long valueId,
            AdminItemOptionValueStockAdjustRequestDto request
    ) {
        boolean hasDelta = request.delta() != null;
        boolean hasUnlimited = request.unlimited() != null;
        if (hasDelta == hasUnlimited) {
            throw new ItemException(
                    ItemErrorType.INVALID_STOCK_ADJUST_REQUEST,
                    "delta와 unlimited 중 하나만 보내야 합니다."
            );
        }

        ItemOptionGroup group = itemOptionGroupRepository.findById(groupId)
                .orElseThrow(() -> new ItemException(ItemErrorType.OPTION_GROUP_NOT_FOUND));
        if (!group.getItem().getId().equals(itemId)) {
            throw new ItemException(
                    ItemErrorType.OPTION_GROUP_NOT_BELONG_TO_ITEM,
                    "itemId=" + itemId + ", groupId=" + groupId
            );
        }
        ItemOptionValue value = itemOptionValueRepository.findByIdForUpdate(valueId)
                .orElseThrow(() -> new ItemException(ItemErrorType.OPTION_VALUE_NOT_FOUND));
        if (!value.getOptionGroup().getId().equals(groupId)) {
            throw new ItemException(
                    ItemErrorType.OPTION_VALUE_NOT_BELONG_TO_GROUP,
                    "groupId=" + groupId + ", valueId=" + valueId
            );
        }

        if (hasUnlimited) {
            if (request.unlimited()) {
                value.updateStockQty(null);
            } else if (value.getStockQty() == null) {
                // 무제한 → 수량 지정: 0에서 시작하고, 이후 증감으로 채운다. 이미 수량 지정이면 그대로 둔다.
                value.updateStockQty(0);
            }
            return new AdminItemOptionValueStockResponseDto(value.getId(), value.getStockQty());
        }

        int delta = requireNonZeroDelta(request.delta());
        if (value.getStockQty() == null) {
            // 무제한에는 더하고 뺄 숫자가 없다 — 먼저 수량 지정으로 전환해야 한다.
            throw new ItemException(ItemErrorType.STOCK_ADJUST_NOT_SUPPORTED, "valueId=" + valueId);
        }
        int adjusted = applyDelta(value.getStockQty(), delta, "valueId=" + valueId);
        value.updateStockQty(adjusted);
        return new AdminItemOptionValueStockResponseDto(value.getId(), adjusted);
    }

    private ProjectItem findItemForUpdate(Long itemId) {
        ProjectItem item = projectItemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new ItemException(ItemErrorType.ITEM_NOT_FOUND));
        if (item.isDeleted()) {
            throw new ItemException(ItemErrorType.ITEM_NOT_FOUND);
        }
        return item;
    }

    private int requireNonZeroDelta(Integer delta) {
        if (delta == null || delta == 0) {
            throw new ItemException(ItemErrorType.INVALID_STOCK_ADJUST_REQUEST, "delta는 0이 될 수 없습니다.");
        }
        return delta;
    }

    private int applyDelta(int current, int delta, String target) {
        long adjusted = (long) current + delta;
        if (adjusted < 0) {
            throw new ItemException(ItemErrorType.STOCK_BELOW_ZERO, target + ", current=" + current + ", delta=" + delta);
        }
        if (adjusted > Integer.MAX_VALUE) {
            throw new ItemException(ItemErrorType.INVALID_STOCK_ADJUST_REQUEST, target + ", delta=" + delta);
        }
        return (int) adjusted;
    }
}
