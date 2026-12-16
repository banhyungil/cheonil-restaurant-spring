# 주문 정책

> 관련 테이블: `t_order`, `t_order_menu` (참조: `t_payment`, `t_order_rsv`, `t_voice_order_log`) · 관련 화면: 주문 작성(`/orders`, OrdersPage), 주문현황 모니터(`/orders/monitor`, OrdersMonitorPage) · 최종 갱신: 2026-12-06

## 개요

매장(판매처)별로 메뉴·수량·비고를 담아 주문을 접수하고, 주방 조리 완료(COOKED) → 결제(PAID)까지의 상태를 관리한다.
주문은 직접 작성 외에 예약 완료 전환, 예약 템플릿 자동주문, 음성주문으로도 생성된다.
모든 주문 변경은 SSE 로 연결된 모든 화면에 실시간 반영되고, 모니터 화면은 신규/수정/지연 상황을 음성으로 알린다.

## 상태 / 생명주기

```mermaid
stateDiagram-v2
    [*] --> READY: 주문 생성 (직접/예약/음성)
    READY --> COOKED: 조리 완료
    COOKED --> READY: 완료 취소
    READY --> PAID: 결제
    COOKED --> PAID: 결제
    PAID --> COOKED: 결제 취소 (결제 도메인 전용)
    READY --> [*]: 삭제
    COOKED --> [*]: 삭제 (BE 허용, 화면 미노출)
```

| 상태 | 의미 | 수정 | 삭제 | `cooked_at` |
| --- | --- | --- | --- | --- |
| READY | 접수, 조리 대기 | 가능 | 가능 | null |
| COOKED | 조리 완료, 결제 대기 | 불가 | BE 허용 | 완료 시각 |
| PAID | 결제 완료 | 불가 | 불가 | 유지 |

## 규칙 — 생성

### ORD-001 주문은 매장 1곳 + 메뉴 1개 이상이 있어야 접수된다
- 규칙: 매장 미선택이거나 카트가 비어 있으면 주문(수정) 버튼이 비활성화되고 요청도 보내지 않는다.
- 이유: 매장과 메뉴가 없는 주문은 조리·정산 대상이 될 수 없음.
- 구현: FE `OrdersPage.vue` `onOrder` 가드, `OrderCartPanel.vue` `cState` / BE 검증 없음 (→ 미확인 참조)

### ORD-002 주문 매장은 활성 판매처만 선택할 수 있다
- 규칙: 주문 작성 화면의 매장 목록은 활성(`includeInactive=false`)이면서 `isSale=true` 인 매장만 표시한다. 메뉴도 활성 메뉴만 표시한다.
- 이유: 구매 전용 매장(지출 거래처)이나 비활성 매장/메뉴로 주문이 생기는 것을 막기 위해.
- 구현: FE `OrdersPage.vue` `cSortedStores` (`s.isSale` 필터), `useStoresQuery()` / `useMenusQuery()` 기본값

### ORD-003 신규 주문은 항상 READY 상태로 생성된다
- 규칙: 생성 경로(직접/예약 전환/템플릿 자동주문/음성)와 무관하게 `status=READY`, `order_at=mod_at=생성 시각`, `cooked_at=null`.
- 이유: 모든 주문은 주방 대기열을 거쳐야 함.
- 구현: BE `OrderService.create`, `OrderService.createFromRsv`

### ORD-004 메뉴는 주문 당 1행, 같은 메뉴는 수량으로 합친다
- 규칙: 카트에 이미 있는 메뉴를 다시 담으면 수량이 +1 된다. DB 도 `(menu_seq, order_seq)` 가 PK 라 한 주문에 같은 메뉴가 두 행일 수 없다.
- 이유: 주문 항목을 메뉴 단위로 집계하기 위해.
- 구현: FE `orderCartStore.addItem` / DB `t_order_menu` PK

### ORD-005 수량은 1 이상, 0 이 되면 항목이 제거된다
- 규칙: `−` 로 수량이 0 이하가 되면 카트에서 해당 메뉴가 빠진다. 직접 입력 시 최소값은 1.
- 이유: 0개 주문 항목 방지.
- 구현: FE `orderCartStore.decrement`, `CartItemRow.vue` `InputNumber :min="1"` / BE 검증 없음

