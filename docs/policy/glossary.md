# 용어집

> 정책 문서 전반에서 쓰는 용어. 정의는 현재 코드 기준. · 최종 갱신: 2026-12-06

## 매장 · 메뉴 · 제품

| 용어 | 정의 | 상세 |
| --- | --- | --- |
| 판매처 (`is_sale`) | 주문·예약·음성주문 대상이 되는 매장 | [store.md](store.md) |
| 구매처 (`is_purchase`) | 지출의 구입처로 쓰는 매장. 한 매장이 판매처·구매처 둘 다일 수 있음 | [store.md](store.md) |
| 활성 (`active`) | false 면 영업 화면에서 숨김, 관리 화면에서는 표시 | [store.md](store.md) |
| 메뉴명 축약 (`nm_s`) | 주방 화면 등 좁은 곳에 표시하는 짧은 메뉴명 | [menu-product.md](menu-product.md) |
| 단가 스냅샷 | 주문·예약·템플릿 메뉴 행에 저장한 당시 가격. 이후 메뉴 가격이 바뀌어도 불변 | [menu-product.md](menu-product.md) |
| 식자재 | 가격 비교의 기준 품목 (예: 삼겹살) | [menu-product.md](menu-product.md) |
| 제품정보 / 제품 | 제품정보 = 식자재 + 제품명, 제품 = 제품정보 + 단위 | [menu-product.md](menu-product.md) |
| 규격 (`unit_cnt`) | 포장 크기 (예: 600g 의 600). `is_unit_cnt` 단위에서만 사용 | [menu-product.md](menu-product.md) |

## 주문

| 용어 | 정의 | 상세 |
| --- | --- | --- |
| 주문상태 | `READY`(조리 대기) → `COOKED`(조리 완료·결제 대기) → `PAID`(결제 완료) | [order.md](order.md) |
| 완료 취소 | `COOKED` → `READY` 되돌림 (`cooked_at` 초기화) | [order.md](order.md) |
| 주문금액 (`amount`) | Σ(단가 × 수량). 공급가, VAT 미포함 | [order.md](order.md) |
| 경과 단계 | 주문 후 15분 주의 / 25분 경고 / 35분 위험. 예약 주문은 리드타임(35분) 가산 | [order.md](order.md) |
| SSE 주문 이벤트 | `order:created` / `updated` / `status-changed` / `removed`. DB 커밋 후 발행 | [order.md](order.md) |
| 음성주문 | STT → LLM 매칭 → 5-게이트 검증 → 주문 자동 생성 | [voice-order.md](voice-order.md) |
| 5-게이트 검증 | `UNMATCHED_FRAGMENTS` / `STORE_NOT_MATCHED` / `NO_ITEMS` / `INVALID_MENU` / `INVALID_QUANTITY` | [voice-order.md](voice-order.md) |
| 음성주문 로그 | 원본 오디오·엔진별 인식 텍스트·결과의 감사 기록. 보존기간 후 자동 삭제 | [voice-order.md](voice-order.md) |

## 예약

| 용어 | 정의 | 상세 |
| --- | --- | --- |
| 예약 (`orderRsv`) | 특정 일시의 주문을 미리 잡아둔 건. 일회성 / 템플릿 생성 두 종류 | [reservation.md](reservation.md) |
| 예약 템플릿 / 고정 예약 | 단골 반복 예약 규칙 (요일·시각·기간·메뉴) | [reservation.md](reservation.md) |
| 접수 | 예약 `RESERVED` → `COMPLETED`. 이때 주문(`READY`) 생성 | [reservation.md](reservation.md) |
| 복구 | 처리된 예약(`COMPLETED`/`CANCELED`) → `RESERVED` | [reservation.md](reservation.md) |
| 자동 주문 (`auto_order`) | 템플릿 옵션. 예약 생성과 동시에 주문까지 생성 | [reservation.md](reservation.md) |
| lead 시간 (`leadMinutes`) | 스케줄러가 예약 시각 몇 분 전에 예약을 생성할지. 기본 60분 | [reservation.md](reservation.md) |

## 결제 · 정산 · 매출

| 용어 | 정의 | 상세 |
| --- | --- | --- |
| 부가세 (`vat`) | 카드 결제만 `round(amount × 0.1)`, 현금은 0 | [settlement.md](settlement.md) |
| 실수령액 | `amount + vat`. 매출·KPI 표시 기준 | [settlement.md](settlement.md) |
| 미수 | `PAID` 가 아니고 결제 기록이 없는 주문 | [settlement.md](settlement.md) |
| 단건 / 일괄 / 분할 결제 | 1주문 전액 / 여러 주문 한 수단 한 번에 / 1주문 여러 수단 (합계 = 주문금액) | [settlement.md](settlement.md) |
| 결제 취소 | 결제 행 전부 삭제 + `PAID` → `COOKED`. 주문은 유지 | [settlement.md](settlement.md) |
| 회계 정정 삭제 | `PAID` 포함 주문을 메뉴·결제와 함께 영구 삭제 | [settlement.md](settlement.md) |
| 수금 일시 (`payAt`) | 실제 수금 시각. 과거 입력 가능, 미입력 시 서버 현재 시각 | [settlement.md](settlement.md) |
| 매출 기준일 | 결제일이 아닌 **주문일** 기준. 미수 주문도 매출에 포함 | [sales.md](sales.md) |
| 순매출 | 매출 − 당일 지출(전 매장) | [sales.md](sales.md) |

## 지출

| 용어 | 정의 | 상세 |
| --- | --- | --- |
| 지출금액 (`amount`) | 지출의 기준값. 배송비·할인 포함 실제 지출액 | [expense.md](expense.md) |
| 구입목록 (품목) | 지출의 선택 입력 상세 (수량 × 단가). 합계가 지출금액과 같을 필요는 없음 | [expense.md](expense.md) |
| 지출 카테고리 | ltree 계층 분류 | [expense.md](expense.md) |
