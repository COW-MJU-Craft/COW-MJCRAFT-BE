# 트랜잭션·락·JPA 동시성 리뷰

- 리뷰 대상: COW-MJCRAFT-BE 전체 Java 소스, JPA Entity/Repository, 운영 설정
- 리뷰 기준일: 2026-07-06
- 분석 방식: 정적 코드 분석 및 기존 테스트 실행
- 코드 변경: 없음

## 요약

- 전체 위험도: **높음**
- 주문 서비스 단위 테스트는 통과했다.
- 전체 테스트는 테스트용 DataSource 미설정으로 7개 중 `CowMjuCraftApplicationTests.contextLoads` 1개가 실패했다.
- 현재 테스트는 Mockito 단위 테스트 중심이므로 실제 MySQL의 `SELECT ... FOR UPDATE`, unique 충돌, lock wait, deadlock 및 커밋 시점은 검증하지 못한다.

### 가장 위험한 문제 TOP 5

1. 주문 상태 변경 트랜잭션 안에서 SMTP 메일을 동기 발송한다.
2. 환불 완료 시 차감된 재고/공동구매 수량을 복구하지 않는다.
3. 관리자 상품 수정과 결제 재고 차감 사이에 Lost Update가 발생할 수 있다.
4. 프로젝트 삭제가 과거 주문 상품까지 삭제한다.
5. 같은 Refresh Token을 동시에 여러 번 사용할 수 있다.

### 즉시 수정해야 할 부분

- 주문 메일을 Outbox 기반 커밋 후 발송으로 분리한다.
- 환불 재고 복구 또는 재고 원장을 구현한다.
- `ProjectItem`에 `@Version`을 적용하고 모든 상품 쓰기 경로의 락 정책을 통일한다.
- 프로젝트/상품을 물리 삭제하지 않고 주문 이력을 보존한다.
- Refresh Token 조회에 비관적 락 또는 원자적 조건부 UPDATE를 적용한다.
- S3 삭제를 DB 트랜잭션 밖의 재시도 가능한 작업으로 분리한다.
- MySQL 기반 동시성 통합 테스트를 도입한다.

### 추후 개선해도 되는 부분

- 목록 API 페이징
- `ElementCollection` 및 지원서 답변 N+1 개선
- 불필요한 `save()` 및 `clearAutomatically` 정리
- OSIV, 트랜잭션/락/외부 API timeout 명시
- 운영 `ddl-auto:update`를 Flyway 또는 Liquibase로 교체

## 상세 분석

### 1. DB 트랜잭션 안에서 메일 발송

- 위치:
  - `OrderCreateService.createOrder` (`OrderCreateService.java:56`)
  - `AdminOrderPaymentService.confirmPaid` (`AdminOrderPaymentService.java:33`)
  - `AdminOrderQueryService.cancelOrder` (`AdminOrderQueryService.java:70`)
  - `AdminOrderRefundService.confirmRefund` (`AdminOrderRefundService.java:25`)
- 위험도: **높음**
- 문제 유형: Transaction / Concurrency / Performance
- 현재 코드의 문제점: 주문 또는 재고 행을 잠근 상태로 `mailSender.send()`를 호출한다. SMTP timeout도 명시되어 있지 않다.
- 실제 발생 가능한 시나리오:
  - SMTP가 30초 지연되면 주문·상품 락과 DB 커넥션도 30초 이상 점유된다.
  - 메일 발송 후 DB 커밋이 실패하면 사용자는 존재하지 않는 주문 링크를 받는다.
  - 메일 장애가 발생하면 정상적인 주문 생성 또는 재고 차감까지 롤백된다.
- 왜 문제가 되는지: DB와 SMTP는 하나의 원자적 트랜잭션으로 커밋되지 않는다. 현재 구조는 양쪽 성공을 보장하지 못하면서 락 시간만 증가시킨다.
- 추천 수정 방향: 같은 DB 트랜잭션에서는 Mail Outbox 레코드만 저장하고 별도 worker가 커밋된 레코드를 발송한다.
- 수정 예시 코드:

