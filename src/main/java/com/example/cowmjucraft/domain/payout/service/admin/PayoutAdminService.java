package com.example.cowmjucraft.domain.payout.service.admin;

import com.example.cowmjucraft.domain.payout.dto.request.PayoutCreateAdminRequest;
import com.example.cowmjucraft.domain.payout.dto.request.PayoutUpdateAdminRequest;
import com.example.cowmjucraft.domain.payout.dto.response.PayoutCreateResponse;
import com.example.cowmjucraft.domain.payout.dto.response.PayoutDetailResponse;
import com.example.cowmjucraft.domain.payout.dto.response.PayoutExpenseCategoryGroupResponse;
import com.example.cowmjucraft.domain.payout.dto.response.PayoutExpenseItemResponse;
import com.example.cowmjucraft.domain.payout.dto.response.PayoutIncomeItemResponse;
import com.example.cowmjucraft.domain.payout.dto.response.PayoutListResponse;
import com.example.cowmjucraft.domain.payout.dto.response.PayoutListWrapperResponse;
import com.example.cowmjucraft.domain.payout.dto.response.PayoutSummaryResponse;
import com.example.cowmjucraft.domain.payout.entity.Payout;
import com.example.cowmjucraft.domain.payout.entity.PayoutItem;
import com.example.cowmjucraft.domain.payout.entity.PayoutItemType;
import com.example.cowmjucraft.domain.payout.exception.PayoutErrorType;
import com.example.cowmjucraft.domain.payout.exception.PayoutException;
import com.example.cowmjucraft.domain.payout.repository.PayoutRepository;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PayoutAdminService {

    private final PayoutRepository payoutRepository;
    private final ProjectRepository projectRepository;

    @Transactional
    public PayoutCreateResponse createPayout( PayoutCreateAdminRequest payoutCreateAdminRequest) {

        Project project = projectRepository.findById(payoutCreateAdminRequest.getProjectId()).orElseThrow(() -> new PayoutException(PayoutErrorType.PROJECT_NOT_FOUND));

        if (payoutRepository.existsByProjectId(project.getId())) {
            throw new PayoutException(PayoutErrorType.PAYOUT_ALREADY_EXISTS_FOR_PROJECT);
        }

        Payout payout = new Payout(
                payoutCreateAdminRequest.getTitle().trim(),
                payoutCreateAdminRequest.getSemester().trim(),
                project
        );

        payout.calculateSummary();
        payoutRepository.save(payout);

        return new PayoutCreateResponse(payout.getId());
    }

    @Transactional
    public void updatePayout(Long payoutId, PayoutUpdateAdminRequest payoutUpdateAdminRequest) {
        // 제목만 바꿔도 모든 컬럼을 UPDATE하므로, 잠그지 않으면 그사이 바뀐 합계를 옛값으로 되돌린다.
        Payout payout = payoutRepository.findByIdForUpdate(payoutId).orElseThrow(() -> new PayoutException(PayoutErrorType.PAYOUT_NOT_FOUND));
        Project project = projectRepository.findById(payoutUpdateAdminRequest.getProjectId()).orElseThrow(() -> new PayoutException(PayoutErrorType.PROJECT_NOT_FOUND));

        Long currentProjectId = payout.getProject().getId();
        Long newProjectId = project.getId();

        if (!currentProjectId.equals(newProjectId)) {
            if (payoutRepository.existsByProjectId(newProjectId)) {
                throw new PayoutException(PayoutErrorType.PAYOUT_ALREADY_EXISTS_FOR_PROJECT);
            }
            payout.changeProject(project);
        }

        payout.changeTitle(payoutUpdateAdminRequest.getTitle().trim());
        payout.changeSemester(payoutUpdateAdminRequest.getSemester().trim());
    }

    @Transactional
    public void deletePayout(Long payoutId) {
        Payout payout = payoutRepository.findByIdForUpdate(payoutId).orElseThrow(() -> new PayoutException(PayoutErrorType.PAYOUT_NOT_FOUND));
        payoutRepository.delete(payout);
    }

    @Transactional(readOnly = true)
    public PayoutListWrapperResponse getPayoutList() {
        List<PayoutListResponse> payoutListResponses = payoutRepository.findAll().stream().map(this::convertToPayoutListResponse).toList();

        return new PayoutListWrapperResponse(payoutListResponses);
    }

    @Transactional(readOnly = true)
    public PayoutDetailResponse getPayoutDetail(Long payoutId) {
        Payout payout = payoutRepository.findById(payoutId)
                .orElseThrow(() -> new PayoutException(PayoutErrorType.PAYOUT_NOT_FOUND));

        List<PayoutIncomeItemResponse> incomeItemResponses =
                payout.getItems().stream()
                        .filter(payoutItem -> payoutItem.getType() == PayoutItemType.INCOME)
                        .map(payoutItem -> new PayoutIncomeItemResponse(
                                payoutItem.getId(),
                                payoutItem.getName(),
                                payoutItem.getAmount()
                        ))
                        .toList();

        List<PayoutItem> expenseItems =
                payout.getItems().stream()
                        .filter(payoutItem -> payoutItem.getType() == PayoutItemType.EXPENSE)
                        .toList();

        Map<String, List<PayoutItem>> groupedExpenseItems =
                expenseItems.stream()
                        .collect(Collectors.groupingBy(
                                payoutItem -> payoutItem.getCategory() == null ? "기타" : payoutItem.getCategory(),
                                LinkedHashMap::new,
                                Collectors.toList()
                        ));

        List<PayoutExpenseCategoryGroupResponse> expenseCategoryGroupResponses = new ArrayList<>();

        for (Map.Entry<String, List<PayoutItem>> entry : groupedExpenseItems.entrySet()) {

            String category = entry.getKey();
            List<PayoutItem> categoryItems = entry.getValue();

            long categoryTotalAmount =
                    categoryItems.stream()
                            .mapToLong(PayoutItem::getAmount)
                            .sum();

            List<PayoutExpenseItemResponse> expenseItemResponses =
                    categoryItems.stream()
                            .map(payoutItem -> new PayoutExpenseItemResponse(
                                    payoutItem.getId(),
                                    payoutItem.getName(),
                                    payoutItem.getAmount()
                            ))
                            .toList();

            expenseCategoryGroupResponses.add(
                    new PayoutExpenseCategoryGroupResponse(
                            category,
                            categoryTotalAmount,
                            expenseItemResponses
                    )
            );
        }

        PayoutSummaryResponse payoutSummaryResponse =
                new PayoutSummaryResponse(
                        payout.getTotalIncome(),
                        payout.getTotalExpense(),
                        payout.getNetProfit(),
                        payout.getProfitRate()
                );

        return new PayoutDetailResponse(
                payout.getId(),
                payout.getTitle(),
                payout.getProject().getId(),
                payout.getSemester(),
                payoutSummaryResponse,
                incomeItemResponses,
                expenseCategoryGroupResponses
        );
    }

    private PayoutListResponse convertToPayoutListResponse(Payout payout) {

        PayoutSummaryResponse payoutSummaryResponse =
                new PayoutSummaryResponse(
                        payout.getTotalIncome(),
                        payout.getTotalExpense(),
                        payout.getNetProfit(),
                        payout.getProfitRate()
                );

        return new PayoutListResponse(
                payout.getId(),
                payout.getTitle(),
                payout.getSemester(),
                payoutSummaryResponse
        );
    }
}
