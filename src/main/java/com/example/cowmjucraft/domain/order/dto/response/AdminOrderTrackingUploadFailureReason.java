package com.example.cowmjucraft.domain.order.dto.response;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 운송장 엑셀 업로드에서 한 행이 처리되지 못한 이유. */
@Getter
@RequiredArgsConstructor
public enum AdminOrderTrackingUploadFailureReason {

    ORDER_NO_MISSING("주문번호가 비어 있습니다."),
    ORDER_NOT_FOUND("이 프로젝트에서 주문번호를 찾을 수 없습니다."),
    DUPLICATED_ORDER_NO("파일 안에 같은 주문번호가 이미 있습니다."),
    NOT_DELIVERY("택배 배송 주문이 아닙니다."),
    INVALID_STATUS("배송 준비 완료 상태의 주문만 발송 처리할 수 있습니다."),
    TRACKING_TOO_LONG("운송장 정보는 500자를 초과할 수 없습니다.");

    private final String message;
}
