package com.example.cowmjucraft.domain.customer.service;

import com.example.cowmjucraft.domain.customer.dto.request.CustomerEnrollRequestDto;
import com.example.cowmjucraft.domain.customer.dto.request.CustomerProfileRequestDto;
import com.example.cowmjucraft.domain.customer.dto.request.CustomerProfileSaveRequestDto;
import com.example.cowmjucraft.domain.customer.dto.response.CustomerEnrollResponseDto;
import com.example.cowmjucraft.domain.customer.entity.Customer;
import com.example.cowmjucraft.domain.customer.exception.CustomerErrorType;
import com.example.cowmjucraft.domain.customer.exception.CustomerException;
import com.example.cowmjucraft.domain.customer.repository.CustomerRepository;
import com.example.cowmjucraft.global.security.PasswordPolicy;
import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 고객 계정의 조회·비밀번호 설정·프로필 저장. 새 고객 행은 더 이상 만들지 않는다.
 */
@Service
@RequiredArgsConstructor
public class CustomerAccountService {

    private final CustomerRepository customerRepository;
    private final CustomerEmailCodeService customerEmailCodeService;
    private final CustomerCredentialService customerCredentialService;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;

    /**
     * 주문 생성·주문자 이메일 정정이 호출한다. 이미 있는 고객 행만 찾아 돌려주고,
     * 없으면 <b>만들지 않는다</b>.
     *
     * <p>예전에는 여기서 빈 고객 행을 별도 트랜잭션으로 INSERT한 뒤 재조회했는데,
     * MySQL 기본 격리 수준(REPEATABLE READ)에서는 호출부 트랜잭션의 스냅샷에 새 행이
     * 보이지 않아 처음 쓰는 이메일이 항상 한 번 실패했다. 주문에 필요한 주문자 정보는
     * {@code order_buyer}에 따로 저장되므로 고객 행이 없어도 주문은 온전하다.
     *
     * <p>프로필과 비밀번호는 <b>절대</b> 건드리지 않는다. 주문 생성은 인증을 받지 않으므로,
     * 남의 이메일로 주문해 그 사람 정보를 덮어쓰는 경로가 되면 안 된다.
     */
    @Transactional
    public Optional<Customer> findForOrder(String rawEmail, LocalDateTime now) {
        String email = EmailNormalizer.normalize(rawEmail);
        Optional<Customer> customer = customerRepository.findByEmail(email);
        customer.ifPresent(found -> found.touchLastOrdered(now));
        return customer;
    }

    /**
     * 이메일 인증 코드를 확인한다. 이미 있는 고객이면 비밀번호 재설정을 겸한다.
     *
     * <p>고객 행이 없는 이메일은 코드만 확인하고 행을 만들지 않는다 — 주문 전 이메일
     * 인증은 코드 확인만으로 충분하다. 있는 고객은 비밀번호를 갱신한다. 코드를 받으려면
     * 해당 메일함에 접근할 수 있어야 하므로 정당한 소유자다.
     */
    @Transactional
    public CustomerEnrollResponseDto enroll(CustomerEnrollRequestDto request) {
        String email = EmailNormalizer.normalize(request.email());

        if (!passwordPolicy.isValid(request.password())) {
            throw new CustomerException(CustomerErrorType.WEAK_PASSWORD);
        }

        LocalDateTime now = LocalDateTime.now();
        customerEmailCodeService.verifyAndConsume(email, request.code(), now);

        Optional<Customer> existing = customerRepository.findByEmail(email);
        if (existing.isEmpty()) {
            return new CustomerEnrollResponseDto(email, false);
        }

        Customer customer = existing.get();
        customer.markEmailVerified(now);
        customer.setPassword(passwordEncoder.encode(request.password()), now);

        // profile을 생략하면 기존 프로필을 건드리지 않는다 — 재설정 시나리오.
        if (request.profile() != null) {
            applyProfile(customer, request.profile(), now);
        }

        return new CustomerEnrollResponseDto(customer.getEmail(), customer.hasSavedProfile());
    }

    /** 주문 완료 후 "변경한 정보 저장"과 조회 화면의 "내 정보 수정"이 함께 쓴다. */
    @Transactional
    public CustomerEnrollResponseDto saveProfile(CustomerProfileSaveRequestDto request) {
        Customer customer = customerCredentialService.authenticate(request.email(), request.password());
        applyProfile(customer, request.profile(), LocalDateTime.now());
        return new CustomerEnrollResponseDto(customer.getEmail(), customer.hasSavedProfile());
    }

    private void applyProfile(Customer customer, CustomerProfileRequestDto profile, LocalDateTime now) {
        customer.updateProfile(
                requireText(profile.name(), "name"),
                EmailNormalizer.normalizePhone(profile.phone()),
                profile.buyerType(),
                trimToNull(profile.campus()),
                trimToNull(profile.departmentOrMajor()),
                trimToNull(profile.studentNo()),
                now
        );
    }

    private String requireText(String value, String fieldName) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            throw CustomerException.requiredField(CustomerErrorType.REQUIRED_FIELD_MISSING, fieldName);
        }
        return trimmed;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
