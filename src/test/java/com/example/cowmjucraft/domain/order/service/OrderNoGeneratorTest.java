package com.example.cowmjucraft.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OrderNoGeneratorTest {

    private final OrderNoGenerator generator = new OrderNoGenerator();

    @Test
    void generate_날짜8자리뒤에_헷갈리는글자없는6자가붙는다() {
        // given
        LocalDate orderedOn = LocalDate.of(2026, 12, 22);

        // when & then — l, o, 0, 1은 나오지 않는다
        for (int i = 0; i < 500; i++) {
            assertThat(generator.generate(orderedOn)).matches("20261222[a-km-np-z2-9]{6}");
        }
    }

    @Test
    void generate_여러번호출_서로다른번호가나온다() {
        // given
        LocalDate orderedOn = LocalDate.of(2026, 12, 22);
        Set<String> generated = new HashSet<>();

        // when
        for (int i = 0; i < 200; i++) {
            generated.add(generator.generate(orderedOn));
        }

        // then — 10억 가지 중 200개라 겹칠 일이 없다
        assertThat(generated).hasSize(200);
    }

    @Test
    void lookupCandidates_대소문자와공백이섞인입력_소문자와대문자후보를돌려준다() {
        // given & when — 새 형식은 소문자, 예전 형식은 대문자로 저장돼 있다
        var candidates = OrderNoGenerator.lookupCandidates("  20261222A7k3Q9 ");

        // then
        assertThat(candidates).containsExactly("20261222a7k3q9", "20261222A7K3Q9");
    }

    @Test
    void lookupCandidates_예전형식을소문자로입력_대문자후보가포함된다() {
        // given & when
        var candidates = OrderNoGenerator.lookupCandidates("p10-12-09041530-482731");

        // then
        assertThat(candidates).contains("P10-12-09041530-482731");
    }

    @Test
    void lookupCandidates_빈값_후보없음() {
        // given & when & then
        assertThat(OrderNoGenerator.lookupCandidates(null)).isEmpty();
        assertThat(OrderNoGenerator.lookupCandidates("   ")).isEmpty();
    }
}