```java
@Transactional
public AdminOrderStatusResponseDto confirmPaid(Long orderId) {
    // 주문 및 재고 변경
    mailOutboxRepository.save(MailOutbox.paid(orderId, email, viewUrl));
    return response;
}
```

- 추가 DB 제약조건 또는 인덱스:
  - `UNIQUE (event_type, aggregate_id, aggregate_version)`
  - `INDEX (status, next_attempt_at)`
- 테스트 방법: SMTP를 인위적으로 지연시키고 같은 상품의 결제확정 요청을 동시에 실행해 락 보유 시간과 커넥션 풀 사용량을 측정한다.

### 2. 환불 시 재고가 복구되지 않음

- 위치:
  - `AdminOrderPaymentService.confirmPaid` (`AdminOrderPaymentService.java:34`)
  - `AdminOrderRefundService.confirmRefund` (`AdminOrderRefundService.java:26`)
- 위험도: **높음**
- 문제 유형: Transaction / Lock / Concurrency
- 현재 코드의 문제점: 결제확정은 `stockQty`를 감소시키거나 `fundedQty`를 증가시키지만 환불완료는 주문 상태만 `REFUNDED`로 변경한다.
- 실제 발생 가능한 시나리오: 재고 10개 중 3개를 결제한 뒤 전액 환불해도 판매 가능 재고가 영구적으로 7개로 남는다.
- 왜 문제가 되는지: 주문 상태와 재고 상태가 불일치한다.
- 추천 수정 방향:
  - 환불 시 주문과 상품을 결제확정과 같은 순서로 잠근다.
  - `stockRestoredAt` 또는 재고 원장으로 중복 복구를 방지한다.
  - 상품 판매 유형이 변경될 수 있으므로 주문 시 판매 유형도 snapshot으로 저장한다.
- 수정 예시 코드:

```java
if (order.getStockDeductedAt() != null && order.getStockRestoredAt() == null) {
    for (OrderItem line : sortedLines) {
        ProjectItem item = projectItemRepository.findByIdForUpdate(
                line.getProjectItem().getId()
        ).orElseThrow(...);
        item.restore(line.getSaleTypeSnapshot(), line.getQuantity());
    }
    order.confirmRefundAndRestore(now);
}
```

- 추가 DB 제약조건 또는 인덱스: 재고 원장 사용 시 `UNIQUE (order_id, project_item_id, movement_type)`
- 테스트 방법: 같은 환불 요청을 여러 스레드에서 실행하고 재고가 정확히 한 번만 복구되는지 확인한다.

### 3. 상품 수정과 재고 차감의 Lost Update

- 위치:
  - `AdminItemService.update` (`AdminItemService.java:75`)
  - `ProjectItem.updateInternal` (`ProjectItem.java:136`)
  - `ProjectItemRepository.findByIdForUpdate` (`ProjectItemRepository.java:22`)
- 위험도: **높음**
- 문제 유형: Lock / JPA / Concurrency
- 현재 코드의 문제점: 결제확정만 상품 비관적 락을 사용한다. 관리자 수정은 일반 조회 후 재고·펀딩 수량을 포함한 엔티티를 변경하며 `@Version`도 없다.
- 실제 발생 가능한 시나리오:
  1. 관리자 수정이 재고 10을 읽는다.
  2. 결제가 재고를 7로 변경한다.
  3. 관리자 수정이 오래된 재고 10을 포함한 UPDATE를 수행한다.
  4. 결제 차감이 사라진다.
- 왜 문제가 되는지: 한 경로만 락을 사용해도 다른 쓰기 경로가 같은 락 규약을 따르지 않으면 Lost Update를 막지 못한다.
- 추천 수정 방향: `ProjectItem`에 `@Version`을 추가하고 관리자 update/delete도 `findByIdForUpdate`를 사용하거나 재고 변경 명령을 별도로 분리한다.
- 수정 예시 코드:

```java
@Version
@Column(nullable = false)
private long version;
```

