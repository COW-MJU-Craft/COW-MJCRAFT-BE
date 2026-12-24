package com.example.cowmjucraft.domain.item.service;

import com.example.cowmjucraft.domain.item.dto.request.AdminItemImageCreateRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemImageOrderPatchRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminItemPresignPutBatchRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminProjectItemCreateRequestDto;
import com.example.cowmjucraft.domain.item.dto.request.AdminProjectItemUpdateRequestDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminItemImageOrderPatchResponseDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminItemPresignPutBatchResponseDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminProjectItemDetailResponseDto;
import com.example.cowmjucraft.domain.item.dto.response.AdminProjectItemResponseDto;
import com.example.cowmjucraft.domain.item.dto.response.ProjectItemImageResponseDto;
import com.example.cowmjucraft.domain.item.dto.response.ProjectItemJournalPresignGetResponseDto;
import com.example.cowmjucraft.domain.item.entity.ItemImage;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.exception.ItemErrorType;
import com.example.cowmjucraft.domain.item.exception.ItemException;
import com.example.cowmjucraft.domain.item.repository.ItemImageRepository;
import com.example.cowmjucraft.domain.item.repository.ItemOptionGroupRepository;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import com.example.cowmjucraft.global.cloud.S3PresignFacade;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.entity.ProjectCategory;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
@Service
public class AdminItemService {

    private final ProjectRepository projectRepository;
    private final ProjectItemRepository projectItemRepository;
    private final ItemImageRepository itemImageRepository;
    private final ItemOptionGroupRepository itemOptionGroupRepository;
    private final OrderItemRepository orderItemRepository;
    private final S3PresignFacade s3PresignFacade;

