package com.example.cowmjucraft.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.example.cowmjucraft.domain.item.entity.ItemOptionGroup;
import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderExportResponseDto;
import com.example.cowmjucraft.domain.customer.entity.Customer;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import com.example.cowmjucraft.domain.order.entity.OrderBuyerType;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillment;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderItem;
import com.example.cowmjucraft.domain.order.entity.OrderItemOption;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderFulfillmentRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.entity.ProjectCategory;
import com.example.cowmjucraft.domain.project.entity.ProjectStatus;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AdminOrderExportServiceTest {

    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderItemRepository orderItemRepository;
    @Mock
    private OrderItemOptionRepository orderItemOptionRepository;
    @Mock
    private OrderBuyerRepository orderBuyerRepository;
    @Mock
    private OrderFulfillmentRepository orderFulfillmentRepository;

    private AdminOrderExportService adminOrderExportService;

    @BeforeEach
    void setUp() {
        adminOrderExportService = new AdminOrderExportService(
                projectRepository,
                orderRepository,
                orderItemRepository,
                orderItemOptionRepository,
                orderBuyerRepository,
                orderFulfillmentRepository
        );
    }

    @Test
    void exportProjectOrders_주문상세정보_XLSX파일반환() throws IOException {
        // given
        Project project = project(1L, "가을 프로젝트");
        LocalDateTime createdAt = LocalDateTime.of(2026, 9, 3, 14, 25, 30);
        Order order = order(10L, project, createdAt);
        OrderBuyer buyer = buyer(order, "=홍길동");
        OrderFulfillment fulfillment = fulfillment(order, OrderFulfillmentMethod.DELIVERY);
        fulfillment.updateTrackingInformation("CJ대한통운 1234-5678");
        OrderItem shirtItem = orderItem(100L, order, project, "티셔츠, 검정", 2);
        OrderItem stickerItem = orderItem(200L, order, project, "스티커 \"A\"", 1);
        List<OrderItem> items = List.of(shirtItem, stickerItem);
        ItemOptionGroup colorGroup = new ItemOptionGroup(shirtItem.getProjectItem(), "색상", true, 0);
        ItemOptionValue black = new ItemOptionValue(colorGroup, "블랙", 0, 10, 0);
        OrderItemOption shirtOption = new OrderItemOption(shirtItem, black, "색상", "블랙", 0);
        LocalDate startDate = LocalDate.of(2026, 9, 1);
        LocalDate endDate = LocalDate.of(2026, 9, 5);

        given(projectRepository.findById(1L)).willReturn(Optional.of(project));
        given(orderRepository.findAllByFilters(
                1L,
                startDate.atStartOfDay(),
                endDate.plusDays(1).atStartOfDay(),
                OrderStatus.PAID,
                OrderFulfillmentMethod.DELIVERY
        )).willReturn(List.of(order));
        given(orderBuyerRepository.findAllByOrderIdIn(List.of(10L))).willReturn(List.of(buyer));
        given(orderFulfillmentRepository.findAllByOrderIdIn(List.of(10L))).willReturn(List.of(fulfillment));
        given(orderItemRepository.findAllByOrderIdInOrderByOrderIdAndProjectItemId(List.of(10L)))
                .willReturn(items);
        given(orderItemOptionRepository.findByOrderItemIdIn(List.of(100L, 200L)))
                .willReturn(List.of(shirtOption));

        // when
        AdminOrderExportResponseDto response = adminOrderExportService.exportProjectOrders(
                1L,
                startDate,
                endDate,
                OrderStatus.PAID,
                OrderFulfillmentMethod.DELIVERY
        );

        // then
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(response.content()))) {
            Sheet sheet = workbook.getSheet("주문목록");
            Row header = sheet.getRow(0);
            Row row = sheet.getRow(1);

            assertThat(response.filename()).isEqualTo("가을 프로젝트_주문목록_20260901-20260905.xlsx");
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("주문일자");
            assertThat(row.getCell(0).getStringCellValue()).isEqualTo("2026-09-03 14:25:30");
            assertThat(row.getCell(1).getStringCellValue()).isEqualTo("ORD-10");
            assertThat(row.getCell(3).getCellType()).isEqualTo(CellType.STRING);
            assertThat(row.getCell(3).getStringCellValue()).isEqualTo("=홍길동");
            assertThat(row.getCell(8).getStringCellValue()).isEqualTo("티셔츠, 검정 | 스티커 \"A\"");
            assertThat(row.getCell(9).getStringCellValue()).isEqualTo("2 | 1");
            assertThat(header.getCell(10).getStringCellValue()).isEqualTo("옵션");
            assertThat(row.getCell(10).getStringCellValue()).isEqualTo("블랙 | -");
            assertThat(row.getCell(12).getStringCellValue()).isEqualTo("04524 서울시 중구 101호");
            assertThat(header.getCell(15).getStringCellValue()).isEqualTo("운송장");
            assertThat(row.getCell(15).getStringCellValue()).isEqualTo("CJ대한통운 1234-5678");
            assertThat(row.getLastCellNum()).isEqualTo((short) 16);
        }
    }

    @Test
    void exportOrdersByDate_주문없음_헤더만포함한XLSX반환() throws IOException {
        // given
        LocalDate date = LocalDate.of(2026, 9, 5);
        given(orderRepository.findAllByFilters(
                null,
                date.atStartOfDay(),
                date.plusDays(1).atStartOfDay(),
                null,
                null
        )).willReturn(List.of());

        // when
        AdminOrderExportResponseDto response = adminOrderExportService.exportOrdersByDate(
                date,
                date,
                null,
                null
        );

        // then
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(response.content()))) {
            Sheet sheet = workbook.getSheet("주문목록");

            assertThat(response.filename()).isEqualTo("주문목록_20260905-20260905.xlsx");
            assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(1);
            assertThat(sheet.getRow(0).getCell(14).getStringCellValue()).isEqualTo("환불계좌");
        }
        verifyNoInteractions(orderBuyerRepository, orderFulfillmentRepository, orderItemRepository, orderItemOptionRepository);
    }

    @Test
    void exportProjectOrders_종료일누락_OrderException발생() {
        // given
        Project project = project(1L, "프로젝트");
        given(projectRepository.findById(1L)).willReturn(Optional.of(project));

        // when & then
        assertThatThrownBy(() -> adminOrderExportService.exportProjectOrders(
                1L,
                LocalDate.of(2026, 9, 1),
                null,
                null,
                null
        )).isInstanceOf(OrderException.class);
        verifyNoInteractions(orderRepository);
    }

    @Test
    void exportOrdersByDate_시작일이종료일보다늦음_OrderException발생() {
        // when & then
        assertThatThrownBy(() -> adminOrderExportService.exportOrdersByDate(
                LocalDate.of(2026, 9, 6),
                LocalDate.of(2026, 9, 5),
                null,
                null
        )).isInstanceOf(OrderException.class);
        verifyNoInteractions(orderRepository);
    }

    private Project project(Long id, String title) {
        Project project = new Project(
                title,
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

    private Order order(Long id, Project project, LocalDateTime createdAt) {
        Order order = new Order(
                "ORD-" + id,
                testCustomer(),
                project,
                1L,
                OrderStatus.PAID,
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
        ReflectionTestUtils.setField(order, "createdAt", createdAt);
        return order;
    }

    private OrderBuyer buyer(Order order, String name) {
        OrderBuyer buyer = new OrderBuyer(
                order,
                OrderBuyerType.STUDENT,
                "인문캠퍼스",
                name,
                "컴퓨터공학과",
                "60123456",
                "010-1234-5678",
                "국민은행",
                "123456-78-901234",
                null,
                "buyer@example.com"
        );
        ReflectionTestUtils.setField(buyer, "orderId", order.getId());
        return buyer;
    }

    private OrderFulfillment fulfillment(Order order, OrderFulfillmentMethod method) {
        OrderFulfillment fulfillment = new OrderFulfillment(
                order,
                method,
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

    private Customer testCustomer() {
        return new Customer("buyer@mju.ac.kr");
    }
}
