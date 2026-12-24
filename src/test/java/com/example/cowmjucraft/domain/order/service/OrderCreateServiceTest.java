package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import org.mockito.InOrder;
import org.mockito.ArgumentCaptor;
import com.example.cowmjucraft.domain.customer.entity.Customer;
import com.example.cowmjucraft.domain.customer.service.CustomerAccountService;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemOptionGroup;
import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.repository.ItemOptionGroupRepository;
import com.example.cowmjucraft.domain.item.repository.ItemOptionValueRepository;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateBuyerRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateFulfillmentRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateItemRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateRequestDto;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyerType;
import com.example.cowmjucraft.domain.order.entity.OrderItemOption;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderPolicy;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderAuthRepository;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderFulfillmentRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import com.example.cowmjucraft.domain.order.repository.OrderPolicyRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import com.example.cowmjucraft.global.security.PasswordPolicy;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static com.example.cowmjucraft.domain.order.OrderTestFixtures.project;

@ExtendWith(MockitoExtension.class)
class OrderCreateServiceTest {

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
    @Mock
    private OrderAuthRepository orderAuthRepository;
    @Mock
    private ProjectItemRepository projectItemRepository;
    @Mock
    private ItemOptionGroupRepository itemOptionGroupRepository;
    @Mock
    private ItemOptionValueRepository itemOptionValueRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private OrderViewTokenService orderViewTokenService;
    @Mock
    private MailOutboxService mailOutboxService;
    @Mock
    private OrderPolicyRepository orderPolicyRepository;

    @Mock
    private CustomerAccountService customerAccountService;

    @Mock
    private OrderLookupLinkBuilder orderLookupLinkBuilder;
    @Mock
    private ProjectRepository projectRepository;

    private OrderCreateService orderCreateService;
    private Project representativeProject;

    @BeforeEach
    void setUp() {
        representativeProject = project(10L);
        org.mockito.Mockito.lenient().when(projectRepository.findByIdForUpdate(10L))
                .thenReturn(Optional.of(representativeProject));
        OrderPricingService orderPricingService = new OrderPricingService(
                projectItemRepository,
                itemOptionGroupRepository,
                itemOptionValueRepository,
                orderPolicyRepository
        );
        orderCreateService = new OrderCreateService(
                orderRepository,
                orderItemRepository,
                orderItemOptionRepository,
                orderBuyerRepository,
                orderFulfillmentRepository,
                orderAuthRepository,
                passwordEncoder,
                orderViewTokenService,
                mailOutboxService,
                new PasswordPolicy(),
                projectRepository,
                orderPricingService,
                new OrderStockService(
                        orderItemRepository,
                        orderItemOptionRepository,
                        projectItemRepository,
                        itemOptionValueRepository,
                        itemOptionGroupRepository
                ),
                customerAccountService,
                new OrderNoGenerator(),
                orderLookupLinkBuilder
        );
    }

