package com.example.cowmjucraft.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import com.example.cowmjucraft.domain.customer.dto.request.CustomerEnrollRequestDto;
import com.example.cowmjucraft.domain.customer.dto.response.CustomerEnrollResponseDto;
import com.example.cowmjucraft.domain.customer.repository.CustomerRepository;
import com.example.cowmjucraft.domain.customer.service.CustomerAccountService;
import com.example.cowmjucraft.domain.customer.service.CustomerCodeMailSender;
import com.example.cowmjucraft.domain.customer.service.CustomerEmailCodeService;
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
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 이슈 #229 — 처음 쓰는 이메일의 인증·주문이 첫 시도에 성공하는지 실제 MySQL에서 검증한다.
 *
 * <p>예전에는 고객 행을 별도 트랜잭션으로 INSERT한 뒤 재조회했는데, MySQL 기본 격리 수준
 * (REPEATABLE READ)에서는 호출부 스냅샷에 새 행이 보이지 않아 항상 한 번 실패했다. H2는
 * READ COMMITTED라 이 문제가 드러나지 않으므로 Testcontainers MySQL로 돌린다.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class NewEmailOrderMySqlTest {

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
        registry.add("app.customer-code-pepper", () -> "test-only-pepper");
    }

    @Autowired
    private CustomerAccountService customerAccountService;
    @Autowired
    private CustomerEmailCodeService customerEmailCodeService;
    @Autowired
    private CustomerRepository customerRepository;
    @Autowired
    private OrderCreateService orderCreateService;
    @Autowired
    private OrderPolicyRepository orderPolicyRepository;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private ProjectItemRepository projectItemRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private CustomerCodeMailSender customerCodeMailSender;

    @BeforeEach
    void ensureOrderPolicy() {
        if (orderPolicyRepository.findFirstByOrderByIdAsc().isEmpty()) {
            orderPolicyRepository.save(new OrderPolicy(3000));
        }
    }

    @Test
    void enroll_처음쓰는이메일_첫시도에성공하고고객행을만들지않는다() {
        // given — 인증 코드를 발급받는다 (메일 발송은 가로채 코드만 얻는다)
        String email = uniqueEmail();
        customerEmailCodeService.issue(email, "127.0.0.1");
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(customerCodeMailSender).send(eq(email), code.capture());

        // when — 첫 시도
        CustomerEnrollResponseDto response = customerAccountService.enroll(
                new CustomerEnrollRequestDto(email, code.getValue(), "Throwaway!2026pw", null)
        );

        // then
        assertThat(response.email()).isEqualTo(email);
        assertThat(response.profileSaved()).isFalse();
        assertThat(customerRepository.findByEmail(email)).isEmpty();
    }

    @Test
    void createOrder_처음쓰는이메일_첫시도에성공하고고객없이저장된다() {
        // given
        String email = uniqueEmail();
        ProjectItem item = normalItem(10);

        // when — 첫 시도
        OrderCreateResponseDto response = orderCreateService.createOrder(orderRequest(item.getId(), email));

        // then — 주문은 저장되고 customer_id는 비어 있다 (V16: NULL 허용)
        assertThat(response.orderId()).isNotNull();
        Long customerId = jdbcTemplate.queryForObject(
                "SELECT customer_id FROM orders WHERE id = ?", Long.class, response.orderId());
        assertThat(customerId).isNull();
        assertThat(customerRepository.findByEmail(email)).isEmpty();
        String buyerEmail = jdbcTemplate.queryForObject(
                "SELECT email FROM order_buyer WHERE order_id = ?", String.class, response.orderId());
        assertThat(buyerEmail).isEqualTo(email);
    }

    private String uniqueEmail() {
        return "new-" + UUID.randomUUID() + "@example.com";
    }

    private ProjectItem normalItem(int stockQty) {
        Project project = projectRepository.save(new Project(
                "테스트 프로젝트", "요약", "설명", "thumb.png", List.of(),
                LocalDate.now().plusDays(7), ProjectStatus.OPEN, ProjectCategory.GOODS
        ));
        return projectItemRepository.save(new ProjectItem(
                project, "테스트 상품", "요약", "설명", 1000,
                ItemSaleType.NORMAL, ItemStatus.OPEN, ItemType.PHYSICAL, "thumb.png",
                null, null, null, stockQty
        ));
    }

    private OrderCreateRequestDto orderRequest(Long projectItemId, String buyerEmail) {
        return new OrderCreateRequestDto(
                null,
                null,
                "홍길동",
                true,
                true,
                true,
                List.of(new OrderCreateItemRequestDto(projectItemId, 1, null)),
                new OrderCreateBuyerRequestDto(
                        OrderBuyerType.EXTERNAL, null, "홍길동", null, null,
                        "010-0000-0000", "국민", "000-00-000000", null, buyerEmail
                ),
                new OrderCreateFulfillmentRequestDto(
                        OrderFulfillmentMethod.PICKUP, "홍길동", "010-0000-0000", true,
                        null, null, null, null
                )
        );
    }
}
