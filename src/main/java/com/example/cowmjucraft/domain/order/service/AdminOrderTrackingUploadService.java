package com.example.cowmjucraft.domain.order.service;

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
import com.example.cowmjucraft.domain.project.exception.ProjectErrorType;
import com.example.cowmjucraft.domain.project.exception.ProjectException;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 운송장 엑셀 업로드.
 *
 * <p>주문 XLSX 다운로드 파일에 운송장만 채워 다시 올리는 흐름을 전제로 한다.
 * 제목 줄에서 주문번호·운송장 칸을 찾아 그 두 칸만 읽고, 운송장이 채워진 행마다
 * 운송장을 저장하면서 배송 준비 완료 주문을 발송 완료(DELIVERED)로 넘긴다.
 * 처리할 수 없는 행은 실패 목록으로 돌려주고 나머지는 그대로 처리한다.
 */
@Service
@RequiredArgsConstructor
public class AdminOrderTrackingUploadService {

    static final String ORDER_NO_HEADER = "주문번호";
    static final String TRACKING_HEADER = "운송장";
    static final int MAX_DATA_ROWS = 5000;
    private static final int MAX_TRACKING_LENGTH = 500;

    private final ProjectRepository projectRepository;
    private final OrderRepository orderRepository;
    private final OrderFulfillmentRepository orderFulfillmentRepository;
    private final OrderDispatchMailService orderDispatchMailService;

    @Transactional
    public AdminOrderTrackingUploadResponseDto upload(Long projectId, byte[] fileContent) {
        if (!projectRepository.existsById(projectId)) {
            throw new ProjectException(ProjectErrorType.PROJECT_NOT_FOUND, "projectId=" + projectId);
        }

        ParsedFile parsed = parse(fileContent);
        List<Failure> failures = new ArrayList<>(parsed.failures());
        Map<String, Order> ordersByOrderNo = lockOrders(projectId, parsed.rows());
        Map<Long, OrderFulfillment> fulfillments = findFulfillments(ordersByOrderNo);

        List<Order> notDispatchedBefore = ordersByOrderNo.values().stream()
                .filter(order -> fulfillments.containsKey(order.getId())
                        && !OrderDispatchMailService.isDispatched(order, fulfillments.get(order.getId())))
                .toList();

        int successCount = 0;
        for (UploadRow row : parsed.rows()) {
            Order order = ordersByOrderNo.get(orderNoKey(row.orderNo()));
            AdminOrderTrackingUploadFailureReason reason = apply(row, order, fulfillments);
            if (reason == null) {
                successCount++;
            } else {
                failures.add(failure(row.rowNumber(), row.orderNo(), reason));
            }
        }

        orderDispatchMailService.enqueueNewlyDispatched(notDispatchedBefore);

        failures.sort((left, right) -> Integer.compare(left.rowNumber(), right.rowNumber()));
        return new AdminOrderTrackingUploadResponseDto(
                successCount,
                parsed.skippedCount(),
                failures.size(),
                List.copyOf(failures)
        );
    }

    /** 처리했으면 null, 처리하지 못했으면 그 이유. */
    private AdminOrderTrackingUploadFailureReason apply(
            UploadRow row,
            Order order,
            Map<Long, OrderFulfillment> fulfillments
    ) {
        if (order == null) {
            return AdminOrderTrackingUploadFailureReason.ORDER_NOT_FOUND;
        }
        OrderFulfillment fulfillment = fulfillments.get(order.getId());
        if (fulfillment == null || fulfillment.getMethod() != OrderFulfillmentMethod.DELIVERY) {
            return AdminOrderTrackingUploadFailureReason.NOT_DELIVERY;
        }
        // 이미 발송 완료인 주문은 운송장만 고친다 — 번호를 잘못 넣었을 때 같은 파일을 고쳐 다시 올릴 수 있게.
        if (order.getStatus() == OrderStatus.READY_TO_SHIP) {
            order.updateStatus(OrderStatus.DELIVERED);
        } else if (order.getStatus() != OrderStatus.DELIVERED) {
            return AdminOrderTrackingUploadFailureReason.INVALID_STATUS;
        }
        fulfillment.updateTrackingInformation(row.trackingInformation());
        return null;
    }

    /** 파일에 나온 주문 중 이 프로젝트의 주문만 잠가서 주문번호(대소문자 무시)로 돌려준다. */
    private Map<String, Order> lockOrders(Long projectId, List<UploadRow> rows) {
        Set<String> candidates = new HashSet<>();
        for (UploadRow row : rows) {
            candidates.addAll(OrderNoGenerator.lookupCandidates(row.orderNo()));
        }
        if (candidates.isEmpty()) {
            return Map.of();
        }
        List<Long> orderIds = orderRepository.findAllByOrderNoIn(candidates).stream()
                .filter(order -> order.getRepresentativeProject().getId().equals(projectId))
                .map(Order::getId)
                .sorted()
                .toList();
        if (orderIds.isEmpty()) {
            return Map.of();
        }
        Map<String, Order> ordersByOrderNo = new HashMap<>();
        for (Order order : orderRepository.findAllByIdInForUpdate(orderIds)) {
            ordersByOrderNo.put(orderNoKey(order.getOrderNo()), order);
        }
        return ordersByOrderNo;
    }

