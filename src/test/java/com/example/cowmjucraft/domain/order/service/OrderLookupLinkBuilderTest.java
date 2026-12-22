package com.example.cowmjucraft.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cowmjucraft.global.config.AppProperties;
import org.junit.jupiter.api.Test;

class OrderLookupLinkBuilderTest {

    private OrderLookupLinkBuilder builder(String baseUrl, String path) {
        AppProperties props = new AppProperties();
        props.setPublicBaseUrl(baseUrl);
        if (path != null) {
            props.setOrderLookupPath(path);
        }
        return new OrderLookupLinkBuilder(props);
    }

    @Test
    void build_기본설정_조회화면주소에주문번호를프래그먼트로싣는다() {
        // given — 경로를 따로 설정하지 않으면 /lookup
        OrderLookupLinkBuilder builder = builder("https://mju-craft.shop", null);

        // when
        String url = builder.build("20261222a7k3q9");

        // then
        assertThat(url).isEqualTo("https://mju-craft.shop/lookup#orderNo=20261222a7k3q9");
    }

    @Test
    void build_base끝슬래시와path앞슬래시누락_정규화한다() {
        // given
        OrderLookupLinkBuilder builder = builder("https://mju-craft.shop/", "orders/lookup");

        // when
        String url = builder.build("P10-12-09041530-482731");

        // then
        assertThat(url).isEqualTo("https://mju-craft.shop/orders/lookup#orderNo=P10-12-09041530-482731");
    }
}
