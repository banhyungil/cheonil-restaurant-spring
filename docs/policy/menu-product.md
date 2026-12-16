# 메뉴 · 제품 정책

> 관련 테이블: m_menu, m_menu_category, m_product, m_product_info, m_ingredient, m_unit · 관련 화면: MenusPage, MenusEditPage, ProductsPage, MasterPage(단위·식자재 탭) · 최종 갱신: 2026-12-06

## 개요
**메뉴**는 식당이 파는 음식이다. 주문 금액은 메뉴 가격으로 정해진다. **제품**은 식당이 사는 식자재 상품으로, 지출 구입목록에 쓰인다.
제품은 식자재 → 제품정보(식자재 + 제품명) → 제품(제품정보 + 단위)의 3단 구조이고, 단위수량(규격) 목록을 가진다.

## 규칙 — 메뉴 등록 / 수정

### MNU-001 메뉴의 필수 항목
- 규칙: 카테고리, 메뉴명(공백 불가, 최대 45자), 가격은 필수다. 화면에서는 메뉴명 축약(최대 4자)도 필수이고 가격은 0보다 커야 한다. 서버는 축약을 선택(최대 10자)으로, 가격을 0 이상으로 받는다.
- 이유: 축약은 주방 화면이나 면수표처럼 좁은 곳에 표시하기 위한 것이다.
- 구현: FE `pages/MenusEditPage.vue` `cCanSave`, 축약 `maxlength="4"`, 가격 `:min="0" :max="99999"` / BE `MenuCreateReq` (@NotNull, @NotBlank, @Size, @PositiveOrZero)

### MNU-002 메뉴명은 전체 메뉴에서 유일
- 규칙: 메뉴명은 비활성 메뉴까지 포함해 중복될 수 없다. 중복이면 409를 돌려주고, 폼은 메뉴명 입력란에 오류를 표시한다.
- 이유: 주문 카드와 음성주문에서 이름으로 메뉴를 구분하기 때문 (추정).
- 구현: DDL `m_menu.nm unique` / BE `GlobalExceptionHandler.conflict` / FE `MenusEditPage.onNmBlur`, `handleSaveError`

### MNU-003 메뉴명 축약 자동 제안
- 규칙: 메뉴명이 4자 이상이고 축약이 비어 있으면, 입력란을 벗어날 때 메뉴명 앞 2자로 축약을 채운다.
- 구현: FE `MenusEditPage.onNmBlur`

### MNU-004 가격을 바꿔도 지난 주문·예약에는 반영되지 않는다
- 규칙: 주문·예약·예약템플릿의 메뉴 줄은 담을 때의 단가를 `price`로 따로 저장한다(스냅샷). 메뉴 가격을 바꿔도 이미 있는 주문·예약·템플릿의 금액은 그대로다. 템플릿으로 자동 생성하는 예약은 템플릿에 저장된 단가를 쓴다. 기존 주문을 수정할 때도 저장된 단가로 다시 불러온다.
- 이유: 지난 매출·정산 금액이 바뀌지 않게 하려고.
- 구현: DDL `t_order_menu.price`, `t_order_rsv_menu.price`, `m_order_rsv_menu.price` / BE `OrderService`, `OrderRsvTmplService`, `OrderRsvCreator` (요청·템플릿 단가 저장) / FE `orderCartStore.addItem`(담는 시점의 `menu.price`), `loadFromOrder`

## 규칙 — 메뉴 활성 / 삭제

### MNU-005 비활성 메뉴는 영업 화면에서 빠진다
- 규칙: `active = false`인 메뉴는 주문·예약 화면의 조회(기본 `includeInactive=false`)에서 빠지고, 관리 화면에는 나온다. 목록에서 바로 켜고 끌 수 있고, 새 메뉴는 기본이 활성이다.
- 이유: 잠시 팔지 않는 메뉴를 지우지 않고 숨기려고.
- 구현: BE `MenuService.findAll(includeInactive)`, `patchActive` / DDL `m_menu.active default true`

### MNU-006 메뉴 삭제 시 참조 검사를 하지 않는다
- 규칙: 메뉴 삭제는 행을 바로 지운다. 주문·예약·템플릿 메뉴 참조를 검사하지 않고 FK도 없어서 지난 주문의 메뉴 줄(가격·수량)은 그대로 남는다. 매출 통계의 카테고리 집계에서는 삭제된 메뉴의 금액이 빠진다.
- 이유: 미확인 (아래 결정 필요 항목 참고).
- 구현: BE `MenuService.remove`, `SalesStatsService.aggregateCategoryParts`(`menu == null`이면 skip) / FE `pages/MenusPage.vue` `onRemove`(확인 창 없음)

## 규칙 — 메뉴 카테고리

### MNU-007 메뉴 카테고리는 조회만 가능
- 규칙: API는 메뉴 카테고리 조회만 제공한다. 카테고리명은 유일하다(최대 20자). 메뉴 저장 시 서버는 `ctgSeq`가 실제로 있는지 검사하지 않는다.
- 구현: BE `MenuCategoryService.findAll` / DDL `m_menu_category.nm unique`

## 규칙 — 제품

