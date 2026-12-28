package com.example.cowmjucraft.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateBuyerRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateFulfillmentRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateItemRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateRequestDto;
import com.example.cowmjucraft.domain.order.dto.response.OrderCreateResponseDto;
import com.example.cowmjucraft.domain.order.entity.MailOutbox;
import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.OrderBuyerType;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderPolicy;
import com.example.cowmjucraft.domain.order.repository.MailOutboxRepository;
import com.example.cowmjucraft.domain.order.repository.OrderPolicyRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.order.service.AdminOrderPaymentService;
import com.example.cowmjucraft.domain.order.service.AdminOrderTrackingInformationService;
import com.example.cowmjucraft.domain.order.service.AdminOrderTrackingUploadService;
import com.example.cowmjucraft.domain.order.service.AdminProjectOrderService;
import com.example.cowmjucraft.domain.order.service.OrderCreateService;
import com.example.cowmjucraft.domain.order.service.OrderMailContentReader;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.entity.ProjectCategory;
import com.example.cowmjucraft.domain.project.entity.ProjectStatus;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 이슈 #243 — 상태와 운송장이 어떤 순서로 들어와도 발송 안내가 주문당 한 번만 적재되는지 실제 MySQL에서 확인한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class OrderDispatchMailMySqlTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");

    @DynamicPropertySource
    static void overrideDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MySQLDialect");
    }

    @Autowired
    private AdminProjectOrderService adminProjectOrderService;
    @Autowired
    private AdminOrderTrackingInformationService trackingInformationService;
    @Autowired
    private AdminOrderTrackingUploadService trackingUploadService;
    @Autowired
    private AdminOrderPaymentService adminOrderPaymentService;
    @Autowired
    private OrderCreateService orderCreateService;
    @Autowired
    private OrderMailContentReader orderMailContentReader;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private MailOutboxRepository mailOutboxRepository;
    @Autowired
    private OrderPolicyRepository orderPolicyRepository;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private ProjectItemRepository projectItemRepository;

    private Long projectId;

    @BeforeEach
    void setUp() {
        if (orderPolicyRepository.findFirstByOrderByIdAsc().isEmpty()) {
            orderPolicyRepository.save(new OrderPolicy(3000));
        }
    }

    @Test
    void 발송완료먼저_운송장나중_운송장을넣은순간한번적재한다() {
        // given
        Long orderId = readyToShipOrder(OrderFulfillmentMethod.DELIVERY);

        // when & then — 운송장 없이 발송 완료만으로는 보내지 않는다
        adminProjectOrderService.advanceOrderStatus(projectId, orderId);
        assertThat(dispatchMails(orderId)).isEmpty();

        trackingInformationService.updateTrackingInformation(projectId, orderId, "CJ 1");
        assertThat(dispatchMails(orderId)).hasSize(1);
        assertThat(orderMailContentReader.read(orderId).trackingInformation()).isEqualTo("CJ 1");

        // when & then — 수정하거나 지웠다가 다시 넣어도 보내지 않는다
        trackingInformationService.updateTrackingInformation(projectId, orderId, "CJ 2");
        trackingInformationService.updateTrackingInformation(projectId, orderId, "");
        trackingInformationService.updateTrackingInformation(projectId, orderId, "CJ 3");
        assertThat(dispatchMails(orderId)).hasSize(1);
    }

    @Test
    void 운송장먼저_발송완료나중_발송완료로바꾼순간한번적재한다() {
        // given
        Long orderId = readyToShipOrder(OrderFulfillmentMethod.DELIVERY);

        // when & then
        trackingInformationService.updateTrackingInformation(projectId, orderId, "CJ 1");
        assertThat(dispatchMails(orderId)).isEmpty();

        adminProjectOrderService.advanceOrderStatus(projectId, orderId);
        assertThat(dispatchMails(orderId)).hasSize(1);
    }

    @Test
    void 엑셀업로드_같은파일을다시올려도한번만적재한다() throws IOException {
        // given
        Long orderId = readyToShipOrder(OrderFulfillmentMethod.DELIVERY);
        byte[] file = trackingFile(orderRepository.findById(orderId).orElseThrow().getOrderNo());

        // when
        int first = trackingUploadService.upload(projectId, file).successCount();
        int second = trackingUploadService.upload(projectId, file).successCount();

        // then
        assertThat(first).isEqualTo(1);
        assertThat(second).isEqualTo(1);
        assertThat(dispatchMails(orderId)).hasSize(1);
    }

    @Test
    void 현장수령_적재하지않는다() {
        // given
        Long orderId = readyToShipOrder(OrderFulfillmentMethod.PICKUP);

        // when
        trackingInformationService.updateTrackingInformation(projectId, orderId, "CJ 1");
        adminProjectOrderService.advanceOrderStatus(projectId, orderId);

        // then
        assertThat(dispatchMails(orderId)).isEmpty();
    }

    private List<MailOutbox> dispatchMails(Long orderId) {
        return mailOutboxRepository.findAll().stream()
                .filter(outbox -> outbox.getEventType() == MailOutboxEventType.DISPATCHED)
                .filter(outbox -> outbox.getAggregateId().equals(orderId))
                .toList();
    }

    private byte[] trackingFile(String orderNo) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("주문목록");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("주문번호");
            header.createCell(1).setCellValue("운송장");
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue(orderNo);
            row.createCell(1).setCellValue("CJ 1");
            workbook.write(outputStream);
            return outputStream.toByteArray();
        }
    }

    private Long readyToShipOrder(OrderFulfillmentMethod method) {
        Project project = projectRepository.save(new Project(
                "테스트 프로젝트", "요약", "설명", "thumb.png", List.of(),
                LocalDate.now().plusDays(7), ProjectStatus.OPEN, ProjectCategory.GOODS
        ));
        projectId = project.getId();
        ProjectItem item = projectItemRepository.save(new ProjectItem(
                project, "테스트 상품", "요약", "설명", 1000,
                ItemSaleType.NORMAL, ItemStatus.OPEN, ItemType.PHYSICAL, "thumb.png",
                null, null, null, 10
        ));
        boolean delivery = method == OrderFulfillmentMethod.DELIVERY;
        Long orderId = orderCreateService.createOrder(new OrderCreateRequestDto(
                null, null, "홍길동", true, true, true,
                List.of(new OrderCreateItemRequestDto(item.getId(), 1, null)),
                new OrderCreateBuyerRequestDto(
                        OrderBuyerType.EXTERNAL, null, "홍길동", null, null,
                        "010-0000-0000", "국민", "000-00-000000", null, "buyer@example.com"
                ),
                new OrderCreateFulfillmentRequestDto(
                        method, "홍길동", "010-0000-0000", true,
                        delivery ? "12345" : null, delivery ? "서울시" : null, null, null
                )
        )).orderId();
        adminOrderPaymentService.confirmPaid(orderId);
        adminProjectOrderService.advanceOrderStatus(projectId, orderId);
        adminProjectOrderService.advanceOrderStatus(projectId, orderId);
        return orderId;
    }
}
