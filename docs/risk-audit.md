# 리스크 감사 보고서 (2026-07-09)

실코드 기준 조사. 🔴 즉시 대응 권장 / 🟡 계획적 개선 / 🟢 백로그.

---

## 1. 동시성 · 락 · JPA

### 🔴 1-1. 주문 생성 시 재고를 예약하지 않음 (oversell 허용 구조)
`OrderCreateService.createOrder`는 락 없이(`findById`) `stockQty >= quantity`만 검증하고 **차감하지 않음**. 실제 차감은 관리자가 `confirmPaid` 할 때. 따라서 재고 1개에 입금대기 주문이 동시에 N개 생성될 수 있고, 늦게 확정되는 주문은 `confirmPaid`에서 `INSUFFICIENT_STOCK`으로 실패 → **"입금했는데 주문 확정 불가"** CS가 구조적으로 발생 가능.

- 선택지 A: 주문 생성 시점에 `findByIdForUpdate`로 예약 차감 + 입금기한 만료 시 복원(1-4의 스케줄러 필요)
- 선택지 B: 현행 유지 + 주문/입금 안내에 "재고 소진 시 전액 환불" 명시 + 프론트에 실시간 재고 표시
- 소규모 운영이면 B로 시작해도 되지만, 어느 쪽인지 **의도적으로 결정**해둬야 함

### 🔴 1-2. 환불·취소 시 재고/fundedQty 복원이 없음
`updateStockQty`/`updateFundedQty` 호출이 `AdminOrderPaymentService`(차감)에만 존재. 환불·취소 서비스엔 복원 로직이 없어 **차감된 재고가 영구 누수**. 재입고 판매가 불가능해짐. 의도가 아니라면: 환불 확정 시 saleType별 복원 + `stockDeductedAt` 리셋 추가.

### 🟡 1-3. GROUPBUY 수량 상한 없음
`validateOrderableQuantity`가 GROUPBUY면 무조건 통과, `fundedQty`는 무한 증가(`targetQty` 미검증). 목표 초과 허용이 의도면 OK — 아니라면 상한 검증 추가.

### 🟢 1-4. 잘 되어 있는 부분 (유지)
`confirmPaid`: 주문·아이템 모두 `PESSIMISTIC_WRITE` 락 + `stockDeductedAt` 멱등 가드 + 아이템 id 오름차순 락 획득(데드락 예방). `orderNo`/`lookupId`는 DB unique 백업, `DataIntegrityViolationException` 핸들러도 존재. 이 패턴은 좋은 기준점.

---

## 2. 트랜잭션 경계

### 🔴 2-1. SMTP 발송이 트랜잭션 안 + 락 보유 중
`createOrder`와 `confirmPaid` 모두 **트랜잭션 내부에서 동기 이메일 발송**. 특히 `confirmPaid`는 주문+아이템 비관적 락을 쥔 채 SMTP를 기다림. 결과:

- SMTP 지연(수 초) 동안 해당 상품 관련 모든 결제확정이 블로킹 + DB 커넥션 점유
- SMTP 장애 시 `EMAIL_SEND_FAILED` throw → 롤백 → **메일 서버가 죽으면 주문 생성/결제확정 자체가 불가**

개선: 발송을 커밋 후로 분리 — `@TransactionalEventListener(phase = AFTER_COMMIT)` + `@Async`. 발송 실패는 로깅 후 재시도/수동 재발송(주문은 이미 확정).

### 🟡 2-2. open-in-view 미설정 (기본 true)
응답 직렬화가 끝날 때까지 DB 커넥션 점유. `spring.jpa.open-in-view: false` 명시 권장 (LAZY 초기화 오류가 나면 그게 곧 fetch 설계 버그 발견).

### 🟡 2-3. Hikari 풀 설정 없음 (기본 10)
2-1(메일 in-tx) + 2-2(OSIV) 조합이면 순간 트래픽에 커넥션 고갈 가능. 메일 분리가 우선이고, 풀 사이즈·타임아웃도 명시 설정 권장.

### 🟢 2-4. readOnly 누락 점검
`@Transactional` 96곳 중 readOnly 41곳. 조회 서비스 일부 누락 추정 — ArchUnit 도입 시 함께 강제.

---

## 3. 운영 리스크

### 🔴 3-1. 입금기한 자동 만료 처리 없음
`depositDeadline`(익일 23:59)이 지나도 `PENDING_DEPOSIT` 주문이 영구 잔존. `@Scheduled` 부재 — 만료 취소는 전부 admin 수작업. 재고 예약 방식(1-1 A안) 채택 시엔 이게 없으면 재고가 유령 주문에 잠김. `@EnableScheduling` + 만료 주문 자동 취소(+메일) 스케줄러 도입.

### 🔴 3-2. `ddl-auto: update` (prod)
Hibernate가 prod 스키마를 직접 변경. 컬럼 rename이 add로 처리돼 데이터 유실·드리프트 위험, 롤백 불가. 이번 OAuth 제거에서 `members` 테이블이 남는 것도 이 방식의 한계. **Flyway 도입 + `ddl-auto: validate` 전환** 권장 (기존 스키마를 V1 baseline으로).

### 🟡 3-3. Swagger가 prod에 전체 공개
`/swagger-ui/**`, `/v3/api-docs/**` permitAll + prod 비활성 설정 없음 → 전체 API 명세·예시가 외부 노출. prod에서 `springdoc.swagger-ui.enabled: false` 또는 admin 인증 뒤로.

### 🟡 3-4. admin 로그인 무제한 시도 가능
`/api/admin/login`에 레이트리밋/계정 잠금 없음 → 브루트포스 노출. 최소한 실패 횟수 기반 지연이나 IP 제한.

### 🟢 3-5. admin 주문 목록 무페이징
`findAllByOrderByCreatedAtDesc()`가 전체 주문 로드 (buyer는 IN절 배치 조회라 N+1은 아님). 주문 수천 건부터 느려짐 — `Pageable` 도입.

### 🟢 3-6. `LocalDateTime.now()` 직접 호출 산재
Clock 주입이 없어 시간 의존 로직(입금기한 등) 테스트 불가. TZ는 Asia/Seoul로 고정돼 있어 당장 버그는 아님. 신규 코드부터 `Clock` 주입 패턴 권장.

---

## 권장 처리 순서

| 순위 | 항목 | 크기 | 이유 |
|---|---|---|---|
| 1 | 2-1 메일 발송 커밋 후 분리 | S | 락 보유 중 외부 I/O — 장애 전파 1순위 |
| 2 | 1-2 환불 시 재고 복원 (의도 확인 후) | S | 데이터 정합성 — 재고 누수 |
| 3 | 3-1 입금기한 만료 스케줄러 | M | 운영 수작업 제거, 1-1 결정과 연계 |
| 4 | 1-1 재고 예약 정책 결정 | M | 비즈니스 결정 필요 |
| 5 | 3-2 Flyway 도입 | M | 다음 스키마 변경 전에 |
| 6 | 3-3 Swagger 차단 + 3-4 로그인 제한 | S | 보안 위생 |
| 7 | 2-2/2-3, 3-5, 3-6, 2-4 | S~M | 백로그 |

각 항목은 `/feature`(또는 `/plan`) 워크플로우로 하나씩 PR 처리 권장.
