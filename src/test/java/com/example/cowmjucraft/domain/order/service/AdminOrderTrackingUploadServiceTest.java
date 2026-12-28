package com.example.cowmjucraft.domain.order.service;

import static com.example.cowmjucraft.domain.order.OrderTestFixtures.project;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.example.cowmjucraft.domain.customer.entity.Customer;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderTrackingUploadFailureReason;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderTrackingUploadResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderTrackingUploadResponseDto.Failure;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillment;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderFulfillmentRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.project.exception.ProjectException;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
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
class AdminOrderTrackingUploadServiceTest {

    private static final Long PROJECT_ID = 1L;

    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderFulfillmentRepository orderFulfillmentRepository;

    @Mock
    private OrderDispatchMailService orderDispatchMailService;

    private AdminOrderTrackingUploadService service;

    @BeforeEach
    void setUp() {
        service = new AdminOrderTrackingUploadService(
                projectRepository, orderRepository, orderFulfillmentRepository, orderDispatchMailService);
    }

    @Test
    void upload_배송준비완료주문_운송장저장하고발송완료로변경() throws IOException {
        // given
        Order order = order(10L, "20261222a7k3q9", PROJECT_ID, OrderStatus.READY_TO_SHIP);
        OrderFulfillment fulfillment = fulfillment(order, OrderFulfillmentMethod.DELIVERY);
        prepareOrders(List.of(order), List.of(fulfillment));
        // 주문번호는 대문자로, 다른 칸이 섞인 다운로드 파일 형태로 올린다.
        byte[] file = xlsx(
                new Object[] {"주문일자", "주문번호", "주문상태", "운송장"},
                new Object[] {"2026-12-22", " 20261222A7K3Q9 ", "READY_TO_SHIP", "  CJ대한통운 1234-5678  "}
        );

        // when
        AdminOrderTrackingUploadResponseDto response = service.upload(PROJECT_ID, file);

        // then
        assertThat(response.successCount()).isEqualTo(1);
        assertThat(response.failureCount()).isZero();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.DELIVERED);
        assertThat(fulfillment.getTrackingInformation()).isEqualTo("CJ대한통운 1234-5678");
        verify(orderDispatchMailService).enqueueNewlyDispatched(List.of(order));
    }

    @Test
    void upload_이미발송완료인주문_상태는그대로두고운송장만수정() throws IOException {
        // given
        Order order = order(10L, "ord-10", PROJECT_ID, OrderStatus.DELIVERED);
        OrderFulfillment fulfillment = fulfillment(order, OrderFulfillmentMethod.DELIVERY);
        fulfillment.updateTrackingInformation("잘못 넣은 번호");
        prepareOrders(List.of(order), List.of(fulfillment));
        byte[] file = xlsx(new Object[] {"주문번호", "운송장"}, new Object[] {"ord-10", "한진 9999"});

        // when
        AdminOrderTrackingUploadResponseDto response = service.upload(PROJECT_ID, file);

        // then
        assertThat(response.successCount()).isEqualTo(1);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.DELIVERED);
        assertThat(fulfillment.getTrackingInformation()).isEqualTo("한진 9999");
        // 운송장만 고친 것이라 발송 안내 대상에 넣지 않는다
        verify(orderDispatchMailService).enqueueNewlyDispatched(List.of());
    }

    @Test
    void upload_숫자칸으로입력한운송장_자릿수그대로저장() throws IOException {
        // given
        Order order = order(10L, "ord-10", PROJECT_ID, OrderStatus.READY_TO_SHIP);
        OrderFulfillment fulfillment = fulfillment(order, OrderFulfillmentMethod.DELIVERY);
        prepareOrders(List.of(order), List.of(fulfillment));
        byte[] file = xlsx(new Object[] {"주문번호", "운송장"}, new Object[] {"ord-10", 123456789012d});

        // when
        service.upload(PROJECT_ID, file);

        // then
        assertThat(fulfillment.getTrackingInformation()).isEqualTo("123456789012");
    }

    @Test
    void upload_처리할수없는행이섞임_실패행만돌려주고나머지는처리() throws IOException {
        // given
        Order ready = order(10L, "ord-10", PROJECT_ID, OrderStatus.READY_TO_SHIP);
        Order inProduction = order(11L, "ord-11", PROJECT_ID, OrderStatus.IN_PRODUCTION);
        Order pickup = order(12L, "ord-12", PROJECT_ID, OrderStatus.READY_TO_SHIP);
        Order otherProject = order(13L, "ord-13", 2L, OrderStatus.READY_TO_SHIP);
        OrderFulfillment readyFulfillment = fulfillment(ready, OrderFulfillmentMethod.DELIVERY);
        OrderFulfillment inProductionFulfillment = fulfillment(inProduction, OrderFulfillmentMethod.DELIVERY);
        OrderFulfillment pickupFulfillment = fulfillment(pickup, OrderFulfillmentMethod.PICKUP);
        given(projectRepository.existsById(PROJECT_ID)).willReturn(true);
        given(orderRepository.findAllByOrderNoIn(anyCollection()))
                .willReturn(List.of(ready, inProduction, pickup, otherProject));
        given(orderRepository.findAllByIdInForUpdate(List.of(10L, 11L, 12L)))
                .willReturn(List.of(ready, inProduction, pickup));
        given(orderFulfillmentRepository.findAllByOrderIdIn(anyCollection()))
                .willReturn(List.of(readyFulfillment, inProductionFulfillment, pickupFulfillment));
        byte[] file = xlsx(
                new Object[] {"주문번호", "운송장"},
                new Object[] {"ord-10", "CJ 1"},
                new Object[] {"ord-11", "CJ 2"},
                new Object[] {"ord-12", "CJ 3"},
                new Object[] {"ord-13", "CJ 4"},
                new Object[] {"ord-99", "CJ 5"},
                new Object[] {"ORD-10", "CJ 6"},
                new Object[] {"", "CJ 7"},
                new Object[] {"ord-14", ""},
                new Object[] {"ord-15", "가".repeat(501)}
        );

        // when
        AdminOrderTrackingUploadResponseDto response = service.upload(PROJECT_ID, file);

        // then
        assertThat(response.successCount()).isEqualTo(1);
        assertThat(response.skippedCount()).isEqualTo(1);
        assertThat(response.failureCount()).isEqualTo(7);
        assertThat(response.failures())
                .extracting(Failure::rowNumber, Failure::orderNo, Failure::reason)
                .containsExactly(
                        tuple(3, "ord-11", AdminOrderTrackingUploadFailureReason.INVALID_STATUS),
                        tuple(4, "ord-12", AdminOrderTrackingUploadFailureReason.NOT_DELIVERY),
                        tuple(5, "ord-13", AdminOrderTrackingUploadFailureReason.ORDER_NOT_FOUND),
                        tuple(6, "ord-99", AdminOrderTrackingUploadFailureReason.ORDER_NOT_FOUND),
                        tuple(7, "ORD-10", AdminOrderTrackingUploadFailureReason.DUPLICATED_ORDER_NO),
                        tuple(8, null, AdminOrderTrackingUploadFailureReason.ORDER_NO_MISSING),
                        tuple(10, "ord-15", AdminOrderTrackingUploadFailureReason.TRACKING_TOO_LONG)
                );
        assertThat(ready.getStatus()).isEqualTo(OrderStatus.DELIVERED);
        assertThat(readyFulfillment.getTrackingInformation()).isEqualTo("CJ 1");
        assertThat(inProduction.getStatus()).isEqualTo(OrderStatus.IN_PRODUCTION);
        assertThat(inProductionFulfillment.getTrackingInformation()).isNull();
        assertThat(pickup.getStatus()).isEqualTo(OrderStatus.READY_TO_SHIP);
        assertThat(pickupFulfillment.getTrackingInformation()).isNull();
        assertThat(otherProject.getStatus()).isEqualTo(OrderStatus.READY_TO_SHIP);
    }

    @Test
    void upload_운송장칸이없는파일_OrderException발생() throws IOException {
        // given
        given(projectRepository.existsById(PROJECT_ID)).willReturn(true);
        byte[] file = xlsx(new Object[] {"주문번호", "주문상태"}, new Object[] {"ord-10", "READY_TO_SHIP"});

        // when & then
        assertThatThrownBy(() -> service.upload(PROJECT_ID, file))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.TRACKING_FILE_HEADER_MISSING);
        verify(orderRepository, never()).findAllByIdInForUpdate(anyList());
    }

    @Test
    void upload_XLSX가아닌파일_OrderException발생() {
        // given
        given(projectRepository.existsById(PROJECT_ID)).willReturn(true);
        byte[] file = "주문번호,운송장\nord-10,CJ 1".getBytes(StandardCharsets.UTF_8);

        // when & then
        assertThatThrownBy(() -> service.upload(PROJECT_ID, file))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.TRACKING_FILE_INVALID);
    }

    @Test
    void upload_빈파일_OrderException발생() {
        // given
        given(projectRepository.existsById(PROJECT_ID)).willReturn(true);

        // when & then
        assertThatThrownBy(() -> service.upload(PROJECT_ID, new byte[0]))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.TRACKING_FILE_INVALID);
    }

    @Test
    void upload_행수초과_OrderException발생() throws IOException {
        // given
        given(projectRepository.existsById(PROJECT_ID)).willReturn(true);
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[] {"주문번호", "운송장"});
        for (int index = 0; index <= AdminOrderTrackingUploadService.MAX_DATA_ROWS; index++) {
            rows.add(new Object[] {"ord-" + index, "CJ " + index});
        }
        byte[] file = xlsx(rows.toArray(Object[][]::new));

        // when & then
        assertThatThrownBy(() -> service.upload(PROJECT_ID, file))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.TRACKING_FILE_TOO_MANY_ROWS);
    }

    @Test
    void upload_없는프로젝트_ProjectException발생() {
        // given
        given(projectRepository.existsById(PROJECT_ID)).willReturn(false);

        // when & then
        assertThatThrownBy(() -> service.upload(PROJECT_ID, new byte[] {1}))
                .isInstanceOf(ProjectException.class);
    }

    private void prepareOrders(List<Order> orders, List<OrderFulfillment> fulfillments) {
        given(projectRepository.existsById(PROJECT_ID)).willReturn(true);
        given(orderRepository.findAllByOrderNoIn(anyCollection())).willReturn(orders);
        given(orderRepository.findAllByIdInForUpdate(orders.stream().map(Order::getId).toList())).willReturn(orders);
        given(orderFulfillmentRepository.findAllByOrderIdIn(anyCollection())).willReturn(fulfillments);
    }

    private byte[] xlsx(Object[]... rows) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("주문목록");
            for (int rowIndex = 0; rowIndex < rows.length; rowIndex++) {
                Row row = sheet.createRow(rowIndex);
                for (int columnIndex = 0; columnIndex < rows[rowIndex].length; columnIndex++) {
                    Object value = rows[rowIndex][columnIndex];
                    if (value instanceof Double number) {
                        row.createCell(columnIndex).setCellValue(number);
                    } else {
                        row.createCell(columnIndex).setCellValue((String) value);
                    }
                }
            }
            workbook.write(outputStream);
            return outputStream.toByteArray();
        }
    }

    private Order order(Long id, String orderNo, Long projectId, OrderStatus status) {
        LocalDateTime now = LocalDateTime.now();
        Order order = new Order(
                orderNo,
                new Customer("buyer@mju.ac.kr"),
                project(projectId),
                id,
                status,
                10000,
                0,
                10000,
                now.plusDays(1),
                "입금자",
                true,
                now,
                true,
                now,
                true,
                now
        );
        ReflectionTestUtils.setField(order, "id", id);
        return order;
    }

    private OrderFulfillment fulfillment(Order order, OrderFulfillmentMethod method) {
        OrderFulfillment fulfillment = new OrderFulfillment(
                order,
                method,
                "수령인",
                "010-1234-5678",
                true,
                "12345",
                "서울시",
                null,
                null
        );
        ReflectionTestUtils.setField(fulfillment, "orderId", order.getId());
        return fulfillment;
    }
}
