# 추가 리뷰 — 잔여 과제 및 신규 발견 사항

> 작성: 2026-07-27 · 브랜치: `fix/mail-outbox` · 기준 HEAD: `8c92d34`
> 관계: [TRANSACTION_CONCURRENCY_REVIEW.md](TRANSACTION_CONCURRENCY_REVIEW.md)(2026-07-06 기준)의 후속 문서. 원본은 수정하지 않는다.
> 완료 처리: 각 항목이 PR로 병합되면 해당 항목에 `✅ (PR #N)`을 적는다. 전체 완료 시 상단에 완료 배너를 달고 삭제한다.
> 분석 방식: 정적 코드 분석 + `./gradlew test` 재실행. 코드 변경 없음.

---

## 0. 요약

- 기존 리뷰 14개 항목 중 **2개 완료, 2개 부분 완료, 10개 미착수**.
- 신규로 **32개 항목**을 추가 발견했다(A 9 · B 8 · C 4 · D 5 · E 4 · F 2). 이 중 위험도 높음이 6개다.
- 테스트는 **20개 전부 통과**한다(2026-07-06 시점의 `contextLoads` 실패는 해결됨). 다만 **라인 커버리지 15.4%, 브랜치 커버리지 5.8%**로 order 도메인 외에는 사실상 검증이 없다.
- 가장 시급한 신규 항목: **주문 생성 시 재고를 선점하지 않음(초과 주문 가능)**, **도메인 예외 메시지가 내부 식별자 그대로 클라이언트에 노출**, **recruit/payout 도메인 입력 검증 전무**, **인증 엔드포인트 brute-force 방어 없음**.

---

## 1. 기존 리뷰 14개 항목 현재 상태

