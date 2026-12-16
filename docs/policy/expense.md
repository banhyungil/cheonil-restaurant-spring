# 지출 정책

> 관련 테이블: t_expense, t_expense_product, m_expense_category, m_store, m_product · 관련 화면: ExpensesPage, ExpenseEditDialog, ProductPickerDialog, MasterPage(지출 카테고리 탭) · 최종 갱신: 2026-12-06

## 개요
지출은 일자 단위로 기록하는 식당의 돈 나간 내역이다(식자재, 공과금, 월세 등). **금액(`amount`)이 지출의 기준값**이고, 구입목록(품목)은 선택해서 넣는 상세 정보다.
구입처 매장과 일자가 같은 지출은 하나로 묶어 관리한다. 지출 카테고리는 계층(ltree) 구조다.

## 규칙 — 지출 등록 / 수정

### EXP-001 지출의 필수 항목
- 규칙: 지출일자, 카테고리, 지출명(공백 불가, 최대 50자), 금액(0보다 큼)은 필수다. 구입처 매장과 비고(최대 400자)는 선택이다. 매장이 없는 지출(공과금 등)도 허용한다.
- 구현: BE `ExpenseSaveReq` (@NotNull, @NotBlank, @Positive) / FE `components/dialog/ExpenseEditDialog.vue` `cCanSave`

### EXP-002 지출일자는 일 단위(KST)로 저장하고 미래 일자는 고를 수 없다
- 규칙: 지출은 시각 없이 일자로만 다룬다. `expense_at`은 KST 자정으로 저장한다. 화면에서는 오늘 이후 날짜를 고를 수 없다.
- 이유: 지출은 하루 단위로 정산하기 때문이다.
- 구현: BE `ExpenseService.startOf` (`TimeZoneConfig.BUSINESS_ZONE`) / FE `ExpenseEditDialog` `:max-date="cToday"`

### EXP-003 카테고리는 실제로 있어야 한다
- 규칙: 저장할 때 지출 카테고리가 없으면 오류를 낸다.
- 구현: BE `ExpenseService.apply` (`expenseCategoryRepo.existsById`)

### EXP-004 같은 일자·같은 매장의 지출은 하나만
- 규칙: 구입처 매장이 있는 지출은 (매장, KST 일자)마다 하나만 있을 수 있다. 서버는 자동으로 합치지 않고 "같은 날 같은 매장의 지출이 이미 있습니다"로 막는다. 화면은 일자와 매장을 고르는 순간 기존 지출을 찾아 "불러오기"(그 지출을 수정)나 "다른 매장 선택"을 고르게 한다. 매장이 없는 지출에는 이 제한이 없다.
- 이유: 한 거래처에서 하루에 산 것을 한 건으로 모아 보려고. 서버가 자동으로 합치면 금액이 사용자가 모르게 바뀐다.
- 구현: DDL `uq_expense_store_day` (부분 유니크, `store_seq is not null`) / BE `ExpenseService.apply`, `lookup` / FE `ExpenseEditDialog` (일자·매장 watch → `expensesApi.lookup`, 확인 창)

### EXP-005 구입처로 쓴 매장은 구매처가 된다
- 규칙: 매장을 지정해 저장하면 그 매장은 구매처(`is_purchase = true`)로 바뀐다. 매장이 없으면 오류를 내고, 지출 검증이 실패하면 함께 롤백한다. 구입처 후보는 전체 매장이고 구매처가 위로 정렬된다.
- 구현: BE `StoreService.markPurchase` / FE `ExpenseEditDialog.cStoreOptions` (상세는 store.md STO-006)

### EXP-006 지출 수정은 전체 교체
- 규칙: 수정(PUT)하면 지출 본문과 구입목록을 모두 다시 저장한다. 구입목록은 기존 줄을 모두 지우고 새로 넣는다.
- 구현: BE `ExpenseService.update`, `replaceProducts`

### EXP-007 지출을 삭제하면 구입목록도 함께 삭제
- 규칙: 지출을 삭제하면 그 지출의 품목도 모두 지운다. 화면에서는 일자·지출명·금액을 보여 주는 확인 창을 띄운다.
- 구현: BE `ExpenseService.remove` / FE `pages/ExpensesPage.vue` `onRemove`

### EXP-008 지출명 추천은 같은 카테고리에서 최근 쓴 이름
- 규칙: 지출명 입력란은 고른 카테고리에서 최근에 쓴 지출명을 최대 20개까지 추천한다.
- 구현: BE `ExpenseService.recentNames` (`NAME_SUGGEST_LIMIT = 20`) / FE `ExpenseEditDialog.onSearchNm`

## 규칙 — 구입목록 (품목)

### EXP-009 품목 한 줄은 제품·수량·단가로 이루어진다
- 규칙: 품목은 제품(필수), 수량(1 이상), 단가(0 이상, 필수), 규격(선택, 0보다 크고 9999.99 이하, 소수 둘째 자리까지), 비고(최대 400자)로 이루어진다. 줄 합계는 `수량 × 단가`다. 새 줄은 단가가 빈 채로 시작하고, 모든 줄에 단가를 넣어야 저장할 수 있다.
- 이유: 단가를 0으로 미리 채우면 입력할 때 0 뒤에 숫자가 붙어 12000이 120000이 되는 실수가 생긴다.
- 구현: BE `ExpenseProductReq` / DDL `t_expense_product.price`(단가) / FE `ExpenseEditDialog` (`LineDraft.price: null`, `cCanSave`)

