package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.repository.ItemOptionGroupRepository;
import com.example.cowmjucraft.domain.item.repository.ItemOptionValueRepository;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateItemRequestDto;
import com.example.cowmjucraft.domain.order.entity.OrderItem;
import com.example.cowmjucraft.domain.order.entity.OrderItemOption;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
 * 주문(호출자가 먼저 잠근다) → 상품(id 오름차순) → 옵션값(id 오름차순) → 프로젝트(주문 생성만, 주문번호 발급용).
 * 순서가 어긋나면 주문 처리끼리 교착에 빠진다.
 *
 * <p><b>수량이 바뀌는 시점</b>
 * <ul>
 *   <li>재고(상품·옵션값): 주문 생성 때 줄이고, 입금 전 취소나 환불 완료 때 되돌린다.</li>
 *   <li>공동구매 달성 수량: 입금 확인 때 늘리고, 환불 완료 때 줄인다.</li>
 * </ul>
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
    private final ItemOptionGroupRepository itemOptionGroupRepository;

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
     * 주문서에 담긴 상품·옵션값을 주문 생성 트랜잭션의 첫 조회로 잠근다.
     *
     * <p>가격 계산과 재고 검증이 잠긴 뒤의 최신 값을 보게 하려면, 가격 계산보다 먼저 호출해야 한다.
     * 형식이 잘못된 줄(null)은 건너뛴다 — 검증은 가격 계산이 한다.
     */
    @Transactional
    public void lockForNewOrder(List<OrderCreateItemRequestDto> items) {
        if (items == null) {
            return;
        }
        TreeSet<Long> projectItemIds = new TreeSet<>();
        TreeSet<Long> optionValueIds = new TreeSet<>();
        for (OrderCreateItemRequestDto item : items) {
            if (item == null || item.projectItemId() == null) {
                continue;
            }
            projectItemIds.add(item.projectItemId());
            if (item.optionValueIds() != null) {
                item.optionValueIds().stream().filter(Objects::nonNull).forEach(optionValueIds::add);
            }
        }
        lockRows(projectItemIds, optionValueIds);
    }

    /**
     * 주문 생성 시점의 재고 차감. 주문 줄을 차례로 반영하므로, 같은 상품·옵션값이 여러 줄에 나뉘어 있어도
     * 합계가 재고를 넘으면 {@code INSUFFICIENT_STOCK}으로 막힌다.
     *
     * <p>{@code lines}의 상품·옵션값은 {@link #lockForNewOrder}로 잠근 뒤 읽은 것이어야 한다.
     * 공동구매 달성 수량은 여기서 바꾸지 않는다 — 입금이 확인돼야 달성으로 친다.
     */
    @Transactional
    public void deductOnOrderCreated(List<OrderPricingService.PriceLine> lines) {
        Set<Long> optionManagedItemIds = findOptionManagedItemIds(
                lines.stream().map(line -> line.projectItem().getId()).collect(Collectors.toSet())
        );
        for (OrderPricingService.PriceLine line : lines) {
            ProjectItem projectItem = line.projectItem();
            deductNormalStock(
                    projectItem,
                    usesProductStock(projectItem, optionManagedItemIds.contains(projectItem.getId())),
                    line.selectedOptions(),
                    line.quantity()
            );
        }
    }

    /**
     * 이 상품의 주문이 상품 재고를 쓰는지. 일반 판매이고 상품 재고에 숫자가 잡혀 있으며,
     * 필수 옵션 그룹이 없어야 한다 — 필수 옵션이 있는 상품은 재고를 옵션값 단위로만 관리하므로,
     * 상품 재고에 예전 숫자가 남아 있어도 쓰지 않는다.
     */
    public static boolean usesProductStock(ProjectItem projectItem, boolean hasRequiredOptionGroup) {
        return projectItem.getSaleType() == ItemSaleType.NORMAL
                && !hasRequiredOptionGroup
                && projectItem.getStockQty() != null;
    }

    /**
     * 입금 확인 시점의 수량 반영. 공동구매 상품은 달성 수량을 늘린다.
     *
     * @param stockAlreadyDeducted 주문 생성 때 재고를 이미 줄였는지. 재고 차감이 입금 확인 시점이던 때
     *                             만들어진 주문은 false이며, 그런 주문은 여기서 재고를 줄인다.
     */
    @Transactional
    public void applyOnPaymentConfirmed(Long orderId, boolean stockAlreadyDeducted) {
        OrderLines orderLines = loadAndLock(orderId);
        for (OrderItem orderItem : orderLines.orderItems()) {
            ProjectItem projectItem = orderLines.projectItem(orderItem);
            ItemSaleType saleType = projectItem.getSaleType();
            if (saleType != ItemSaleType.NORMAL && saleType != ItemSaleType.GROUPBUY) {
                throw new OrderException(OrderErrorType.SALE_TYPE_NOT_ORDERABLE, "projectItemId=" + projectItem.getId());
            }
            if (!stockAlreadyDeducted) {
                List<ItemOptionValue> selectedOptions = orderLines.optionValues(orderItem);
                boolean usesProductStock = orderLines.usesProductStock(projectItem);
                if (saleType == ItemSaleType.NORMAL && selectedOptions.isEmpty() && !usesProductStock) {
                    throw new OrderException(OrderErrorType.STOCK_INFO_MISSING, "projectItemId=" + projectItem.getId());
                }
                deductNormalStock(projectItem, usesProductStock, selectedOptions, orderItem.getQuantity());
            }
            if (saleType == ItemSaleType.GROUPBUY) {
                int fundedQty = projectItem.getFundedQty() == null ? 0 : projectItem.getFundedQty();
                projectItem.updateFundedQty(fundedQty + orderItem.getQuantity());
            }
        }
    }

    /**
     * 입금 전 취소 시점의 재고 복구. 주문 기록(주문 줄과 고른 옵션값)을 기준으로 차감했던 자리에 되돌린다.
     *
     * <p>호출자는 주문을 잠근 뒤, 재고를 차감한 주문({@code stockDeductedAt != null})일 때만 호출한다.
     * 같은 주문을 두 번 되돌리지 않는 것은 주문 락과 한 번뿐인 상태 전이가 보장한다.
     */
    @Transactional
    public void restoreOnCanceled(Long orderId) {
        OrderLines orderLines = loadAndLock(orderId);
        for (OrderItem orderItem : orderLines.orderItems()) {
            ProjectItem projectItem = orderLines.projectItem(orderItem);
            restoreNormalStock(
                    projectItem,
                    orderLines.usesProductStock(projectItem),
                    orderLines.optionValues(orderItem),
                    orderItem.getQuantity()
            );
        }
    }

    /**
     * 환불 완료 시점의 수량 복구. 일반 재고는 차감했던 자리에 되돌리고, 공동구매 달성 수량은 입금 확인 때
     * 늘린 만큼 줄인다(0 아래로는 내려가지 않는다).
     *
     * <p>호출자는 주문을 잠근 뒤 환불 완료로 전이할 때 한 번만 호출한다.
     *
     * @param stockDeducted 이 주문이 재고를 차감한 적이 있는지({@code stockDeductedAt != null})
     */
    @Transactional
    public void restoreOnRefunded(Long orderId, boolean stockDeducted) {
        OrderLines orderLines = loadAndLock(orderId);
        for (OrderItem orderItem : orderLines.orderItems()) {
            ProjectItem projectItem = orderLines.projectItem(orderItem);
            if (stockDeducted) {
                restoreNormalStock(
                        projectItem,
                        orderLines.usesProductStock(projectItem),
                        orderLines.optionValues(orderItem),
                        orderItem.getQuantity()
                );
            }
            if (projectItem.getSaleType() == ItemSaleType.GROUPBUY) {
                int fundedQty = projectItem.getFundedQty() == null ? 0 : projectItem.getFundedQty();
                // 관리자가 달성 수량을 손으로 낮춰 둔 경우에도 음수가 되지 않게 한다.
                projectItem.updateFundedQty(Math.max(0, fundedQty - orderItem.getQuantity()));
            }
        }
    }

    private List<OrderItemOption> findOptions(List<OrderItem> orderItems) {
        if (orderItems.isEmpty()) {
            return List.of();
        }
        List<Long> orderItemIds = orderItems.stream().map(OrderItem::getId).toList();
        return orderItemOptionRepository.findByOrderItemIdIn(orderItemIds);
    }

    private OrderLines loadAndLock(Long orderId) {
        List<OrderItem> orderItems = orderItemRepository.findAllByOrderIdOrderByProjectItemIdAsc(orderId);
        if (orderItems.isEmpty()) {
            throw new OrderException(OrderErrorType.ORDER_ITEMS_EMPTY, "orderId=" + orderId);
        }
        List<OrderItemOption> options = findOptions(orderItems);
        LockedStock locked = lock(orderItems, options);
        Map<Long, List<OrderItemOption>> optionsByOrderItemId = options.stream()
                .collect(Collectors.groupingBy(option -> option.getOrderItem().getId()));
        Set<Long> optionManagedItemIds = findOptionManagedItemIds(locked.projectItems().keySet());
        return new OrderLines(orderItems, optionsByOrderItemId, locked, optionManagedItemIds);
    }

    /** 필수 옵션 그룹이 있어 재고를 옵션값 단위로만 관리하는 상품. */
    private Set<Long> findOptionManagedItemIds(Set<Long> projectItemIds) {
        return projectItemIds.isEmpty() ? Set.of() : itemOptionGroupRepository.findItemIdsWithRequiredGroup(projectItemIds);
    }

    /** 주문 줄의 상품 전부와 고른 옵션값 전부를 공통 락 순서로 잠근다. */
    private LockedStock lock(List<OrderItem> orderItems, List<OrderItemOption> options) {
        TreeSet<Long> projectItemIds = orderItems.stream()
                .map(orderItem -> orderItem.getProjectItem().getId())
                .collect(Collectors.toCollection(TreeSet::new));
        TreeSet<Long> optionValueIds = options.stream()
                .map(option -> option.getOptionValue().getId())
                .collect(Collectors.toCollection(TreeSet::new));
        return lockRows(projectItemIds, optionValueIds);
    }

    /** 락 순서: 상품(id 오름차순) → 옵션값(id 오름차순). */
    private LockedStock lockRows(TreeSet<Long> projectItemIds, TreeSet<Long> optionValueIds) {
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

    /**
     * 재고 차감 규칙 — 수량이 잡혀 있는 자리는 모두 줄인다.
     * 상품 재고({@link #usesProductStock}일 때)와, 고른 옵션값 중 수량이 지정된 것. 무제한(null)은 건드리지 않는다.
     */
    private void deductNormalStock(
            ProjectItem projectItem,
            boolean usesProductStock,
            List<ItemOptionValue> selectedOptions,
            int quantity
    ) {
        if (usesProductStock) {
            int stockQty = projectItem.getStockQty();
            if (stockQty < quantity) {
                throw new OrderException(OrderErrorType.INSUFFICIENT_STOCK, "projectItemId=" + projectItem.getId());
            }
            projectItem.updateStockQty(stockQty - quantity);
        }
        for (ItemOptionValue optionValue : selectedOptions) {
            Integer stockQty = optionValue.getStockQty();
            if (stockQty == null) {
                continue;
            }
            if (stockQty < quantity) {
                throw new OrderException(OrderErrorType.INSUFFICIENT_STOCK, "optionValueId=" + optionValue.getId());
            }
            optionValue.updateStockQty(stockQty - quantity);
        }
    }

    /** {@link #deductNormalStock}의 반대. 지금 수량이 잡혀 있는 자리에만 되돌린다. */
    private void restoreNormalStock(
            ProjectItem projectItem,
            boolean usesProductStock,
            List<ItemOptionValue> selectedOptions,
            int quantity
    ) {
        if (usesProductStock) {
            projectItem.updateStockQty(projectItem.getStockQty() + quantity);
        }
        for (ItemOptionValue optionValue : selectedOptions) {
            if (optionValue.getStockQty() != null) {
                optionValue.updateStockQty(optionValue.getStockQty() + quantity);
            }
        }
    }

    /** 잠근 상태로 읽어 온 주문 한 건의 주문 줄. */
    private record OrderLines(
            List<OrderItem> orderItems,
            Map<Long, List<OrderItemOption>> optionsByOrderItemId,
            LockedStock locked,
            Set<Long> optionManagedItemIds
    ) {

        boolean usesProductStock(ProjectItem projectItem) {
            return OrderStockService.usesProductStock(projectItem, optionManagedItemIds.contains(projectItem.getId()));
        }

        ProjectItem projectItem(OrderItem orderItem) {
            return locked.projectItem(orderItem.getProjectItem().getId());
        }

        List<ItemOptionValue> optionValues(OrderItem orderItem) {
            return optionsByOrderItemId.getOrDefault(orderItem.getId(), List.of()).stream()
                    .map(option -> locked.optionValue(option.getOptionValue().getId()))
                    .toList();
        }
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
