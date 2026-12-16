# 정산 정책

> 관련 테이블: t_payment, t_order, t_expense · 관련 화면: 정산 (`/settlement` — 정산 탭 / 수금 탭) · 최종 갱신: 2026-12-06

## 개요
정산은 **일자별 결제 정리**(매출·순매출·현금·카드·미수)와 **미수 수금/결제 취소**를 담당한다.
결제(t_payment)는 주문(t_order) 1건에 대해 전액을 한 번에 처리하며(단건/일괄/분할), 카드 결제에만 부가세를 별도 컬럼으로 부과한다.
기간 통계·트렌드는 주문내역관리 페이지([sales.md](./sales.md)) 책임이다.

## 상태 / 생명주기
결제 관점의 주문 상태 (`order_status`):

| 상태 | 결제 의미 | 진입 |
| --- | --- | --- |
| READY / COOKED | 미수 (t_payment 없음) | 주문 생성 / 조리 완료 / 결제 취소 시 COOKED 복귀 |
| PAID | 결제 완료 (t_payment ≥ 1 row) | 단건·일괄·분할 결제 |

- READY → PAID, COOKED → PAID 모두 허용 (조리 전 선결제 가능).
- PAID → (일반 상태변경) 불가. 결제 취소로만 COOKED 복귀.

## 규칙 — 결제

### STL-001 결제는 주문 금액 전액을 한 번에 처리한다 (부분 결제 없음)
- 규칙: 단건/일괄 결제 금액은 클라이언트 값이 아닌 서버가 `t_order.amount` 로 채운다. 일부만 결제하고 잔액을 미수로 남기는 기능은 없다.
- 이유: 클라이언트 금액 신뢰 방지 + 주문 단위 PAID/미수 이분법 유지.
- 구현: BE `PaymentService.create` (`saveOnePayment(order.getAmount())`), `PaymentCreateReq` (금액 필드 없음)

### STL-002 이미 PAID 인 주문은 다시 결제할 수 없다
- 규칙: PAID 주문에 결제 요청 시 거부(IllegalStateException). 수금 탭 일괄 결제는 선택 중 **미수 row만** 대상으로 전송한다.
- 이유: 이중 결제 방지.
- 구현: BE `PaymentService.ensurePayable` / FE `SettlementPage.vue` `onPayAll` (payments.length === 0 필터)

### STL-003 일괄 결제는 전부 성공 또는 전부 실패
- 규칙: 여러 주문 일괄 결제(현금/카드 한 수단)는 한 트랜잭션 — 한 건이라도 실패하면 전체 롤백.
- 이유: 일부만 결제된 애매한 상태 방지.
- 구현: BE `PaymentService.createBatch` (@Transactional)

### STL-004 분할 결제 합계는 주문 금액과 정확히 일치해야 한다
- 규칙: 단일 주문을 여러 결제수단으로 나눌 때 각 행 금액 > 0, Σ행 금액(공급가) == `t_order.amount`. 불일치 시 400. 분할 금액 입력은 **공급가 기준**(부가세 미포함).
- 이유: 주문 금액과 결제 공급가 합의 정합성 유지(부가세는 별도 컬럼이라 검증식에 영향 없음).
- 구현: BE `PaymentService.createSplit`, `PaymentSplitItem(@Positive)` / FE `SplitPaymentDialog.vue` `cIsValid`

### STL-005 분할 행의 결제수단이 모두 같으면 단일 결제 1건으로 저장
- 규칙: 분할 요청의 payType 이 전부 동일하면 t_payment 1 row(주문 전액)로 저장한다.
- 이유: 의미상 분할이 아니므로 불필요한 row 분리 방지 (추정).
- 구현: BE `PaymentService.createSplit` (`sameType`)

### STL-006 분할 결제는 단일 미수 주문 선택 시에만 가능
- 규칙: 수금 탭에서 미수 row 1건만 선택했을 때 [분할 결제] 활성.
- 이유: 분할은 주문 단위 합계 검증이 필요.
- 구현: FE `CollectionTab.vue` `cCanSplit`

