package com.example.cowmjucraft.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cowmjucraft.domain.item.dto.request.AdminItemStockAdjustRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminProjectItemUpdateRequestDto;
import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.service.AdminItemService;
import com.example.cowmjucraft.domain.item.service.AdminItemStockService;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.order.service.AdminOrderPaymentService;
import com.example.cowmjucraft.domain.order.service.AdminOrderQueryService;
import com.example.cowmjucraft.domain.order.service.AdminOrderRefundService;
import com.example.cowmjucraft.domain.order.service.AdminProjectOrderService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.support.StockTestFixtures;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 이슈 #215·#213·#214 — 재고를 건드리는 쓰기 경로가 실제 MySQL에서 서로의 변경을 덮어쓰거나 교착에 빠지지 않고,
 * 동시에 들어온 주문이 재고를 넘겨 받지 않는지 확인한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class StockConcurrencyTest {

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
    private StockTestFixtures fixtures;
    @Autowired
    private AdminItemService adminItemService;
    @Autowired
    private AdminItemStockService adminItemStockService;
    @Autowired
    private AdminOrderPaymentService adminOrderPaymentService;
    @Autowired
    private AdminProjectOrderService adminProjectOrderService;
    @Autowired
    private AdminOrderQueryService adminOrderQueryService;
    @Autowired
    private AdminOrderRefundService adminOrderRefundService;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setUp() {
        fixtures.ensureOrderPolicy();
    }

    @Test
    void update_관리자수정트랜잭션이열려있는동안주문이들어와도_차감분이사라지지않는다() throws Exception {
        // given — 재고 10
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch adminHasRead = new CountDownLatch(1);
        CountDownLatch orderCommitted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        // when — 관리자 수정이 상품을 읽은 뒤 커밋하기 전에 3개짜리 주문이 끼어든다
        try {
            Future<?> adminUpdate = executor.submit(() -> transaction.executeWithoutResult(status -> {
                adminItemService.update(item.getId(), updateRequest());
                adminHasRead.countDown();
                // 락이 없던 시절에는 이 사이에 주문이 커밋되고, 관리자 커밋이 재고를 10으로 되돌렸다.
                // 락이 있으면 주문은 관리자 커밋을 기다리므로 이 대기는 시간 초과로 끝난다.
                awaitQuietly(orderCommitted, 2);
            }));
            Future<?> order = executor.submit(() -> {
                adminHasRead.await();
                fixtures.order(fixtures.line(item, 3));
                orderCommitted.countDown();
                return null;
            });
            adminUpdate.get(30, TimeUnit.SECONDS);
            order.get(30, TimeUnit.SECONDS);
        } finally {
            executor.shutdown();
        }

        // then
        assertThat(fixtures.stock(item)).isEqualTo(7);
    }

    @Test
    void adjustStock_동시에20번1씩줄이면_정확히20이줄어든다() throws Exception {
        // given
        ProjectItem item = fixtures.normalItem(fixtures.project(), 50);

        // when
        List<Throwable> failures = runConcurrently(20, index -> () -> {
            adminItemStockService.adjustStock(item.getId(), new AdminItemStockAdjustRequestDto(-1));
            return null;
        });

        // then
        assertThat(failures).isEmpty();
        assertThat(fixtures.stock(item)).isEqualTo(30);
    }

    @Test
    void createOrder_재고보다많은주문이동시에들어오면_재고만큼만받고나머지는거절한다() throws Exception {
        // given — 재고 10, 1개짜리 주문 30건이 한꺼번에 들어온다
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        List<Long> createdOrderIds = Collections.synchronizedList(new ArrayList<>());

        // when
        List<Throwable> failures = runConcurrently(30, index -> () -> {
            createdOrderIds.add(fixtures.order(fixtures.line(item, 1)));
            return null;
        });

        // then — 이슈 #213: 예전에는 30건이 모두 접수돼 20건이 초과 주문이 됐다
        assertThat(createdOrderIds).hasSize(10);
        assertThat(failures).hasSize(20).allSatisfy(failure -> {
            assertThat(failure).isInstanceOf(OrderException.class);
            assertThat(((OrderException) failure).getErrorCode()).isEqualTo(OrderErrorType.INSUFFICIENT_STOCK);
        });
        assertThat(fixtures.stock(item)).isZero();
    }

    @Test
    void createOrder_같은옵션값을동시에주문해도_옵션값재고만큼만받는다() throws Exception {
        // given — 옵션값 재고 5, 2개짜리 주문 6건 (2건만 들어갈 수 있다)
        ProjectItem item = fixtures.normalItem(fixtures.project(), null);
        ItemOptionValue black = fixtures.optionValue(item, true, 5);

        // when
        List<Throwable> failures = runConcurrently(6, index -> () -> fixtures.order(fixtures.line(item, 2, black)));

        // then
        assertThat(failures).hasSize(4);
        assertThat(fixtures.optionStock(black)).isEqualTo(1);
    }

    @Test
    void createOrder_상품을서로반대순서로담은주문이동시에들어와도_교착없이처리된다() throws Exception {
        // given — 주문서의 상품 순서와 상관없이 id 오름차순으로 잠가야 교착이 나지 않는다
        int rounds = 15;
        Project project = fixtures.project();
        ProjectItem first = fixtures.normalItem(project, 1000);
        ProjectItem second = fixtures.normalItem(project, 1000);

        for (int round = 0; round < rounds; round++) {
            // when
            List<Throwable> failures = runConcurrently(4, index -> () -> index % 2 == 0
                    ? fixtures.order(fixtures.line(first, 1), fixtures.line(second, 1))
                    : fixtures.order(fixtures.line(second, 1), fixtures.line(first, 1)));

            // then
            assertThat(failures).as("%d번째 라운드", round).isEmpty();
        }
        assertThat(fixtures.stock(first)).isEqualTo(1000 - rounds * 4);
        assertThat(fixtures.stock(second)).isEqualTo(1000 - rounds * 4);
    }

    @Test
    void 같은주문의입금확인과취소가동시에들어오면_하나만성공하고재고는그결과와맞는다() throws Exception {
        for (int round = 0; round < 10; round++) {
            // given
            ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
            Long orderId = fixtures.order(fixtures.line(item, 3));

            // when
            List<Throwable> failures = runConcurrently(2, index -> () -> index == 0
                    ? adminOrderPaymentService.confirmPaid(orderId)
                    : adminOrderQueryService.cancelOrder(orderId, "동시 취소"));

            // then — 입금 확인이 이기면 뒤따른 취소는 환불 요청으로 바뀌어 성공할 수 있다. 어느 쪽이든 재고는 한 번만 움직인다.
            OrderStatus status = orderRepository.findById(orderId).orElseThrow().getStatus();
            if (status == OrderStatus.CANCELED) {
                assertThat(failures).as("%d번째 라운드", round).hasSize(1);
                assertThat(fixtures.stock(item)).isEqualTo(10);
            } else {
                assertThat(status).isIn(OrderStatus.PAID, OrderStatus.REFUND_REQUESTED);
                assertThat(failures).as("%d번째 라운드", round).isEmpty();
                assertThat(fixtures.stock(item)).isEqualTo(7);
            }
        }
    }

    @Test
    void confirmRefund_같은주문의환불완료가동시에여러번들어와도_재고는한번만돌아온다() throws Exception {
        // given — 재고 10에서 3개 주문이 결제된 뒤 환불 요청됐다. 공동구매 상품도 2개 담겨 있다.
        Project project = fixtures.project();
        ProjectItem item = fixtures.normalItem(project, 10);
        ProjectItem groupbuy = fixtures.groupbuyItem(project, 100);
        adminOrderPaymentService.confirmPaid(fixtures.order(fixtures.line(groupbuy, 5)));
        Long orderId = fixtures.order(fixtures.line(item, 3), fixtures.line(groupbuy, 2));
        adminOrderPaymentService.confirmPaid(orderId);
        adminOrderQueryService.cancelOrder(orderId, "환불 요청");
        assertThat(fixtures.stock(item)).isEqualTo(7);
        assertThat(fixtures.funded(groupbuy)).isEqualTo(7);

        // when — 관리자가 환불 완료 버튼을 여러 번 눌렀다
        List<Throwable> failures = runConcurrently(5, index -> () -> adminOrderRefundService.confirmRefund(orderId));

        // then — 한 번만 성공하고, 재고는 13이 아니라 10이다
        assertThat(failures).hasSize(4).allSatisfy(failure -> assertThat(failure).isInstanceOf(OrderException.class));
        assertThat(fixtures.stock(item)).isEqualTo(10);
        assertThat(fixtures.funded(groupbuy)).isEqualTo(5);
    }

    @Test
    void advanceOrderStatuses_상품순서가엇갈린일괄결제확정두건이동시에돌아도_교착없이전부처리된다() throws Exception {
        // given — 공동구매는 입금 확인 때 달성 수량을 쓴다.
        // 주문 id 오름차순으로 처리하면 A묶음은 상품1→상품2, B묶음은 상품2→상품1 순서로 잠그게 된다
        int rounds = 15;
        Project project = fixtures.project();
        ProjectItem first = fixtures.groupbuyItem(project, 1000);
        ProjectItem second = fixtures.groupbuyItem(project, 1000);

        for (int round = 0; round < rounds; round++) {
            Long a1 = fixtures.order(fixtures.line(first, 1));
            Long b1 = fixtures.order(fixtures.line(second, 1));
            Long b2 = fixtures.order(fixtures.line(first, 1));
            Long a2 = fixtures.order(fixtures.line(second, 1));
            List<List<Long>> bulks = List.of(List.of(a1, a2), List.of(b1, b2));

            // when
            List<Throwable> failures = runConcurrently(2, index -> () -> {
                adminProjectOrderService.advanceOrderStatuses(project.getId(), bulks.get(index));
                return null;
            });

            // then — 교착이 나면 MySQL이 한쪽을 롤백시키고 예외가 올라온다
            assertThat(failures).as("%d번째 라운드", round).isEmpty();
        }
        assertThat(fixtures.funded(first)).isEqualTo(rounds * 2);
        assertThat(fixtures.funded(second)).isEqualTo(rounds * 2);
    }

    /** 작업들을 한꺼번에 출발시키고, 실패한 작업의 예외를 모아 돌려준다. */
    private List<Throwable> runConcurrently(int count, TaskFactory factory) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        List<Throwable> failures = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                Callable<Object> task = factory.create(i);
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return task.call();
                }));
            }
            ready.await();
            start.countDown();
            for (Future<Object> future : futures) {
                try {
                    future.get(60, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }
        } finally {
            executor.shutdown();
        }
        return failures;
    }

    private void awaitQuietly(CountDownLatch latch, int seconds) {
        try {
            latch.await(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private AdminProjectItemUpdateRequestDto updateRequest() {
        return new AdminProjectItemUpdateRequestDto(
                "일반 상품", "요약", "설명을 고쳤습니다", 1000,
                ItemSaleType.NORMAL, ItemStatus.OPEN, "thumb.png", null, ItemType.PHYSICAL, null
        );
    }

    @FunctionalInterface
    private interface TaskFactory {
        Callable<Object> create(int index);
    }
}