- 추가 DB 제약조건:
  - `CHECK (stock_qty IS NULL OR stock_qty >= 0)`
  - `CHECK (funded_qty IS NULL OR funded_qty >= 0)`
- 테스트 방법: 관리자 상품 수정과 `confirmPaid`를 latch로 같은 시점에 실행해 한쪽이 낙관적 락 예외를 받거나 직렬화되는지 확인한다.

### 4. 프로젝트 삭제가 주문 이력을 파괴함

- 위치: `AdminProjectService.delete` (`AdminProjectService.java:96`)
- 위험도: **높음**
- 문제 유형: Transaction / JPA / Concurrency
- 현재 코드의 문제점: 프로젝트 삭제 시 `OrderItem`을 먼저 삭제하고 주문 자체는 유지한다.
- 실제 발생 가능한 시나리오:
  - 결제 완료 주문의 상품 내역이 사라진다.
  - 입금 대기 주문은 이후 `confirmPaid`에서 `ORDER_ITEMS_EMPTY`가 발생한다.
  - 주문 금액은 남아 있지만 구성 상품은 없는 상태가 된다.
- 왜 문제가 되는지: 주문 상품은 회계·환불·감사 이력이며 프로젝트 수명주기에 종속되면 안 된다.
- 추천 수정 방향: 프로젝트/상품 soft delete 또는 archive 상태를 사용하고 주문이 존재하는 상품의 물리 삭제를 금지한다.
- 수정 예시 코드:

```java
if (orderItemRepository.existsByProjectItemIdIn(itemIds)) {
    throw new ProjectException(ProjectErrorType.PROJECT_HAS_ORDER_HISTORY);
}
project.archive(now);
```

- 추가 DB 제약조건: `order_items.project_item_id` FK를 `RESTRICT`로 유지하고 주문 상품에 필요한 snapshot 필드를 추가한다.
- 테스트 방법: PENDING/PAID 주문이 연결된 프로젝트 삭제가 차단되고 기존 주문 조회가 유지되는지 검증한다.

### 5. Refresh Token 동시 재사용 가능

- 위치: `RefreshTokenService.refresh` (`RefreshTokenService.java:48`)
- 위험도: **높음**
- 문제 유형: Lock / Concurrency
- 현재 코드의 문제점: 토큰을 일반 조회한 뒤 revoked 여부를 검사하고 변경한다. 락과 `@Version`이 없다.
- 실제 발생 가능한 시나리오: 같은 Refresh Token으로 두 요청이 동시에 들어오면 둘 다 미폐기 상태를 읽고 각각 새 토큰을 발급할 수 있다.
- 왜 문제가 되는지: 회전형 Refresh Token의 단일 사용 보장이 깨진다.
- 추천 수정 방향: `findByTokenHashForUpdate`를 사용하거나 조건부 UPDATE의 영향 행 수로 원자적 소비를 처리한다.
- 수정 예시 코드:

```java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select t from RefreshToken t where t.tokenHash = :hash")
Optional<RefreshToken> findByTokenHashForUpdate(String hash);
```

- 추가 DB 제약조건: `token_hash` unique는 이미 존재한다.
- 테스트 방법: 동일 토큰으로 다수의 동시 refresh 요청을 보내고 정확히 하나만 성공하는지 검증한다.

### 6. S3 삭제와 DB 변경이 원자적이지 않음

- 위치:
  - `AdminProjectService.delete` (`AdminProjectService.java:96`)
  - `AdminItemService.deleteThumbnail` (`AdminItemService.java:151`)
  - `AdminItemService.deleteJournalFile` (`AdminItemService.java:168`)
  - `ApplicationService.update` (`ApplicationService.java:259`)
- 위험도: **높음**
- 문제 유형: Transaction / Performance
- 현재 코드의 문제점: DB 트랜잭션 안에서 동기 S3 삭제를 실행한다.
- 실제 발생 가능한 시나리오:
  - S3 삭제 성공 후 DB rollback이 발생해 DB가 삭제된 파일을 계속 참조한다.
  - 여러 파일 삭제 중 일부가 실패해 일부 파일만 삭제된다.
  - S3 지연 동안 DB 커넥션을 장기 점유한다.
