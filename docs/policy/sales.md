# 매출 정책

> 관련 테이블: t_order, t_order_menu, t_payment, m_store, m_menu, m_menu_category, m_setting(운영시간) · 관련 화면: 주문내역관리 (`SalesPage` — 그리드 탭 / 통계 탭) · 최종 갱신: 2026-12-06

## 개요
주문내역관리는 **기간 범위** 매출 조회(그리드)와 통계(기본/메뉴/점포/추이)를 담당한다.
매출은 결제 여부와 무관하게 **주문일(orderAt)** 에 귀속되며, 금액은 실수령액(공급가 + 카드 부가세) 기준이다. 메뉴·카테고리 통계만 공급가 기준.
결제·수금·결제 취소는 정산 페이지([settlement.md](./settlement.md)) 책임이며, 이 페이지는 조회와 회계 정정(삭제)만 한다.

## 규칙 — 매출 인식

### SAL-001 매출은 주문일(orderAt) 기준으로 집계한다
- 규칙: 모든 기간 집계는 `orderAt ∈ [from 00:00, to+1일 00:00)` 인 주문 대상. 결제일(payAt)은 집계 기준이 아니다.
- 이유: 정산(STL-014)과 동일 기준 — 매출 = 현금 + 카드 + 미수 정합.
- 구현: BE `SalesService.baseDateRange`, `SalesStatsService.rangeSpec`

### SAL-002 미수 주문도 매출에 포함한다
- 규칙: 주문 상태(READY/COOKED/PAID)와 무관하게 기간 내 모든 주문이 매출·주문 건수에 포함된다.
- 이유: 미수는 받을 매출로 간주 (추정).
- 구현: BE `SalesService.ordersSummary`, `SalesStatsService.basic` (상태 필터 없음)

### SAL-003 매출 금액 = 주문 공급가 + 결제 부가세 (실수령액)
- 규칙: 주문별 매출 = `t_order.amount + Σt_payment.vat`. 미수 주문은 부가세 0. KPI 총매출, 시간대별·점포별·추이 매출, 결제유형 비율 모두 이 기준.
- 이유: 카드 부가세 포함 실수령액으로 화면 전체 일관.
- 구현: BE `SalesStatsService.grossOf`, `vatByOrder` / `SalesService.ordersSummary`

### SAL-004 메뉴·카테고리 통계는 공급가(메뉴 판매가 × 수량) 기준
- 규칙: 메뉴 판매액 = Σ(t_order_menu.price × cnt), 부가세 미포함. price 는 주문 시점 단가.
- 이유: 부가세는 결제수단에 따른 부가금이라 메뉴에 귀속 불가.
- 구현: BE `SalesStatsService.rankMenus`, `aggregateCategoryParts`

### SAL-005 전기간 비교는 직전 동일 길이 기간, 매출은 공급가 기준
- 규칙: 비교 기간 = `[from − N일, from)` (N = 조회 일수). 통계 기본 탭 prevSales 는 부가세 제외 공급가 합(상태 무관). 추이 탭 비교 시리즈는 실수령액.
- 이유: 증감% 참고용이라 단순 합 유지 (코드 주석).
- 구현: BE `SalesStatsService.prevDayRange`, `basic`, `trend`

## 규칙 — 결제수단 / 미수 집계

### SAL-006 결제유형 비율 = 현금(실수령) / 카드(실수령) / 미수(공급가)
- 규칙: CASH·CARD 는 결제 row 의 amount + vat 합, UNPAID 는 PAID 아닌 주문의 amount 합. 비율은 세 값 합 대비 % (소수 2자리 반올림).
- 이유: 미수는 결제수단이 없어 부가세 산정 불가.
- 구현: BE `SalesStatsService.aggregatePayParts`, `percent`

### SAL-007 결제수단 필터는 '해당 수단 결제가 하나라도 있는 주문'
- 규칙: 현금/카드 필터 = 해당 payType 의 t_payment 가 존재하는 주문(분할 결제 주문은 양쪽 모두 매칭). 미수 필터 = status ≠ PAID.
- 이유: 분할 결제 주문 누락 방지 (추정).
- 구현: BE `SalesService.payTypeFilter`

