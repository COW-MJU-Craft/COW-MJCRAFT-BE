package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import java.util.List;

/**
 * 주문 메일 본문에 넣을 주문 내용. 발송 시점의 값이다.
 *
 * @param paymentInformation 관리자가 주문 완료 페이지에 등록한 입금 계좌 안내. 등록 전이면 null이다.
 * @param trackingInformation 관리자가 입력한 운송장. 등록 전이면 null이다.
 */
public record OrderMailContent(
        OrderStatus status,
        List<Item> items,
        int shippingFee,
        int finalAmount,
        String depositorName,
        String paymentInformation,
        String trackingInformation
) {

    /**
     * @param options "색상: 네이비, 사이즈: L" 형식. 옵션이 없으면 빈 문자열이다.
     */
    public record Item(String name, String options, int quantity) {
    }
}
