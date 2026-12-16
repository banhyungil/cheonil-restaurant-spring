# 음성주문 정책

> 관련 테이블: `t_voice_order_log` (생성 대상: `t_order`, `t_order_menu`) · 관련 화면: 음성주문 로그(`/voice-order-logs`, VoiceOrderLogsPage), 음성주문 파싱 예제(VoiceOrderParseExample, 검증용) · 최종 갱신: 2026-12-06

## 개요

녹음된 주문 음성을 STT(Whisper 1차, Google 2차)로 텍스트화하고, LLM(claude CLI)이 매장/메뉴 사전과 매칭해 구조화한 뒤, 엄격한 검증을 통과한 경우에만 주문을 자동 생성한다.
전화를 받으며 자동 접수하는 시나리오를 전제로 하므로, 추측·부분 매칭은 통과시키지 않는다.
모든 시도는 원본 오디오와 함께 로그로 남겨 운영자가 재생·검증할 수 있다.

## 상태 / 생명주기

```mermaid
stateDiagram-v2
    [*] --> 녹음저장: 오디오 업로드
    녹음저장 --> Whisper: STT 1차
    Whisper --> 검증: 텍스트 있음 → LLM 파싱
    Whisper --> Google: STT 실패/빈 텍스트
    검증 --> 주문생성: 통과
    검증 --> Google: 실패
    Google --> 검증2: 텍스트 있음 → LLM 파싱
    Google --> 실패: STT 실패/빈 텍스트
    검증2 --> 주문생성: 통과
    검증2 --> 실패: 실패 (400 + 코드)
    주문생성 --> [*]: READY 주문 + 확인 멘트
    실패 --> [*]
```

어느 경로든 종료 시 로그 1건이 저장된다.

## 규칙 — 인식 / 매칭

### VOC-001 STT 는 Whisper 우선, 실패 시 Google 로 1회 재시도한다
- 규칙: Whisper 결과가 없거나(호출 실패·빈 텍스트) 파싱/검증에 실패하면 같은 오디오로 Google STT 를 시도한다. Google 도 실패하면 주문은 생성되지 않는다.
- 이유: 자체 호스팅 Whisper 로 비용 절감, 정확도 보완은 Google 로 (추정).
- 구현: BE `VoiceOrderService.createOrderFromAudio`

### VOC-002 STT 입력은 16kHz mono WAV 로 정규화하되, 실패 시 원본을 쓴다
- 규칙: 오디오를 WAV 16kHz mono 로 변환해 STT 에 보내고, 변환 실패 시 원본으로 진행한다. 저장되는 로그 오디오는 항상 원본이다. 빈 오디오는 거부된다.
- 이유: 브라우저/모바일 녹음 포맷 다양성 대응, 원본은 분쟁 검증용으로 보존.
- 구현: BE `AudioNormalizer.toWav16kMono`, `SpeechService.transcribe`

### VOC-003 Google STT 에는 활성 매장명·메뉴명(단축명 포함)을 인식 힌트로 준다
- 규칙: Google 호출 시 활성 매장명, 활성 메뉴명/단축명을 phrase 힌트로 전달한다. Whisper 에는 힌트를 주지 않는다.
- 이유: 도메인 어휘 인식률 향상. Whisper 는 프롬프트 토큰 한도가 작아 전체 사전을 담지 못함.
- 구현: BE `SpeechService.buildHints`

### VOC-004 매칭 대상은 활성 판매처 매장과 활성 메뉴뿐이다
- 규칙: LLM 에 제공하는 사전은 활성이면서 `isSale=true` 인 매장, 활성 메뉴(이름·단축명·가격)이다. 이름이 정확히 같지 않아도 가까운 이름으로 매칭하되, 추론 불가한 조각은 `unmatched` 로 돌려준다.
- 이유: 구매 전용/비활성 대상으로 주문이 생기지 않도록.
- 구현: BE `VoiceOrderService.saleStores`, `buildFullPrompt`

### VOC-005 매장/메뉴 사전이 바뀌거나 24시간이 지나면 LLM 세션을 새로 만든다
- 규칙: 매장·메뉴 사전의 해시가 바뀌거나 세션 시작 후 24시간 경과, 또는 응답 파싱 실패/세션 재개 실패 시 다음 요청부터 새 세션(전체 사전 재전송)을 사용한다. LLM 호출은 60초 제한이며 동시에 1건씩 처리된다.
- 이유: 최신 메뉴·가격 반영과 토큰 절약 양립.
- 구현: BE `VoiceOrderService.needsNewSession`, `invalidateSession`, `TIMEOUT_SECONDS`, `parseToOrder`(synchronized)

## 규칙 — 검증 (5-게이트)

### VOC-006 매칭 못한 발화 조각이 하나라도 있으면 거부한다
- 규칙: `unmatched` 가 비어 있지 않으면 `UNMATCHED_FRAGMENTS` 로 실패.
- 이유: 일부 메뉴가 누락된 채 주문되는 것 방지.
- 구현: BE `VoiceOrderService.validate`

### VOC-007 매장이 특정되지 않으면 거부한다
- 규칙: 매장 미인식(`storeSeq=null`)이면 `STORE_NOT_MATCHED` 로 실패. 매장 기본값을 추정하지 않는다.
- 이유: 잘못된 매장 앞으로 주문/정산되는 것 방지.
- 구현: BE `VoiceOrderService.validate`