### SAL-008 그리드 KPI 의 현금/카드는 결제 row 단위, 표시는 실수령액
- 규칙: 필터된 주문들의 t_payment 를 수단별로 amount·vat·count 집계, FE 가 amount + vat 로 표시.
- 이유: 정산 KPI(STL-018)와 동일 기준.
- 구현: BE `SalesService.aggregateBy` / FE `SalesGridSummaryCards.vue`

## 규칙 — 기간 / 평균 / 버킷

### SAL-009 일평균은 조회 기간의 달력 일수로 나눈다
- 규칙: avgDailySales = 총매출 ÷ (to − from + 1), avgDailyCount 동일. 매출 없는 날도 분모 포함, 정수 나눗셈(소수 버림).
- 이유: 단순·예측 가능한 평균 (추정).
- 구현: BE `SalesService.ordersSummary`

### SAL-010 시간대 통계는 운영시간 설정 범위만 표시한다
- 규칙: 시간대별 매출·시간×매장 히트맵은 `m_setting` 운영시간 startHour~endHour 버킷만 반환(주문 없으면 0). 운영시간 밖 주문은 이 차트에서 제외된다(총매출에는 포함).
- 이유: 영업 시간대 중심 분석.
- 구현: BE `SalesStatsService.basic`, `aggregateStoreHourHeatmap`, `SettingService.getOperatingHours`

### SAL-011 추이 버킷: 일 / 주(월요일 시작) / 월
- 규칙: week 는 ISO 기준 월요일로 묶고, month 는 1일로 묶는다.
- 이유: ISO 주 표준 (추정).
- 구현: BE `SalesStatsService.bucketKey`

### SAL-012 그리드 조회는 최대 90일, 미래 날짜 불가
- 규칙: 그리드 탭 날짜 범위 90일 초과 시 검색 비활성. 종료일은 오늘 이하. 진입 시 기본 범위 = 최근 7일(오늘 포함). 통계 탭은 일수 제한 없이 미래 날짜만 차단.
- 이유: 전체 응답(클라 페이징)이라 과도한 범위 차단.
- 구현: FE `SalesGridFilterBar.vue` `MAX_RANGE_DAYS`, `SalesPage.vue` `getDefaultRange`, `SalesStatsHeader.vue`

### SAL-013 매장 필터 옵션은 판매처 매장만 노출
- 규칙: 그리드 매장 필터 목록은 `isSale` 인 매장만. (BE 집계 자체는 매장 구분 필터 없음)
- 이유: 구매처 전용 매장은 매출 대상이 아님.
- 구현: FE `SalesGridFilterBar.vue`

## 규칙 — 회계 정정 (삭제)

### SAL-014 주문 삭제(회계 정정)는 PAID 포함 결제·메뉴까지 함께 영구 삭제
- 규칙: 주문내역관리에서 다중 선택 삭제 시 t_payment → t_order_menu → t_order 순 삭제, 상태 무관(PAID 허용). confirm 필수, 복구 불가.
- 이유: 잘못 입력된 주문 자체를 제거하는 회계 정정 용도. 결제만 무효화하는 '결제 취소'(STL-012)와 구분.
- 구현: BE `SalesService.removeOrders` / FE `SalesPage.vue` `onRemove`

### SAL-015 일반 주문 삭제는 PAID 주문을 막는다
- 규칙: 주문 화면의 일반 삭제는 PAID 주문 거부(매출 데이터 보존). PAID 를 지우려면 결제 취소 후 삭제하거나 회계 정정 삭제(SAL-014) 사용.
- 이유: 매출 데이터 보존.
- 구현: BE `OrderService.remove`

## 미확인 / 결정 필요
- 일자/시간 경계 타임존: `ZoneId.systemDefault()` 및 `OffsetDateTime.getHour()` 사용 — 서버 TZ=KST 전제, 명시 설정 없음.
- 기본 탭 prevSales(공급가)와 totalSales(실수령액) 기준이 달라 증감%에 카드 부가세만큼 편차 — 의도 유지 여부 결정 필요.
- 구매처(isSale=false) 매장 주문이 BE 매출 집계에서 제외되지 않음 — 제외 필요 여부 결정 필요.
- 환불 정책: "별도 정책" 주석만 존재, 미구현.