    @Test
    void createOrder_allowsGroupbuyItemWithinRemainingQuantity() {
        ProjectItem item = groupbuyItem(1L, 100, 40);
        when(orderAuthRepository.existsByLookupId("guest-mju-001")).thenReturn(false);
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 10L);
            return order;
        });
        when(passwordEncoder.encode("Pa$$w0rd!")).thenReturn("encoded-password");
        when(orderViewTokenService.issueNewToken(any(Order.class), any())).thenReturn("raw-token");
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        var response = orderCreateService.createOrder(request(60));

        assertThat(response.representativeProjectId()).isEqualTo(10L);
        assertThat(response.projectOrderNo()).isEqualTo(1L);
        assertThat(response.orderNo()).matches("\\d{8}[a-z2-9]{6}");
        verify(orderItemRepository).saveAll(any());
        verify(mailOutboxService).enqueueOrderViewLink(
                any(), any(), any(), any(), any(), any());
    }

    @Test
    void createOrder_allowsGroupbuyItemOverRemainingQuantity() {
        ProjectItem item = groupbuyItem(1L, 100, 40);
        when(orderAuthRepository.existsByLookupId("guest-mju-001")).thenReturn(false);
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 10L);
            return order;
        });
        when(passwordEncoder.encode("Pa$$w0rd!")).thenReturn("encoded-password");
        when(orderViewTokenService.issueNewToken(any(Order.class), any())).thenReturn("raw-token");
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        orderCreateService.createOrder(request(61));

        verify(orderItemRepository).saveAll(any());
    }

    @Test
    void createOrder_비밀번호가정책미달_OrderException발생() {
        // given
        OrderCreateRequestDto weakPasswordRequest = request(1, "1234");

        // when & then
        assertThatThrownBy(() -> orderCreateService.createOrder(weakPasswordRequest))
                .isInstanceOf(OrderException.class);
    }

    @Test
    void createOrder_택배선택시_배송비자동추가() {
        // given
        ProjectItem item = groupbuyItem(1L, 100, 40);
        when(orderAuthRepository.existsByLookupId("guest-mju-001")).thenReturn(false);
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        when(orderPolicyRepository.findFirstByOrderByIdAsc())
                .thenReturn(Optional.of(new OrderPolicy(3500)));
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 10L);
            return order;
        });
        when(passwordEncoder.encode("Pa$$w0rd!")).thenReturn("encoded-password");
        when(orderViewTokenService.issueNewToken(any(Order.class), any())).thenReturn("raw-token");
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        var response = orderCreateService.createOrder(deliveryRequest(1));

        // then
        assertThat(response.shippingFee()).isEqualTo(3500);
    }

    @Test
    void createOrder_현장수령시_배송비0원_정책조회안함() {
        // given
        ProjectItem item = groupbuyItem(1L, 100, 40);
        when(orderAuthRepository.existsByLookupId("guest-mju-001")).thenReturn(false);
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 10L);
            return order;
        });
        when(passwordEncoder.encode("Pa$$w0rd!")).thenReturn("encoded-password");
        when(orderViewTokenService.issueNewToken(any(Order.class), any())).thenReturn("raw-token");
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        var response = orderCreateService.createOrder(request(1));

        // then
        assertThat(response.shippingFee()).isEqualTo(0);
        verify(orderPolicyRepository, never()).findFirstByOrderByIdAsc();
    }

    @Test
    void createOrder_여러프로젝트상품_첫상품프로젝트로주문번호발급() {
        // given
        Project firstProject = project(20L);
        Project secondProject = project(30L);
        ProjectItem firstItem = groupbuyItem(2L, firstProject, 100, 0);
        ProjectItem secondItem = groupbuyItem(3L, secondProject, 100, 0);
        OrderCreateRequestDto baseRequest = request(1);
        OrderCreateRequestDto multiProjectRequest = new OrderCreateRequestDto(
                baseRequest.lookupId(),
                baseRequest.password(),
                baseRequest.depositorName(),
                baseRequest.privacyAgreed(),
                baseRequest.refundAgreed(),
                baseRequest.cancelRiskAgreed(),
                List.of(
                        new OrderCreateItemRequestDto(2L, 1, null),
                        new OrderCreateItemRequestDto(3L, 1, null)
                ),
                baseRequest.buyer(),
                baseRequest.fulfillment()
        );
        when(orderAuthRepository.existsByLookupId("guest-mju-001")).thenReturn(false);
        when(projectItemRepository.findAllById(Set.of(2L, 3L))).thenReturn(List.of(firstItem, secondItem));
        when(projectRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(firstProject));
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 10L);
            return order;
        });
        when(passwordEncoder.encode("Pa$$w0rd!")).thenReturn("encoded-password");
        when(orderViewTokenService.issueNewToken(any(Order.class), any())).thenReturn("raw-token");
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        var response = orderCreateService.createOrder(multiProjectRequest);

        // then
        assertThat(response.representativeProjectId()).isEqualTo(20L);
        assertThat(response.projectOrderNo()).isEqualTo(1L);
        assertThat(response.orderNo()).matches("\\d{8}[a-z2-9]{6}");
        assertThat(secondProject.getLastOrderNo()).isZero();
    }

    @Test
    void createOrder_옵션선택시_OrderItemOption이저장된다() {
        // given
        ProjectItem item = normalItemWithOptions(1L);
        ItemOptionGroup colorGroup = optionGroup(item, 20L, "색상", true, 0);
        ItemOptionValue black = optionValue(colorGroup, 200L, "블랙", 500, 10, 0);

        when(orderAuthRepository.existsByLookupId("guest-mju-001")).thenReturn(false);
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        when(itemOptionGroupRepository.findByItemIdInOrderBySortOrderAsc(List.of(1L))).thenReturn(List.of(colorGroup));
        when(itemOptionValueRepository.findAllById(Set.of(200L))).thenReturn(List.of(black));
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 10L);
            return order;
        });
        when(passwordEncoder.encode("Pa$$w0rd!")).thenReturn("encoded-password");
        when(orderViewTokenService.issueNewToken(any(Order.class), any())).thenReturn("raw-token");
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        orderCreateService.createOrder(requestWithOption(2, 200L));

        // then
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<OrderItemOption>> captor = ArgumentCaptor.forClass(List.class);
        verify(orderItemOptionRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(captor.getValue().getFirst().getOptionValueNameSnapshot()).isEqualTo("블랙");
        assertThat(captor.getValue().getFirst().getAdditionalPriceSnapshot()).isEqualTo(500);
    }

    @Test
    void createOrder_일반상품_주문생성시재고를줄이고차감시각을남긴다() {
        // given
        ProjectItem item = normalItem(1L, 10);
        when(orderAuthRepository.existsByLookupId("guest-mju-001")).thenReturn(false);
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        stubOrderSave();

        // when
        orderCreateService.createOrder(request(3));

        // then
        assertThat(item.getStockQty()).isEqualTo(7);
        ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(OrderStatus.PENDING_DEPOSIT);
        assertThat(captor.getValue().getStockDeductedAt()).isNotNull();
    }

    @Test
    void createOrder_상품과옵션값을잠근뒤에_가격계산이읽는다() {
        // given
        ProjectItem item = normalItemWithOptions(1L);
        ItemOptionGroup colorGroup = optionGroup(item, 20L, "색상", true, 0);
        ItemOptionValue black = optionValue(colorGroup, 200L, "블랙", 500, 10, 0);
        when(orderAuthRepository.existsByLookupId("guest-mju-001")).thenReturn(false);
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        when(itemOptionGroupRepository.findByItemIdInOrderBySortOrderAsc(List.of(1L))).thenReturn(List.of(colorGroup));
        when(itemOptionValueRepository.findAllById(Set.of(200L))).thenReturn(List.of(black));
        stubOrderSave();

        // when
        orderCreateService.createOrder(requestWithOption(2, 200L));

        // then — 락 순서: 상품 → 옵션값 → (가격 계산의 조회) → 프로젝트
        InOrder inOrder = org.mockito.Mockito.inOrder(projectItemRepository, itemOptionValueRepository, projectRepository);
        inOrder.verify(projectItemRepository).findAllByIdInForUpdate(any());
        inOrder.verify(itemOptionValueRepository).findAllByIdInForUpdate(any());
        inOrder.verify(projectItemRepository).findAllById(any());
        inOrder.verify(projectRepository).findByIdForUpdate(10L);
        assertThat(black.getStockQty()).isEqualTo(8);
    }

    @Test
    void createOrder_같은옵션값을여러줄에나눠담아합계가재고를넘으면_OrderException발생하고주문을저장하지않는다() {
        // given — 블랙(재고 5)을 사이즈만 달리해 3개씩 두 줄 담았다. 줄 하나씩은 재고 안쪽이다.
        ProjectItem item = normalItemWithOptions(1L);
        ItemOptionGroup colorGroup = optionGroup(item, 20L, "색상", true, 0);
        ItemOptionGroup sizeGroup = optionGroup(item, 21L, "사이즈", true, 1);
        ItemOptionValue black = optionValue(colorGroup, 200L, "블랙", 0, 5, 0);
        ItemOptionValue small = optionValue(sizeGroup, 300L, "S", 0, null, 0);
        ItemOptionValue large = optionValue(sizeGroup, 301L, "L", 0, null, 1);
        when(orderAuthRepository.existsByLookupId("guest-mju-001")).thenReturn(false);
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        when(itemOptionGroupRepository.findByItemIdInOrderBySortOrderAsc(List.of(1L)))
                .thenReturn(List.of(colorGroup, sizeGroup));
        when(itemOptionValueRepository.findAllById(Set.of(200L, 300L, 301L))).thenReturn(List.of(black, small, large));
        OrderCreateRequestDto base = request(1);
        OrderCreateRequestDto request = new OrderCreateRequestDto(
                base.lookupId(), base.password(), base.depositorName(),
                base.privacyAgreed(), base.refundAgreed(), base.cancelRiskAgreed(),
                List.of(
                        new OrderCreateItemRequestDto(1L, 3, List.of(200L, 300L)),
                        new OrderCreateItemRequestDto(1L, 3, List.of(200L, 301L))
                ),
                base.buyer(), base.fulfillment()
        );

        // when & then
        assertThatThrownBy(() -> orderCreateService.createOrder(request))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.INSUFFICIENT_STOCK);
        verify(orderRepository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void createOrder_공동구매상품_주문생성시달성수량을바꾸지않는다() {
        // given
        ProjectItem item = groupbuyItem(1L, 100, 40);
        when(orderAuthRepository.existsByLookupId("guest-mju-001")).thenReturn(false);
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        stubOrderSave();

        // when
        orderCreateService.createOrder(request(3));

        // then — 달성 수량은 입금이 확인돼야 늘어난다
        assertThat(item.getFundedQty()).isEqualTo(40);
    }

    private void stubOrderSave() {
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 10L);
            return order;
        });
        when(passwordEncoder.encode("Pa$$w0rd!")).thenReturn("encoded-password");
        when(orderViewTokenService.issueNewToken(any(Order.class), any())).thenReturn("raw-token");
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");
    }

    private ProjectItem normalItem(Long id, Integer stockQty) {
        ProjectItem item = normalItemWithOptions(id);
        ReflectionTestUtils.setField(item, "stockQty", stockQty);
        return item;
    }

    private ProjectItem normalItemWithOptions(Long id) {
        ProjectItem item = new ProjectItem(
                representativeProject,
                "머그컵",
                "summary",
                "description",
                12_000,
                ItemSaleType.NORMAL,
                ItemStatus.OPEN,
                ItemType.PHYSICAL,
                "thumb.png",
                null,
                null,
                null,
                null
        );
        ReflectionTestUtils.setField(item, "id", id);
        return item;
    }

    private ItemOptionGroup optionGroup(ProjectItem item, Long id, String name, boolean required, int sortOrder) {
        ItemOptionGroup group = new ItemOptionGroup(item, name, required, sortOrder);
        ReflectionTestUtils.setField(group, "id", id);
        return group;
    }

    private ItemOptionValue optionValue(
            ItemOptionGroup group,
            Long id,
            String name,
            int additionalPrice,
            Integer stockQty,
            int sortOrder
    ) {
        ItemOptionValue value = new ItemOptionValue(group, name, additionalPrice, stockQty, sortOrder);
        ReflectionTestUtils.setField(value, "id", id);
        return value;
    }

    private OrderCreateRequestDto requestWithOption(int quantity, Long optionValueId) {
        OrderCreateRequestDto base = request(quantity);
        return new OrderCreateRequestDto(
                base.lookupId(),
                base.password(),
                base.depositorName(),
                base.privacyAgreed(),
                base.refundAgreed(),
                base.cancelRiskAgreed(),
                List.of(new OrderCreateItemRequestDto(1L, quantity, List.of(optionValueId))),
                base.buyer(),
                base.fulfillment()
        );
    }

    private ProjectItem groupbuyItem(Long id, int targetQty, int fundedQty) {
        return groupbuyItem(id, representativeProject, targetQty, fundedQty);
    }

    private ProjectItem groupbuyItem(Long id, Project project, int targetQty, int fundedQty) {
        ProjectItem item = new ProjectItem(
                project,
                "공동구매 상품",
                "summary",
                "description",
                10_000,
                ItemSaleType.GROUPBUY,
                ItemStatus.OPEN,
                ItemType.PHYSICAL,
                "thumb.png",
                null,
                targetQty,
                fundedQty,
                null
        );
        ReflectionTestUtils.setField(item, "id", id);
        return item;
    }

    private OrderCreateRequestDto request(int quantity) {
        return request(quantity, "Pa$$w0rd!");
    }

    @Test
    void createOrder_조회아이디없이도_주문이생성되고기존고객이연결된다() {
        // given — 프론트 전환 후의 요청 형태
        ProjectItem item = groupbuyItem(1L, 100, 40);
        Customer customer = new Customer("hong@example.com");
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        when(customerAccountService.findForOrder(eq("hong@example.com"), any())).thenReturn(Optional.of(customer));
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 10L);
            return order;
        });
        when(orderViewTokenService.issueNewToken(any(Order.class), any())).thenReturn("raw-token");
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        var response = orderCreateService.createOrder(requestWithoutLookup(1));

        // then — order_auth를 만들지 않고, 중복 검사도 하지 않는다
        assertThat(response.lookupId()).isNull();
        verify(orderAuthRepository, never()).save(any());
        verify(orderAuthRepository, never()).existsByLookupId(any());

        ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(captor.capture());
        assertThat(captor.getValue().getCustomer()).isSameAs(customer);
    }

    @Test
    void createOrder_고객행없는이메일_고객없이주문이생성된다() {
        // given — 처음 쓰는 이메일 (이슈 #229: 고객 행을 만들지 않는다)
        ProjectItem item = groupbuyItem(1L, 100, 40);
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        when(customerAccountService.findForOrder(eq("hong@example.com"), any())).thenReturn(Optional.empty());
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 10L);
            return order;
        });
        when(orderViewTokenService.issueNewToken(any(Order.class), any())).thenReturn("raw-token");
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        var response = orderCreateService.createOrder(requestWithoutLookup(1));

        // then
        assertThat(response.orderId()).isEqualTo(10L);
        ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(captor.capture());
        assertThat(captor.getValue().getCustomer()).isNull();
    }

    @Test
    void createOrder_조회아이디를보내면_기존대로order_auth를저장한다() {
        // given — 프론트 전환 전의 요청 형태(호환 유지)
        ProjectItem item = groupbuyItem(1L, 100, 40);
        when(orderAuthRepository.existsByLookupId("guest-mju-001")).thenReturn(false);
        when(projectItemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item));
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 10L);
            return order;
        });
        when(passwordEncoder.encode("Pa$$w0rd!")).thenReturn("encoded-password");
        when(orderViewTokenService.issueNewToken(any(Order.class), any())).thenReturn("raw-token");
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        var response = orderCreateService.createOrder(request(1));

        // then
        assertThat(response.lookupId()).isEqualTo("guest-mju-001");
        verify(orderAuthRepository).save(any());
    }

    private OrderCreateRequestDto requestWithoutLookup(int quantity) {
        OrderCreateRequestDto base = request(quantity);
        return new OrderCreateRequestDto(
                null,
                null,
                base.depositorName(),
                base.privacyAgreed(),
                base.refundAgreed(),
                base.cancelRiskAgreed(),
                base.items(),
                base.buyer(),
                base.fulfillment()
        );
    }

    private OrderCreateRequestDto request(int quantity, String password) {
        return new OrderCreateRequestDto(
                "guest-mju-001",
                password,
                "홍길동",
                true,
                true,
                true,
                List.of(new OrderCreateItemRequestDto(1L, quantity, null)),
                new OrderCreateBuyerRequestDto(
                        OrderBuyerType.STUDENT,
                        "SEOUL",
                        "홍길동",
                        "컴퓨터공학과",
                        "60123456",
                        "010-1234-5678",
                        "국민은행",
                        "123456-78-901234",
                        "instagram",
                        "hong@example.com"
                ),
                new OrderCreateFulfillmentRequestDto(
                        OrderFulfillmentMethod.PICKUP,
                        "홍길동",
                        "010-1234-5678",
                        true,
                        null,
                        null,
                        null,
                        null
                )
        );
    }

    private OrderCreateRequestDto deliveryRequest(int quantity) {
        return new OrderCreateRequestDto(
                "guest-mju-001",
                "Pa$$w0rd!",
                "홍길동",
                true,
                true,
                true,
                List.of(new OrderCreateItemRequestDto(1L, quantity, null)),
                new OrderCreateBuyerRequestDto(
                        OrderBuyerType.STUDENT,
                        "SEOUL",
                        "홍길동",
                        "컴퓨터공학과",
                        "60123456",
                        "010-1234-5678",
                        "국민은행",
                        "123456-78-901234",
                        "instagram",
                        "hong@example.com"
                ),
                new OrderCreateFulfillmentRequestDto(
                        OrderFulfillmentMethod.DELIVERY,
                        "홍길동",
                        "010-1234-5678",
                        true,
                        "04524",
                        "서울시 중구 세종대로 110",
                        "101동 1001호",
                        null
                )
        );
    }
}