| # | 항목 | 상태 | 근거 |
|---|---|---|---|
| 1 | DB 트랜잭션 안에서 메일 발송 | ✅ 완료 | `MailOutbox` 도입(PR #125). 4개 서비스 모두 `mailOutboxService.enqueue*`로 전환. `V3__create_mail_outboxes.sql`에 unique/index 존재. SMTP timeout도 `application.yml`에 명시 |
| 2 | 환불 시 재고 미복구 | ❌ 미착수 | [AdminOrderRefundService.java:26](src/main/java/com/example/cowmjucraft/domain/order/service/AdminOrderRefundService.java:26)은 여전히 상태만 `REFUNDED`로 변경한다. `stockRestoredAt`·재고 원장 없음 |
| 3 | 상품 수정과 재고 차감의 Lost Update | ❌ 미착수 | `@Version`은 `Introduce`에만 존재. [AdminItemService.java:75](src/main/java/com/example/cowmjucraft/domain/item/service/AdminItemService.java:75) `update`는 여전히 `findById` |
| 4 | 프로젝트 삭제가 주문 이력 파괴 | ❌ 미착수 | [AdminProjectService.java:116](src/main/java/com/example/cowmjucraft/domain/project/service/AdminProjectService.java:116) `orderItemRepository.deleteByProjectItemIdIn(itemIds)` 그대로 |
| 5 | Refresh Token 동시 재사용 | ❌ 미착수 | [RefreshTokenService.java:62](src/main/java/com/example/cowmjucraft/domain/accounts/auth/service/RefreshTokenService.java:62) `findByTokenHash` — 락/`@Version` 없음 |
| 6 | S3 삭제와 DB 변경 비원자성 | ❌ 미착수 | `s3PresignFacade.deleteByKeys`가 `@Transactional` 안에서 5곳 호출(item 2곳, project 1곳, application 2곳) |
| 7 | 정산 합계 동시 갱신 유실 | ❌ 미착수 | [PayoutItemAdminService.java:25](src/main/java/com/example/cowmjucraft/domain/payout/service/admin/PayoutItemAdminService.java:25) `findById` — 부모 락/버전 없음 |
| 8 | 지원서 답변 중복 및 Lost Update | ❌ 미착수 | `V1__baseline.sql`의 `answers` 테이블에 `(application_id, form_question_id)` unique 없음 |
| 9 | 단일 설정·활성 폼 유일성 미보장 | ❌ 미착수 | `findFirstByOpenTrue`, `findFirstByOrderByIdAsc` 패턴 유지. `order_complete_pages`에 unique 없음 |
| 10 | 주문 API 멱등성 부족 | ❌ 미착수 | `Idempotency-Key` 없음. `order_items(order_id, project_item_id)` unique 없음 |
| 11 | N+1 및 무제한 조회 | ❌ 미착수 | 전체 코드에 `Pageable`/`Page<` 사용처 0건. 요청 컬렉션 `@Size` 상한도 없음 |
| 12 | 벌크 쿼리 persistence context 초기화 과도 | ❌ 미착수 | `clearAutomatically` 3곳 유지 |
| 13 | 트랜잭션 self-invocation | ❌ 미착수 | [AdminInitializer.java:36](src/main/java/com/example/cowmjucraft/global/seed/AdminInitializer.java:36) `onApplicationReady()` → `seedAdminIfNecessary()` 자기 호출 그대로 |
| 14 | 운영 timeout·스키마 관리 | 🔶 부분 완료 | **완료**: Flyway 도입, 운영 `ddl-auto: validate`, SMTP connection/read/write timeout 명시.<br>**미완료**: HikariCP pool size·connection timeout, transaction timeout, lock timeout, `spring.jpa.open-in-view=false` 모두 미설정 |
| — | MySQL 동시성 통합 테스트 | 🔶 부분 완료 | Testcontainers MySQL은 도입됐으나(`MySqlMigrationVerificationTest`) **마이그레이션 검증 전용**이다. 락·deadlock·동시성 시나리오 테스트는 0건 |

---

## 2. 신규 발견 사항

### A. 보안 · 인증

#### A-1. 도메인 예외 메시지가 내부 식별자 그대로 응답에 노출된다

- 위치: [GlobalExceptionHandler.java:102](src/main/java/com/example/cowmjucraft/global/exception/GlobalExceptionHandler.java:102), `DomainException(ErrorCode, String)` 사용처 전반
- 위험도: **높음** · 유형: Security / API 계약
- 문제: `handleDomainException`이 `exception.getMessage()`를 그대로 응답 본문에 넣는다. 그런데 서비스는 디버그 컨텍스트를 message 자리에 넘긴다.
  ```java
  throw new OrderException(OrderErrorType.ORDER_NOT_FOUND, "orderId=" + orderId);
  throw new OrderException(OrderErrorType.INSUFFICIENT_STOCK, "projectItemId=" + projectItem.getId());
  ```
- 실제 결과: 사용자가 받는 응답 메시지가 `"재고가 부족합니다"`가 아니라 `"projectItemId=42"`다. 내부 PK가 유출되고, 동시에 사용자 대상 메시지도 망가진다. `handleIllegalArgument`도 동일하게 예외 메시지를 그대로 반환한다.
- 수정 방향: `DomainException`에 `detail` 필드를 분리해 `getMessage()`는 항상 `errorCode.getMessage()`를 반환하고, `detail`은 로그에만 남긴다. 기존 2-인자 생성자는 `detail` 의미로 재정의한다.

#### A-2. 인증·조회 엔드포인트에 brute-force 방어가 없다

- 위치: `/api/admin/login`, `/api/admin/refresh`, 주문 조회(`lookupId`+`password`), 지원서 조회(`studentId`+`password`)
- 위험도: **높음** · 유형: Security
- 문제: 로그인 실패 카운트, 계정 잠금, IP 단위 rate limit이 전부 없다. 비회원 주문 조회와 지원서 조회는 `permitAll` + 사용자가 정한 임의 비밀번호 조합이라 공격 표면이 더 넓다. 비밀번호 복잡도 검증도 없다(`@NotBlank`만 존재).
- 수정 방향: Bucket4j 또는 Redis 기반 IP/계정 단위 rate limit 필터를 추가하고, 주문·지원서 비밀번호에 최소 길이·복잡도 검증을 넣는다. 실패 로그에 상관관계 ID를 남긴다.

#### A-3. Refresh Token 재사용 탐지가 없다

- 위치: [RefreshTokenService.java:66](src/main/java/com/example/cowmjucraft/domain/accounts/auth/service/RefreshTokenService.java:66)
- 위험도: **중간** · 유형: Security
- 문제: 이미 `revoked`된 토큰으로 refresh를 시도하면 단순히 401을 반환하고 끝난다. 회전형 refresh token에서 폐기된 토큰이 다시 등장하는 것은 **토큰 탈취 신호**이므로, 해당 subject의 활성 토큰 체인 전체를 무효화해야 한다.
- 수정 방향: `revokedAt != null`인 토큰 사용 감지 시 `revokeAllActiveBySubjectAndRole(subject, role)`을 호출하고 보안 로그를 남긴다. 리뷰 5번(비관적 락)과 같은 PR로 묶는다.

#### A-4. 로그아웃해도 액세스 토큰은 만료까지 유효하다

- 위치: [AdminAuthService.java:45](src/main/java/com/example/cowmjucraft/domain/accounts/admin/auth/service/AdminAuthService.java:45)
- 위험도: **중간** · 유형: Security
- 문제: `logout`은 refresh token만 폐기한다. 액세스 토큰은 stateless JWT라 `JWT_ACCESS_EXPIRATION_SECONDS` 동안 계속 유효하다. 관리자 계정 탈취 시 즉시 차단할 수단이 없다.
- 수정 방향: 액세스 토큰 TTL을 짧게(5~15분) 유지하고, 즉시 차단이 필요하면 `jti` 기반 denylist(짧은 TTL 캐시) 또는 관리자 `tokenVersion` 클레임 비교를 도입한다.

#### A-5. Security 설정이 fail-open이다

- 위치: [SecurityConfig.java:39](src/main/java/com/example/cowmjucraft/global/config/SecurityConfig.java:39)
- 위험도: **중간** · 유형: Security
- 문제: `.requestMatchers("/api/**").permitAll()` + `.anyRequest().permitAll()` 조합이라 **매칭되지 않은 모든 경로가 공개**된다. `/actuator/**`도 여기에 포함된다(현재는 `include: health`라 실제 노출은 health뿐이지만, 노출 목록을 늘리는 순간 인증 없이 열린다). 새 엔드포인트를 추가할 때 기본값이 "공개"라는 점이 구조적 위험이다.
- 수정 방향: `.anyRequest().denyAll()`로 바꾸고 공개 경로를 화이트리스트로 명시한다. `/actuator/**`는 별도 규칙으로 분리한다.

#### A-6. CORS 허용 오리진이 코드에 하드코딩되어 있다

- 위치: [CorsConfig.java:18](src/main/java/com/example/cowmjucraft/global/config/CorsConfig.java:18)
- 위험도: **낮음** · 유형: Security / 운영
- 문제: 운영 도메인과 `http://localhost:5173`, `5174`가 같은 목록에 있고 `allowCredentials(true)`다. 운영 환경에서도 localhost 오리진이 허용된다.
- 수정 방향: `app.cors.allowed-origins` 프로퍼티로 빼고 프로필별로 분리한다.

#### A-7. JWT 필터가 모든 예외를 무음 처리한다

- 위치: [JwtAuthenticationFilter.java:58](src/main/java/com/example/cowmjucraft/global/config/jwt/JwtAuthenticationFilter.java:58)
- 위험도: **낮음** · 유형: Security / 관측성
- 문제: `catch (Exception ignored) {}`로 서명 위조·만료·파싱 실패를 구분 없이 삼킨다. 토큰 위조 시도가 로그에 전혀 남지 않는다.
- 수정 방향: 예외 종류별로 `log.debug`(만료)/`log.warn`(서명 불일치)을 남긴다. 토큰 원문은 로그에 남기지 않는다.

#### A-8. 주문 조회 토큰이 URL 쿼리 파라미터로 전달된다

- 위치: [OrderViewTokenService.java:68](src/main/java/com/example/cowmjucraft/domain/order/service/OrderViewTokenService.java:68) `base + path + "?token=" + token`
- 위험도: **낮음** · 유형: Security
- 문제: 쿼리 스트링은 액세스 로그, 프록시 로그, Referer 헤더에 남는다. 메일 링크라 사용자가 공유할 가능성도 있다.
- 수정 방향: TTL을 짧게 유지하고(현재 프로퍼티로 제어 가능), 프런트에서 토큰을 즉시 소비해 URL에서 제거하는 방식으로 완화한다. 서버 로그에서 `token` 쿼리 파라미터를 마스킹한다.

#### A-9. 로그에 수신자 이메일이 평문으로 남는다

- 위치: [EmailService.java:47](src/main/java/com/example/cowmjucraft/domain/order/service/EmailService.java:47), `:140`, `:155`
- 위험도: **낮음** · 유형: Privacy
- 수정 방향: `to`를 `a***@example.com` 형태로 마스킹하거나 `orderId`만 남긴다.

---

### B. 데이터 정합성 · 비즈니스 로직

#### B-1. 주문 생성 시 재고를 선점하지 않아 초과 주문이 가능하다

- 위치: [OrderCreateService.java:87](src/main/java/com/example/cowmjucraft/domain/order/service/OrderCreateService.java:87) `validateOrderableQuantity`
- 위험도: **높음** · 유형: Concurrency / 비즈니스 로직
- 문제: 주문 생성은 재고를 **검증만** 하고 차감은 관리자 `confirmPaid` 시점에 한다. 그 사이 재고를 잡아두는 장치가 없다.
- 실제 시나리오: 재고 10개인 상품에 `PENDING_DEPOSIT` 주문 100건이 정상 생성된다. 100명이 입금하지만 관리자가 결제확정할 수 있는 건 10건이고, 나머지 90건은 `INSUFFICIENT_STOCK`으로 실패한다. **입금은 이미 받은 상태**라 전부 수동 환불해야 한다.
- 왜 문제인지: 무통장 입금 모델에서 "주문 접수"와 "재고 확보"가 분리되면 손해는 전부 운영자가 떠안는다. 동시성 이슈이기도 하지만(검증-생성 사이 race), race가 없어도 순차 요청만으로 재현된다.
- 수정 방향(택1):
  - **재고 예약(reserved_qty) 도입** — 주문 생성 시 `findByIdForUpdate` + `reservedQty += qty`, 결제확정 시 `reserved → 차감`, 입금 기한 초과/취소 시 예약 해제. 배치로 만료 예약을 회수한다.
  - **최소 대응** — 주문 생성 시에도 `findByIdForUpdate`로 잠그고 `stockQty - reservedQty` 기준으로 검증한다.
- 추가 제약: `CHECK (stock_qty >= 0)`, `CHECK (reserved_qty >= 0)`
- 테스트: 재고 1개 상품에 동시 주문 2건 → 정확히 1건만 성공하는지 검증

#### B-2. 상품 단건 삭제가 주문 이력과 충돌하고 파일을 남긴다

- 위치: [AdminItemService.java:144](src/main/java/com/example/cowmjucraft/domain/item/service/AdminItemService.java:144)
- 위험도: **높음** · 유형: 데이터 정합성
- 문제: `projectItemRepository.delete(item)`만 호출한다.
  - `order_items.project_item_id` FK가 RESTRICT(V1 baseline에 `ON DELETE` 절 없음)라, 주문 이력이 있는 상품은 `DataIntegrityViolationException` → 409로 실패한다. 관리자는 원인을 알 수 없다.
  - `item_images` FK는 `ON DELETE CASCADE`라 DB가 행을 지운다. 하지만 **S3 객체와 썸네일/저널 파일은 그대로 남는다**(프로젝트 삭제 경로에는 있는 S3 정리가 여기엔 없다).
- 수정 방향: 삭제 전 `orderItemRepository.existsByProjectItemId`로 명시적 검증 후 전용 에러 타입(`ITEM_HAS_ORDER_HISTORY`)을 던지고, 삭제 가능한 경우 S3 키를 outbox에 적재한다. 리뷰 4번(프로젝트 soft delete)과 같은 정책으로 통일한다.

#### B-3. MailOutbox의 `aggregate_version`이 항상 1로 고정되어 있다

- 위치: [MailOutboxService.java:17](src/main/java/com/example/cowmjucraft/domain/order/service/MailOutboxService.java:17) `INITIAL_AGGREGATE_VERSION = 1L`
- 위험도: **중간** · 유형: 데이터 정합성 / 확장성
- 문제: unique key가 `(event_type, aggregate_id, aggregate_version)`인데 버전이 상수 1이다. 즉 **주문 1건당 이벤트 타입별로 메일 1통만 적재 가능**하다. 현재는 `OrderStatusTransitionPolicy`가 각 전이를 1회로 막고 있어 우연히 동작하지만:
  - 메일 재발송 기능을 추가할 수 없다.
  - 상태 전이가 반복 가능해지는 순간(예: `REFUND_REQUESTED` → `PAID` 복귀) `DataIntegrityViolationException`이 발생해 **상태 전이 트랜잭션 자체가 롤백된다**. 메일 문제가 주문 처리 실패로 번진다.
- 수정 방향: `aggregate_version`을 주문의 상태 전이 시퀀스(또는 `Order`에 `@Version` 도입 후 그 값)로 채운다. 재발송은 별도 `resend_seq`로 구분한다.

#### B-4. 정산 항목 이름이 null이면 500이 난다

- 위치: [PayoutItemAdminService.java:30](src/main/java/com/example/cowmjucraft/domain/payout/service/admin/PayoutItemAdminService.java:30) `request.getName().trim()`, 동 `:60`
- 위험도: **중간** · 유형: 입력 검증
- 문제: `PayoutItemCreateAdminRequest`에 검증 어노테이션이 하나도 없고 컨트롤러에도 `@Valid`가 없다(C-1 참조). `name`이 없는 요청은 NPE → `handleException` → 500이다. `amount`도 음수를 그대로 받아 합계를 오염시킨다.
- 수정 방향: DTO를 record + `@NotNull`/`@NotBlank`/`@PositiveOrZero`로 재작성하고 컨트롤러에 `@Valid`를 붙인다.

#### B-5. 정산 항목 수정 시 잘못된 에러 타입을 던진다

- 위치: [PayoutItemAdminService.java:52](src/main/java/com/example/cowmjucraft/domain/payout/service/admin/PayoutItemAdminService.java:52)
- 위험도: **낮음** · 유형: API 계약
- 문제: `payoutItemRepository.findById`가 비었을 때 `PAYOUT_NOT_FOUND`를 던진다. 같은 클래스의 `deletePayoutItem`은 같은 상황에 `PAYOUT_ITEM_NOT_FOUND`를 던진다. 클라이언트가 정산이 없는지 항목이 없는지 구분할 수 없다.
- 수정 방향: `PAYOUT_ITEM_NOT_FOUND`로 통일한다.

#### B-6. 불필요한 `save()` 호출

- 위치: [PayoutItemAdminService.java:40](src/main/java/com/example/cowmjucraft/domain/payout/service/admin/PayoutItemAdminService.java:40) `payoutRepository.save(payout)`
- 위험도: **낮음** · 유형: JPA
- 문제: 영속 상태 엔티티라 dirty checking으로 충분하다. 리뷰 문서의 "불필요한 `save()` 정리" 항목과 동일한 유형이다.

#### B-7. 주문번호 생성이 exists 루프 방식이다

- 위치: [OrderCreateService.java:257](src/main/java/com/example/cowmjucraft/domain/order/service/OrderCreateService.java:257)
- 위험도: **낮음** · 유형: Concurrency / Performance
- 문제: 최대 20회 `existsByOrderNo` 쿼리를 돌린다. `uk_orders_order_no`가 이미 있으므로 exists 검사는 race를 막지 못하고(검사-삽입 사이 race 존재) 쿼리만 늘린다.
- 수정 방향: exists 검사를 제거하고 insert 후 `DataIntegrityViolationException`을 잡아 재시도하거나, 충돌 확률이 무시할 수준이 되도록 랜덤 비트를 늘린다.

#### B-8. 프로젝트 삭제 시 정산도 함께 물리 삭제된다

- 위치: [AdminProjectService.java:126](src/main/java/com/example/cowmjucraft/domain/project/service/AdminProjectService.java:126) `payoutRepository.findByProjectId(projectId).ifPresent(payoutRepository::delete)`
- 위험도: **중간** · 유형: 데이터 정합성
- 문제: 리뷰 4번은 주문 이력 파괴만 지적했는데, 같은 메서드가 **정산(회계) 데이터도 cascade로 삭제**한다. 주문 이력과 마찬가지로 감사 대상 데이터다.
- 수정 방향: 리뷰 4번의 soft delete/archive 정책에 정산도 포함한다.

---

### C. 입력 검증 · API 계약

#### C-1. recruit·payout 도메인은 입력 검증이 전혀 없다

- 위치: `FormAdminController`(@RequestBody 6개, @Valid 0개), `ApplicationController`(5/0), `ApplicationAdminController`(1/0), `PayoutAdminController`(4/0) 및 대응 DTO 전부
- 위험도: **높음** · 유형: 입력 검증 / API 계약
- 문제: 해당 DTO들은 검증 어노테이션이 하나도 없는 Lombok 클래스다.
  ```java
  @Getter @NoArgsConstructor
  public class ApplicationCreateRequest {
      private String studentId;   // null 가능
      private String password;    // null 가능, 길이 제한 없음
      private List<AnswerItemRequest> answers;  // 크기 제한 없음
  }
  ```
  다른 도메인(order, item, notice, project, sns, introduce, feedback, accounts)은 record + `@Valid`가 적용되어 있어 **같은 API 서버 안에서 검증 정책이 갈린다**. null 입력은 400이 아니라 NPE 500이 되고, 길이 초과는 DB `Data too long` 오류로 500이 된다.
- 수정 방향: AGENTS.md 규약대로 record + validation 어노테이션(별도 줄)으로 재작성하고 컨트롤러 전 메서드에 `@Valid`를 붙인다. **단일 PR로 도메인 전체를 한 번에** 처리하는 편이 부분 적용보다 안전하다.

#### C-2. 주문 취소 요청 본문에 `@Valid`가 누락되었다

- 위치: [AdminOrderController.java:74](src/main/java/com/example/cowmjucraft/domain/order/controller/admin/AdminOrderController.java:74) `@RequestBody(required = false) AdminOrderCancelRequestDto request`
- 위험도: **낮음** · 유형: 입력 검증
- 수정 방향: `@Valid`를 추가한다(선택 본문이라도 존재할 때는 검증되어야 한다).

#### C-3. 요청 컬렉션에 크기 상한이 없다

- 위치: `OrderCreateRequestDto.items`, `AdminNoticeCreateRequestDto.imageKeys`, `AdminProjectCreateRequestDto.imageKeys`, `AdminItemPresignPutBatchRequestDto.files`, `ApplicationCreateRequest.answers` 등
- 위험도: **중간** · 유형: 가용성
- 문제: 전체 코드에서 컬렉션에 `@Size(max=...)`를 건 곳이 없다. 요소 단위 `@Size(max=255)`만 있다. 항목 10만 개짜리 주문 요청 하나로 persistence context와 S3 presign 호출이 폭주한다.
- 수정 방향: 도메인별 현실적 상한(주문 항목 50, 이미지 20, presign 파일 10 등)을 `@Size(max=...)`로 명시한다.

#### C-4. 목록 API에 페이징이 전혀 없다

- 위치: 전 도메인 목록 API(`Pageable`/`Page<` 사용처 0건)
- 위험도: **중간** · 유형: Performance
- 문제: 리뷰 11번과 동일한 항목이지만, 확인 결과 **일부가 아니라 전부**다. 주문·지원서·공지·피드백·프로젝트·상품 목록이 모두 무제한 조회다.
- 수정 방향: 관리자 목록 API부터 `Pageable`을 도입한다. 응답 래퍼(`ApiResult`) 안에 페이지 메타를 담는 규약을 먼저 정한다.

---

### D. 코드 일관성 · 컨벤션

#### D-1. recruit·payout DTO가 프로젝트 컨벤션을 따르지 않는다

- 위치: `domain/recruit/dto/**`, `domain/payout/dto/**`
- 위험도: **낮음** · 유형: 유지보수성
- 문제: AGENTS.md는 "신규 Request/Response DTO는 record", "이름은 `XxxRequestDto`/`XxxResponseDto`"를 규정한다. 두 도메인은 Lombok 클래스 + `XxxAdminRequest`/`XxxAdminResponse` 네이밍을 쓴다. C-1 수정과 함께 정리하면 한 번에 해결된다.

#### D-2. `jakarta.transaction.Transactional` 혼용

- 위치: [FeedbackAdminService.java:7](src/main/java/com/example/cowmjucraft/domain/feedback/service/FeedbackAdminService.java:7)
- 위험도: **낮음** · 유형: Transaction
- 문제: 프로젝트 전체가 `org.springframework.transaction.annotation.Transactional`을 쓰는데 이 파일만 jakarta 버전이다. `readOnly`, `propagation` 등 Spring 전용 속성을 쓸 수 없고, 롤백 규칙 기본값도 다르다(현재는 `RuntimeException`이라 결과적으로 동일하게 동작).
- 수정 방향: Spring 어노테이션으로 교체한다.

#### D-3. presign 실패를 조용히 삼킨다

- 위치: `presignGetSafely` — [NoticeService.java:82](src/main/java/com/example/cowmjucraft/domain/notice/service/NoticeService.java:82), `AdminNoticeService:136`, `ProjectService:90`, `AdminProjectService:450`, `AdminItemService:353`, `:595`, `ItemService:154`, `IntroduceService:320`
- 위험도: **중간** · 유형: 관측성
- 문제: `catch (Exception e) { return Map.of(); }` — S3 장애 시 이미지 URL이 전부 `null`인 정상 200 응답이 나간다. 로그도 남지 않아 장애를 인지할 수 없다.
- 수정 방향: 최소한 `log.warn`으로 실패 키 개수와 원인을 남긴다. 목록 API는 부분 실패를 허용하되 지표(메트릭)로 노출한다.

#### D-4. 와일드카드 import

- 위치: `AdminOrderController`, `ClientOrderController`, `OrderDetailQueryService`, `ApplicationService`, `FormAdminController` 등 10곳 이상
- 위험도: **낮음** · 유형: 유지보수성
- 수정 방향: 리팩토링 시 함께 정리한다. 별도 PR을 만들 만한 항목은 아니다.

#### D-5. jjwt 0.11.5의 deprecated API를 사용한다

- 위치: [JwtTokenProvider.java:54](src/main/java/com/example/cowmjucraft/global/config/jwt/JwtTokenProvider.java:54) `setSubject`, `setIssuedAt`, `signWith(key, SignatureAlgorithm.HS256)`, `Jwts.parserBuilder()`
- 위험도: **낮음** · 유형: 유지보수성
- 문제: 0.12.x에서 전부 대체되었다. Spring Boot 4를 쓰면서 JWT 라이브러리만 구버전에 묶여 있다.
- 수정 방향: jjwt 0.12.x로 올리고 `Jwts.builder().subject(...)`, `Jwts.parser().verifyWith(...)` API로 전환한다. **AGENTS.md 절대 규칙 5번(보안 변경 사람 리뷰 필수)** 대상이다.

---

### E. 운영 · 관측성

#### E-1. 커넥션 풀·트랜잭션·락 timeout이 여전히 미설정이다

- 위치: `application.yml`, `application-prod.yml`
- 위험도: **높음** · 유형: 가용성
- 문제: 리뷰 14번에서 SMTP timeout과 Flyway는 해결됐지만 다음은 그대로다.
  - `spring.datasource.hikari.maximum-pool-size` / `connection-timeout` / `max-lifetime` 미설정 → 기본값(pool 10, timeout 30s)
  - `@Transactional(timeout = ...)` 또는 `spring.transaction.default-timeout` 미설정 → 무한 대기
  - MySQL `innodb_lock_wait_timeout` 미조정 → 기본 50초 동안 커넥션 점유
  - `spring.jpa.open-in-view` 미설정 → **기본값 true**로 요청 전체 구간에서 커넥션을 붙잡는다
- 수정 방향: `open-in-view: false`를 먼저 적용하고(응답 DTO 변환이 서비스 레이어에서 끝나므로 안전), pool/timeout 값을 프로필별로 명시한다.

#### E-2. 운영 지표를 볼 수 없다

- 위치: `application.yml` `management.endpoints.web.exposure.include: health`
- 위험도: **중간** · 유형: 관측성
- 문제: health만 노출되어 있다. 커넥션 풀 사용량, 락 대기, HTTP 지연, outbox 적체 같은 지표를 관측할 수 없어 리뷰가 지적한 문제들이 실제로 발생해도 사후 확인이 불가능하다.
- 수정 방향: `metrics`, `prometheus`를 인증 뒤에 노출하고(A-5와 함께), Hikari·Hibernate 통계 지표를 켠다.

#### E-3. Outbox 실패 건에 대한 알림 경로가 없다

- 위치: [MailOutboxWorker.java:57](src/main/java/com/example/cowmjucraft/domain/order/service/MailOutboxWorker.java:57)
- 위험도: **중간** · 유형: 운영
- 문제: `maxAttempts`(기본 5) 초과 시 `FAILED`로 남지만, 이를 감지·재처리하는 수단이 없다. 주문 확인 메일이 조용히 사라진다.
- 수정 방향: `status = FAILED` 건수를 지표로 노출하고, 관리자 화면에 재발송 기능을 추가한다(B-3의 `aggregate_version` 수정이 선행되어야 한다).

#### E-4. 문서에 남은 사실 오류

- 위치: [AGENTS.md](AGENTS.md) 인증 항목 — "JWT (jjwt 0.11.5) + Spring Security — 관리자 로그인만 존재, 소셜(OAuth) 로그인 없음"은 정확하다. 반면 [TRANSACTION_CONCURRENCY_REVIEW.md](TRANSACTION_CONCURRENCY_REVIEW.md)의 14번 항목은 `KakaoOAuthClient`, `NaverOAuthClient`, `UserOAuthService`를 지적하는데 **이 클래스들은 커밋 `9457c61`에서 이미 제거되었다**.
- 수정 방향: 원본 리뷰 문서 상단에 "소셜 로그인 관련 지적은 무효(2026-07 제거됨)" 주석을 단다.

---

### F. 테스트

#### F-1. 커버리지가 order 도메인에 편중되어 있다

- 현재(2026-07-27 `./gradlew test` 기준):

  | 지표 | 커버 | 미커버 | 비율 |
  |---|---|---|---|
  | LINE | 600 | 3,290 | **15.4%** |
  | BRANCH | 68 | 1,113 | **5.8%** |
  | METHOD | 124 | 738 | 14.4% |
  | CLASS | 74 | 196 | 27.4% |

- 문제: 테스트 20개 중 11개가 order 도메인이다. recruit, payout, item, project, introduce, notice, feedback, sns 도메인과 `GlobalExceptionHandler`, `SecurityConfig`, `JwtTokenProvider`에는 테스트가 없다. CI의 diff-cover 70% 게이트는 **변경분만** 보므로 기존 코드 리팩토링(B-1, C-1 등) 시 회귀를 잡아줄 안전망이 없다.
- 수정 방향: 리팩토링 대상 도메인(recruit, payout)의 서비스 단위 테스트를 **리팩토링 전에** 먼저 작성한다(characterization test).

#### F-2. Repository·Controller 슬라이스 테스트가 0건이다

- 문제: AGENTS.md는 `@DataJpaTest`(Repository)와 `@WebMvcTest`(Controller) 전략을 규정하는데 실제 사용 사례가 없다. 유일한 통합 테스트인 `MySqlMigrationVerificationTest`는 마이그레이션 검증 전용이다.
- 수정 방향: Testcontainers MySQL 인프라가 이미 있으므로, 리뷰 6절의 동시성 시나리오(재고 동시 결제확정, refresh token 동시 사용, 정산 동시 수정)를 이 기반 위에 얹는다. 신규 검증 어노테이션(C-1)은 `@WebMvcTest`로 400 응답을 확인한다.

---

## 3. 통합 우선순위

기존 리뷰 항목과 신규 항목을 합쳐 재정렬했다. 괄호 안은 출처.

### 1순위 — 돈·데이터가 실제로 어긋나는 문제

1. **주문 생성 시 재고 선점** (B-1) — 초과 주문 → 수동 환불 사태
2. **환불 시 재고 복구** (리뷰 2) — 재고가 영구 소실
3. **`ProjectItem` 버전·락 통일** (리뷰 3) — Lost Update
4. **프로젝트/상품 삭제 정책** (리뷰 4, B-2, B-8) — 주문·정산 이력 파괴, S3 고아 파일

### 2순위 — 보안

5. **Refresh Token 단일 소비 + 재사용 탐지** (리뷰 5, A-3)
6. **예외 메시지 노출 차단** (A-1) — 단일 파일 수정으로 끝나는 저비용 고효과 항목
7. **brute-force 방어** (A-2)
8. **Security 설정 fail-closed 전환** (A-5), CORS 프로퍼티화 (A-6)

### 3순위 — 안정성·정합성

9. **`open-in-view: false` + pool/timeout 명시** (리뷰 14 잔여, E-1) — 설정만으로 끝나는 항목
10. **recruit·payout 입력 검증 + DTO 컨벤션 정리** (C-1, D-1, B-4, B-5)
11. **정산 부모 락과 합계 일관성** (리뷰 7)
12. **S3 삭제 Outbox** (리뷰 6)
13. **MailOutbox `aggregate_version` 수정** (B-3)

### 4순위 — 스키마·성능

14. **DB unique constraint 추가** (리뷰 8, 9, 10) — `answers`, `order_items`, `order_complete_pages`, `introduce`
15. **인덱스 배포** (리뷰 11) — `orders(status, created_at, id)` 등
16. **페이징 도입** (리뷰 11, C-4), 컬렉션 상한 (C-3)
17. **N+1 개선** (리뷰 11), `clearAutomatically` 정리 (리뷰 12)

### 5순위 — 정리·관측

18. **트랜잭션 self-invocation** (리뷰 13) — 영향은 작지만 수정 비용도 작다
19. **동시성 통합 테스트** (리뷰 6절, F-2)
20. **지표 노출·Outbox 실패 알림** (E-2, E-3), presign 실패 로깅 (D-3)
21. **jjwt 0.12 마이그레이션** (D-5), jakarta.transaction 교체 (D-2), 와일드카드 import (D-4), 문서 정정 (E-4)

---

## 4. 테스트 결과 (2026-07-27 재실행)

```text
./gradlew test
BUILD SUCCESSFUL in 32s
20 tests, 0 failures
```

| 테스트 클래스 | 개수 |
|---|---|
| `MailOutboxServiceTest` | 3 |
| `MySqlMigrationVerificationTest` | 3 |
| `AdminOrderPaymentServiceTest` | 2 |
| `AdminOrderQueryServiceTest` | 2 |
| `MailOutboxWorkerTest` | 2 |
| `OrderCreateServiceTest` | 2 |
| `LocalDateTimeSerializationTest` | 2 |
| `AdminAccountServiceTest` | 1 |
| `AdminOrderRefundServiceTest` | 1 |
| `MailOutboxDeliveryServiceTest` | 1 |
| `CowMjuCraftApplicationTests` | 1 |

기존 리뷰가 보고한 `CowMjuCraftApplicationTests.contextLoads` 실패는 `src/test/resources/application.yml`에 H2 DataSource가 추가되면서 해결되었다.
