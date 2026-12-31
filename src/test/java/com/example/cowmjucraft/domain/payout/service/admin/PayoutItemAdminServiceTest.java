package com.example.cowmjucraft.domain.payout.service.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.example.cowmjucraft.domain.payout.dto.request.PayoutItemCreateAdminRequest;
import com.example.cowmjucraft.domain.payout.dto.request.PayoutItemUpdateAdminRequest;
import com.example.cowmjucraft.domain.payout.entity.Payout;
import com.example.cowmjucraft.domain.payout.entity.PayoutItem;
import com.example.cowmjucraft.domain.payout.entity.PayoutItemType;
import com.example.cowmjucraft.domain.payout.exception.PayoutErrorType;
import com.example.cowmjucraft.domain.payout.exception.PayoutException;
import com.example.cowmjucraft.domain.payout.repository.PayoutItemRepository;
import com.example.cowmjucraft.domain.payout.repository.PayoutRepository;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class PayoutItemAdminServiceTest {

    private static final Long PAYOUT_ID = 1L;
    private static final Long ITEM_ID = 10L;

    @Mock
    private PayoutRepository payoutRepository;
    @Mock
    private PayoutItemRepository payoutItemRepository;
    @InjectMocks
    private PayoutItemAdminService payoutItemAdminService;

    private Payout payout;
    private PayoutItem income;

    @BeforeEach
    void setUp() {
        payout = payout(PAYOUT_ID);
        income = new PayoutItem(PayoutItemType.INCOME, "판매 수입", 10_000, null);
        payout.addItem(income);
        payout.calculateSummary();
    }

    @Test
    void createPayoutItem_지출추가_합계를다시계산한다() {
        // given
        given(payoutRepository.findByIdForUpdate(PAYOUT_ID)).willReturn(Optional.of(payout));

        // when
        payoutItemAdminService.createPayoutItem(PAYOUT_ID, createRequest(PayoutItemType.EXPENSE, 4_000));

        // then
        assertSummary(10_000, 4_000, 6_000, 60.0);
    }

    @Test
    void createPayoutItem_정산서없음_PAYOUT_NOT_FOUND() {
        // given
        given(payoutRepository.findByIdForUpdate(PAYOUT_ID)).willReturn(Optional.empty());

        // when & then
        assertFailsWith(PayoutErrorType.PAYOUT_NOT_FOUND, () -> payoutItemAdminService.createPayoutItem(
                PAYOUT_ID, createRequest(PayoutItemType.EXPENSE, 4_000)));
        verify(payoutItemRepository, never()).save(any());
    }

    @Test
    void updatePayoutItem_금액변경_합계를다시계산한다() {
        // given
        given(payoutRepository.findByIdForUpdate(PAYOUT_ID)).willReturn(Optional.of(payout));
        given(payoutItemRepository.findById(ITEM_ID)).willReturn(Optional.of(income));

        // when
        payoutItemAdminService.updatePayoutItem(PAYOUT_ID, ITEM_ID, updateRequest(25_000));

        // then
        assertSummary(25_000, 0, 25_000, 100.0);
    }

    @Test
    void updatePayoutItem_항목없음_PAYOUT_ITEM_NOT_FOUND() {
        // given
        given(payoutRepository.findByIdForUpdate(PAYOUT_ID)).willReturn(Optional.of(payout));
        given(payoutItemRepository.findById(ITEM_ID)).willReturn(Optional.empty());

        // when & then
        assertFailsWith(PayoutErrorType.PAYOUT_ITEM_NOT_FOUND,
                () -> payoutItemAdminService.updatePayoutItem(PAYOUT_ID, ITEM_ID, updateRequest(25_000)));
    }

    @Test
    void updatePayoutItem_다른정산서의항목_예외가나고값이바뀌지않는다() {
        // given
        Long otherPayoutId = 2L;
        given(payoutRepository.findByIdForUpdate(otherPayoutId)).willReturn(Optional.of(payout(otherPayoutId)));
        given(payoutItemRepository.findById(ITEM_ID)).willReturn(Optional.of(income));

        // when & then
        assertFailsWith(PayoutErrorType.PAYOUT_ITEM_NOT_BELONG_TO_PAYOUT,
                () -> payoutItemAdminService.updatePayoutItem(otherPayoutId, ITEM_ID, updateRequest(25_000)));
        assertThat(income.getAmount()).isEqualTo(10_000);
    }

    @Test
    void deletePayoutItem_항목삭제_합계에서빠진다() {
        // given
        given(payoutRepository.findByIdForUpdate(PAYOUT_ID)).willReturn(Optional.of(payout));
        given(payoutItemRepository.findById(ITEM_ID)).willReturn(Optional.of(income));

        // when
        payoutItemAdminService.deletePayoutItem(PAYOUT_ID, ITEM_ID);

        // then
        assertThat(payout.getItems()).isEmpty();
        assertSummary(0, 0, 0, 0.0);
    }

    @Test
    void deletePayoutItem_다른정산서의항목_예외가나고삭제되지않는다() {
        // given
        Long otherPayoutId = 2L;
        given(payoutRepository.findByIdForUpdate(otherPayoutId)).willReturn(Optional.of(payout(otherPayoutId)));
        given(payoutItemRepository.findById(ITEM_ID)).willReturn(Optional.of(income));

        // when & then
        assertFailsWith(PayoutErrorType.PAYOUT_ITEM_NOT_BELONG_TO_PAYOUT,
                () -> payoutItemAdminService.deletePayoutItem(otherPayoutId, ITEM_ID));
        assertThat(payout.getItems()).containsExactly(income);
    }

    private void assertSummary(long income, long expense, long netProfit, double profitRate) {
        assertThat(payout.getTotalIncome()).isEqualTo(income);
        assertThat(payout.getTotalExpense()).isEqualTo(expense);
        assertThat(payout.getNetProfit()).isEqualTo(netProfit);
        assertThat(payout.getProfitRate()).isEqualTo(profitRate);
    }

    private void assertFailsWith(PayoutErrorType errorType, ThrowingCallable callable) {
        assertThatThrownBy(callable)
                .isInstanceOfSatisfying(PayoutException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(errorType));
    }

    private static Payout payout(Long id) {
        Payout payout = new Payout("정산서", "2026-2", null);
        ReflectionTestUtils.setField(payout, "id", id);
        return payout;
    }

    private static PayoutItemCreateAdminRequest createRequest(PayoutItemType type, long amount) {
        PayoutItemCreateAdminRequest request = new PayoutItemCreateAdminRequest();
        fill(request, type, amount);
        return request;
    }

    private static PayoutItemUpdateAdminRequest updateRequest(long amount) {
        PayoutItemUpdateAdminRequest request = new PayoutItemUpdateAdminRequest();
        fill(request, PayoutItemType.INCOME, amount);
        return request;
    }

    private static void fill(Object request, PayoutItemType type, long amount) {
        ReflectionTestUtils.setField(request, "type", type);
        ReflectionTestUtils.setField(request, "name", "항목");
        ReflectionTestUtils.setField(request, "amount", amount);
    }
}
