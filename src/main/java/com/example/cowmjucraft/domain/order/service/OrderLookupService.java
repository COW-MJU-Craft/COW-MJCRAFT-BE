package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.customer.service.CustomerEmailCodeService;
import com.example.cowmjucraft.domain.customer.service.EmailNormalizer;
import com.example.cowmjucraft.domain.order.dto.response.OrderDetailResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.OrderFindVerifyResponseDto;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import com.example.cowmjucraft.domain.order.entity.OrderItem;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 비회원 주문 조회.
 *
 * <p>두 가지 길이 있다.
 * <ul>
 *   <li>주문번호를 아는 경우: 주문자 이름 + 주문번호 + 전화번호 뒷 4자리</li>
 *   <li>주문번호를 모르는 경우: 이메일 인증 코드 → 임시 토큰 → 그 이메일의 주문 목록</li>
 * </ul>
 *
 * <p>실패 사유는 구분하지 않는다. "주문번호는 맞는데 이름이 틀렸다" 같은 신호가 나가면
 * 그것만으로 값을 하나씩 맞혀 갈 수 있다.
 */
@Service
@RequiredArgsConstructor
public class OrderLookupService {

    private final OrderRepository orderRepository;
    private final OrderBuyerRepository orderBuyerRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderDetailQueryService orderDetailQueryService;
    private final CustomerEmailCodeService customerEmailCodeService;
    private final OrderFindTokenService orderFindTokenService;

    @Transactional(readOnly = true)
    public OrderDetailResponseDto lookup(String buyerName, String orderNo, String phoneLast4) {
        Order order = findByOrderNo(orderNo).orElseThrow(this::notMatched);
        OrderBuyer buyer = orderBuyerRepository.findById(order.getId()).orElseThrow(this::notMatched);

        if (!sameName(buyer.getName(), buyerName) || !samePhoneLast4(buyer.getPhone(), phoneLast4)) {
            throw notMatched();
        }
        return orderDetailQueryService.getByOrderId(order.getId());
    }

    /** 주문이 있든 없든 똑같이 코드를 보낸다 — 응답으로 주문 여부를 알 수 없어야 한다. */
    public void sendFindCode(String email, String requestIp) {
        customerEmailCodeService.issue(email, requestIp);
    }

    @Transactional
    public OrderFindVerifyResponseDto verifyFindCode(String rawEmail, String code) {
        String email = EmailNormalizer.normalize(rawEmail);
        customerEmailCodeService.verifyAndConsume(email, code, LocalDateTime.now());

        List<Order> orders = orderBuyerRepository.findAllByEmailIgnoreCase(email).stream()
                .map(OrderBuyer::getOrder)
                .sorted(Comparator.comparing(Order::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(Order::getId, Comparator.reverseOrder()))
                .toList();

        Map<Long, List<OrderItem>> itemsByOrderId = orders.isEmpty()
                ? Map.of()
                : orderItemRepository
                        .findAllByOrderIdInOrderByOrderIdAndProjectItemId(orders.stream().map(Order::getId).toList())
                        .stream()
                        .collect(Collectors.groupingBy(item -> item.getOrder().getId()));

        return new OrderFindVerifyResponseDto(
                orderFindTokenService.issue(email, Instant.now()),
                orderFindTokenService.ttlSeconds(),
                orders.stream()
                        .map(order -> new OrderFindVerifyResponseDto.OrderSummary(
                                order.getOrderNo(),
                                order.getCreatedAt(),
                                order.getStatus().name(),
                                summarize(itemsByOrderId.getOrDefault(order.getId(), List.of()))
                        ))
                        .toList()
        );
    }

    /** 토큰의 이메일로 주문한 것이 아니면, 주문이 있더라도 없는 것과 똑같이 답한다. */
    @Transactional(readOnly = true)
    public OrderDetailResponseDto getByFindToken(String findToken, String orderNo) {
        String email = orderFindTokenService.verify(findToken, Instant.now());

        Order order = findByOrderNo(orderNo).orElseThrow(this::notMatched);
        OrderBuyer buyer = orderBuyerRepository.findById(order.getId()).orElseThrow(this::notMatched);
        if (buyer.getEmail() == null || !buyer.getEmail().trim().equalsIgnoreCase(email)) {
            throw notMatched();
        }
        return orderDetailQueryService.getByOrderId(order.getId());
    }

    private Optional<Order> findByOrderNo(String rawOrderNo) {
        List<String> candidates = OrderNoGenerator.lookupCandidates(rawOrderNo);
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        return orderRepository.findAllByOrderNoIn(candidates).stream().findFirst();
    }

    /** 공백과 대소문자 차이는 같은 이름으로 본다. */
    private boolean sameName(String stored, String input) {
        return stored != null && input != null && compactName(stored).equals(compactName(input));
    }

    private String compactName(String name) {
        return name.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    private boolean samePhoneLast4(String storedPhone, String inputLast4) {
        if (storedPhone == null || inputLast4 == null) {
            return false;
        }
        String digits = storedPhone.replaceAll("[^0-9]", "");
        return digits.length() >= 4 && digits.substring(digits.length() - 4).equals(inputLast4.trim());
    }

    /** "머그컵 외 2건" 형태의 목록용 요약. */
    private String summarize(List<OrderItem> items) {
        if (items.isEmpty()) {
            return "";
        }
        String firstName = items.getFirst().getItemNameSnapshot();
        int rest = items.size() - 1;
        return rest == 0 ? firstName : firstName + " 외 " + rest + "건";
    }

    private OrderException notMatched() {
        return new OrderException(OrderErrorType.ORDER_LOOKUP_NOT_MATCHED);
    }
}
