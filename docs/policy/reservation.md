# 예약 정책

> 관련 테이블: `t_order_rsv`, `t_order_rsv_menu`, `m_order_rsv_tmpl`, `m_order_rsv_menu`, `t_order.rsv_seq`, `m_setting(RSV_SCHEDULER)` · 관련 화면: 예약 관리(`/order-rsvs`), 예약 추가/수정(`/order-rsvs/edit`), 고정 예약(`/order-rsv-tmpls`), 고정 예약 추가/수정(`/order-rsv-tmpls/edit`), 설정 > 예약 스케줄러 · 최종 갱신: 2026-12-06

## 개요

예약에는 두 가지가 있다. 하나는 운영자가 직접 등록하는 **일회성 예약**이고, 다른 하나는 단골의 반복 주문을 **예약 템플릿(고정 예약)** 으로 등록해 두면 스케줄러가 예약 시각 전에 자동으로 만드는 **템플릿 예약**이다.
예약을 **접수**하면 주문(`t_order`)이 생성된다. 템플릿의 `auto_order` 를 켜 두면 예약이 생성되는 시점에 주문까지 함께 생성된다.

## 상태 / 생명주기

예약(`t_order_rsv.status`, enum `rsv_status`)

```mermaid
stateDiagram-v2
    [*] --> RESERVED: 일회성 등록 / 스케줄러 생성 / 수동 생성
    [*] --> COMPLETED: 스케줄러 생성 + 템플릿 auto_order=true (주문 동시 생성)
    RESERVED --> COMPLETED: 접수 (주문 생성)
    RESERVED --> CANCELED: 취소
    COMPLETED --> RESERVED: 복구 (주문이 READY일 때만, 주문 삭제)
    CANCELED --> RESERVED: 복구
    RESERVED --> [*]: 삭제
    COMPLETED --> [*]: 삭제
    CANCELED --> [*]: 삭제
```

| 상태 | 의미 | 화면 위치 |
| --- | --- | --- |
| RESERVED | 진행 중(접수 대기) | 예약 관리 > 현황 > 진행 중 |
| COMPLETED | 접수 완료. 주문이 생성된 상태 | 현황 > 처리 이력(1시간 이내), 이력 탭 |
| CANCELED | 취소. 물리 삭제가 아니라 상태로 남긴다 | 현황 > 처리 이력(1시간 이내), 이력 탭 |

예약 템플릿(`m_order_rsv_tmpl`)에는 상태 enum이 없다. 아래 조건을 모두 만족할 때만 스케줄러 생성 대상이 된다: `active=true`, `start_dt ≤ 오늘`, (`end_dt`가 없음 또는 `end_dt ≥ 오늘`), 오늘 요일이 `day_types`에 포함.

---

## 규칙 — 예약 등록 / 수정

### RSV-001 일회성 예약은 매장, 메뉴 1개 이상, 예약 일시가 모두 있어야 등록할 수 있다
- 규칙: 매장, 메뉴(1개 이상), 예약 일시가 모두 입력돼야 [예약 등록]이 활성화된다. 비고는 선택이다. 신규 예약의 상태는 항상 `RESERVED`다.
- 이유: 주문으로 바꾸는 데 필요한 최소 정보다.
- 구현: FE `components/panel/rsv/OrderRsvCartPanel.vue` (CTA disabled 조건), `pages/OrderRsvsEditPage.vue` `onSave` / BE `OrderRsvService.create`. BE에는 필수값 검증이 없다.

### RSV-002 예약 일시는 오늘 이후 날짜만 고를 수 있다
- 규칙: 날짜 선택기의 최소 날짜가 오늘이다. 과거 날짜는 고를 수 없다.
- 이유: 지난 시점의 예약은 의미가 없다 (추정).
- 구현: FE `OrderRsvCartPanel.vue` DatePicker `min-date=new Date()`. BE에는 이 검증이 없다.