- 왜 문제가 되는지: S3 삭제는 DB rollback으로 복구할 수 없다.
- 추천 수정 방향: DB에는 삭제 예정 상태와 S3 deletion outbox를 저장하고 커밋 후 비동기 삭제 및 재시도를 수행한다.
- 수정 예시 코드:

```java
@Transactional
public void deleteThumbnail(Long itemId) {
    ProjectItem item = findForUpdate(itemId);
    s3DeleteOutboxRepository.save(new S3DeleteOutbox(item.getThumbnailKey()));
    item.clearThumbnail();
}
```

- 추가 DB 제약조건 또는 인덱스:
  - `UNIQUE (object_key)`
  - `INDEX (status, next_attempt_at)`
- 테스트 방법: S3 성공 후 DB commit 실패, S3 일부 실패, worker 중복 실행을 각각 검증한다.

### 7. 정산 합계 동시 갱신 유실

- 위치:
  - `PayoutItemAdminService.createPayoutItem` (`PayoutItemAdminService.java:24`)
  - `PayoutItemAdminService.updatePayoutItem` (`PayoutItemAdminService.java:46`)
  - `PayoutItemAdminService.deletePayoutItem` (`PayoutItemAdminService.java:69`)
  - `Payout.calculateSummary` (`Payout.java:79`)
- 위험도: **높음**
- 문제 유형: Transaction / Lock / Concurrency
- 현재 코드의 문제점: 여러 요청이 같은 `Payout.items`를 읽고 각각 합계를 재계산하지만 부모 정산에 락이나 버전이 없다.
- 실제 발생 가능한 시나리오: 수입 100과 지출 30을 동시에 추가하면 마지막 커밋의 합계가 다른 변경을 반영하지 못할 수 있다.
- 왜 문제가 되는지: 정산 상세와 저장된 `totalIncome`, `totalExpense`, `netProfit`이 불일치한다.
- 추천 수정 방향: 모든 항목 쓰기에서 먼저 부모 `Payout`을 잠그고 같은 순서로 항목을 변경하거나 합계를 조회 시 집계한다.
- 수정 예시 코드:

```java
Payout payout = payoutRepository.findByIdForUpdate(payoutId)
        .orElseThrow(...);
PayoutItem item = payoutItemRepository.findByIdAndPayoutId(payoutItemId, payoutId)
        .orElseThrow(...);
item.update(...);
payout.calculateSummary();
```

- 추가 인덱스: `payout_items(payout_id, type)`
- 테스트 방법: 같은 정산에 수입/지출 추가·수정·삭제를 병렬 실행한 뒤 상세 SUM과 부모 합계를 비교한다.

### 8. 지원서 답변 중복 및 Lost Update

- 위치:
  - `ApplicationService.update` (`ApplicationService.java:259`)
  - `Answer` (`Answer.java:8`)
- 위험도: **중간**
- 문제 유형: JPA / Concurrency
- 현재 코드의 문제점: `(application, formQuestion)` unique constraint와 지원서 버전/락이 없다.
- 실제 발생 가능한 시나리오: 같은 지원서를 두 브라우저에서 동시에 수정하면 답변 덮어쓰기 또는 동일 질문의 답변 두 행이 생성될 수 있다.
- 왜 문제가 되는지: 애플리케이션 레벨 검증은 동시 요청 사이의 원자성을 보장하지 않는다.
- 추천 수정 방향: `Application`에 `@Version`을 추가하고 업데이트 시 lock을 사용하며 답변 복합 unique를 추가한다. 파일 삭제는 S3 outbox로 분리한다.
- 수정 예시 코드:

```java
@Table(uniqueConstraints =
        @UniqueConstraint(columnNames = {"application_id", "form_question_id"}))
```

- 추가 인덱스:
  - `answers(application_id, form_question_id)`
  - `form_questions(form_id, question_order)`
