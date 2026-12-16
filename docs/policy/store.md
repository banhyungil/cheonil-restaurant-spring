# 매장 정책

> 관련 테이블: m_store, m_store_category · 관련 화면: StoresPage, StoresEditPage, OrdersPage(매장 선택), ExpenseEditDialog(구입처) · 최종 갱신: 2026-12-06

## 개요
매장은 식당이 상대하는 거래처를 한 테이블로 관리한다. 음식을 배달하는 **판매처**(주문·예약 대상)와 식자재를 사는 **구매처**(지출 구입처)로 구분하며, 한 매장이 둘 다일 수 있다.
활성 여부로 영업 화면 노출을 제어한다. 주문 화면에서는 매장을 먼저 고른 다음 메뉴를 담는다.

## 규칙 — 등록 / 수정

### STO-001 매장 카테고리와 매장명은 필수
- 규칙: 카테고리(`ctgSeq`)와 매장명(공백 불가, 최대 45자)은 필수. 구역(`addr`, 최대 200자)과 비고(`cmt`, 최대 1000자)는 선택.
- 이유: 주문 화면에서 매장을 카테고리 탭으로 묶어 찾기 때문 (추정).
- 구현: FE `pages/StoresEditPage.vue` `cCanSave` / BE `StoreCreateReq` (@NotNull, @NotBlank, @Size)

### STO-002 매장명은 전체 매장에서 유일
- 규칙: 매장명은 비활성 매장까지 포함해 중복될 수 없다. 중복이면 409를 돌려주고, 폼은 매장명 입력란에 "이미 존재하는 매장명입니다"를 표시한다.
- 이유: 주문 화면과 음성주문에서 매장을 이름으로 구분하기 때문 (추정).
- 구현: DDL `m_store.nm unique` / BE `GlobalExceptionHandler.conflict` (409) / FE `StoresEditPage.onNmBlur`(비활성 포함 사전 검사), `handleSaveError`

### STO-003 판매처 / 구매처 중 최소 하나는 선택
- 규칙: `is_sale`, `is_purchase`는 둘 다 true일 수 있지만 둘 다 false일 수는 없다. 값을 보내지 않으면 판매처 true, 구매처 false가 기본값이다.
- 이유: 둘 다 아닌 매장은 어느 화면에서도 쓰이지 않아 의미가 없다. 기존 매장은 모두 주문 이력이 있는 판매처라서 기본값을 판매처로 했다.
- 구현: DDL `ck_store_sale_or_purchase check (is_sale or is_purchase)` (V8) / BE `StoreService.apply` / FE `StoresEditPage.cHasType`

### STO-004 수정은 전체 교체이고, 관리 화면에 없는 정보는 보존
- 규칙: 매장 수정(PUT)은 카테고리·이름·구역·비고·활성·구분을 모두 다시 저장한다. 위도/경도/options는 수정해도 바뀌지 않는다.
- 이유: 관리 UI에서 다루지 않는 값이 지워지는 것을 막기 위해.
- 구현: BE `StoreService.update` / `apply`

## 규칙 — 구분별 노출

### STO-005 주문·예약·매출 필터의 매장 목록은 판매처만
- 규칙: 주문 작성, 예약 등록, 예약 템플릿 등록, 매출 필터, 음성주문의 매장 후보에는 `is_sale = true`인 매장만 나온다.
- 이유: 구매처(식자재 거래처)에는 주문을 받지 않는다.
- 구현: FE `OrdersPage.vue`, `OrderRsvsEditPage.vue`, `OrderRsvTmplsEditPage.vue`, `OrderRsvsPage.vue`, `components/sales/SalesGridFilterBar.vue` (`filter(s => s.isSale)`) / BE `VoiceOrderService` (`filter(StoreRes::isSale)`)

### STO-006 지출 구입처로 쓴 매장은 자동으로 구매처가 된다
- 규칙: 지출 등록·수정 화면의 구입처 목록에는 전체 매장(비활성 포함)이 나오고, 구매처가 위로 정렬된다. 지출을 저장하면 그 매장의 `is_purchase`가 true로 바뀐다. 이미 구매처면 아무것도 바뀌지 않고, 판매처 여부는 그대로 둔다.
- 이유: 구매처를 미리 따로 등록하지 않아도 실제로 산 곳이 구매처 목록에 쌓이게 하려고.
- 구현: BE `StoreService.markPurchase` (`ExpenseService.apply`에서 호출하므로 지출 검증이 실패하면 함께 롤백) / FE `ExpenseEditDialog.cStoreOptions`