### RSV-003 예약 매장은 판매처 매장만 고를 수 있다
- 규칙: 예약/템플릿 편집 화면의 매장 목록은 `isSale=true`인 매장만 보여준다. 구매 전용 매장은 빠진다.
- 이유: 예약은 판매(주문)를 위한 것이다.
- 구현: FE `pages/OrderRsvsEditPage.vue`, `pages/OrderRsvTmplsEditPage.vue` (`stores.filter(s => s.isSale)`).

### RSV-004 예약 금액은 서버가 메뉴 단가 × 수량의 합으로 계산한다
- 규칙: `amount = Σ(price × cnt)`이고, 서버가 계산해 저장한다. 메뉴 단가는 카트에 담는 시점의 메뉴 가격을 스냅샷으로 저장한다.
- 이유: 나중에 메뉴 가격이 바뀌어도 예약 당시 금액을 유지하기 위해서다 (추정).
- 구현: FE `stores/orderRsvCartStore.ts` `addItem` / BE `OrderRsvService.create`, `update`.

### RSV-005 예약 수정은 메뉴까지 통째로 교체하는 방식이며, BE는 상태와 무관하게 수정을 허용한다
- 규칙: 수정은 매장, 일시, 비고, 메뉴 전체를 교체(PUT)한다. 화면에서는 진행 중(RESERVED) 카드에서만 [수정]을 제공한다.
- 이유: 처리가 끝난 예약은 주문과 연결돼 있어서, 화면에서 수정 경로를 막아 둔 것으로 보인다 (추정).
- 구현: FE `components/order-rsvs/OrderRsvReadyCard.vue` 메뉴, `OrderRsvsPage.vue` `onEdit` (ready 목록에서만 찾음) / BE `OrderRsvService.update` (상태 검사 없음).

## 규칙 — 상태 전이 / 주문 전환

### RSV-006 접수(RESERVED → COMPLETED)하면 주문이 생성된다
- 규칙: 접수 시점에 `t_order`를 만든다. 매장, 금액, 비고, 메뉴(단가·수량)는 예약 값을 그대로 복사하고, `status=READY`, `order_at=접수 시각`, `rsv_seq=예약 seq`로 저장한다. 예약에는 `order_seq`를 기록한다. 주문 생성 SSE(`Created`)가 발행되어 주문현황에 바로 표시된다.
- 이유: "예약 접수 = 주문 생성"으로 결정했다. 주방 흐름을 일반 주문과 하나로 맞추기 위해서다.
- 구현: FE `OrderRsvsPage.vue` `onAccept` / BE `OrderRsvService.changeStatus`, `OrderService.createFromRsv`.

### RSV-007 접수는 멱등이다
- 규칙: 예약에 이미 `order_seq`가 있으면 주문을 다시 만들지 않는다.
- 이유: 중복 클릭이나 재요청으로 주문이 두 번 생기는 것을 막기 위해서다.
- 구현: BE `OrderRsvService.changeStatus` (`rsv.getOrderSeq() == null` 검사).

### RSV-008 취소는 상태만 CANCELED로 바꾸고, 주문은 만들지 않는다
- 규칙: RESERVED → CANCELED는 상태 변경만 한다. 레코드는 지우지 않고 이력으로 남는다.
- 이유: 취소 이력을 보존하기 위해서다.
- 구현: FE `OrderRsvsPage.vue` `onCancel` / BE `OrderRsvService.changeStatus`.

### RSV-009 COMPLETED를 복구하면 연결된 주문을 삭제하며, 주문이 READY일 때만 가능하다
- 규칙: COMPLETED → RESERVED로 바꾸면 연결된 주문과 주문 메뉴를 삭제하고 `order_seq`를 비운다. 주문이 COOKED/PAID 상태이면 에러가 나서 복구할 수 없다. 주문 삭제 SSE(`Removed`)가 발행된다.
- 이유: 조리가 시작됐거나 결제된 주문을 없애면 주방 작업과 매출 데이터가 어긋난다.
- 구현: BE `OrderRsvService.changeStatus`, `OrderService.removeIfReady`.

### RSV-010 CANCELED를 복구하면 RESERVED로만 돌아간다
- 규칙: CANCELED → RESERVED는 상태만 바꾼다.
- 구현: FE `OrderRsvsPage.vue` `onRestore` / BE `OrderRsvService.changeStatus`.