- 테스트 방법: 같은 질문의 신규 답변 저장과 기존 답변 변경을 동시에 실행한다.

### 9. 단일 설정 및 활성 폼의 유일성이 DB에서 보장되지 않음

- 위치:
  - `FormAdminService.createForm`, `openForm`
  - `AdminOrderCompletePageService.upsertOrderCompletePage`
  - `IntroduceService.adminUpsertMain`
- 위험도: **중간**
- 문제 유형: Concurrency / Lock
- 현재 코드의 문제점: 조회 후 없으면 생성하는 방식이며 활성 폼 또는 단일 페이지에 대한 DB 유일성 보장이 없다.
- 실제 발생 가능한 시나리오: 두 관리자가 동시에 폼을 열거나 완료 페이지를 최초 저장하면 활성 폼 또는 설정 행이 두 개 생성된다.
- 왜 문제가 되는지: `findFirst...`는 중복 발생 후 임의의 한 행만 반환해 문제를 숨긴다.
- 추천 수정 방향:
  - 활성 폼은 고정 singleton 설정 행에 `active_form_id`를 보관한다.
  - 완료 페이지와 소개는 `config_key` unique 기반으로 upsert한다.
- 추가 DB 제약조건:
  - `UNIQUE order_complete_pages(config_key)`
  - `UNIQUE introduce(config_key)`
- 테스트 방법: 빈 DB에서 최초 upsert/open을 동시에 실행해 한 행만 남는지 확인한다.

### 10. 주문 생성 및 상태 API의 멱등성 부족

- 위치:
  - `OrderCreateService.createOrder` (`OrderCreateService.java:57`)
  - `ClientOrderController.createOrder` (`ClientOrderController.java:36`)
- 위험도: **중간**
- 문제 유형: Concurrency / Transaction
- 현재 코드의 문제점: `exists` 검사는 중복 방지 수단이 아니며 API idempotency key가 없다. `lookup_id` unique는 중복 행은 막지만 재시도 결과를 복구하지 못한다.
- 실제 발생 가능한 시나리오: 주문 커밋 후 응답이 유실되면 재요청은 409를 받고 최초 raw view token도 다시 받을 수 없다.
- 왜 문제가 되는지: 네트워크 재시도는 정상 운영 상황이다.
- 추천 수정 방향: 요청별 `Idempotency-Key`를 저장하고 같은 키에는 기존 결과를 반환한다. 상태 전이 API는 이미 목표 상태라면 성공 응답을 반환하도록 설계한다.
- 추가 DB 제약조건:
  - `UNIQUE order_idempotency(idempotency_key)`
  - `UNIQUE order_items(order_id, project_item_id)`
- 테스트 방법: 응답 전 연결을 끊고 동일 키로 재요청해 같은 주문 ID가 반환되는지 확인한다.

### 11. N+1 및 무제한 조회

- 위치:
  - `AdminNoticeService.getNotices`
  - `NoticeService.getNotices`
  - `AdminProjectService.getProjects`
  - `ApplicationService.read`
  - `ApplicationAdminService.getApplication`
  - `AdminOrderQueryService.getOrders`
- 위험도: **중간**
- 문제 유형: JPA / Performance
- 현재 코드의 문제점:
  - 공지와 관리자 프로젝트 목록에서 LAZY `ElementCollection` 접근으로 N+1이 발생할 수 있다.
  - 지원서 답변 조회 후 `formQuestion` 접근으로 N+1이 발생할 수 있다.
  - 주문·피드백·지원서·공지 목록에 페이징이 없다.
  - 주문 상품/이미지/답변 요청 배열에도 최대 크기 제한이 거의 없다.
- 실제 발생 가능한 시나리오: 데이터가 수천 건이면 한 요청이 대량 쿼리와 큰 persistence context를 생성한다.
- 왜 문제가 되는지: 요청 집중 시 DB 커넥션과 메모리 사용량이 급증한다.
- 추천 수정 방향:
  - DTO projection 또는 `@EntityGraph`를 사용한다.
  - pageable과 ID 2단계 조회를 사용한다.
  - 기존 `findAllByApplicationFetchFormQuestion`을 실제 읽기 경로에서도 활용한다.
  - 요청 컬렉션에 `@Size(max = ...)`를 추가한다.