### MNU-008 제품의 필수 항목과 식별 키
- 규칙: 식자재명(최대 100자), 제품명(최대 100자), 단위는 필수다. 한 제품은 (제품정보, 단위) 조합으로 식별하므로 같은 제품명이라도 단위가 다르면(삼겹살 g / kg) 다른 제품이다. 같은 조합이 이미 있으면 "이미 등록된 제품입니다"로 막는다.
- 이유: 같은 상품을 단위별로 나눠 가격을 비교하기 위해.
- 구현: DDL `uq_product (prd_info_seq, unit_seq)` / BE `ProductService.apply` (`existsByKey`) / `ProductSaveReq`

### MNU-009 식자재와 제품정보는 이름으로 찾고, 없으면 만든다
- 규칙: 제품을 저장할 때 식자재는 이름(앞뒤 공백 제거)으로 찾고 없으면 새로 만든다. 제품정보는 (식자재, 제품명)으로 찾고 없으면 새로 만든다. 식자재명은 전체에서 유일하고, 제품명은 같은 식자재 안에서 유일하다.
- 이유: 제품 등록 화면 하나에서 식자재와 제품을 함께 입력할 수 있게 하려고.
- 구현: BE `ProductService.findOrCreateIngredient`, `findOrCreateInfo` / DDL `uq_ingredient (nm)`, `uq_product_info (ingd_seq, nm)`

### MNU-010 제품이 하나도 남지 않은 제품정보는 자동으로 지운다
- 규칙: 제품을 수정해 제품정보가 바뀌거나 제품을 삭제했을 때, 이전 제품정보에 남은 제품이 없으면 그 제품정보를 지운다. 식자재는 자동으로 지우지 않는다.
- 구현: BE `ProductService.removeInfoIfOrphan`

### MNU-011 규격(단위수량)은 단위수량을 쓰는 단위에서만 저장한다
- 규칙: 단위가 단위수량 사용(`is_unit_cnt`)이면 규격 목록을 소수 둘째 자리로 맞추고 중복을 없앤 뒤 오름차순으로 저장한다(각 값은 0보다 크고 9999.99 이하). 단위수량을 쓰지 않는 단위면 빈 목록으로 저장한다.
- 이유: 같은 제품의 600g / 1kg 같은 포장 규격을 구분하려고.
- 구현: BE `ProductService.normalizeUnitCnts`, `ProductSaveReq` / FE `components/dialog/ProductEditDialog.vue` (`isUnitCnt`가 아니면 `[]`로 전송)

### MNU-012 지출에 쓰인 제품은 삭제할 수 없다
- 규칙: 지출 구입목록에서 한 번이라도 쓴 제품은 "지출 N건에서 사용 중인 제품"으로 삭제를 막는다. 삭제할 때는 확인 창을 띄운다.
- 이유: 지난 지출의 구입 내역을 보존하려고.
- 구현: BE `ProductService.remove` (`expenseProductRepo.countByPrdSeq`) / FE `pages/ProductsPage.vue` `onRemove`

## 규칙 — 식자재 / 단위 (기준정보)

### MNU-013 식자재 이름은 유일하고, 제품이 있으면 삭제할 수 없다
- 규칙: 식자재를 추가하거나 이름을 바꿀 때 같은 이름이 있으면 막는다. 등록된 제품정보가 있는 식자재는 삭제할 수 없다.
- 구현: BE `IngredientService.create` / `update` / `remove`

### MNU-014 단위 이름은 유일하고, 사용 중이면 삭제할 수 없다
- 규칙: 단위 이름은 중복될 수 없다. 제품에서 쓰는 단위나 다른 단위의 기준 단위인 단위는 삭제할 수 없다. 단위수량을 쓰는 제품이 있으면 단위의 단위수량 사용을 끌 수 없다.
- 구현: BE `UnitService.create` / `update` / `remove`

### MNU-015 기준 단위 환산은 한 단계만
- 규칙: 기준 단위는 스스로 기준 단위인 단위만 될 수 있다(g → kg 가능, g → mg → kg 같은 연쇄 불가). 자기 자신은 기준 단위가 될 수 없다. 기준 단위를 지정하면 환산계수(양수)가 필요하다. 이미 다른 단위의 기준인 단위에는 기준 단위를 지정할 수 없다.
- 이유: 식자재별 가격 비교에서 기준단가(`price / (unit_cnt * base_factor)`)를 한 번에 계산하려고.
- 구현: BE `UnitService.apply`, `update` / DDL `m_unit.base_unit_seq`, `base_factor`

## 미확인 / 결정 필요
- 메뉴 복제(`POST /menus/{seq}/duplicate`, 이름은 "원본명 (복사)")가 MENU_MGMT_PLAN에 있지만 BE·FE 어디에도 구현되어 있지 않다.
- MENU_MGMT_PLAN에는 메뉴 삭제 전 확인 창이 있다고 되어 있지만 현재 코드에는 없다.
- 메뉴 삭제 시 지난 주문·예약·템플릿 참조를 막을지, 비활성화만 허용할지 결정되지 않았다(MNU-006). 예약 템플릿에 삭제된 메뉴가 남으면 자동 생성 예약에 어떤 영향이 있는지도 확인하지 않았다.
- 축약 필수 여부와 가격 0 허용 여부가 FE(축약 필수, 가격 > 0)와 BE(축약 선택, 가격 ≥ 0)에서 다르다.
- 메뉴·매장 카테고리를 관리하는 화면(`pages/master/MenuCtgsPage.vue`, `StoreCtgsPage.vue`)은 있지만 MasterPage 탭에 연결되어 있지 않고, BE에는 쓰기 API가 없다.