### RSV-011 현황 탭의 처리 이력 카드는 처리 후 1시간 이내에만 복구할 수 있다
- 규칙: 현황 탭에는 `mod_at`이 1시간 이내인 COMPLETED/CANCELED만 카드로 보인다. `mod_at`에서 60분이 지나면 [복구] 버튼이 비활성화되고 "복구 불가 (1시간 초과)"로 표시된다.
- 이유: 결정 10-1(복구는 1시간 이내).
- 구현: FE `components/order-rsvs/OrderRsvHistoryCard.vue` (`RESTORE_WINDOW_MINUTES=60`), `queries/orderRsvsQuery.ts` (`HISTORY_WINDOW_MINUTES=60`). BE에는 시간 제한이 없다.

### RSV-012 화면에서 제공하는 전이는 접수, 취소, 복구 세 가지다
- 규칙: 진행 중 카드에서는 [접수]와 [취소], 처리 이력에서는 [복구](→RESERVED)만 제공한다. BE API는 모든 상태 쌍의 전이를 허용한다.
- 구현: FE `OrderRsvReadyCard.vue`, `OrderRsvHistoryCard.vue`, `OrderRsvHistoryTable.vue` / BE `OrderRsvService.changeStatus` ("모든 전이 허용").

### RSV-013 예약은 어떤 상태에서든 물리 삭제할 수 있다
- 규칙: 예약과 예약 메뉴를 삭제한다. 연결된 주문은 건드리지 않는다.
- 구현: FE `OrderRsvReadyCard.vue` 메뉴 [삭제], `OrderRsvHistoryTable.vue` / BE `OrderRsvService.remove`.

## 규칙 — 조회 / 표시

### RSV-014 예약 관리는 기본으로 당일 예약만 보여준다
- 규칙: 현황 탭은 `당일`(rsvAt이 오늘)이 기본이고, `모두`로 전환할 수 있다. 진행 중 섹션에는 RESERVED 전체를 보여준다. 이력 탭은 기본으로 최근 7일(rsvAt 기준)과 COMPLETED/CANCELED를 보여준다.
- 이유: 템플릿이 매일 자동 생성되므로 당일 업무가 중심이다 (결정 10-8).
- 구현: FE `OrderRsvsPage.vue`, `queries/orderRsvsQuery.ts` / BE `OrderRsvService.buildSpec` (fromDate~toDate, 양 끝 포함).

### RSV-015 진행 중 예약은 남은 시간에 따라 임박도를 표시한다
- 규칙: 예약 시각까지 30분 이하면 warning, 20분 이하면 danger로 표시한다. 시각이 지난 예약도 danger다. 시각이 지나도 자동으로 취소되지는 않는다.
- 이유: 결정 10-3(30분/20분 단계 색상).
- 구현: FE `composables/useRsvRemainingTime.ts`.

## 규칙 — 예약 템플릿

### RSV-016 템플릿은 매장, 메뉴, 이름, 반복 요일, 예약 시각, 시작일이 모두 있어야 저장할 수 있다
- 규칙: 종료일은 선택이며, 비워 두면 무기한이다. 시작일과 종료일은 오늘 이후만 고를 수 있고, 종료일은 시작일 이후여야 한다. 기본값은 시작일=오늘, 시각=12:00, `active=true`, `auto_order=false`다.
- 구현: FE `components/panel/rsv/OrderRsvTmplCartPanel.vue` (`cCanSave`, `MIN_TODAY`, `cEndMinDate`), `pages/OrderRsvTmplsEditPage.vue` / BE `OrderRsvTmplService.create` (start_dt 기본 오늘, active 기본 true, auto_order 기본 false). DB `start_dt NOT NULL`, `day_types NOT NULL`, `rsv_time NOT NULL`.

### RSV-017 템플릿을 수정해도 이미 생성된 예약은 바뀌지 않는다
- 규칙: 예약을 생성할 때 템플릿의 매장, 금액, 메뉴(단가·수량)를 복사해 둔다. 이후 템플릿을 수정해도 기존 예약에는 반영되지 않는다.
- 이유: 결정 10-6(스냅샷).
- 구현: BE `OrderRsvCreator.create` (복사), `OrderRsvTmplService.update` (t_order_rsv 미변경).