- 추가 인덱스:
  - `orders(status, created_at, id)`
  - `orders(created_at, id)`
  - `project_items(project_id, created_at, id)`
  - `item_images(item_id, sort_order)`
  - `notice_images(notice_id, sort_order)`
  - `order_items(order_id, project_item_id)`
- 테스트 방법: Hibernate statistics 또는 datasource-proxy로 목록 크기별 쿼리 수를 검증한다.

### 12. 벌크 쿼리의 persistence context 초기화가 과도함

- 위치:
  - `OrderViewTokenRepository.revokeActiveTokens`
  - `FormQuestionRepository.deleteAllByFormId`
  - `FormNoticeRepository.deleteAllByFormId`
- 위험도: **중간**
- 문제 유형: JPA / Transaction
- 현재 코드의 문제점: `clearAutomatically = true`가 벌크 대상뿐 아니라 주문, 상품, 폼 등 persistence context 전체를 detach한다.
- 실제 발생 가능한 시나리오: 벌크 쿼리 뒤 엔티티를 추가 변경해도 dirty checking이 되지 않는다. 폼 삭제에서는 detach된 `Form`이 다시 merge/delete된다.
- 왜 문제가 되는지: 현재 코드는 벌크 호출 전에 변경사항을 flush해 우연히 동작하지만 변경 순서에 매우 민감하다.
- 추천 수정 방향: 벌크 대상 엔티티를 앞에서 로딩하지 않는 메서드는 `clearAutomatically`를 제거하고 필요한 벌크 쿼리는 트랜잭션 마지막에 실행한다.
- 추가 DB 제약조건: 없음
- 테스트 방법: 벌크 쿼리 전후 엔티티 변경이 모두 DB에 반영되는지 통합 테스트한다.

### 13. 트랜잭션 self-invocation

- 위치: `AdminInitializer.onApplicationReady`, `seedAdminIfNecessary`
- 위험도: **중간**
- 문제 유형: Transaction
- 현재 코드의 문제점: `onApplicationReady()`가 같은 객체의 `@Transactional seedAdminIfNecessary()`를 직접 호출하므로 Spring proxy가 적용되지 않는다.
- 실제 발생 가능한 시나리오: `exists`와 `save`가 하나의 트랜잭션이라고 기대하지만 실제로는 Repository 호출별 트랜잭션으로 동작한다.
- 왜 문제가 되는지: 의도한 트랜잭션 경계와 실제 경계가 다르다.
- 추천 수정 방향: 이벤트 listener와 transactional seeder를 다른 Bean으로 분리한다.
- 수정 예시 코드:

```java
@EventListener(ApplicationReadyEvent.class)
public void onReady() {
    adminSeeder.seedAdminIfNecessary();
}
```

- 추가 DB 제약조건: `admins.login_id`, `admins.email` unique는 이미 존재한다.
- 테스트 방법: `TransactionSynchronizationManager.isActualTransactionActive()`로 실제 트랜잭션을 확인한다.

### 14. 운영 timeout 및 스키마 관리 설정 부족

- 위치:
  - `application.yml`
  - `application-prod.yml`
  - `KakaoOAuthClient`
  - `NaverOAuthClient`
- 위험도: **중간**
- 문제 유형: Transaction / Performance
- 현재 코드의 문제점:
  - pool 크기, connection timeout, transaction timeout, lock timeout이 명시되어 있지 않다.
  - OAuth `RestClient` timeout이 명시되어 있지 않다.
  - 메일 timeout이 명시되어 있지 않다.
  - `spring.jpa.open-in-view=false`가 명시되어 있지 않다.
  - 운영 DB가 `ddl-auto:update`를 사용한다.
