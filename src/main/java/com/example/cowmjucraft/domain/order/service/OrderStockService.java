package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.repository.ItemOptionValueRepository;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import com.example.cowmjucraft.domain.order.entity.OrderItem;
import com.example.cowmjucraft.domain.order.entity.OrderItemOption;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 주문에 따른 상품 재고·옵션값 재고·공동구매 달성 수량 변경을 한곳에서 처리한다.
 *
 * <p><b>락 순서</b> — 재고를 쓰는 모든 경로가 같은 순서를 지킨다:
 * 주문(호출자가 먼저 잠근다) → 상품(id 오름차순) → 옵션값(id 오름차순).
 * 순서가 어긋나면 주문 처리끼리 교착에 빠진다.
 *
 * <p><b>잠금 조회는 그 트랜잭션에서 해당 행의 첫 조회여야 한다</b> — 이미 영속성 컨텍스트에 올라온
 * 엔티티를 나중에 잠그면 락은 걸려도 값은 예전 것이 남는다. 이 서비스를 호출하기 전에 같은 트랜잭션에서
 * 상품·옵션값을 락 없이 먼저 읽지 않는다.
 */
@Service
@RequiredArgsConstructor
public class OrderStockService {

    private final OrderItemRepository orderItemRepository;
    private final OrderItemOptionRepository orderItemOptionRepository;
    private final ProjectItemRepository projectItemRepository;
    private final ItemOptionValueRepository itemOptionValueRepository;

    /**
     * 여러 주문이 건드릴 상품·옵션값을 한 번에 잠근다.
     *
     * <p>한 트랜잭션에서 주문 여러 건을 처리할 때(일괄 결제확정) 주문마다 따로 잠그면 주문 간 락 순서가
     * 정렬되지 않는다. 처리 전에 이 메서드로 전체를 정렬해 잠가 두면, 이후 주문별 처리는 이미 잠긴 행을
     * 다시 읽을 뿐이다.
     */
    @Transactional
    public void lockStockRows(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return;
        }
        List<OrderItem> orderItems = orderItemRepository.findAllByOrderIdIn(orderIds);
        lock(orderItems, findOptions(orderItems));
    }

    /**
     * 입금 확인 시점의 수량 반영. 옵션을 고른 주문 줄은 옵션값 재고를, 그 외 일반 상품은 상품 재고를 줄이고,
     * 공동구매 상품은 달성 수량을 늘린다.
     */
    @Transactional
    public void deductOnPaymentConfirmed(Long orderId) {
        List<OrderItem> orderItems = orderItemRepository.findAllByOrderIdOrderByProjectItemIdAsc(orderId);
        if (orderItems.isEmpty()) {
            throw new OrderException(OrderErrorType.ORDER_ITEMS_EMPTY, "orderId=" + orderId);
        }

        List<OrderItemOption> options = findOptions(orderItems);
        LockedStock locked = lock(orderItems, options);
        Map<Long, List<OrderItemOption>> optionsByOrderItemId = options.stream()
                .collect(Collectors.groupingBy(option -> option.getOrderItem().getId()));

        for (OrderItem orderItem : orderItems) {
            List<OrderItemOption> selectedOptions = optionsByOrderItemId.getOrDefault(orderItem.getId(), List.of());
            if (!selectedOptions.isEmpty()) {
                for (OrderItemOption selectedOption : selectedOptions) {
                    deductOptionStock(locked.optionValue(selectedOption.getOptionValue().getId()), orderItem.getQuantity());
                }
                continue;
            }
            applyPaidQuantity(locked.projectItem(orderItem.getProjectItem().getId()), orderItem.getQuantity());
        }
    }

    private List<OrderItemOption> findOptions(List<OrderItem> orderItems) {
        if (orderItems.isEmpty()) {
            return List.of();
        }
        List<Long> orderItemIds = orderItems.stream().map(OrderItem::getId).toList();
        return orderItemOptionRepository.findByOrderItemIdIn(orderItemIds);
    }

    /** 주문 줄의 상품 전부와 고른 옵션값 전부를 공통 락 순서로 잠근다. */
    private LockedStock lock(List<OrderItem> orderItems, List<OrderItemOption> options) {
        TreeSet<Long> projectItemIds = orderItems.stream()
                .map(orderItem -> orderItem.getProjectItem().getId())
                .collect(Collectors.toCollection(TreeSet::new));
        TreeSet<Long> optionValueIds = options.stream()
                .map(option -> option.getOptionValue().getId())
                .collect(Collectors.toCollection(TreeSet::new));

        Map<Long, ProjectItem> projectItems = projectItemIds.isEmpty()
                ? Map.of()
                : projectItemRepository.findAllByIdInForUpdate(projectItemIds).stream()
                        .collect(Collectors.toMap(ProjectItem::getId, Function.identity()));
        Map<Long, ItemOptionValue> optionValues = optionValueIds.isEmpty()
                ? Map.of()
                : itemOptionValueRepository.findAllByIdInForUpdate(optionValueIds).stream()
                        .collect(Collectors.toMap(ItemOptionValue::getId, Function.identity()));
        return new LockedStock(projectItems, optionValues);
    }

    private void deductOptionStock(ItemOptionValue optionValue, int orderQty) {
        Integer stockQty = optionValue.getStockQty();
        if (stockQty == null) {
            // null = 무제한 재고 — 차감하지 않는다.
            return;
        }
        if (stockQty < orderQty) {
            throw new OrderException(OrderErrorType.INSUFFICIENT_STOCK, "optionValueId=" + optionValue.getId());
        }
        optionValue.updateStockQty(stockQty - orderQty);
    }

    private void applyPaidQuantity(ProjectItem projectItem, int orderQty) {
        if (projectItem.getSaleType() == ItemSaleType.NORMAL) {
            Integer stockQty = projectItem.getStockQty();
            if (stockQty == null) {
                throw new OrderException(OrderErrorType.STOCK_INFO_MISSING, "projectItemId=" + projectItem.getId());
            }
            if (stockQty < orderQty) {
                throw new OrderException(OrderErrorType.INSUFFICIENT_STOCK, "projectItemId=" + projectItem.getId());
            }
            projectItem.updateStockQty(stockQty - orderQty);
            return;
        }

        if (projectItem.getSaleType() == ItemSaleType.GROUPBUY) {
            int fundedQty = projectItem.getFundedQty() == null ? 0 : projectItem.getFundedQty();
            projectItem.updateFundedQty(fundedQty + orderQty);
            return;
        }

        throw new OrderException(OrderErrorType.SALE_TYPE_NOT_ORDERABLE, "projectItemId=" + projectItem.getId());
    }

    /** 이번 트랜잭션에서 잠근 상품·옵션값. */
    private record LockedStock(Map<Long, ProjectItem> projectItems, Map<Long, ItemOptionValue> optionValues) {

        ProjectItem projectItem(Long id) {
            ProjectItem projectItem = projectItems.get(id);
            if (projectItem == null) {
                throw new OrderException(OrderErrorType.ITEM_NOT_FOUND, "projectItemId=" + id);
            }
            return projectItem;
        }

        ItemOptionValue optionValue(Long id) {
            ItemOptionValue optionValue = optionValues.get(id);
            if (optionValue == null) {
                throw new OrderException(OrderErrorType.ITEM_NOT_FOUND, "optionValueId=" + id);
            }
            return optionValue;
        }
    }
}
