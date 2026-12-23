package com.example.cowmjucraft.domain.order.exception;

import com.example.cowmjucraft.global.response.type.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum OrderErrorType implements ErrorCode {

    ORDER_NOT_FOUND(404, "주문을 찾을 수 없습니다."),
    ITEM_NOT_FOUND(404, "상품을 찾을 수 없습니다."),
    BUYER_NOT_FOUND(404, "주문자 정보를 찾을 수 없습니다."),
    FULFILLMENT_NOT_FOUND(404, "수령 정보를 찾을 수 없습니다."),
    INVALID_VIEW_TOKEN(404, "유효하지 않은 조회 링크입니다."),
    ORDER_COMPLETE_PAGE_NOT_FOUND(404, "주문 완료 페이지 설정을 찾을 수 없습니다."),
    ORDER_POLICY_NOT_FOUND(404, "주문 정책 설정을 찾을 수 없습니다."),
    /** 주문번호·이름·전화번호 중 무엇이 틀렸는지 구분하지 않는다. */
    ORDER_LOOKUP_NOT_MATCHED(404, "일치하는 주문이 없어요."),

    EXPIRED_VIEW_TOKEN(410, "만료되었거나 폐기된 조회 링크입니다."),

    /** 토큰 없음·변조·만료를 구분하지 않는다. */
    INVALID_FIND_TOKEN(401, "인증이 만료되었어요. 다시 인증해 주세요."),

    DUPLICATED_LOOKUP_ID(409, "이미 사용 중인 조회 아이디입니다."),
    ITEM_NOT_AVAILABLE(409, "판매 중인 상품만 주문할 수 있습니다."),
    INSUFFICIENT_STOCK(409, "재고가 부족하여 주문할 수 없습니다."),
    ALREADY_STOCK_DEDUCTED(409, "이미 재고 차감이 완료된 주문입니다."),
    STOCK_INFO_MISSING(409, "상품 재고 정보가 없어 결제를 진행할 수 없습니다."),
    INVALID_STATUS_TRANSITION(409, "주문 상태 전이가 허용되지 않습니다."),
    ORDER_STATUS_MISMATCH(409, "선택한 주문들의 현재 상태가 서로 다릅니다."),

    VIEW_TOKEN_REQUIRED(400, "조회 토큰이 필요합니다."),
    ORDER_ITEMS_REQUIRED(400, "주문 상품은 1개 이상이어야 합니다."),
    ORDER_IDS_REQUIRED(400, "변경할 주문을 1개 이상 선택해야 합니다."),
    ORDER_ITEMS_EMPTY(400, "주문 항목이 없어 결제 확정을 진행할 수 없습니다."),
    INVALID_ORDER_ITEM(400, "상품 정보가 올바르지 않습니다."),
    QUANTITY_MUST_BE_POSITIVE(400, "주문 수량은 1개 이상이어야 합니다."),
    SALE_TYPE_NOT_ORDERABLE(400, "주문할 수 없는 판매 유형입니다."),
    REQUIRED_OPTION_MISSING(400, "필수 옵션을 선택해야 합니다."),
    OPTION_NOT_BELONG_TO_ITEM(400, "해당 상품의 옵션이 아닙니다."),
    DUPLICATE_OPTION_GROUP_SELECTION(400, "같은 옵션 그룹에서는 하나만 선택할 수 있습니다."),
    DELIVERY_ADDRESS_REQUIRED(400, "배송 주문은 우편번호와 기본 주소가 필수입니다."),
    WEAK_PASSWORD(422, "조회 비밀번호는 8자 이상이며 영문과 숫자를 모두 포함해야 합니다."),
    REQUIRED_FIELD_MISSING(400, "필수 입력값이 누락되었습니다."),
    PRIVACY_AGREEMENT_REQUIRED(400, "개인정보 수집 및 이용 동의가 필요합니다."),
    REFUND_AGREEMENT_REQUIRED(400, "환불 정책 동의가 필요합니다."),
    CANCEL_RISK_AGREEMENT_REQUIRED(400, "주문 취소 리스크 동의가 필요합니다."),
    ORDER_AMOUNT_OVERFLOW(400, "주문 금액 계산 중 오류가 발생했습니다."),
    LOOKUP_FIELD_REQUIRED(400, "필수 조회 필드가 누락되었습니다."),
    INVALID_EXPORT_DATE_RANGE(400, "다운로드 날짜 범위가 올바르지 않습니다."),
    TRACKING_FILE_INVALID(400, "운송장 파일을 읽을 수 없습니다. XLSX 파일인지 확인해 주세요."),
    TRACKING_FILE_HEADER_MISSING(400, "첫 줄에 '주문번호'와 '운송장' 칸이 있어야 합니다."),
    TRACKING_FILE_TOO_MANY_ROWS(400, "운송장 파일은 한 번에 5000행까지 올릴 수 있습니다."),

    TOKEN_HASH_FAILED(500, "토큰 처리 중 오류가 발생했습니다."),
    EXPORT_FILE_CREATE_FAILED(500, "주문 다운로드 파일 생성에 실패했습니다."),
    EMAIL_SEND_FAILED(500, "주문 메일 발송에 실패했습니다.");

    private final int httpStatusCode;
    private final String message;
}
