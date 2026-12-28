package com.example.cowmjucraft.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cowmjucraft.domain.order.entity.MailOutbox;
import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.repository.MailOutboxRepository;
import com.example.cowmjucraft.domain.order.service.MailOutboxMessage;
import com.example.cowmjucraft.domain.order.service.MailOutboxService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.entity.ProjectCategory;
import com.example.cowmjucraft.domain.project.entity.ProjectStatus;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 실제 MySQL에 Flyway 마이그레이션을 전부 적용한 뒤
 * Hibernate validate로 엔티티-스키마 일치를 검증한다.
 *
 * - context 기동 자체가 검증: flyway 적용 실패 또는 validate 불일치 시 기동 실패
 * - V1__baseline.sql이 엔티티와 어긋나면 이 테스트가 CI에서 잡아낸다
 * - 로컬에 Docker가 없으면 자동 skip (CI runner에는 Docker 내장)
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class MySqlMigrationVerificationTest {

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
    private ProjectRepository projectRepository;

    @Autowired
    private MailOutboxRepository mailOutboxRepository;

    @Autowired
    private MailOutboxService mailOutboxService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 마이그레이션_적용_후_엔티티와_스키마가_일치한다() {
        // context 기동 성공 = flyway 전체 적용 + hibernate validate 통과
    }

    @Test
    void 주문상태_마이그레이션_신규상태가반영된다() {
        String orderStatusColumnType = jdbcTemplate.queryForObject(
                """
                        SELECT COLUMN_TYPE
                        FROM INFORMATION_SCHEMA.COLUMNS
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME = 'orders'
                          AND COLUMN_NAME = 'status'
                """,
                String.class
        );

        assertThat(orderStatusColumnType)
                .contains("IN_PRODUCTION", "READY_TO_SHIP", "DELIVERED");
    }

    @Test
    void 운송장_마이그레이션_운송장정보컬럼이반영된다() {
        Integer trackingInformationLength = jdbcTemplate.queryForObject(
                """
                        SELECT CHARACTER_MAXIMUM_LENGTH
                        FROM INFORMATION_SCHEMA.COLUMNS
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME = 'order_fulfillment'
                          AND COLUMN_NAME = 'tracking_information'
                        """,
                Integer.class
        );

        assertThat(trackingInformationLength).isEqualTo(500);
    }

    @Test
    void 상품옵션_마이그레이션_옵션값재고컬럼이_nullable로반영된다() {
        String isNullable = jdbcTemplate.queryForObject(
                """
                        SELECT IS_NULLABLE
                        FROM INFORMATION_SCHEMA.COLUMNS
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME = 'item_option_values'
                          AND COLUMN_NAME = 'stock_qty'
                        """,
                String.class
        );

        assertThat(isNullable).isEqualTo("YES");
    }

    @Test
    void 주문옵션_마이그레이션_옵션값참조FK가반영된다() {
        Integer fkCount = jdbcTemplate.queryForObject(
                """
                        SELECT COUNT(*)
                        FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME = 'order_item_options'
                          AND COLUMN_NAME = 'option_value_id'
                          AND REFERENCED_TABLE_NAME = 'item_option_values'
                        """,
                Integer.class
        );

        assertThat(fkCount).isEqualTo(1);
    }

    @Test
    void 마이그레이션된_스키마에서_핵심_리포지토리가_동작한다() {
        Project project = new Project(
                "테스트 프로젝트",
                "요약",
                "설명",
                "thumb/key.png",
                List.of("images/a.png"),
                LocalDate.now().plusDays(7),
                ProjectStatus.OPEN,
                ProjectCategory.GOODS
        );

        Long id = projectRepository.save(project).getId();

        assertThat(projectRepository.findById(id))
                .isPresent()
                .hasValueSatisfying(found -> assertThat(found.getTitle()).isEqualTo("테스트 프로젝트"));
    }

    @ParameterizedTest
    @EnumSource(MailOutboxEventType.class)
    void 메일_종류_마이그레이션_모든종류를저장하고읽는다(MailOutboxEventType eventType) {
        LocalDateTime now = LocalDateTime.now();
        // 선점 테스트가 가져가지 않도록 먼 미래에 발송할 건으로 넣는다.
        Long id = mailOutboxRepository.save(new MailOutbox(
                eventType, 999L, 1L, "buyer@example.com", "홍길동", "ORD-ENUM", "https://example.com/lookup",
                null, null, now, now.plusYears(1)
        )).getId();

        assertThat(mailOutboxRepository.findById(id))
                .hasValueSatisfying(found -> assertThat(found.getEventType()).isEqualTo(eventType));
    }

    @Test
    void 메일_Outbox_대기건을_SKIP_LOCKED로_선점한다() {
        LocalDateTime now = LocalDateTime.now();
        mailOutboxRepository.save(new MailOutbox(
                MailOutboxEventType.PAID_CONFIRMED,
                1L,
                1L,
                "buyer@example.com",
                "홍길동",
                "ORD-OUTBOX-001",
                "https://example.com/orders/view?token=token",
                null,
                now,
                null,
                now
        ));

        List<MailOutboxMessage> claimed = mailOutboxService.claimBatch(now, now.minusMinutes(5), 10);

        assertThat(claimed).hasSize(1);
        assertThat(claimed.getFirst().claimToken()).isNotBlank();
        assertThat(claimed.getFirst().attemptCount()).isEqualTo(1);
    }
}