- 실제 발생 가능한 시나리오: 외부 API 지연과 락 대기로 요청이 쌓이면 DB 커넥션 풀이 고갈된다. 운영 시작 시 자동 DDL이 테이블 변경 락을 유발할 수 있다.
- 왜 문제가 되는지: 장애가 빠르게 실패하지 않고 커넥션·스레드 고갈로 확대된다.
- 추천 수정 방향:
  - 외부 호출을 트랜잭션 밖으로 이동한다.
  - HTTP/SMTP/DB/lock timeout을 명시한다.
  - OSIV를 비활성화한다.
  - Flyway 또는 Liquibase를 도입하고 운영은 `ddl-auto=validate`를 사용한다.
- 테스트 방법: OAuth/SMTP/S3 지연을 주고 pool pending, timeout, lock wait 지표를 확인한다.

## 항목별 정리

### 1. `@Transactional`을 추가·제거·수정해야 하는 메서드

- `AdminInitializer.seedAdminIfNecessary`
  - 별도 Bean으로 이동해 실제 트랜잭션이 적용되게 한다.
- `UserOAuthService.loginWithNaver`, `loginWithKakao`
  - 클래스 레벨 트랜잭션에서 외부 OAuth 호출을 제외한다.
- `OrderCreateService.createOrder`
  - DB 트랜잭션은 유지하고 메일 발송을 제거한다.
- `AdminOrderPaymentService.confirmPaid`
  - DB/락은 유지하고 메일 발송을 제거한다.
- `AdminOrderQueryService.cancelOrder`
  - DB/락은 유지하고 메일 발송을 제거한다.
- `AdminOrderRefundService.confirmRefund`
  - DB/락은 유지하고 메일 발송을 제거한다.
- `AdminProjectService.delete`
  - S3 삭제를 제거하고 outbox로 분리한다.
- `AdminItemService.deleteThumbnail`, `deleteJournalFile`
  - S3 삭제를 제거하고 outbox로 분리한다.
- `ApplicationService.update`
  - S3 삭제를 제거하고 outbox로 분리한다.

조회 서비스의 `@Transactional(readOnly = true)`는 대체로 적절하다. Controller의 트랜잭션, private 메서드의 `@Transactional`, checked exception rollback 문제는 발견되지 않았다. `DomainException`은 `RuntimeException`이므로 기본 rollback 대상이다.

현재 코드에서 `REQUIRES_NEW`, `NESTED`, `NOT_SUPPORTED`가 반드시 필요한 곳은 보이지 않는다. 메일 발송을 `REQUIRES_NEW`로 감싸는 방식은 원자성 문제를 해결하지 못한다.

### 2. `@Version` 적용을 고려해야 하는 Entity

우선순위 순:

1. `ProjectItem`
2. `Payout`
3. `Application`
4. `Project`
5. `Order`
6. `Form`
7. `Member`
8. `OrderCompletePage`
9. `ItemImage`
10. `Notice`, `Feedback`, `Admin`

`Introduce`에는 이미 `@Version`이 적용되어 있다.

### 3. 비관적 락 적용을 고려해야 하는 Repository 메서드

- `RefreshTokenRepository.findByTokenHashForUpdate`
- `PayoutRepository.findByIdForUpdate`
- `ApplicationRepository.findByFormAndStudentIdForUpdate`
- `MemberRepository.findByIdForUpdate`
- `ProjectRepository.findAllPinnedForUpdate`
- `FormRepository.findByIdForUpdate`
- 관리자 상품 update/delete에서 기존 `ProjectItemRepository.findByIdForUpdate` 사용

현재 주문 상태 전이의 `OrderRepository.findByIdForUpdate`와 결제 상품의 `ProjectItemRepository.findByIdForUpdate`는 트랜잭션 안에서 호출되므로 실제 락이 적용된다. 상품을 ID 순서로 잠그는 방식도 deadlock 예방에 유리하다.

### 4. unique constraint가 필요한 테이블과 컬럼

