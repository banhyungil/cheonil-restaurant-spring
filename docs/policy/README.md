# 천일식당 비즈니스 정책

FE(next)·BE(spring) 공통 비즈니스 규칙의 **단일 출처**. 구현 계획(`docs/plan`, `docs/done`)이 "어떻게"라면, 여기는 "무엇을, 왜".

## 문서 목록

| 문서 | 도메인 | ID |
| --- | --- | --- |
| [glossary.md](glossary.md) | 용어집 | — |
| [order.md](order.md) | 주문 · 주문현황 · 실시간 이벤트 | `ORD` |
| [voice-order.md](voice-order.md) | 음성주문 · 음성주문 로그 | `VOC` |
| [reservation.md](reservation.md) | 예약 · 예약 템플릿(고정 예약) · 스케줄러 | `RSV` |
| [settlement.md](settlement.md) | 결제 · 정산 · 부가세 | `STL` |
| [sales.md](sales.md) | 매출 집계 · 통계 | `SAL` |
| [store.md](store.md) | 매장 (판매처 / 구매처) | `STO` |
| [menu-product.md](menu-product.md) | 메뉴 · 제품 · 식자재 · 단위 | `MNU` |
| [expense.md](expense.md) | 지출 · 구입목록 | `EXP` |

## 도메인 관계

```mermaid
flowchart LR
  STO[매장<br/>판매처/구매처] --> ORD
  MNU[메뉴] -- 단가 스냅샷 --> ORD
  RSV[예약/템플릿] -- 접수·auto_order --> ORD[주문]
  VOC[음성주문] -- 5-게이트 통과 --> ORD
  ORD -- 결제 --> STL[결제/정산]
  ORD -- 주문일 기준 --> SAL[매출]
  STL -- VAT --> SAL
  STO -- 구매처 --> EXP[지출]
  EXP -- 당일 지출 --> SAL
```

## 작성 규칙

- **코드가 진실.** 코드·DDL 로 확인된 규칙만 `규칙` 섹션에 둔다. 문서에만 있거나 결정이 필요한 것은 각 파일 끝 `## 미확인 / 결정 필요` 에.
- 규칙 형식:
  ```markdown
  ### ORD-001 규칙 한 줄 요약
  - 규칙: ...
  - 이유: ... (불확실하면 "(추정)")
  - 구현: FE `File.vue` / BE `Class.method`
  ```
- ID 는 재사용하지 않는다. 폐기된 규칙은 삭제 대신 `~~취소선~~` + 사유.
- 정책 변경 시 코드와 같은 커밋에서 문서도 갱신하고, 커밋 메시지에 ID 를 적는다 (예: `fix: 복구 1시간 제한 BE 적용 (RSV-012)`).
- 페이지가 아닌 **도메인** 기준으로 작성한다. 여러 도메인에 걸친 규칙은 주 도메인에 두고 다른 쪽에서 ID 로 링크.