    private Map<Long, OrderFulfillment> findFulfillments(Map<String, Order> ordersByOrderNo) {
        if (ordersByOrderNo.isEmpty()) {
            return Map.of();
        }
        List<Long> orderIds = ordersByOrderNo.values().stream().map(Order::getId).toList();
        return orderFulfillmentRepository.findAllByOrderIdIn(orderIds).stream()
                .collect(Collectors.toMap(OrderFulfillment::getOrderId, Function.identity()));
    }

    private ParsedFile parse(byte[] fileContent) {
        if (fileContent == null || fileContent.length == 0) {
            throw new OrderException(OrderErrorType.TRACKING_FILE_INVALID, "empty file");
        }
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(fileContent))) {
            return parseSheet(workbook.getNumberOfSheets() == 0 ? null : workbook.getSheetAt(0));
        } catch (OrderException exception) {
            throw exception;
        } catch (Exception exception) {
            // 깨진 파일·xlsx가 아닌 파일은 POI가 여러 종류의 예외를 던진다.
            throw new OrderException(OrderErrorType.TRACKING_FILE_INVALID, exception.getMessage());
        }
    }

    private ParsedFile parseSheet(Sheet sheet) {
        Row headerRow = sheet == null ? null : sheet.getRow(0);
        int orderNoColumn = findColumn(headerRow, ORDER_NO_HEADER);
        int trackingColumn = findColumn(headerRow, TRACKING_HEADER);
        if (orderNoColumn < 0 || trackingColumn < 0) {
            throw new OrderException(OrderErrorType.TRACKING_FILE_HEADER_MISSING);
        }
        if (sheet.getLastRowNum() > MAX_DATA_ROWS) {
            throw new OrderException(
                    OrderErrorType.TRACKING_FILE_TOO_MANY_ROWS,
                    "lastRowNum=" + sheet.getLastRowNum()
            );
        }

        List<UploadRow> rows = new ArrayList<>();
        List<Failure> failures = new ArrayList<>();
        Set<String> seenOrderNos = new HashSet<>();
        int skippedCount = 0;

        for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
            Row row = sheet.getRow(rowIndex);
            String orderNo = readText(row, orderNoColumn);
            String tracking = readText(row, trackingColumn);
            int rowNumber = rowIndex + 1;

            if (tracking.isEmpty()) {
                // 주문번호까지 비어 있으면 그냥 빈 줄이다.
                if (!orderNo.isEmpty()) {
                    skippedCount++;
                }
                continue;
            }
            if (orderNo.isEmpty()) {
                failures.add(failure(rowNumber, null, AdminOrderTrackingUploadFailureReason.ORDER_NO_MISSING));
            } else if (tracking.length() > MAX_TRACKING_LENGTH) {
                failures.add(failure(rowNumber, orderNo, AdminOrderTrackingUploadFailureReason.TRACKING_TOO_LONG));
            } else if (!seenOrderNos.add(orderNoKey(orderNo))) {
                failures.add(failure(rowNumber, orderNo, AdminOrderTrackingUploadFailureReason.DUPLICATED_ORDER_NO));
            } else {
                rows.add(new UploadRow(rowNumber, orderNo, tracking));
            }
        }
        return new ParsedFile(rows, failures, skippedCount);
    }

    private int findColumn(Row headerRow, String header) {
        if (headerRow == null) {
            return -1;
        }
        for (int index = 0; index < headerRow.getLastCellNum(); index++) {
            if (header.equals(readText(headerRow, index))) {
                return index;
            }
        }
        return -1;
    }

    private String readText(Row row, int columnIndex) {
        Cell cell = row == null ? null : row.getCell(columnIndex);
        if (cell == null) {
            return "";
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        return switch (type) {
            case STRING -> cell.getStringCellValue().trim();
            // 운송장 번호를 숫자 칸으로 넣으면 1.23E+11처럼 읽히므로 자릿수를 그대로 편다.
            case NUMERIC -> BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
            case BOOLEAN -> Boolean.toString(cell.getBooleanCellValue());
            default -> "";
        };
    }

    private Failure failure(int rowNumber, String orderNo, AdminOrderTrackingUploadFailureReason reason) {
        return new Failure(rowNumber, orderNo, reason, reason.getMessage());
    }

    private String orderNoKey(String orderNo) {
        return orderNo.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    private record UploadRow(int rowNumber, String orderNo, String trackingInformation) {
    }

    private record ParsedFile(List<UploadRow> rows, List<Failure> failures, int skippedCount) {
    }
}
