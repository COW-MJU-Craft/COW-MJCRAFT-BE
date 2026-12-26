package com.example.cowmjucraft.domain.item.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.example.cowmjucraft.domain.item.dto.request.AdminItemOptionGroupCreateRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemOptionGroupUpdateRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemOptionValueCreateRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemOptionValueUpdateRequestDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminItemOptionGroupResponseDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminItemOptionValueResponseDto;
import com.example.cowmjucraft.domain.item.entity.ItemOptionGroup;
import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.exception.ItemException;
import com.example.cowmjucraft.domain.item.repository.ItemOptionGroupRepository;
import com.example.cowmjucraft.domain.item.repository.ItemOptionValueRepository;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AdminItemOptionServiceTest {

    @Mock
    private ProjectItemRepository projectItemRepository;
    @Mock
    private ItemOptionGroupRepository itemOptionGroupRepository;
    @Mock
    private ItemOptionValueRepository itemOptionValueRepository;
    @Mock
    private OrderItemOptionRepository orderItemOptionRepository;

    private AdminItemOptionService adminItemOptionService;

    @BeforeEach
    void setUp() {
        adminItemOptionService = new AdminItemOptionService(
                projectItemRepository,
                itemOptionGroupRepository,
                itemOptionValueRepository,
                orderItemOptionRepository
        );
    }

    @Test
    void createOptionGroup_정상생성() {
        // given
        ProjectItem item = item(1L);
        when(projectItemRepository.findById(1L)).thenReturn(Optional.of(item));
        when(itemOptionGroupRepository.existsByItemIdAndSortOrder(1L, 0)).thenReturn(false);
        when(itemOptionGroupRepository.save(any(ItemOptionGroup.class))).thenAnswer(invocation -> {
            ItemOptionGroup group = invocation.getArgument(0);
            ReflectionTestUtils.setField(group, "id", 10L);
            return group;
        });

        // when
        AdminItemOptionGroupResponseDto response = adminItemOptionService.createOptionGroup(
                1L,
                new AdminItemOptionGroupCreateRequestDto("색상", true, 0)
        );

        // then
        assertThat(response.id()).isEqualTo(10L);
        assertThat(response.itemId()).isEqualTo(1L);
        assertThat(response.name()).isEqualTo("색상");
        assertThat(response.required()).isTrue();
        assertThat(response.values()).isEmpty();
    }

    @Test
    void createOptionGroup_정렬순서중복_ItemException발생() {
        // given
        ProjectItem item = item(1L);
        when(projectItemRepository.findById(1L)).thenReturn(Optional.of(item));
        when(itemOptionGroupRepository.existsByItemIdAndSortOrder(1L, 0)).thenReturn(true);

        // when & then
        assertThatThrownBy(() -> adminItemOptionService.createOptionGroup(
                1L,
                new AdminItemOptionGroupCreateRequestDto("색상", true, 0)
        )).isInstanceOf(ItemException.class);
    }

    @Test
    void createOptionGroup_공동구매상품_ItemException발생() {
        // given
        ProjectItem item = groupbuyItem(1L);
        when(projectItemRepository.findById(1L)).thenReturn(Optional.of(item));

        // when & then
        assertThatThrownBy(() -> adminItemOptionService.createOptionGroup(
                1L,
                new AdminItemOptionGroupCreateRequestDto("색상", true, 0)
        )).isInstanceOf(ItemException.class);
    }

    @Test
    void updateOptionGroup_다른상품의그룹_ItemException발생() {
        // given
        ProjectItem otherItem = item(2L);
        ItemOptionGroup group = optionGroup(otherItem, 10L, "색상", 0);
        when(itemOptionGroupRepository.findById(10L)).thenReturn(Optional.of(group));

        // when & then
        assertThatThrownBy(() -> adminItemOptionService.updateOptionGroup(
                1L,
                10L,
                new AdminItemOptionGroupUpdateRequestDto("색상", true, 0)
        )).isInstanceOf(ItemException.class);
    }

    @Test
    void createOptionValue_정상생성() {
        // given
        ProjectItem item = item(1L);
        ItemOptionGroup group = optionGroup(item, 10L, "색상", 0);
        when(itemOptionGroupRepository.findById(10L)).thenReturn(Optional.of(group));
        when(itemOptionValueRepository.existsByOptionGroupIdAndSortOrder(10L, 0)).thenReturn(false);
        when(itemOptionValueRepository.save(any(ItemOptionValue.class))).thenAnswer(invocation -> {
            ItemOptionValue value = invocation.getArgument(0);
            ReflectionTestUtils.setField(value, "id", 100L);
            return value;
        });

        // when
        AdminItemOptionValueResponseDto response = adminItemOptionService.createOptionValue(
                1L,
                10L,
                new AdminItemOptionValueCreateRequestDto("블랙", 500, 10, 0)
        );

        // then
        assertThat(response.id()).isEqualTo(100L);
        assertThat(response.optionGroupId()).isEqualTo(10L);
        assertThat(response.additionalPrice()).isEqualTo(500);
        assertThat(response.stockQty()).isEqualTo(10);
    }

    @Test
    void updateOptionValue_이름과추가금액만바뀌고_재고는그대로다() {
        // given — 주문으로 재고가 10에서 7까지 줄어든 옵션 값
        ProjectItem item = item(1L);
        ItemOptionGroup group = optionGroup(item, 10L, "색상", 0);
        ItemOptionValue value = optionValue(group, 100L, "블랙", 500, 7, 0);

        when(itemOptionGroupRepository.findById(10L)).thenReturn(Optional.of(group));
        when(itemOptionValueRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(value));

        // when
        AdminItemOptionValueResponseDto response = adminItemOptionService.updateOptionValue(
                1L,
                10L,
                100L,
                new AdminItemOptionValueUpdateRequestDto("매트 블랙", 800, 0)
        );

        // then — 수정 요청은 재고를 받지 않으므로 7이 유지된다
        assertThat(value.getName()).isEqualTo("매트 블랙");
        assertThat(value.getAdditionalPrice()).isEqualTo(800);
        assertThat(value.getStockQty()).isEqualTo(7);
        assertThat(response.stockQty()).isEqualTo(7);
    }

    @Test
    void updateOptionValue_이미사용중인정렬순서_ItemException발생() {
        // given
        ProjectItem item = item(1L);
        ItemOptionGroup group = optionGroup(item, 10L, "색상", 0);
        ItemOptionValue value = optionValue(group, 100L, "블랙", 500, 7, 0);

        when(itemOptionGroupRepository.findById(10L)).thenReturn(Optional.of(group));
        when(itemOptionValueRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(value));
        when(itemOptionValueRepository.existsByOptionGroupIdAndSortOrder(10L, 1)).thenReturn(true);

        // when & then
        assertThatThrownBy(() -> adminItemOptionService.updateOptionValue(
                1L, 10L, 100L, new AdminItemOptionValueUpdateRequestDto("블랙", 500, 1)
        )).isInstanceOf(ItemException.class);
        assertThat(value.getSortOrder()).isZero();
    }

    @Test
    void deleteOptionValue_다른그룹의값_ItemException발생() {
        // given
        ProjectItem item = item(1L);
        ItemOptionGroup group = optionGroup(item, 10L, "색상", 0);
        ItemOptionGroup otherGroup = optionGroup(item, 11L, "사이즈", 1);
        ItemOptionValue value = optionValue(otherGroup, 100L, "블랙", 500, 10, 0);

        when(itemOptionGroupRepository.findById(10L)).thenReturn(Optional.of(group));
        when(itemOptionValueRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(value));

        // when & then
        assertThatThrownBy(() -> adminItemOptionService.deleteOptionValue(1L, 10L, 100L))
                .isInstanceOf(ItemException.class);
    }

    @Test
    void deleteOptionValue_이미주문에사용됨_ItemException발생() {
        // given
        ProjectItem item = item(1L);
        ItemOptionGroup group = optionGroup(item, 10L, "색상", 0);
        ItemOptionValue value = optionValue(group, 100L, "블랙", 500, 10, 0);

        when(itemOptionGroupRepository.findById(10L)).thenReturn(Optional.of(group));
        when(itemOptionValueRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(value));
        when(orderItemOptionRepository.existsByOptionValueId(100L)).thenReturn(true);

        // when & then
        assertThatThrownBy(() -> adminItemOptionService.deleteOptionValue(1L, 10L, 100L))
                .isInstanceOf(ItemException.class);
    }

    private ProjectItem item(Long id) {
        ProjectItem item = new ProjectItem(
                null,
                "머그컵",
                "summary",
                "description",
                12000,
                ItemSaleType.NORMAL,
                ItemStatus.OPEN,
                ItemType.PHYSICAL,
                "thumb.png",
                null,
                null,
                null,
                50
        );
        ReflectionTestUtils.setField(item, "id", id);
        return item;
    }

    private ProjectItem groupbuyItem(Long id) {
        ProjectItem item = new ProjectItem(
                null,
                "공동구매 상품",
                "summary",
                "description",
                12000,
                ItemSaleType.GROUPBUY,
                ItemStatus.OPEN,
                ItemType.PHYSICAL,
                "thumb.png",
                null,
                100,
                0
        );
        ReflectionTestUtils.setField(item, "id", id);
        return item;
    }

    private ItemOptionGroup optionGroup(ProjectItem item, Long id, String name, int sortOrder) {
        ItemOptionGroup group = new ItemOptionGroup(item, name, true, sortOrder);
        ReflectionTestUtils.setField(group, "id", id);
        return group;
    }

    private ItemOptionValue optionValue(
            ItemOptionGroup group,
            Long id,
            String name,
            int additionalPrice,
            Integer stockQty,
            int sortOrder
    ) {
        ItemOptionValue value = new ItemOptionValue(group, name, additionalPrice, stockQty, sortOrder);
        ReflectionTestUtils.setField(value, "id", id);
        return value;
    }
}