### RSV-018 자동 생성을 멈추는 방법은 두 가지다: active(즉시 중단)와 end_dt(예정된 종료)
- 규칙: `active=false`이거나 `end_dt`가 지나면 스케줄러가 생성하지 않는다. 활성 여부는 목록에서 바로 토글할 수 있다.
- 이유: 결정 10-5.
- 구현: FE `OrderRsvTmplsPage.vue` `onToggleActive` / BE `OrderRsvTmplService.patchActive`, `OrderRsvTmplRepo.findActiveInWindow`.

### RSV-019 auto_order=true인 템플릿은 예약 생성과 동시에 주문까지 생성한다
- 규칙: 예약을 생성하는 즉시 주문(READY)을 만들고, 예약 상태를 COMPLETED로 바꾸고, `order_seq`를 기록한다. 주문 생성 SSE가 발행된다. 이 경우 주문은 예약 시각보다 약 lead분 먼저 주방에 표시된다.
- 이유: 신뢰하는 단골에 한해 접수 단계를 생략하기 위해서다 (DDL 컬럼 주석).
- 구현: FE `OrderRsvTmplsPage.vue` `onToggleAutoOrder` / BE `OrderRsvCreator.create`, `OrderRsvTmplService.patchAutoOrder`.

### RSV-020 템플릿을 삭제하면 템플릿과 템플릿 메뉴만 지워지고, 생성된 예약은 남는다
- 규칙: `t_order_rsv`는 삭제하지 않는다.
- 이유: 결정 10-10(연결만 끊음).
- 구현: BE `OrderRsvTmplService.remove`.

## 규칙 — 자동 생성 스케줄러

### RSV-021 스케줄러는 10분마다 실행되어 lead분 뒤의 10분 구간에 해당하는 템플릿 예약을 만든다
- 규칙: cron `0 */10 * * * *`로 돈다. 실행 시각을 now라고 하면 `[now+lead, now+lead+10분)` 구간에 `rsv_time`이 들어가는 생성 대상 템플릿(상태/생명주기 절의 조건)마다 `rsv_at = 해당 날짜 + rsv_time`으로 예약을 만든다. 생성 시 `last_rsv_gen_at`을 갱신한다.
- 이유: 예약 시각보다 미리 예약 카드를 띄워서 준비 시간을 확보하기 위해서다.
- 구현: BE `OrderRsvSchedulerJob.tick`, `OrderRsvSchedulerService.generateForWindow`, `OrderRsvTmplRepo.findActiveInWindow`.

### RSV-022 lead 시간(leadMinutes)은 설정 화면에서 바꿀 수 있다
- 규칙: 기본값은 60분이다. 설정 화면에서는 10~240분 범위에서 10분 단위로 입력한다. 바꾼 값은 다음 실행부터 바로 적용된다. 설정이 없거나 값이 잘못되면 60분을 쓴다.
- 이유: 10분 미만이면 cron 주기보다 짧아 누락이 생긴다.
- 구현: FE `components/settings/RsvSchedulerSection.vue` (`LEAD_MIN=10`, `LEAD_MAX=240`) / BE `SettingService.getRsvScheduler`, `RsvScheduler.DEFAULT`. BE에는 범위 검증이 없다.

### RSV-023 같은 템플릿, 같은 예약 시각의 예약은 하나만 존재한다
- 규칙: `(rsv_tmpl_seq, rsv_at)`에 UNIQUE 제약이 있다. 이미 있으면 생성을 건너뛴다(멱등). 동시에 실행돼 제약을 위반한 경우도 정상 skip으로 처리한다. 템플릿마다 별도 트랜잭션으로 처리하므로 한 건이 실패해도 나머지에는 영향이 없다.
- 이유: 스케줄러 재실행, 수동 생성, 다중 노드에서 중복 생성을 막기 위해서다.
- 구현: DB `uk_order_rsv_tmpl_at` / BE `OrderRsvCreator.create` (`existsByRsvTmplSeqAndRsvAt`, `REQUIRES_NEW`), `OrderRsvSchedulerService` (`DataIntegrityViolationException` skip).