### ORD-006 예약 기반 주문은 예약 시점 가격·금액을 그대로 복사한다
- 규칙: 예약이 RESERVED→COMPLETED 로 바뀌거나 자동주문 템플릿으로 예약이 생성되면, 예약의 매장·금액·비고·메뉴 단가/수량을 복사해 주문을 만들고 `rsv_seq` 로 연결한다. 이미 연결된 주문이 있으면 새로 만들지 않는다.
- 이유: 예약 당시 합의한 가격을 보장.
- 구현: BE `OrderService.createFromRsv`, `OrderRsvService.changeStatus`, `OrderRsvCreator` (`auto_order=true`)

## 규칙 — 금액

### ORD-007 주문금액 = Σ(단가 × 수량), 서버가 계산한다
- 규칙: `t_order.amount` 는 요청된 메뉴의 `price × cnt` 합으로 서버가 계산해 저장한다(생성·수정 모두). 할인·부가세는 주문금액에 포함하지 않는다.
- 이유: 금액 정합성을 서버 기준으로 유지. 부가세는 결제 단계에서 계산(결제 정책 참조).
- 구현: BE `OrderService.create` / `update` / FE `orderCartStore.totalAmount` (표시용)

### ORD-008 주문 단가는 주문 시점 스냅샷이다
- 규칙: `t_order_menu.price` 에 주문 당시 단가를 저장하며, 이후 메뉴 마스터 가격이 바뀌어도 기존 주문은 변하지 않는다. 수정 시에도 기존 항목은 원래 단가를 유지하고, 새로 추가한 메뉴만 현재 메뉴 가격으로 담긴다.
- 이유: 과거 주문/매출 금액 보존.
- 구현: FE `orderCartStore.loadFromOrder` (원본 price 유지), `addItem` (현재 `menu.price`) / BE 요청 price 그대로 저장

## 규칙 — 수정

### ORD-009 주문 수정은 READY 상태에서만 가능하다
- 규칙: 매장·비고·메뉴 항목 전체 교체(PUT)는 READY 일 때만 허용, 그 외는 400 으로 거부한다. 모니터 화면에서도 진행중(READY) 카드에만 "수정" 메뉴가 있다.
- 이유: 조리가 시작/완료된 뒤 항목이 바뀌면 주방과 불일치.
- 구현: BE `OrderService.update` / FE `OrderReadyCard.vue` 메뉴, `OrdersMonitorPage.onEdit`

### ORD-010 수정은 전체 교체 방식이다
- 규칙: 수정 시 기존 메뉴 항목을 모두 삭제 후 요청 항목으로 재등록하고 금액·`mod_at` 을 갱신한다. 상태와 `order_at` 은 바뀌지 않는다.
- 이유: 부분 변경 추적 없이 단순·일관된 결과 보장 (추정).
- 구현: BE `OrderService.update`

### ORD-011 수정 진입 시 작성 중이던 카트는 확인 없이 대체된다
- 규칙: 모니터에서 "수정"을 누르면 주문 작성 화면의 카트가 해당 주문 내용으로 덮어써지고, 저장 성공 시 카트 초기화 후 모니터로 돌아간다.
- 이유: 사용자 결정으로 확인창 생략 (ORDER_EDIT_FLOW).
- 구현: FE `orderCartStore.loadFromOrder`, `OrdersPage.onOrder`

## 규칙 — 상태 전이

### ORD-012 허용 전이는 READY↔COOKED, READY/COOKED→PAID 뿐이다
- 규칙: READY→COOKED, READY→PAID, COOKED→READY, COOKED→PAID 만 허용. PAID 에서의 일반 전이는 모두 거부(400).
- 이유: 결제 완료 주문은 매출 확정 데이터.
- 구현: BE `OrderService.validateTransition`

### ORD-013 조리 완료 시각은 COOKED 진입 시 기록, READY 복귀 시 삭제
- 규칙: COOKED 진입 시 `cooked_at=now`, 완료 취소(READY 복귀) 시 `cooked_at=null`. 모든 전이에서 `mod_at` 갱신.
- 이유: 조리 소요/완료 목록 정렬 기준.
- 구현: BE `OrderService.changeStatus`

