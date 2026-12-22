package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.global.config.AppProperties;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 메일에 넣는 주문 조회 화면 주소.
 *
 * <p>주문번호는 fragment({@code #orderNo=...})로 싣는다. fragment는 서버로 전송되지 않아
 * 액세스 로그에 남지 않는다. 이 주소만으로는 주문을 볼 수 없고, 조회 화면에서
 * 이름과 전화번호 뒷 4자리를 함께 입력해야 한다.
 */
@Component
@RequiredArgsConstructor
public class OrderLookupLinkBuilder {

    private final AppProperties appProperties;

    public String build(String orderNo) {
        String base = appProperties.getPublicBaseUrl();
        String path = appProperties.getOrderLookupPath();

        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return base + path + "#orderNo=" + URLEncoder.encode(orderNo, StandardCharsets.UTF_8);
    }
}