### VOC-008 메뉴가 0개면 거부한다
- 규칙: 인식된 메뉴가 없으면 `NO_ITEMS` 로 실패.
- 이유: 빈 주문 방지.
- 구현: BE `VoiceOrderService.validate`

### VOC-009 활성 메뉴 사전에 없는 메뉴는 거부한다
- 규칙: LLM 이 돌려준 메뉴 번호가 현재 활성 메뉴에 없으면 `INVALID_MENU` 로 실패.
- 이유: LLM 환각(존재하지 않는 메뉴) 차단.
- 구현: BE `VoiceOrderService.validate`

### VOC-010 수량이 없거나 0 이하이면 거부한다
- 규칙: 수량 ≤ 0 이면 `INVALID_QUANTITY` 로 실패. 수량이 발화에 없으면 1개로 간주한다.
- 이유: 잘못된 수량의 주문 방지.
- 구현: BE `VoiceOrderService.validate`, `readItems` (기본값 1)

### VOC-011 검증 실패는 실패 코드와 안내 문구로 응답한다
- 규칙: 400 응답에 `code`, 사용자 안내 `message`(예: "매장명 인식 실패. 다시 말씀해주세요"), 인식된 텍스트, 파싱 결과를 포함한다. 두 STT 모두 호출 실패 시엔 일반 400 오류.
- 이유: 사용자에게 재발화 안내(TTS), 운영자 디버깅.
- 구현: BE `VoiceOrderValidationException.Code`, `GlobalExceptionHandler.voiceOrderInvalid`

## 규칙 — 주문 생성

### VOC-012 음성주문 단가는 LLM 이 아닌 메뉴 마스터 현재가를 쓴다
- 규칙: 주문 생성 시 각 메뉴의 단가는 활성 메뉴 사전의 현재 가격으로 채운다.
- 이유: LLM 의 가격 추측 방지.
- 구현: BE `VoiceOrderService.toOrderCreateReq`

### VOC-013 음성주문은 일반 주문과 동일한 생성 규칙을 따른다
- 규칙: 일반 주문 생성 로직으로 READY 주문을 만들며, 다른 화면에 SSE `order:created` 로 즉시 알려진다(주문 정책 ORD-003, ORD-023). 발화 속 요청사항은 비고(cmt)로 들어간다.
- 이유: 주문 경로와 무관하게 동일한 주방 흐름.
- 구현: BE `VoiceOrderService.createOrderFrom` → `OrderService.create`

### VOC-014 생성 성공 시 확인 멘트를 반환한다
- 규칙: "매장명 메뉴 수량, …, 비고 — 주문 완료" 형식의 확인 문구와 인식 텍스트, 사용된 STT 엔진을 응답한다.
- 이유: 통화 상대/직원에게 접수 내용을 음성으로 재확인.
- 구현: BE `VoiceOrderService.buildConfirmation`

## 규칙 — 로그 / 보존

### VOC-015 모든 음성주문 시도는 성공·실패와 무관하게 로그로 남긴다
- 규칙: 원본 오디오 파일(경로·MIME·크기), 엔진별 인식 텍스트(실패 시 실패 마커), 최종 채택 엔진·텍스트, 생성된 주문번호, 오류 메시지를 기록한다. 로그 저장 실패는 주문 결과에 영향을 주지 않는다.
- 이유: 감사/분쟁 검증/추후 학습 데이터.
- 구현: BE `VoiceOrderService.createOrderFromAudio` (finally), `VoiceOrderLogService.save` / DB `t_voice_order_log`

### VOC-016 로그와 오디오는 보존기간 경과 후 매일 자동 삭제된다
- 규칙: 매일 04:00 에 보존기간을 넘긴 로그 행과 오디오 파일을 함께 삭제한다. 보존기간은 설정값(운영 설정 기본 365일, 코드 기본 90일).
- 이유: 개인정보(음성) 최소 보관.
- 구현: BE `VoiceOrderLogService.cleanup`, `application.yaml` `voice-order.log.retention-days`

### VOC-017 운영자는 로그를 최근순으로 조회하고 원본 음성을 재생할 수 있다
- 규칙: 로그는 생성 시각 내림차순, 페이지당 최대 100건. 오디오 파일이 삭제된 로그는 재생 시 404.
- 이유: 오인식 원인 확인, 분쟁 시 원본 확인.
- 구현: BE `VoiceOrderLogController` (`MAX_PAGE_SIZE=100`) / FE `VoiceOrderLogsPage.vue`

## 미확인 / 결정 필요

- 운영 진입점: 음성 → 주문 생성 엔드포인트를 호출하는 화면은 현재 예제 페이지(`VoiceOrderParseExample`) 뿐. 실제 운영 화면/버튼 위치 결정 필요.
- 매장 판매처 재검증: LLM 이 돌려준 `storeSeq` 가 실제 활성 판매처인지 서버에서 재확인하지 않음(사전엔 판매처만 제공).
- 녹음 고지: `VoiceOrderLogService` 주석에 "매장에 녹음 고지 멘트 필수"라 되어 있으나 코드상 강제 장치 없음.
- 보존기간: 코드 기본 90일 vs 운영 설정 365일 — 정책 확정 필요.
- 오디오 크기/길이 제한: 별도 제한 없음(서버 multipart 기본값에 의존).
- 로그 조회/오디오 재생 권한: 인증·권한 제한 없음.
- 주문 메모 음성입력: 주문 작성 화면의 마이크는 STT 결과를 비고에 덧붙일 뿐 음성주문(자동 생성)과 별개 — 같은 정책 범위로 볼지 결정 필요.
