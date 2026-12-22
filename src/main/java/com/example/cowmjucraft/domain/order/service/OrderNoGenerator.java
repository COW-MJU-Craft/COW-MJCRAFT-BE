package com.example.cowmjucraft.domain.order.service;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * 주문번호 생성과 입력값 정규화.
 *
 * <p>형식은 {@code yyyyMMdd} + 6자다. 고객이 직접 입력하는 값이라 헷갈리는 글자
 * ({@code l}, {@code o}, {@code 0}, {@code 1})는 쓰지 않는다. 32종 × 6자리라 하루 약 10억 가지다.
 */
@Component
public class OrderNoGenerator {

    static final String ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789";
    static final int SUFFIX_LENGTH = 6;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.BASIC_ISO_DATE;

    public String generate(LocalDate orderedOn) {
        StringBuilder orderNo = new StringBuilder(orderedOn.format(DATE_FORMAT));
        for (int i = 0; i < SUFFIX_LENGTH; i++) {
            orderNo.append(ALPHABET.charAt(SECURE_RANDOM.nextInt(ALPHABET.length())));
        }
        return orderNo.toString();
    }

    /**
     * 고객이 입력한 주문번호로 찾아볼 후보.
     *
     * <p>새 형식은 소문자, 예전 형식({@code P10-12-...})은 대문자로 저장돼 있어
     * 대소문자를 가리지 않도록 두 가지를 모두 돌려준다.
     */
    public static List<String> lookupCandidates(String rawOrderNo) {
        if (rawOrderNo == null) {
            return List.of();
        }
        String trimmed = rawOrderNo.replaceAll("\\s+", "");
        if (trimmed.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> candidates = new LinkedHashSet<>();
        candidates.add(trimmed.toLowerCase(Locale.ROOT));
        candidates.add(trimmed.toUpperCase(Locale.ROOT));
        return List.copyOf(candidates);
    }
}
