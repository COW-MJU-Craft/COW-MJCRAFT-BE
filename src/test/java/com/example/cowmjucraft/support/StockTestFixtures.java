package com.example.cowmjucraft.support;

import com.example.cowmjucraft.domain.item.entity.ItemOptionGroup;
import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.repository.ItemOptionGroupRepository;
import com.example.cowmjucraft.domain.item.repository.ItemOptionValueRepository;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateBuyerRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateFulfillmentRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateItemRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateRequestDto;
import com.example.cowmjucraft.domain.order.entity.OrderBuyerType;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderPolicy;
import com.example.cowmjucraft.domain.order.repository.OrderPolicyRepository;
import com.example.cowmjucraft.domain.order.service.OrderCreateService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.entity.ProjectCategory;
import com.example.cowmjucraft.domain.project.entity.ProjectStatus;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 재고 관련 통합·동시성 테스트가 함께 쓰는 데이터 준비 도구.
 * 상품·옵션·주문을 실제 서비스와 저장소로 만들고, 재고는 매번 DB에서 새로 읽어 돌려준다.
 */
@Component
public class StockTestFixtures {

    private final ProjectRepository projectRepository;
    private final ProjectItemRepository projectItemRepository;
    private final ItemOptionGroupRepository itemOptionGroupRepository;
    private final ItemOptionValueRepository itemOptionValueRepository;
    private final OrderPolicyRepository orderPolicyRepository;
    private final OrderCreateService orderCreateService;
    private final JdbcTemplate jdbcTemplate;

    public StockTestFixtures(
            ProjectRepository projectRepository,
            ProjectItemRepository projectItemRepository,
            ItemOptionGroupRepository itemOptionGroupRepository,
            ItemOptionValueRepository itemOptionValueRepository,
            OrderPolicyRepository orderPolicyRepository,
            OrderCreateService orderCreateService,
            JdbcTemplate jdbcTemplate
    ) {
        this.projectRepository = projectRepository;
        this.projectItemRepository = projectItemRepository;
        this.itemOptionGroupRepository = itemOptionGroupRepository;
        this.itemOptionValueRepository = itemOptionValueRepository;
        this.orderPolicyRepository = orderPolicyRepository;
        this.orderCreateService = orderCreateService;
        this.jdbcTemplate = jdbcTemplate;
    }

    public void ensureOrderPolicy() {
        if (orderPolicyRepository.findFirstByOrderByIdAsc().isEmpty()) {
            orderPolicyRepository.save(new OrderPolicy(3000));
        }
    }

    public Project project() {
        return projectRepository.save(new Project(
                "재고 테스트 프로젝트", "요약", "설명", "thumb.png", List.of(),
                LocalDate.now().plusDays(7), ProjectStatus.OPEN, ProjectCategory.GOODS
        ));
    }

    /** 일반 판매 상품. stockQty가 null이면 필수 옵션으로 재고를 관리하는 상품을 뜻한다. */
    public ProjectItem normalItem(Project project, Integer stockQty) {
        return projectItemRepository.save(new ProjectItem(
                project, "일반 상품", "요약", "설명", 1000,
                ItemSaleType.NORMAL, ItemStatus.OPEN, ItemType.PHYSICAL, "thumb.png",
                null, null, null, stockQty
        ));
    }

    public ProjectItem groupbuyItem(Project project, int targetQty) {
        return projectItemRepository.save(new ProjectItem(
                project, "공동구매 상품", "요약", "설명", 1000,
                ItemSaleType.GROUPBUY, ItemStatus.OPEN, ItemType.PHYSICAL, "thumb.png",
                null, targetQty, 0, null
        ));
    }

    /** 옵션 그룹 하나와 그 안의 옵션값 하나를 만든다. stockQty가 null이면 무제한이다. */
    public ItemOptionValue optionValue(ProjectItem item, boolean required, Integer stockQty) {
        int sortOrder = (int) itemOptionGroupRepository.findAll().stream()
                .filter(group -> group.getItem().getId().equals(item.getId()))
                .count();
        ItemOptionGroup group = itemOptionGroupRepository.save(
                new ItemOptionGroup(item, "옵션" + sortOrder, required, sortOrder)
        );
        return itemOptionValueRepository.save(new ItemOptionValue(group, "값", 0, stockQty, 0));
    }

    public OrderCreateItemRequestDto line(ProjectItem item, int quantity, ItemOptionValue... optionValues) {
        List<Long> optionValueIds = optionValues.length == 0
                ? null
                : List.of(optionValues).stream().map(ItemOptionValue::getId).toList();
        return new OrderCreateItemRequestDto(item.getId(), quantity, optionValueIds);
    }

    public Long order(OrderCreateItemRequestDto... lines) {
        return orderCreateService.createOrder(new OrderCreateRequestDto(
                null,
                null,
                "홍길동",
                true,
                true,
                true,
                List.of(lines),
                new OrderCreateBuyerRequestDto(
                        OrderBuyerType.EXTERNAL, null, "홍길동", null, null,
                        "010-1234-5678", "국민", "000-00-000000", null,
                        "stock-" + UUID.randomUUID() + "@example.com"
                ),
                new OrderCreateFulfillmentRequestDto(
                        OrderFulfillmentMethod.PICKUP, "홍길동", "010-1234-5678", true,
                        null, null, null, null
                )
        )).orderId();
    }

    /**
     * 재고 차감이 입금 확인 시점이던 때 만들어진 주문을 흉내 낸다 —
     * 주문 생성 때 줄어든 재고를 원래대로 돌려놓고 차감 시각을 비운다.
     */
    public Long legacyOrder(OrderCreateItemRequestDto... lines) {
        Map<Long, Integer> stockBefore = new HashMap<>();
        Map<Long, Integer> optionStockBefore = new HashMap<>();
        for (OrderCreateItemRequestDto line : lines) {
            stockBefore.put(line.projectItemId(),
                    projectItemRepository.findById(line.projectItemId()).orElseThrow().getStockQty());
            if (line.optionValueIds() != null) {
                for (Long optionValueId : line.optionValueIds()) {
                    optionStockBefore.put(optionValueId,
                            itemOptionValueRepository.findById(optionValueId).orElseThrow().getStockQty());
                }
            }
        }
        Long orderId = order(lines);
        stockBefore.forEach((id, stockQty) ->
                jdbcTemplate.update("update project_items set stock_qty = ? where id = ?", stockQty, id));
        optionStockBefore.forEach((id, stockQty) ->
                jdbcTemplate.update("update item_option_values set stock_qty = ? where id = ?", stockQty, id));
        jdbcTemplate.update("update orders set stock_deducted_at = null where id = ?", orderId);
        return orderId;
    }

    public Integer stock(ProjectItem item) {
        return projectItemRepository.findById(item.getId()).orElseThrow().getStockQty();
    }

    public Integer funded(ProjectItem item) {
        return projectItemRepository.findById(item.getId()).orElseThrow().getFundedQty();
    }

    public Integer optionStock(ItemOptionValue value) {
        return itemOptionValueRepository.findById(value.getId()).orElseThrow().getStockQty();
    }
}