### STL-007 결제수단은 현금(CASH) / 카드(CARD) 두 가지
- 규칙: `pay_type` enum = CASH, CARD. 기본값 CASH.
- 이유: 운영상 사용 수단 (추정).
- 구현: DDL `pay_type` / BE `PayType`

### STL-008 수금 일시(payAt)는 지정 가능, 미지정 시 서버 현재 시각
- 규칙: 수금을 나중에 몰아 입력하는 경우 과거 일시를 지정할 수 있다. 분할 결제의 모든 행은 같은 payAt. 수금 탭 기본값은 현재 시각.
- 이유: 실제 수금 시점과 입력 시점이 다를 수 있음.
- 구현: BE `PaymentService.saveOnePayment` / FE `SettlementPage.vue` `collectAt`

## 규칙 — 부가세(VAT)

### STL-009 카드 결제에만 공급가의 10% 부가세를 부과
- 규칙: `vat = round(amount × 0.1)` (CARD), CASH 는 0. 결제 row 단위로 계산·반올림 (분할 시 카드 행마다 개별 계산).
- 이유: 카드 결제 시 부가세 부과 운영 정책.
- 구현: BE `PaymentService.calcVat` (`VAT_RATE = 0.1f`, `Math.round`)

### STL-010 부가세는 공급가와 분리 보관하고, 실수령액 = amount + vat
- 규칙: `t_payment.amount` = 공급가(주문 금액 기준), `t_payment.vat` = 부가세. 화면의 결제금액·현금/카드 KPI 는 부가세를 따로 표기하지 않고 `amount + vat`(실수령액)으로 합산 표시.
- 이유: 분할 합계 검증(STL-004) 유지 + 회계상 공급가/부가세 추적.
- 구현: DDL `t_payment.vat` / BE `Payment`, `PayMethodSummary` / FE `SalesSummaryCards.vue`, `TransactionTable.vue`

### STL-011 주문 금액 기준 합계는 공급가로 유지
- 규칙: 주문금액(orderAmount), 미수 금액, 수금 탭 선택 합계는 부가세 없이 공급가로 표시·집계한다.
- 이유: 미수는 결제수단이 정해지지 않아 부가세를 알 수 없음.
- 구현: BE `SalesService.summary` (unpaidAmount = Σorder.amount) / FE `CollectionTab.vue`

## 규칙 — 결제 취소

### STL-012 결제 취소는 주문 단위로 모든 결제 row를 삭제하고 COOKED로 되돌린다
- 규칙: 주문의 t_payment 전부 삭제 + 상태 PAID → COOKED (결제 전 READY 였어도 COOKED). 결제 없는 주문 취소 요청은 404. 개별 분할 row 부분 취소는 불가.
- 이유: 분할 결제의 부분 취소로 금액 불일치가 생기는 것 방지. 결제 취소는 주문을 유지(삭제와 구분).
- 구현: BE `PaymentService.removeByOrderSeqs`, `OrderService.revertToCookedFromPaid`

### STL-013 결제 취소는 수금 탭에서 확인 후 PAID row만 대상
- 규칙: 선택 중 결제완료 row만 일괄 취소, confirm 필수.
- 이유: 후일 환불/취소 발생 대응 + 오조작 방지.
- 구현: FE `SettlementPage.vue` `onCancelAll`

## 규칙 — 정산 집계 (정산 탭)

### STL-014 정산은 단일 날짜 기준이며 주문일(orderAt)에 귀속한다
- 규칙: 정산 탭 매출·현금·카드·미수는 선택 날짜 [00:00, 익일 00:00) 에 **주문된** 주문 기준. 다음날 수금된 결제도 주문일자에 귀속(payAt 기준 아님).
- 이유: 매출 = 현금 + 카드 + 미수 정합 유지.
- 구현: BE `SalesService.summary` (`baseDateRange` orderAt) / FE `SettlementDateNav.vue` (이전/다음/오늘)