### ORD-014 PAID→COOKED 복귀는 결제 취소를 통해서만 가능하다
- 규칙: 결제 취소 시 해당 주문의 결제 행을 모두 삭제하고 상태를 COOKED 로 되돌린다. PAID 가 아닌 주문엔 적용 불가. `cooked_at` 은 유지.
- 이유: 결제 취소는 정상 운영 절차지만 일반 상태 변경 API 로는 열지 않음.
- 구현: BE `OrderService.revertToCookedFromPaid` (호출자: `PaymentService.removeByOrderSeqs`)

### ORD-015 PAID 전이는 결제 등록과 함께 일어난다
- 규칙: 결제(단건/일괄/분할) 등록 시 주문이 PAID 로 바뀐다. 이미 PAID 인 주문은 결제 불가. 분할 결제 합계는 주문금액과 정확히 같아야 한다.
- 이유: 결제 내역 없는 PAID 방지.
- 구현: BE `PaymentService.create` / `createSplit` / `ensurePayable`

## 규칙 — 삭제

### ORD-016 PAID 주문은 삭제할 수 없다
- 규칙: PAID 주문 삭제는 400 으로 거부. 그 외 상태는 메뉴 항목과 함께 물리 삭제된다.
- 이유: 매출 데이터 보존. 환불은 결제 취소로 처리.
- 구현: BE `OrderService.remove`

### ORD-017 화면에서는 READY 주문만 확인 없이 즉시 삭제한다
- 규칙: 삭제 메뉴는 진행중(READY) 카드에만 있고 확인창 없이 바로 삭제된다.
- 이유: 사용자 결정으로 confirm 생략 (ORDER_EDIT_FLOW).
- 구현: FE `OrderReadyCard.vue`, `OrdersMonitorPage.onRemove`

### ORD-018 예약 복구 시 연결 주문은 READY 일 때만 삭제된다
- 규칙: 예약이 COMPLETED→RESERVED 로 복구되면 연결 주문을 삭제하는데, 주문이 READY 가 아니면(조리/결제 진행) 복구 자체가 거부된다.
- 이유: 이미 조리·결제된 주문이 사라지는 것 방지.
- 구현: BE `OrderService.removeIfReady`, `OrderRsvService.changeStatus`

### ORD-019 주문이 삭제돼도 음성주문 로그는 남는다
- 규칙: `t_voice_order_log.order_seq` 는 주문 삭제 시 null 로 바뀌고 로그 자체는 유지된다.
- 이유: 감사/디버깅 기록 보존.
- 구현: DB FK `on delete set null`

## 규칙 — 조회 / 모니터

### ORD-020 모니터는 READY 전체 + 최근 60분 내 COOKED 만 보여준다
- 규칙: 진행중 = READY 전체(경과시간 표시), 완료 = 조리 완료 후 60분 이내 COOKED(최근 완료 순). PAID 는 표시하지 않는다.
- 이유: 주방에 필요한 대기열과 직전 완료분만 노출.
- 구현: FE `ordersQuery.useOrdersMonitorQuery` (`COOKED_WINDOW_MINUTES=60`), `OrdersMonitorPage` / BE `OrderService.buildSpec` (`cookedSince` 는 COOKED 에만 적용)

### ORD-021 주방용 모드는 읽기 전용이다
- 규칙: 주방용 모드에선 진행중 카드에 완료/수정/삭제 액션이 없다. (완료 목록의 "완료 취소"는 모드와 무관하게 노출됨)
- 이유: 주방 화면에서 오조작 방지 (추정).
- 구현: FE `OrdersMonitorPage.vue` (`OrderReadyKitchenCard`)

### ORD-022 경과시간 단계: 15분 주의 / 25분 경고 / 35분 위험
- 규칙: 일반 주문은 주문 시각 기준 경과 분으로, 예약 주문은 예약 시각 기준 + 35분 리드타임을 더해(예약 35분 전부터 카운트, 도래 시 위험) 단계를 정한다.
- 이유: 오래 대기한 주문, 임박한 예약 주문을 우선 처리하도록.
- 구현: FE `useElapsedTime.ts` (`CAUTION 15`, `WARN 25`, `DANGER 35`, `RSV_LEAD_TIME_MIN 35`)