### STO-007 지출 목록의 매장 필터는 구매처만
- 규칙: 지출내역 화면의 구입처 필터 후보는 `is_purchase = true`인 매장(비활성 포함)이다.
- 구현: FE `ExpensesPage.cPurchaseStores`

## 규칙 — 활성 / 삭제

### STO-008 비활성 매장은 영업 화면에서 빠진다
- 규칙: `active = false`인 매장은 영업·주문 화면의 조회(`includeInactive=false`, 기본값)에서 빠지고, 관리 화면(`includeInactive=true`)에는 계속 나온다. 활성 여부는 목록에서 바로 켜고 끌 수 있다(PATCH). 새 매장은 기본이 활성이다.
- 이유: 거래가 끊긴 매장을 지우지 않고 숨길 수 있게 하려고.
- 구현: BE `StoreService.findAll(includeInactive)`, `patchActive` / DDL `m_store.active default true`

### STO-009 매장 삭제 시 참조 검사를 하지 않는다
- 규칙: 매장 삭제는 행을 바로 지운다. 서버는 주문·예약·지출 참조를 검사하지 않고, DB에도 FK가 없어 참조하는 데이터는 그대로 남는다(고아 `store_seq`). 관리 화면에도 삭제 확인 창이 없다.
- 이유: 미확인 (아래 결정 필요 항목 참고).
- 구현: BE `StoreService.remove` / FE `pages/StoresPage.vue` `onRemove`

## 규칙 — 매장 카테고리

### STO-010 매장 카테고리는 조회만 가능
- 규칙: API는 매장 카테고리 조회만 제공한다(생성·수정·삭제 없음). 카테고리명은 유일하다(최대 45자). 매장 저장 시 서버는 `ctgSeq`가 실제로 있는지 검사하지 않는다.
- 구현: BE `StoreCategoryService.findAll` / DDL `m_store_category.nm unique`

## 규칙 — 주문 화면 매장 선택

### STO-011 주문은 매장을 고른 뒤에만 완료할 수 있다
- 규칙: 매장을 고르지 않았거나 카트가 비어 있으면 주문을 완료할 수 없다. 매장 카드를 누르면 바로 메뉴 선택 단계로 넘어간다.
- 구현: FE `OrdersPage.vue` (checkout 가드 `!selStore || cart.length === 0`), `stores/orderCartStore.ts`

### STO-012 매장 변경은 카트를 유지하고, 리셋은 전부 비운다
- 규칙: 헤더의 매장명을 누르면 매장만 다시 고르는 모드로 돌아가고 카트·메모는 남는다(다른 매장을 골라도 유지). 리셋 버튼과 주문 완료·취소는 매장·카트·메모·수정 대상을 모두 초기화한다.
- 이유: 매장을 잘못 고친 경우 담은 메뉴를 다시 담지 않게 하려고. 리셋은 "처음부터 다시"라는 의미.
- 구현: FE `orderCartStore.changeStore` / `reset`

## 미확인 / 결정 필요
- 매장 삭제 시 이를 참조하는 주문·예약·예약템플릿·지출을 막을지, 비활성화만 허용할지 결정되지 않았다. 지금은 참조 검사 없이 삭제되고 고아 참조가 남는다(STO-009).
- 매장 삭제 확인 창이 없다(지출·제품 삭제에는 있음). 의도한 것인지 확인이 필요하다.
- 비활성 매장도 지출 구입처로 고를 수 있다(`useStoresQuery(true)`). 의도한 것인지 확인이 필요하다.
- 구매처 자동 표시(STO-006)는 지출을 지우거나 구입처를 바꿔도 되돌리지 않는다. 의도한 것인지 확인이 필요하다.
- STORE_SELECTION_FLOW 문서 본문의 핸들러 예시에는 "다른 매장 선택 시 카트 비움"이 있어 결정표("항상 유지")와 맞지 않는다. 현재 코드는 항상 유지한다.
