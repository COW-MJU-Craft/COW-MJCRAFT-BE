package com.example.cowmjucraft.concurrency;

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
import com.example.cowmjucraft.domain.order.entity.MailOutbox;
import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.OrderBuyerType;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderPolicy;
import com.example.cowmjucraft.domain.order.repository.MailOutboxRepository;
import com.example.cowmjucraft.domain.order.repository.OrderPolicyRepository;
import com.example.cowmjucraft.domain.order.service.AdminOrderBuyerEmailService;
import com.example.cowmjucraft.domain.order.service.OrderCreateService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.entity.ProjectCategory;
import com.example.cowmjucraft.domain.project.entity.ProjectStatus;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
 * 이슈 #212 — 메일 대기열 버전을 "현재 최대 + 1"로 매기는 방식이 실제 MySQL에서
 * 동시 요청에도 유니크 제약에 걸리지 않는지 확인한다. 주문 행 락이 버전 계산을 직렬화해야 한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class BuyerEmailCorrectionConcurrencyTest {

    private static final int CONCURRENCY = 6;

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
    private AdminOrderBuyerEmailService adminOrderBuyerEmailService;
    @Autowired
    private OrderCreateService orderCreateService;
    @Autowired
    private OrderPolicyRepository orderPolicyRepository;
    @Autowired
    private MailOutboxRepository mailOutboxRepository;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private ProjectItemRepository projectItemRepository;

    @BeforeEach
    void ensureOrderPolicy() {
        if (orderPolicyRepository.findFirstByOrderByIdAsc().isEmpty()) {
            orderPolicyRepository.save(new OrderPolicy(3000));
        }
    }

    @Test
    void correctBuyerEmail_같은주문을동시에정정해도_전부성공하고버전이겹치지않는다() throws Exception {
        // given
        Long orderId = createOrder();

        ExecutorService executor = Executors.newFixedThreadPool(CONCURRENCY);
        CountDownLatch ready = new CountDownLatch(CONCURRENCY);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        // when
        try {
            for (int i = 0; i < CONCURRENCY; i++) {
                String email = "race-" + i + "-" + UUID.randomUUID() + "@example.com";
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    adminOrderBuyerEmailService.correctBuyerEmail(orderId, email);
                    return null;
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> future : futures) {
                // 하나라도 유니크 제약에 걸리면 여기서 예외가 터진다
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdown();
        }

        // then — 주문 생성분 1건 + 정정 6건이 1..7로 빈틈없이 쌓인다
        List<Long> versions = mailOutboxRepository.findAll().stream()
                .filter(outbox -> outbox.getAggregateId().equals(orderId)
                        && outbox.getEventType() == MailOutboxEventType.ORDER_VIEW_LINK)
                .map(MailOutbox::getAggregateVersion)
                .sorted()
                .toList();
        assertThat(versions).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L);
    }

    private Long createOrder() {
        Project project = projectRepository.save(new Project(
                "테스트 프로젝트", "요약", "설명", "thumb.png", List.of(),
                LocalDate.now().plusDays(7), ProjectStatus.OPEN, ProjectCategory.GOODS
        ));
        ProjectItem item = projectItemRepository.save(new ProjectItem(
                project, "테스트 상품", "요약", "설명", 1000,
                ItemSaleType.NORMAL, ItemStatus.OPEN, ItemType.PHYSICAL, "thumb.png",
                null, null, null, 10
        ));
        return orderCreateService.createOrder(new OrderCreateRequestDto(
                null,
                null,
                "홍길동",
                true,
                true,
                true,
                List.of(new OrderCreateItemRequestDto(item.getId(), 1, null)),
                new OrderCreateBuyerRequestDto(
                        OrderBuyerType.EXTERNAL, null, "홍길동", null, null,
                        "010-1234-5678", "국민", "000-00-000000", null,
                        "typo-" + UUID.randomUUID() + "@example.com"
                ),
                new OrderCreateFulfillmentRequestDto(
                        OrderFulfillmentMethod.PICKUP, "홍길동", "010-1234-5678", true,
                        null, null, null, null
                )
        )).orderId();
    }
}