## 규칙 — 실시간 알림

### ORD-023 모든 주문 변경은 커밋 후 SSE 로 전체 클라이언트에 브로드캐스트된다
- 규칙: 생성(`order:created`)·수정(`order:updated`)·상태변경(`order:status-changed`)·삭제(`order:removed`) 이벤트를 트랜잭션 커밋 후에만 보낸다. 롤백 시 보내지 않는다. 매장 구분 없이 단일 스트림이다.
- 이유: DB 에 반영된 내용만 화면에 반영해 정합성 보장.
- 구현: BE `OrderEventListener` (`AFTER_COMMIT`), `OrderEventPublisher`

### ORD-024 화면 캐시 갱신은 SSE 가 단독 담당하고, 재연결 시 전체 재조회한다
- 규칙: 주문 API 호출은 결과를 캐시에 직접 쓰지 않고 SSE 이벤트로만 반영한다. 연결(재연결) 시 주문 목록을 다시 불러와 누락분을 회수한다. 주문 변경 시 매출 데이터도 재조회 대상이 된다.
- 이유: 여러 단말 간 동일 상태 유지, 끊김 동안의 누락 방지.
- 구현: FE `useOrderStream.ts` (`onopen` invalidate, `invalidateSales`), `ordersQuery.ts`

### ORD-025 모니터 화면이 활성일 때만 음성 알림이 동작한다
- 규칙: 신규 주문 → 벨 + "매장명, 메뉴 수량"(반복 1~5회), 수정 → "주문 수정, 매장명, 메뉴". READY 건수 9→10 이상(폭주)·1 이상→0(전부 처리)·0→1(첫 주문) 시 알림음. 각 알림은 기기별(localStorage) ON/OFF.
- 이유: 화면을 보지 않아도 주문 접수·적체를 인지.
- 구현: FE `useOrderAnnouncer.ts` (`THRESHOLD_BUSY=10`, `REPEAT_MIN/MAX`)

### ORD-026 지연 알림은 단계 상승 시 주문당 1회씩만 울린다
- 규칙: READY 주문이 주의/경고/위험 단계에 처음 진입할 때 1회씩 "매장명, N분 경과"를 알린다(1분 주기 점검). 화면 진입 직후 이미 단계에 도달한 주문은 알리지 않는다.
- 이유: 새로고침·재진입 시 무더기 발화 방지.
- 구현: FE `useOrderElapsedAlarm.ts`

## 미확인 / 결정 필요

- 서버 입력 검증 부재: BE 는 매장 존재·판매처 여부, 메뉴 0건, 수량 ≤0, 단가 위변조(클라이언트 price 를 그대로 신뢰)를 검사하지 않는다. FE 가드만 존재 — 서버 검증 추가 여부 결정 필요.
- COOKED 주문 삭제: BE 는 허용하나 화면엔 수단이 없음 — 허용이 의도인지 확인 필요.
- 동시 처리 충돌: ORDER_EDIT_FLOW 는 "동시 COOKED 처리 시 409 반환(추후)" 언급. 현재는 낙관적 잠금 없이 전이 검증 실패 시 400 만 반환.
- 매장별 권한/토픽 분리·인증(WEBSOCKET_PLAN 6-4, 3-4): 코드에 없음. 현재 모든 단말이 전체 주문 수신.
- 세트 메뉴 / 세트 할인(ORDERS_PAGE_IMPL_PHASE2 §6): 미구현, 디자인 미확정.
- 매장·메뉴 정렬: ORDER_MGMT_PLAN 은 주문화면을 "읽기 전용"으로 정의했으나 현재 OrdersPage 에서 재정렬(설정 저장)이 가능 — 정책 갱신 필요.
- 주방용 모드 완료 취소: ORDER_PAGES_REVIEW 는 주방용에서 "취소 불가"로 설계했으나 현재 코드는 완료 취소 버튼이 노출됨.
- 비고(cmt) 길이: DB `varchar(1000)` 외 FE/BE 길이 제한 없음.
