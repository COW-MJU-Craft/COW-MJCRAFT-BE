package com.example.cowmjucraft.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cowmjucraft.domain.payout.dto.request.PayoutItemCreateAdminRequest;
import com.example.cowmjucraft.domain.payout.dto.request.PayoutItemUpdateAdminRequest;
import com.example.cowmjucraft.domain.payout.dto.request.PayoutUpdateAdminRequest;
import com.example.cowmjucraft.domain.payout.entity.Payout;
import com.example.cowmjucraft.domain.payout.entity.PayoutItemType;
import com.example.cowmjucraft.domain.payout.repository.PayoutRepository;
import com.example.cowmjucraft.domain.payout.service.admin.PayoutAdminService;
import com.example.cowmjucraft.domain.payout.service.admin.PayoutItemAdminService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.support.StockTestFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 이슈 #217 — 같은 정산서를 동시에 바꿔도 저장된 합계가 실제 항목의 합과 같은지 실제 MySQL에서 확인한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class PayoutSummaryConcurrencyTest {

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
    private PayoutRepository payoutRepository;
    @Autowired
    private PayoutAdminService payoutAdminService;
    @Autowired
    private PayoutItemAdminService payoutItemAdminService;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long projectId;
    private Long payoutId;

    @BeforeEach
    void setUp() {
        Project project = fixtures.project();
        projectId = project.getId();
        payoutId = payoutRepository.save(new Payout("정산서", "2026-2", project)).getId();
    }

    @Test
    void 항목추가수정삭제가동시에들어와도_합계가항목의합과같다() throws Exception {
        // given — 수정할 항목 5개, 삭제할 항목 5개
        List<Long> toUpdate = new ArrayList<>();
        List<Long> toDelete = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            toUpdate.add(createItem(PayoutItemType.INCOME, 1_000));
            toDelete.add(createItem(PayoutItemType.EXPENSE, 300));
        }

        // when
        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Long updateId = toUpdate.get(i);
            Long deleteId = toDelete.get(i);
            tasks.add(() -> {
                createItem(PayoutItemType.EXPENSE, 100);
                return null;
            });
            tasks.add(() -> {
                payoutItemAdminService.updatePayoutItem(payoutId, updateId, updateRequest(2_000));
                return null;
            });
            tasks.add(() -> {
                payoutItemAdminService.deletePayoutItem(payoutId, deleteId);
                return null;
            });
        }
        runConcurrently(tasks);

        // then — 수입 2,000 × 5, 지출 100 × 5
        assertSummary(10_000, 500);
    }

    @Test
    void 제목수정트랜잭션이열려있는동안항목이추가돼도_합계가옛값으로돌아가지않는다() throws Exception {
        // given
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch titleUpdateHasRead = new CountDownLatch(1);
        CountDownLatch itemCommitted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        // when — 제목 수정이 정산서를 읽고 커밋하기 전에 항목 추가가 끼어든다
        try {
            Future<?> titleUpdate = executor.submit(() -> transaction.executeWithoutResult(status -> {
                payoutAdminService.updatePayout(payoutId, payoutUpdateRequest());
                titleUpdateHasRead.countDown();
                // 락이 있으면 항목 추가는 이 커밋을 기다리므로 대기는 시간 초과로 끝난다.
                awaitQuietly(itemCommitted, 2);
            }));
            Future<?> itemCreate = executor.submit(() -> {
                titleUpdateHasRead.await();
                createItem(PayoutItemType.INCOME, 5_000);
                itemCommitted.countDown();
                return null;
            });
            titleUpdate.get(30, TimeUnit.SECONDS);
            itemCreate.get(30, TimeUnit.SECONDS);
        } finally {
            executor.shutdown();
        }

        // then
        assertThat(payoutRepository.findById(payoutId).orElseThrow().getTitle()).isEqualTo("고친 제목");
        assertSummary(5_000, 0);
    }

    private void assertSummary(long income, long expense) {
        Payout payout = payoutRepository.findById(payoutId).orElseThrow();
        assertThat(sumOfItems(PayoutItemType.INCOME)).as("수입 항목의 합").isEqualTo(income);
        assertThat(sumOfItems(PayoutItemType.EXPENSE)).as("지출 항목의 합").isEqualTo(expense);
        assertThat(payout.getTotalIncome()).as("저장된 총수입").isEqualTo(income);
        assertThat(payout.getTotalExpense()).as("저장된 총지출").isEqualTo(expense);
        assertThat(payout.getNetProfit()).as("저장된 순이익").isEqualTo(income - expense);
    }

    private long sumOfItems(PayoutItemType type) {
        return jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM payout_items WHERE payout_id = ? AND type = ?",
                Long.class, payoutId, type.name()
        );
    }

    private Long createItem(PayoutItemType type, long amount) {
        PayoutItemCreateAdminRequest request = new PayoutItemCreateAdminRequest();
        fill(request, type, amount);
        return payoutItemAdminService.createPayoutItem(payoutId, request).getPayoutItemId();
    }

    private PayoutItemUpdateAdminRequest updateRequest(long amount) {
        PayoutItemUpdateAdminRequest request = new PayoutItemUpdateAdminRequest();
        fill(request, PayoutItemType.INCOME, amount);
        return request;
    }

    private void fill(Object request, PayoutItemType type, long amount) {
        ReflectionTestUtils.setField(request, "type", type);
        ReflectionTestUtils.setField(request, "name", "항목");
        ReflectionTestUtils.setField(request, "amount", amount);
    }

    private PayoutUpdateAdminRequest payoutUpdateRequest() {
        PayoutUpdateAdminRequest request = new PayoutUpdateAdminRequest();
        ReflectionTestUtils.setField(request, "title", "고친 제목");
        ReflectionTestUtils.setField(request, "semester", "2026-2");
        ReflectionTestUtils.setField(request, "projectId", projectId);
        return request;
    }

    /** 작업들을 한꺼번에 출발시킨다. 하나라도 실패하면 예외가 올라온다. */
    private void runConcurrently(List<Callable<Void>> tasks) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (Callable<Void> task : tasks) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return task.call();
                }));
            }
            ready.await();
            start.countDown();
            for (Future<Void> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdown();
        }
    }

    private void awaitQuietly(CountDownLatch latch, int seconds) {
        try {
            latch.await(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
