package com.example.cowmjucraft.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.example.cowmjucraft.domain.order.entity.OrderPolicy;
import com.example.cowmjucraft.domain.order.repository.OrderPolicyRepository;
import com.example.cowmjucraft.global.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 이슈 #220 — 실제 버전 충돌이 커밋 시점에 어떤 예외로 올라오는지, 그 예외가 409로 바뀌는지 확인한다. */
@SpringBootTest
class OptimisticLockConflictIntegrationTest {

    @Autowired
    private OrderPolicyRepository orderPolicyRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private GlobalExceptionHandler globalExceptionHandler;

    private Long policyId;

    @AfterEach
    void tearDown() {
        orderPolicyRepository.deleteById(policyId);
    }

    @Test
    void 수정하는사이다른트랜잭션이먼저커밋하면_409로응답하고먼저저장한값을지킨다() {
        // given
        policyId = orderPolicyRepository.save(new OrderPolicy(3000)).getId();
        TransactionTemplate outer = new TransactionTemplate(transactionManager);
        TransactionTemplate other = new TransactionTemplate(transactionManager);
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        // when — 값을 읽은 뒤 커밋하기 전에 다른 관리자의 수정이 먼저 저장된다
        Throwable conflict = catchThrowable(() -> outer.executeWithoutResult(status -> {
            OrderPolicy policy = orderPolicyRepository.findById(policyId).orElseThrow();
            other.executeWithoutResult(ignored ->
                    orderPolicyRepository.findById(policyId).orElseThrow().update(4000));
            policy.update(5000);
        }));

        // then
        assertThat(conflict).isInstanceOfSatisfying(OptimisticLockingFailureException.class, exception ->
                assertThat(globalExceptionHandler.handleOptimisticLockingFailure(exception).getStatusCode().value())
                        .isEqualTo(409));
        assertThat(orderPolicyRepository.findById(policyId).orElseThrow().getDefaultShippingFee()).isEqualTo(4000);
    }
}