- `answers(application_id, form_question_id)`
- `form_questions(form_id, question_order)`
- `item_images(item_id, sort_order)`
- `order_items(order_id, project_item_id)`
- `order_complete_pages(config_key)`
- `introduce(config_key)`
- `mail_outbox(event_type, aggregate_id, aggregate_version)`
- `inventory_movements(order_id, project_item_id, movement_type)`
- `order_idempotency(idempotency_key)`

기존 `applications(form_id, studentId)` 제약은 실제 물리 컬럼명과 migration 결과를 확인해야 한다.

### 5. 인덱스가 필요한 쿼리 조건

- `orders(status, created_at, id)`
- `orders(created_at, id)`
- `order_view_tokens(order_id, revoked_at)`
- `order_items(order_id, project_item_id)`
- `project_items(project_id, created_at, id)`
- `item_images(item_id, sort_order)`
- `payout_items(payout_id, type)`
- `applications(form_id, student_id)`
- `answers(application_id, form_question_id)`
- `form_questions(form_id, question_order)`
- `form_notices(form_id)`
- `refresh_tokens(subject, role, revoked_at, expires_at)`

### 6. 동시성 테스트를 작성해야 하는 핵심 시나리오

1. 같은 일반 상품을 여러 주문에서 동시에 결제확정
2. 결제확정과 관리자 재고 수정 동시 실행
3. 결제확정과 프로젝트/상품 삭제 동시 실행
4. 동일 주문을 동시에 결제확정
5. 동일 주문을 결제확정/취소 동시에 실행
6. 동일 환불요청을 여러 번 환불완료
7. 동일 Refresh Token 동시 refresh
8. 동일 정산에 항목 추가/수정/삭제 동시 실행
9. 동일 지원서 답변 동시 수정
10. 활성 폼 두 개 동시 open
11. 주문 완료 페이지 최초 동시 upsert
12. 동일 `Idempotency-Key` 주문 생성 재시도
13. SMTP/S3 지연 상태의 커넥션 풀 고갈
14. lock wait timeout 및 deadlock retry

### 7. 리팩토링 우선순위

1. 주문 메일 Outbox 및 timeout
2. 환불 재고 보상 또는 재고 원장
3. `ProjectItem` 버전·락 통일
4. 프로젝트/상품 삭제 정책 변경
5. Refresh Token 단일 소비 보장
6. 정산 부모 락과 합계 일관성
7. S3 삭제 Outbox
8. 지원서·이미지·폼 DB unique constraint
9. Flyway 도입과 인덱스 배포
10. 페이징/N+1/OSIV 개선

## 발견되지 않았거나 현재 안전한 부분

- Controller에 적용된 `@Transactional`은 발견되지 않았다.
- private 메서드에 적용된 `@Transactional`은 발견되지 않았다.
- 서비스에서 checked exception을 외부로 던져 rollback 정책이 모호한 코드는 발견되지 않았다.
- `DomainException`은 `RuntimeException`이므로 기본 rollback 대상이다.
- Controller가 JPA Entity를 API 응답으로 직접 반환하는 코드는 발견되지 않았다.
- 주문 상태 전이의 주문 비관적 락은 트랜잭션 내부에서 사용되어 유효하다.
- 결제확정 시 상품을 `projectItemId` 순서로 잠가 동일 결제 경로끼리의 deadlock 가능성을 낮추고 있다.
- `Member.address`와 `Payout.items`의 cascade/orphanRemoval은 현재 aggregate 구조에는 부합하지만 동시 수정은 별도 버전 또는 부모 락으로 보호해야 한다.

## 테스트 결과

```text
./gradlew test
7 tests completed, 1 failed

실패:
CowMjuCraftApplicationTests.contextLoads
원인:
테스트용 DataSource URL/embedded database 미설정
```

```text
./gradlew test --tests 'com.example.cowmjucraft.domain.order.service.*'
BUILD SUCCESSFUL
```

실제 락과 격리 수준을 검증하려면 H2가 아니라 Testcontainers MySQL을 사용하는 통합 테스트가 필요하다.
