package com.example.cowmjucraft.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import com.example.cowmjucraft.domain.customer.entity.Customer;
import com.example.cowmjucraft.domain.item.entity.ItemOptionGroup;
import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderListItemResponseDto;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillment;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderItem;
import com.example.cowmjucraft.domain.order.entity.OrderItemOption;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderFulfillmentRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.entity.ProjectCategory;
import com.example.cowmjucraft.domain.project.entity.ProjectStatus;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AdminOrderListAssemblerTest {

    @Mock
    private OrderBuyerRepository orderBuyerRepository;
    @Mock
    private OrderFulfillmentRepository orderFulfillmentRepository;
    @Mock
    private OrderItemRepository orderItemRepository;
    @Mock
    private OrderItemOptionRepository orderItemOptionRepository;

    @InjectMocks
    private AdminOrderListAssembler assembler;

    @Test
    void assemble_옵션있는상품과없는상품_상품요약과운송장포함() {
        // given
        Project project = project(1L);
        Order order = order(10L, project);
        OrderFulfillment fulfillment = fulfillment(order);
        fulfillment.updateTrackingInformation("CJ대한통운 1234-5678");
        OrderItem fleece = orderItem(100L, order, project, "후리스", 2);
        OrderItem sticker = orderItem(200L, order, project, "스티커", 1);
        OrderItemOption size = option(2L, fleece, "사이즈", "L");
        OrderItemOption color = option(1L, fleece, "색상", "차콜");

        given(orderBuyerRepository.findAllByOrderIdIn(List.of(10L))).willReturn(List.of());
        given(orderFulfillmentRepository.findAllByOrderIdIn(List.of(10L))).willReturn(List.of(fulfillment));
        given(orderItemRepository.findAllByOrderIdInOrderByOrderIdAndProjectItemId(List.of(10L)))
                .willReturn(List.of(fleece, sticker));
        given(orderItemOptionRepository.findByOrderItemIdIn(List.of(100L, 200L)))
                .willReturn(List.of(size, color));

        // when
        List<AdminOrderListItemResponseDto> result = assembler.assemble(List.of(order));

        // then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).itemSummary()).isEqualTo("후리스(차콜/L) x2, 스티커 x1");
        assertThat(result.get(0).trackingInformation()).isEqualTo("CJ대한통운 1234-5678");
    }

    @Test
    void assemble_주문상품과수령정보없음_빈요약과null운송장() {
        // given
        Order order = order(10L, project(1L));
        given(orderBuyerRepository.findAllByOrderIdIn(List.of(10L))).willReturn(List.of());
        given(orderFulfillmentRepository.findAllByOrderIdIn(List.of(10L))).willReturn(List.of());
        given(orderItemRepository.findAllByOrderIdInOrderByOrderIdAndProjectItemId(List.of(10L)))
                .willReturn(List.of());

        // when
        List<AdminOrderListItemResponseDto> result = assembler.assemble(List.of(order));

        // then
        assertThat(result.get(0).itemSummary()).isEmpty();
        assertThat(result.get(0).trackingInformation()).isNull();
        verifyNoInteractions(orderItemOptionRepository);
    }

    private Project project(Long id) {
        Project project = new Project(
                "프로젝트",
                "요약",
                "설명",
                "thumbnail.png",
                List.of(),
                LocalDate.of(2026, 12, 31),
                ProjectStatus.OPEN,
                ProjectCategory.GOODS
        );
        ReflectionTestUtils.setField(project, "id", id);
        return project;
    }

    private Order order(Long id, Project project) {
        LocalDateTime createdAt = LocalDateTime.of(2026, 9, 3, 14, 25, 30);
        Order order = new Order(
                "ORD-" + id,
                new Customer("buyer@mju.ac.kr"),
                project,
                1L,
                OrderStatus.READY_TO_SHIP,
                20000,
                3000,
                23000,
                createdAt.plusDays(1),
                "홍길동",
                true,
                createdAt,
                true,
                createdAt,
                true,
                createdAt
        );
        ReflectionTestUtils.setField(order, "id", id);
        return order;
    }

    private OrderFulfillment fulfillment(Order order) {
        OrderFulfillment fulfillment = new OrderFulfillment(
                order,
                OrderFulfillmentMethod.DELIVERY,
                "홍길동",
                "010-1234-5678",
                true,
                "04524",
                "서울시 중구",
                "101호",
                null
        );
        ReflectionTestUtils.setField(fulfillment, "orderId", order.getId());
        return fulfillment;
    }

    private OrderItem orderItem(Long id, Order order, Project project, String name, int quantity) {
        ProjectItem item = new ProjectItem(
                project,
                name,
                null,
                "설명",
                10000,
                ItemSaleType.NORMAL,
                ItemStatus.OPEN,
                ItemType.PHYSICAL,
                "thumbnail.png",
                null,
                null,
                null,
                10
        );
        ReflectionTestUtils.setField(item, "id", id);
        OrderItem orderItem = new OrderItem(order, item, quantity, 10000, 10000 * quantity, name);
        ReflectionTestUtils.setField(orderItem, "id", id);
        return orderItem;
    }

    private OrderItemOption option(Long id, OrderItem orderItem, String groupName, String valueName) {
        ItemOptionGroup group = new ItemOptionGroup(orderItem.getProjectItem(), groupName, true, 0);
        ItemOptionValue value = new ItemOptionValue(group, valueName, 0, 10, 0);
        OrderItemOption option = new OrderItemOption(orderItem, value, groupName, valueName, 0);
        ReflectionTestUtils.setField(option, "id", id);
        return option;
    }
}
