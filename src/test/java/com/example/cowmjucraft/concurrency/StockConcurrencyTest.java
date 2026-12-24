package com.example.cowmjucraft.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cowmjucraft.domain.item.dto.request.AdminItemStockAdjustRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminProjectItemUpdateRequestDto;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.service.AdminItemService;
import com.example.cowmjucraft.domain.item.service.AdminItemStockService;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.service.AdminOrderPaymentService;
import com.example.cowmjucraft.domain.order.service.AdminProjectOrderService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.support.StockTestFixtures;
import java.util.ArrayList;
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
 * 이슈 #215 — 재고를 건드리는 쓰기 경로가 실제 MySQL에서 서로의 변경을 덮어쓰거나 교착에 빠지지 않는지 확인한다.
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
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setUp() {
        fixtures.ensureOrderPolicy();
    }

    @Test
    void update_관리자수정트랜잭션이열려있는동안결제확정이들어와도_차감분이사라지지않는다() throws Exception {
        // given — 재고 10, 3개짜리 입금 대기 주문
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        Long orderId = fixtures.order(fixtures.line(item, 3));
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch adminHasRead = new CountDownLatch(1);
        CountDownLatch paymentCommitted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        // when — 관리자 수정이 상품을 읽은 뒤 커밋하기 전에 결제확정이 끼어든다
        try {
            Future<?> adminUpdate = executor.submit(() -> transaction.executeWithoutResult(status -> {
                adminItemService.update(item.getId(), updateRequest());
                adminHasRead.countDown();
                // 락이 없던 시절에는 이 사이에 결제확정이 커밋되고, 관리자 커밋이 재고를 10으로 되돌렸다.
                // 락이 있으면 결제확정은 관리자 커밋을 기다리므로 이 대기는 시간 초과로 끝난다.
                awaitQuietly(paymentCommitted, 2);
            }));
            Future<?> payment = executor.submit(() -> {
                adminHasRead.await();
                adminOrderPaymentService.confirmPaid(orderId);
                paymentCommitted.countDown();
                return null;
            });
            adminUpdate.get(30, TimeUnit.SECONDS);
            payment.get(30, TimeUnit.SECONDS);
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
    void confirmPaid_재고보다많은주문을동시에결제확정하면_재고만큼만성공하고음수가되지않는다() throws Exception {
        // given — 재고 10, 1개짜리 주문 12건
        ProjectItem item = fixtures.normalItem(fixtures.project(), 10);
        List<Long> orderIds = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            orderIds.add(fixtures.order(fixtures.line(item, 1)));
        }

        // when
        List<Throwable> failures = runConcurrently(orderIds.size(), index -> () -> {
            adminOrderPaymentService.confirmPaid(orderIds.get(index));
            return null;
        });

        // then
        assertThat(failures).hasSize(2).allSatisfy(failure -> {
            assertThat(failure).isInstanceOf(OrderException.class);
            assertThat(((OrderException) failure).getErrorCode()).isEqualTo(OrderErrorType.INSUFFICIENT_STOCK);
        });
        assertThat(fixtures.stock(item)).isZero();
    }

    @Test
    void advanceOrderStatuses_상품순서가엇갈린일괄결제확정두건이동시에돌아도_교착없이전부처리된다() throws Exception {
        // given — 주문 id 오름차순으로 처리하면 A묶음은 상품1→상품2, B묶음은 상품2→상품1 순서로 잠그게 된다
        int rounds = 15;
        Project project = fixtures.project();
        ProjectItem first = fixtures.normalItem(project, 1000);
        ProjectItem second = fixtures.normalItem(project, 1000);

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
        assertThat(fixtures.stock(first)).isEqualTo(1000 - rounds * 2);
        assertThat(fixtures.stock(second)).isEqualTo(1000 - rounds * 2);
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