    @Transactional
    public AdminProjectItemResponseDto create(Long projectId, AdminProjectItemCreateRequestDto request) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ItemException(ItemErrorType.PROJECT_NOT_FOUND));
        if (project.isDeleted()) {
            throw new ItemException(ItemErrorType.PROJECT_NOT_FOUND);
        }

        NormalizedItemRequest normalized = normalizeCreate(project, request);
        ProjectItem item = new ProjectItem(
                project,
                request.name(),
                request.summary(),
                request.description(),
                request.price(),
                request.saleType(),
                request.status(),
                normalized.itemType(),
                normalized.thumbnailKey(),
                normalized.journalFileKey(),
                normalized.targetQty(),
                normalized.fundedQty(),
                normalized.stockQty()
        );
        ProjectItem saved = projectItemRepository.save(item);
        Map<String, String> urls = presignGetForItem(saved);
        return toAdminResponse(saved, urls);
    }

    @Transactional
    public AdminProjectItemResponseDto update(Long itemId, AdminProjectItemUpdateRequestDto request) {
        // 상품 행을 쓰는 경로는 전부 잠그고 읽는다 — Hibernate는 바뀌지 않은 컬럼(재고 포함)도 UPDATE에 싣기 때문에,
        // 락 없이 읽으면 그 사이 커밋된 재고 차감을 예전 값으로 덮어쓴다.
        ProjectItem item = projectItemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new ItemException(ItemErrorType.ITEM_NOT_FOUND));
        if (item.isDeleted()) {
            throw new ItemException(ItemErrorType.ITEM_NOT_FOUND);
        }
        // 주문이 있는 상품의 판매 유형을 바꾸면, 취소·환불 때 재고와 달성 수량 중 무엇을 되돌릴지 판단이 틀어진다.
        if (request.saleType() != item.getSaleType() && orderItemRepository.existsByProjectItemId(itemId)) {
            throw new ItemException(ItemErrorType.SALE_TYPE_CHANGE_NOT_ALLOWED, "itemId=" + itemId);
        }

        NormalizedItemRequest normalized = normalizeUpdate(item.getProject(), item, request);
        item.update(
                request.name(),
                request.summary(),
                request.description(),
                request.price(),
                request.saleType(),
                request.status(),
                normalized.itemType(),
                normalized.thumbnailKey(),
                normalized.journalFileKey(),
                normalized.targetQty(),
                normalized.fundedQty(),
                normalized.stockQty()
        );
        Map<String, String> urls = presignGetForItem(item);
        return toAdminResponse(item, urls);
    }

    public AdminItemPresignPutBatchResponseDto createThumbnailPresignPutBatch(
            Long itemId,
            AdminItemPresignPutBatchRequestDto request
    ) {
        ensureItemExists(itemId);
        String prefix = "uploads/items/" + itemId + "/thumbnail";
        S3PresignFacade.PresignPutBatchResult response = s3PresignFacade.createPresignPutBatch(
                prefix,
                toPresignFiles(request.files())
        );
        return toBatchPresignResponse(response);
    }

    public AdminItemPresignPutBatchResponseDto createImagePresignPutBatch(
            Long itemId,
            AdminItemPresignPutBatchRequestDto request
    ) {
        ensureItemExists(itemId);
        String prefix = "uploads/items/" + itemId + "/images";
        S3PresignFacade.PresignPutBatchResult response = s3PresignFacade.createPresignPutBatch(
                prefix,
                toPresignFiles(request.files())
        );
        return toBatchPresignResponse(response);
    }

    public AdminItemPresignPutBatchResponseDto createJournalFilePresignPutBatch(
            Long projectId,
            AdminItemPresignPutBatchRequestDto request
    ) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ItemException(ItemErrorType.PROJECT_NOT_FOUND));
        if (project.isDeleted()) {
            throw new ItemException(ItemErrorType.PROJECT_NOT_FOUND);
        }
        ProjectCategory category = project.getCategory() == null ? ProjectCategory.GOODS : project.getCategory();
        if (category != ProjectCategory.JOURNAL) {
            throw new ItemException(ItemErrorType.PROJECT_CATEGORY_MISMATCH, "project category must be JOURNAL");
        }

        String prefix = "uploads/projects/" + projectId + "/journals";
        S3PresignFacade.PresignPutBatchResult response = s3PresignFacade.createPresignPutBatch(
                prefix,
                toPresignFiles(request.files())
        );
        return toBatchPresignResponse(response);
    }

    @Transactional
    public void delete(Long itemId) {
        // 물리 삭제 대신 soft delete — 주문 이력(order_items)의 FK RESTRICT에 걸리지 않고,
        // 결제 완료/입금 대기 주문의 상품 내역을 보존한다. S3 객체도 이력 보존을 위해 남긴다.
        ProjectItem item = projectItemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new ItemException(ItemErrorType.ITEM_NOT_FOUND));
        // 이미 삭제된 상품은 존재하지 않는 것으로 취급(admin에게도 숨김).
        if (item.isDeleted()) {
            throw new ItemException(ItemErrorType.ITEM_NOT_FOUND);
        }
        item.softDelete(LocalDateTime.now());
    }

    @Transactional
    public void deleteThumbnail(Long itemId) {
        ProjectItem item = projectItemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new ItemException(ItemErrorType.ITEM_NOT_FOUND));
        if (item.isDeleted()) {
            throw new ItemException(ItemErrorType.ITEM_NOT_FOUND);
        }

        String key = toNonBlankString(item.getThumbnailKey());
        if (key != null) {
            try {
                s3PresignFacade.deleteByKeys(List.of(key));
            } catch (Exception e) {
                throw new ItemException(ItemErrorType.S3_DELETE_FAILED);
            }
        }

        item.clearThumbnail();
    }

    @Transactional
    public void deleteJournalFile(Long itemId) {
        ProjectItem item = projectItemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new ItemException(ItemErrorType.ITEM_NOT_FOUND));
        if (item.isDeleted()) {
            throw new ItemException(ItemErrorType.ITEM_NOT_FOUND);
        }
        if (item.getItemType() != ItemType.DIGITAL_JOURNAL) {
            throw new ItemException(ItemErrorType.DIGITAL_JOURNAL_VIOLATION, "itemType must be DIGITAL_JOURNAL");
        }

        String key = toNonBlankString(item.getJournalFileKey());
        if (key == null) {
            throw new ItemException(ItemErrorType.JOURNAL_FILE_KEY_REQUIRED);
        }

        try {
            s3PresignFacade.deleteByKeys(List.of(key));
        } catch (Exception e) {
            throw new ItemException(ItemErrorType.S3_DELETE_FAILED);
        }

        item.clearJournalFileKey();
    }

    @Transactional(readOnly = true)
    public List<AdminProjectItemResponseDto> getItems(Long projectId) {
        List<ProjectItem> items = projectItemRepository.findByProjectIdOrderByCreatedAtDescIdDesc(projectId);
        Set<String> keySet = new LinkedHashSet<>();
        for (ProjectItem item : items) {
            addIfValidKey(keySet, item.getThumbnailKey());
        }
        Map<String, String> urls = presignGetSafely(keySet);

        return items.stream()
                .map(item -> toAdminResponse(item, urls))
                .toList();
    }

    @Transactional(readOnly = true)
    public AdminProjectItemDetailResponseDto getItem(Long itemId) {
        ProjectItem item = projectItemRepository.findById(itemId)
                .orElseThrow(() -> new ItemException(ItemErrorType.ITEM_NOT_FOUND));
        if (item.isDeleted()) {
            throw new ItemException(ItemErrorType.ITEM_NOT_FOUND);
        }
        List<ItemImage> images = itemImageRepository.findByItemIdOrderBySortOrderAsc(itemId);

        Set<String> keySet = new LinkedHashSet<>();
        addIfValidKey(keySet, item.getThumbnailKey());
        for (ItemImage image : images) {
            addIfValidKey(keySet, image.getImageKey());
        }
        Map<String, String> urls = presignGetSafely(keySet);

        List<ProjectItemImageResponseDto> imageDtos = images.stream()
                .map(image -> new ProjectItemImageResponseDto(
                        image.getId(),
                        resolveUrl(urls, image.getImageKey()),
                        image.getSortOrder()
                ))
                .toList();

        boolean saleTypeChangeable = !orderItemRepository.existsByProjectItemId(itemId);
        return toAdminDetailResponse(item, imageDtos, urls, saleTypeChangeable);
    }

    @Transactional
    public List<ProjectItemImageResponseDto> addImages(Long itemId, AdminItemImageCreateRequestDto request) {
        ProjectItem item = projectItemRepository.findById(itemId)
                .orElseThrow(() -> new ItemException(ItemErrorType.ITEM_NOT_FOUND));
        if (item.isDeleted()) {
            throw new ItemException(ItemErrorType.ITEM_NOT_FOUND);
        }

        List<AdminItemImageCreateRequestDto.ImageRequestDto> images = request.images();
        if (images == null || images.isEmpty()) {
            throw new ItemException(ItemErrorType.IMAGE_REQUIRED);
        }

        Set<Integer> sortOrders = new HashSet<>();
        for (AdminItemImageCreateRequestDto.ImageRequestDto image : images) {
            if (!sortOrders.add(image.sortOrder())) {
                throw new ItemException(ItemErrorType.SORT_ORDER_INVALID, "duplicate sortOrder: " + image.sortOrder());
            }
            if (image.sortOrder() < 0) {
                throw new ItemException(ItemErrorType.SORT_ORDER_INVALID, "sortOrder must be >= 0");
            }
        }

        Set<Integer> existingOrders = itemImageRepository.findByItemIdOrderBySortOrderAsc(itemId).stream()
                .map(ItemImage::getSortOrder)
                .collect(Collectors.toSet());
        for (Integer order : sortOrders) {
            if (existingOrders.contains(order)) {
                throw new ItemException(ItemErrorType.SORT_ORDER_CONFLICT, "sortOrder already exists: " + order);
            }
        }

        List<ItemImage> entities = images.stream()
                .map(image -> new ItemImage(item, image.imageKey(), image.sortOrder()))
                .toList();

        List<ItemImage> saved = itemImageRepository.saveAll(entities);
        Set<String> keySet = new LinkedHashSet<>();
        for (ItemImage image : saved) {
            addIfValidKey(keySet, image.getImageKey());
        }
        Map<String, String> urls = presignGetSafely(keySet);

        return saved.stream()
                .map(image -> new ProjectItemImageResponseDto(
                        image.getId(),
                        resolveUrl(urls, image.getImageKey()),
                        image.getSortOrder()
                ))
                .sorted(Comparator.comparingInt(ProjectItemImageResponseDto::sortOrder))
                .toList();
    }

    @Transactional
    public AdminItemImageOrderPatchResponseDto patchImageOrder(
            Long itemId,
            AdminItemImageOrderPatchRequestDto request
    ) {
        ProjectItem item = projectItemRepository.findById(itemId)
                .orElseThrow(() -> new ItemException(ItemErrorType.ITEM_NOT_FOUND));
        if (item.isDeleted()) {
            throw new ItemException(ItemErrorType.ITEM_NOT_FOUND);
        }

        List<Long> imageIds = request.imageIds();
        if (imageIds == null || imageIds.isEmpty()) {
            throw new ItemException(ItemErrorType.IMAGE_REQUIRED, "imageIds are required");
        }

        Set<Long> uniqueIds = new HashSet<>();
        for (Long id : imageIds) {
            if (!uniqueIds.add(id)) {
                throw new ItemException(ItemErrorType.SORT_ORDER_INVALID, "duplicate imageId: " + id);
            }
        }

        long totalCount = itemImageRepository.countByItemId(itemId);
        if (totalCount != imageIds.size()) {
            throw new ItemException(ItemErrorType.IMAGE_SIZE_MISMATCH);
        }

        List<ItemImage> images = itemImageRepository.findAllById(imageIds);
        if (images.size() != imageIds.size()) {
            throw new ItemException(ItemErrorType.IMAGE_NOT_FOUND);
        }

        Map<Long, ItemImage> imageMap = images.stream()
                .collect(Collectors.toMap(ItemImage::getId, Function.identity()));

        for (Long imageId : imageIds) {
            ItemImage image = imageMap.get(imageId);
            if (!image.getItem().getId().equals(item.getId())) {
                throw new ItemException(ItemErrorType.IMAGE_NOT_BELONG_TO_ITEM, "imageId does not belong to item: " + imageId);
            }
        }

        // UNIQUE(item_id, sort_order)가 mid-transaction에 걸리지 않도록,
        // 먼저 전부 음수 임시값으로 밀어낸 뒤(flush로 확정) 최종 순서를 부여한다.
        int tempOrder = -1;
        for (Long imageId : imageIds) {
            imageMap.get(imageId).updateSortOrder(tempOrder--);
        }
        itemImageRepository.flush();

        int sortOrder = 0;
        for (Long imageId : imageIds) {
            imageMap.get(imageId).updateSortOrder(sortOrder++);
        }

        return new AdminItemImageOrderPatchResponseDto(itemId, imageIds.size());
    }

    @Transactional
    public void deleteImage(Long itemId, Long imageId) {
        ItemImage image = itemImageRepository.findById(imageId)
                .orElseThrow(() -> new ItemException(ItemErrorType.IMAGE_NOT_FOUND));
        if (!image.getItem().getId().equals(itemId)) {
            throw new ItemException(ItemErrorType.IMAGE_NOT_BELONG_TO_ITEM);
        }
        if (image.getItem().isDeleted()) {
            throw new ItemException(ItemErrorType.ITEM_NOT_FOUND);
        }
        itemImageRepository.delete(image);
    }

    @Transactional(readOnly = true)
    public ProjectItemJournalPresignGetResponseDto createJournalPresignGet(Long itemId) {
        ProjectItem item = projectItemRepository.findById(itemId)
                .orElseThrow(() -> new ItemException(ItemErrorType.ITEM_NOT_FOUND));
        if (item.isDeleted()) {
            throw new ItemException(ItemErrorType.ITEM_NOT_FOUND);
        }
        if (item.getItemType() != ItemType.DIGITAL_JOURNAL) {
            throw new ItemException(ItemErrorType.DIGITAL_JOURNAL_VIOLATION, "itemType must be DIGITAL_JOURNAL");
        }
        String key = toNonBlankString(item.getJournalFileKey());
        if (key == null) {
            throw new ItemException(ItemErrorType.JOURNAL_FILE_KEY_REQUIRED);
        }
        String downloadFileName = buildJournalDownloadFileName(item, key);
        String contentType = isPdfKey(key) ? "application/pdf" : null;
        try {
            String url = s3PresignFacade.presignGet(
                    key,
                    downloadFileName,
                    contentType,
                    true
            );
            return new ProjectItemJournalPresignGetResponseDto(url);
        } catch (Exception e) {
            throw new ItemException(ItemErrorType.PRESIGN_FAILED);
        }
    }

    private NormalizedItemRequest normalizeCreate(Project project, AdminProjectItemCreateRequestDto request) {
        ItemType itemType = resolveItemType(project, request.itemType(), null);
        validateDescription(itemType, request.description());
        return normalize(
                itemType,
                request.price(),
                request.saleType(),
                request.thumbnailKey(),
                request.targetQty(),
                request.fundedQty(),
                request.journalFileKey(),
                request.stockQty(),
                false,
                false
        );
    }

    private NormalizedItemRequest normalizeUpdate(
            Project project,
            ProjectItem item,
            AdminProjectItemUpdateRequestDto request
    ) {
        ItemType itemType = resolveItemType(project, request.itemType(), item.getItemType());
        validateDescription(itemType, request.description());
        boolean hasOptionGroups = itemOptionGroupRepository.existsByItemId(item.getId());
        boolean hasRequiredOptionGroups = itemOptionGroupRepository.existsByItemIdAndRequiredTrue(item.getId());
        // 수량은 요청으로 받지 않는다 — 수정 화면을 열어둔 사이 들어온 차감을 예전 값으로 덮어쓰지 않도록
        // 현재 값을 그대로 넘기고, 조정은 재고 조정 API(AdminItemStockService)로만 한다.
        // 판매 유형 전환·필수 옵션 해제로 수량이 새로 필요해지면 0에서 시작한다.
        Integer currentStockQty = item.getStockQty() == null ? Integer.valueOf(0) : item.getStockQty();
        Integer currentFundedQty = request.saleType() == ItemSaleType.GROUPBUY && item.getFundedQty() == null
                ? Integer.valueOf(0)
                : item.getFundedQty();
        return normalize(
                itemType,
                request.price(),
                request.saleType(),
                request.thumbnailKey(),
                request.targetQty(),
                currentFundedQty,
                request.journalFileKey(),
                currentStockQty,
                hasOptionGroups,
                hasRequiredOptionGroups
        );
    }

    private NormalizedItemRequest normalize(
            ItemType itemType,
            int price,
            ItemSaleType saleType,
            String thumbnailKey,
            Integer targetQty,
            Integer fundedQty,
            String journalFileKey,
            Integer stockQty,
            boolean hasOptionGroups,
            boolean hasRequiredOptionGroups
    ) {
        if (itemType == ItemType.DIGITAL_JOURNAL) {
            if (price != 0) {
                throw new ItemException(ItemErrorType.DIGITAL_JOURNAL_VIOLATION, "price must be 0 for DIGITAL_JOURNAL");
            }
            if (saleType != ItemSaleType.NORMAL) {
                throw new ItemException(ItemErrorType.DIGITAL_JOURNAL_VIOLATION, "saleType must be NORMAL for DIGITAL_JOURNAL");
            }
            if (targetQty != null) {
                throw new ItemException(ItemErrorType.DIGITAL_JOURNAL_VIOLATION, "targetQty must be null for DIGITAL_JOURNAL");
            }
            if (fundedQty != null && fundedQty != 0) {
                throw new ItemException(ItemErrorType.DIGITAL_JOURNAL_VIOLATION, "fundedQty must be null or 0 for DIGITAL_JOURNAL");
            }
            String normalizedJournalKey = toNonBlankString(journalFileKey);
            if (normalizedJournalKey == null) {
                throw new ItemException(ItemErrorType.JOURNAL_FILE_KEY_REQUIRED, "journalFileKey is required for DIGITAL_JOURNAL");
            }
            String normalizedThumbnailKey = toNonBlankString(thumbnailKey);
            return new NormalizedItemRequest(itemType, null, fundedQty, normalizedJournalKey, normalizedThumbnailKey, null);
        }

        String normalizedThumbnailKey = toNonBlankString(thumbnailKey);
        if (normalizedThumbnailKey == null) {
            throw new ItemException(ItemErrorType.THUMBNAIL_REQUIRED);
        }

        if (toNonBlankString(journalFileKey) != null) {
            throw new ItemException(ItemErrorType.DIGITAL_JOURNAL_VIOLATION, "journalFileKey is allowed only for DIGITAL_JOURNAL");
        }

        if (fundedQty != null && fundedQty < 0) {
            throw new ItemException(ItemErrorType.GROUPBUY_VIOLATION, "fundedQty must be >= 0");
        }

        Integer normalizedTargetQty = targetQty;
        Integer normalizedStockQty;
        if (saleType == ItemSaleType.GROUPBUY) {
            if (hasOptionGroups) {
                // 공동구매는 재고를 fundedQty/targetQty로 관리하므로 옵션(그룹 유무 무관)과 병행하지 않는다.
                // 옵션 그룹을 가진 상품을 GROUPBUY로 전환하는 경로를 여기서 막는다(생성 시점 차단만으로는 부족 — 수정 시점에도 필요).
                throw new ItemException(ItemErrorType.OPTION_NOT_SUPPORTED_FOR_SALE_TYPE);
            }
            if (normalizedTargetQty == null || normalizedTargetQty < 1) {
                throw new ItemException(ItemErrorType.GROUPBUY_VIOLATION, "targetQty must be >= 1 for GROUPBUY");
            }
            normalizedStockQty = null;
        } else {
            normalizedTargetQty = null;
            if (hasRequiredOptionGroups) {
                // 필수 옵션 그룹이 있으면 모든 주문이 그 그룹에서 값을 골라야 하므로, 재고는 옵션값 단위로만 관리 —
                // 상품 레벨 stockQty는 무조건 null. (선택사항뿐인 옵션 그룹만 있는 경우는 상품 자체도 여전히
                // 옵션 없이 주문 가능해야 하므로 stockQty를 그대로 살려둔다.)
                normalizedStockQty = null;
            } else {
                if (stockQty == null) {
                    throw new ItemException(ItemErrorType.NORMAL_SALE_VIOLATION, "stockQty is required for NORMAL");
                }
                if (stockQty < 0) {
                    throw new ItemException(ItemErrorType.NORMAL_SALE_VIOLATION, "stockQty must be >= 0");
                }
                normalizedStockQty = stockQty;
            }
        }

        return new NormalizedItemRequest(
                itemType,
                normalizedTargetQty,
                fundedQty,
                null,
                normalizedThumbnailKey,
                normalizedStockQty
        );
    }

    private void validateDescription(ItemType itemType, String description) {
        if (itemType != ItemType.DIGITAL_JOURNAL && toNonBlankString(description) == null) {
            throw new ItemException(ItemErrorType.DESCRIPTION_REQUIRED);
        }
    }

    private ItemType resolveItemType(Project project, ItemType requested, ItemType fallback) {
        ItemType resolved = requested != null ? requested : fallback;
        if (resolved == null) {
            resolved = ItemType.PHYSICAL;
        }
        return resolved;
    }

    private AdminProjectItemResponseDto toAdminResponse(ProjectItem item, Map<String, String> urls) {
        GroupbuyInfo info = calculateGroupbuyInfo(item);
        Integer stockQty = item.getSaleType() == ItemSaleType.NORMAL ? item.getStockQty() : null;
        return new AdminProjectItemResponseDto(
                item.getId(),
                item.getProject().getId(),
                item.getName(),
                item.getSummary(),
                item.getDescription(),
                item.getPrice(),
                item.getSaleType(),
                item.getItemType(),
                item.getStatus(),
                item.getThumbnailKey(),
                resolveUrl(urls, item.getThumbnailKey()),
                item.getJournalFileKey(),
                stockQty,
                info.targetQty(),
                info.fundedQty(),
                info.achievementRate(),
                info.remainingQty(),
                item.getCreatedAt(),
                item.getUpdatedAt()
        );
    }

    private AdminProjectItemDetailResponseDto toAdminDetailResponse(
            ProjectItem item,
            List<ProjectItemImageResponseDto> images,
            Map<String, String> urls,
            boolean saleTypeChangeable
    ) {
        GroupbuyInfo info = calculateGroupbuyInfo(item);
        Integer stockQty = item.getSaleType() == ItemSaleType.NORMAL ? item.getStockQty() : null;
        return new AdminProjectItemDetailResponseDto(
                item.getId(),
                item.getProject().getId(),
                item.getName(),
                item.getSummary(),
                item.getDescription(),
                item.getPrice(),
                item.getSaleType(),
                item.getItemType(),
                item.getStatus(),
                item.getThumbnailKey(),
                resolveUrl(urls, item.getThumbnailKey()),
                item.getJournalFileKey(),
                stockQty,
                images,
                info.targetQty(),
                info.fundedQty(),
                info.achievementRate(),
                info.remainingQty(),
                saleTypeChangeable,
                item.getCreatedAt(),
                item.getUpdatedAt()
        );
    }

    private Map<String, String> presignGetForItem(ProjectItem item) {
        Set<String> keySet = new LinkedHashSet<>();
        addIfValidKey(keySet, item.getThumbnailKey());
        return presignGetSafely(keySet);
    }

    private void ensureItemExists(Long itemId) {
        // 삭제된 상품은 존재하지 않는 것으로 취급 — presign 발급 등도 막는다.
        ProjectItem item = projectItemRepository.findById(itemId)
                .orElseThrow(() -> new ItemException(ItemErrorType.ITEM_NOT_FOUND));
        if (item.isDeleted()) {
            throw new ItemException(ItemErrorType.ITEM_NOT_FOUND);
        }
    }

    private AdminItemPresignPutBatchResponseDto toBatchPresignResponse(
            S3PresignFacade.PresignPutBatchResult response
    ) {
        List<S3PresignFacade.PresignPutItem> items = response.items();
        if (items == null || items.isEmpty()) {
            throw new ItemException(ItemErrorType.PRESIGN_FAILED);
        }

        List<AdminItemPresignPutBatchResponseDto.ItemDto> result = new ArrayList<>(items.size());
        for (S3PresignFacade.PresignPutItem item : items) {
            result.add(new AdminItemPresignPutBatchResponseDto.ItemDto(
                    item.fileName(),
                    item.key(),
                    item.uploadUrl(),
                    item.expiresInSeconds()
            ));
        }

        return new AdminItemPresignPutBatchResponseDto(result);
    }

    private List<S3PresignFacade.PresignPutFile> toPresignFiles(
            List<AdminItemPresignPutBatchRequestDto.FileDto> files
    ) {
        if (files == null || files.isEmpty()) {
            throw new ItemException(ItemErrorType.FILE_REQUIRED);
        }

        List<S3PresignFacade.PresignPutFile> result = new ArrayList<>(files.size());
        for (int i = 0; i < files.size(); i++) {
            AdminItemPresignPutBatchRequestDto.FileDto file = files.get(i);
            if (file == null) {
                throw new ItemException(ItemErrorType.FILE_REQUIRED, "files[" + i + "] is null");
            }
            result.add(new S3PresignFacade.PresignPutFile(
                    file.fileName(),
                    file.contentType()
            ));
        }

        return result;
    }

    private Map<String, String> presignGetSafely(Set<String> keys) {
        try {
            return keys == null || keys.isEmpty()
                    ? Map.of()
                    : s3PresignFacade.presignGet(new ArrayList<>(keys));
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String resolveUrl(Map<String, String> urls, String key) {
        String k = toNonBlankString(key);
        return k == null ? null : urls.get(k);
    }

    private void addIfValidKey(Set<String> keys, String value) {
        String k = toNonBlankString(value);
        if (k != null) {
            keys.add(k);
        }
    }

    private String toNonBlankString(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    private String buildJournalDownloadFileName(ProjectItem item, String journalKey) {
        String name = toNonBlankString(item.getName());
        if (name == null) {
            name = "journal";
        }
        String extension = extractExtension(journalKey);
        if (extension != null && !name.endsWith(extension)) {
            return name + extension;
        }
        return name;
    }

    private String extractExtension(String key) {
        String normalized = toNonBlankString(key);
        if (normalized == null) {
            return null;
        }
        int slash = normalized.lastIndexOf('/');
        String base = slash >= 0 ? normalized.substring(slash + 1) : normalized;
        int dot = base.lastIndexOf('.');
        if (dot < 1 || dot == base.length() - 1) {
            return null;
        }
        return base.substring(dot);
    }

    private boolean isPdfKey(String key) {
        String extension = extractExtension(key);
        return extension != null && extension.equalsIgnoreCase(".pdf");
    }

    private GroupbuyInfo calculateGroupbuyInfo(ProjectItem item) {
        if (item.getSaleType() != ItemSaleType.GROUPBUY) {
            return new GroupbuyInfo(null, null, null, null);
        }
        Integer targetQty = item.getTargetQty();
        Integer fundedQty = item.getFundedQty();
        int fundedQtyValue = fundedQty == null ? 0 : fundedQty;
        double rate = 0.0;
        if (targetQty != null && targetQty > 0) {
            rate = (double) fundedQtyValue / targetQty * 100.0;
        }
        int remainingQty = targetQty == null ? 0 : Math.max(targetQty - fundedQtyValue, 0);
        return new GroupbuyInfo(targetQty, fundedQty, rate, remainingQty);
    }

    private record NormalizedItemRequest(
            ItemType itemType,
            Integer targetQty,
            Integer fundedQty,
            String journalFileKey,
            String thumbnailKey,
            Integer stockQty
    ) {
    }

    private record GroupbuyInfo(
            Integer targetQty,
            Integer fundedQty,
            Double achievementRate,
            Integer remainingQty
    ) {
    }
}