### RSV-024 템플릿 단건으로 오늘 예약을 수동 생성할 수 있으며, 이때는 스케줄러 조건을 검사하지 않는다
- 규칙: 오늘 날짜 + `rsv_time`으로 예약을 만든다. BE는 active, 요일, 기간을 검사하지 않고(운영자 책임), 이미 있으면 기존 예약을 반환한다. `auto_order`가 켜져 있으면 주문도 함께 생성한다. 화면의 [수동 생성] 버튼은 다음 조건을 모두 만족할 때만 보인다: 활성, 오늘이 반복 요일, 기간 내, `rsv_time` 30분 전 이후, 오늘 `last_rsv_gen_at` 없음.
- 이유: 스케줄러가 누락했을 때 대비하는 fallback이다.
- 구현: FE `components/order-rsvs/OrderRsvTmplTable.vue` `needsManualGenerate` (`MANUAL_GEN_LEAD_MIN=30`) / BE `OrderRsvTmplService.generateRsvToday`.

### RSV-025 지정한 시간 구간으로 일괄 수동 생성할 수 있다 (운영/디버깅용)
- 규칙: `windowStart`부터 `windowMinutes`(기본 10분) 구간에 대해 스케줄러와 같은 규칙으로 생성하고, 생성 건수를 반환한다. 멱등이라 여러 번 호출해도 안전하다.
- 구현: BE `OrderRsvTmplController.generateRsv` (`POST /order-rsv-tmpls/generate-rsv`). FE 화면은 없다.

---

## 미확인 / 결정 필요

- 이력 탭의 복구/삭제 제한: `OrderRsvHistoryTable.vue`는 `orderSeq != null`이면 복구/삭제를 막는다. 그런데 BE 응답 `OrderRsvExtRes`에 `orderSeq` 필드가 없어서 이 가드가 사실상 동작하지 않는다. 이력 탭에서는 1시간 제한도 없다(RSV-011과 불일치).
- 복구 1시간 제한(결정 10-1)은 FE 현황 카드에만 있고, BE에서는 강제하지 않는다.
- BE는 CANCELED → COMPLETED도 허용하는데, 이때 주문이 생성되지 않는다. COMPLETED → CANCELED도 허용하는데, 이때 주문이 삭제되지 않는다. 막아야 할지 결정이 필요하다.
- COMPLETED 예약을 수정하거나 삭제해도 연결된 주문은 동기화되지 않는다. 반대로 주문을 삭제(`OrderService.remove`)해도 예약의 `order_seq`/상태가 그대로 남는다.
- 템플릿 삭제 시 "FK ON DELETE SET NULL 가정"이라는 주석이 있지만, DDL에 FK가 없다. 그래서 `rsv_tmpl_seq`가 존재하지 않는 템플릿을 계속 가리킨다(화면에서는 `#일회성`으로 표시됨).
- 템플릿 비고(`cmt`)는 생성되는 예약에 복사되지 않는다. 의도된 것인지 확인이 필요하다.
- 예약 생성 SSE: 계획서는 cron 생성을 실시간 push한다고 했고 FE 주석도 `rsv:created`를 언급한다. 그러나 BE `OrderRsvTmplEventPublisher`는 전체가 주석 처리돼 있고 발행 코드도 없다.
- 사이드바 예약 배지(30분 이내 건수, 결정 10-3)는 구현을 확인하지 못했다.
- 자정 경계: 구간 끝이 00:00이 되는 경우(예: `[23:50, 00:00)`) 시각 비교 조건이 성립하지 않는다. 그래서 `rsv_time` 23:50~23:59인 템플릿은 자동 생성되지 않을 수 있다.
- BE에는 예약/템플릿의 필수값(메뉴 1개 이상, 요일 1개 이상, 일시 미래, `end_dt ≥ start_dt`) 검증이 없고, FE 가드에만 의존한다.