### EXP-010 규격은 단위수량을 쓰는 제품에서만 저장한다
- 규칙: 제품의 단위가 단위수량을 쓰지 않으면, 보낸 규격은 무시하고 null로 저장한다. 제품 선택 팝업은 제품 × 규격을 펼쳐 보여 주고, 규격이 없는 제품은 한 줄로 보여 준다.
- 구현: BE `ExpenseService.replaceProducts` / FE `components/dialog/ProductPickerDialog.vue`

### EXP-011 같은 제품·규격은 한 지출에 한 줄만
- 규칙: (지출, 제품, 규격)은 유일하다(규격이 null인 줄끼리도 중복으로 본다). 화면에서는 같은 제품·규격을 다시 고르면 수량이 늘고, 저장할 때 같은 줄을 합친다. 단가가 서로 다르면 합칠 수 없어서 저장을 막고 정리하라고 안내한다. 서버도 중복 줄을 막는다.
- 이유: 같은 제품의 다른 규격(600g / 1kg)은 따로 담되 같은 규격이 중복으로 들어가는 것을 막으려고.
- 구현: DDL `uq_expense_product unique nulls not distinct (exps_seq, prd_seq, unit_cnt)` / BE `ExpenseService.replaceProducts` / FE `ExpenseEditDialog.onPickProduct`, `mergedLines`

### EXP-012 금액은 품목 합계로 자동으로 채우되, 직접 고친 값을 우선
- 규칙: 품목이 있으면 금액을 품목 합계(Σ 수량 × 단가)로 자동으로 채운다. 사용자가 금액을 직접 고치면 그 값을 유지하고 자동 채움을 멈춘다. "합계로 맞추기"로 다시 합계와 맞출 수 있다. 기존 지출을 불러왔을 때 금액이 품목 합계와 다르면 직접 정한 금액으로 보고 덮어쓰지 않는다. 서버는 금액과 품목 합계가 같은지 검사하지 않는다.
- 이유: 배송비나 할인처럼 품목 밖의 금액이 실제 지출액에 들어갈 수 있다.
- 구현: FE `ExpenseEditDialog` (`amountManual`, `syncAmount`, `watch(cLinesTotal)`, `hydrate`) / BE `ExpenseService.apply`(받은 `amount`를 그대로 저장)

## 규칙 — 조회

### EXP-013 지출 목록 조회 조건
- 규칙: 기간(from~to, 필수, 양 끝 날짜 포함)으로 조회하고 최신 일자순으로 정렬한다. 카테고리 필터는 하위 카테고리 지출까지 포함한다. 매장은 같은 매장만, 지출명은 부분 일치로 거른다. 기본 기간은 이번 달 1일부터 오늘까지이고, [검색]을 눌러야 적용된다. 화면 상단에 조회 결과의 금액 합계를 보여 준다.
- 구현: BE `ExpenseService.findAll`, `ctgFilter` / `ExpensesParams` / FE `pages/ExpensesPage.vue` (`draft` → `applied`, `cTotal`)

## 규칙 — 지출 카테고리

### EXP-014 지출 카테고리는 계층 구조이고 형제끼리 이름이 겹치면 안 된다
- 규칙: 카테고리는 상위 카테고리를 가질 수 있다(path 라벨은 seq, 예: "1.5"). 같은 상위 아래에서는 이름이 중복될 수 없다(최대 50자).
- 구현: BE `ExpenseCategoryService.create`, `validateSiblingNm` / DDL `m_expense_category.path unique`

### EXP-015 카테고리를 옮기면 하위 트리째 이동하고, 자기 하위로는 옮길 수 없다
- 규칙: 상위 카테고리를 바꾸면 하위 카테고리도 함께 옮겨진다. 자기 자신이나 자기 하위 카테고리 아래로는 옮길 수 없다.
- 구현: BE `ExpenseCategoryService.update` (`moveUnder` / `moveToRoot`)

### EXP-016 하위 카테고리나 연결된 지출이 있으면 카테고리를 삭제할 수 없다
- 규칙: 하위 카테고리가 있거나 지출이 1건이라도 연결된 카테고리는 삭제할 수 없다.
- 이유: 지출의 분류가 사라지는 것을 막으려고.
- 구현: BE `ExpenseCategoryService.remove`

## 미확인 / 결정 필요
- 지출 계획 문서와 `ExpensesParams` 주석에는 "조회 기간 90일 이내(UI 가드)"가 있지만 FE·BE 어디에도 그 검사가 없다.
- 지출을 삭제하거나 구입처를 바꿔도 매장의 구매처 표시는 되돌리지 않는다. 의도한 것인지 확인이 필요하다.
- 비활성 매장도 구입처로 고를 수 있다. 의도한 것인지 확인이 필요하다.