### STL-015 매출 = 그날 주문 금액 합 + 그날 주문의 부가세 합
- 규칙: totalSales = Σorder.amount(상태 무관, READY·COOKED·PAID 모두) + Σvat. 즉 실수령액 기준이며 미수 주문도 포함.
- 이유: 매출 = 현금(실수령) + 카드(실수령) + 미수 정합.
- 구현: BE `SalesService.summary`

### STL-016 순매출 = 매출 − 그날 지출 합
- 규칙: netSales = totalSales − Σt_expense.amount (expense_at 이 그날인 지출, 매장 구분 없이 전체).
- 이유: 일자별 손익 개략 파악 (추정).
- 구현: BE `SalesService.summary`, `ExpenseRepo.sumAmountByExpenseAtRange`

### STL-017 전일 대비는 공급가 기준 비교
- 규칙: prevSales = 전날 주문 amount 합 (부가세 제외, 상태 무관). 증감% 계산은 FE.
- 이유: 증감 참고용이라 단순 합 유지 (추정 — 통계 쪽 주석 근거).
- 구현: BE `OrderRepo.sumAmountByOrderAtRange`

### STL-018 현금/카드 KPI는 결제 row 단위 집계
- 규칙: 결제수단별 amount(공급가)·vat·count 를 그날 주문의 t_payment row 로 집계. 분할 결제는 수단별로 각각 반영되며 count 는 row 수.
- 이유: 결제수단별 실수령액 파악.
- 구현: BE `SalesService.aggregateBy`

## 규칙 — 미수 / 수금

### STL-019 미수 = PAID가 아닌 주문 (READY, COOKED)
- 규칙: status ≠ PAID 인 주문이 미수. 화면에서는 결제 entry 가 없는 row(payments 비어 있음)로 판별해 빨간 배경 강조.
- 이유: 별도 외상 장부 없이 주문 상태로 미수 관리.
- 구현: BE `SalesService.unpaid`, `summary` / FE `TransactionTable.vue`, `CollectionTab.vue`

### STL-020 미수 범위는 탭별로 다르다
- 규칙: 정산 탭 미수 KPI = **그날 주문 중** 미수. 수금 탭 '모든 미수 보기' = **날짜 무관 누적** 미수(매장 필터 가능).
- 이유: 운영자가 누적 미수를 일괄 수금하는 시나리오.
- 구현: BE `/sales/summary`, `/sales/unpaid` / FE `CollectionTab.vue` `showAllUnpaid`

### STL-021 수금 탭 기간 조회는 최대 90일, 미래 날짜 불가
- 규칙: 기간 모드에서 from~to 90일 초과 시 검색 비활성, 종료일은 오늘 이하.
- 이유: 전체 응답(클라 페이징)이라 과도한 범위 차단.
- 구현: FE `CollectionTab.vue` `MAX_RANGE_DAYS`, `cMaxDate`

## 미확인 / 결정 필요
- 일자 경계 타임존: BE 집계는 `ZoneId.systemDefault()` 사용 — 서버 TZ 가 KST 라는 전제(명시 설정 없음). 지출 일자 판정은 `Asia/Seoul` 하드코딩이라 불일치 가능.
- VAT 계산에 `float`(0.1f) 사용 — 큰 금액에서 반올림 오차 가능성 검토 필요.
- V5 마이그레이션 백필 경계: 주석은 5/01, SQL 은 5/15 로 상이 (실효 경계 5/15).
- 환불(PAID 주문의 금액 반환) 정책: 코드 주석상 "별도 정책" — 미구현.
- payAt 이 주문일 이전/미래로 지정되는 것을 막는 검증 없음 — 허용 여부 결정 필요.
- 결제 취소 위치: 기획 문서(정산 탭 7-3) vs 코드(수금 탭) 상이 — 코드 기준으로 기술함.
