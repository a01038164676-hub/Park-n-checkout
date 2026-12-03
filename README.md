# Park N Checkout (PNC)

자연어로 주차장을 찾고, 자리를 확실히 선점하고, 초과 요금까지 자동으로 정산하는 주차 예약 서비스.
팀: 조우현(팀장, 인증·결제·회원), 김상윤(공통·검색·예약)

- Java 17+ / Spring Boot 3.4 / Spring Security(JWT) / Spring Data JPA
- DB: H2 파일 DB(기본, 설치 불필요) 또는 MySQL 8
- 외부 연동: 네이버 지도(Maps JS v3, Geocoding), 토스페이먼츠 자동결제(빌링), Gemini 3.5 Flash Function Calling,
  전국주차장정보표준데이터, 한국교통안전공단 주차정보 API
- 프론트: `src/main/resources/static` (별도 빌드 없이 서버가 같이 띄움)

---

## 1. IntelliJ 에서 실행하기

1. IntelliJ > **Open** > 이 폴더(`park-n-checkout`) 선택 > "Trust Project".
   Gradle 프로젝트로 자동 인식되어 의존성을 내려받습니다 (첫 실행 2~5분).
2. **File > Project Structure > Project > SDK** 를 JDK 17 이상(17/21)으로 지정합니다.
3. 상단 실행 구성에서 **PNC (local H2)** 를 선택하고 ▶ 실행. (또는 **PNC (Gradle bootRun)**)
   (실행 구성이 안 보이면 `src/main/java/com/pnc/PncApplication.java` 의 ▶ 버튼으로 실행해도 됩니다.)
4. 브라우저에서 http://localhost:8080 접속 → 초기 화면에서 **회원가입** 후 **로그인**.
   (휴대폰 폭에 맞춘 모바일 웹입니다. PC 에서는 가운데에 휴대폰 폭으로 보입니다. Chrome 개발자 도구의 기기 모드로 보면 실제 휴대폰처럼 보입니다.)

첫 실행 시 자동으로 일어나는 일:
- 공통 코드와 장소 35곳(강남역·홍대입구역·서울대병원 등 실제 좌표, 장소 이름 검색의 기준점)이 들어갑니다.
- **샘플(더미) 주차장은 만들지 않습니다.** 주차장은 공공데이터(서버 시작 시 자동 동기화, 1~5분) 또는 DBeaver 로 직접 넣은 데이터만 씁니다.
  예전 버전이 만든 샘플 주차장은 서버 시작 시 자동으로 지워집니다(예약이 걸린 것은 남김 → `db/remove-sample-data.sql` 로 완전 삭제).
- 테스트(`./gradlew test`)용 주차장은 `src/test/.../support/TestParkingLots` 가 테스트 DB 에만 만듭니다.
- 백그라운드에서 **전국주차장정보표준데이터** 를 최대 20,000건 내려받아 `parking_lot` 에 적재합니다(로그에 `[동기화]` 로 진행 표시).

> `pnc-secret.yml`(API 키, DB 비밀번호)은 `.gitignore` 에 등록되어 있습니다. GitHub 에 올리지 말고 팀원에게는 Discord DM 으로 전달하세요.

### 실행 오류: `Could not find or load main class com.pnc.PncApplication`
위에서부터 순서대로 확인하세요.
1. **프로젝트 경로에 한글·공백·특수문자가 있는 경우** (예: `C:\Users\홍길동\OneDrive\바탕 화면\...`)
   → 프로젝트 폴더를 `C:\dev\park-n-checkout` 처럼 영문 경로로 옮기고, IntelliJ 에서 그 폴더를 다시 Open 하세요.
2. **폴더가 이중으로 풀린 경우** (`park-n-checkout\park-n-checkout`)
   → Project 창 최상단에 `build.gradle` 이 바로 보이는 안쪽 폴더를 Open 해야 합니다.
3. **Gradle 동기화가 실패한 경우** (Build 창에 빨간 오류, `src/main/java` 폴더가 파란색이 아님)
   → Settings > Build, Execution, Deployment > Build Tools > Gradle 에서 **Gradle JVM 을 17 또는 21** 로 지정
   (JDK 25 는 이 프로젝트의 Gradle 8.14 로 실행되지 않습니다) → Gradle 창의 🔄(Reload) 클릭.
4. 그래도 안 되면 **Build > Rebuild Project** 후 다시 실행하거나, 실행 구성 **PNC (Gradle bootRun)** 으로 실행하세요
   (IntelliJ 클래스패스를 거치지 않고 Gradle 이 직접 실행).

## 1-0. PC 웹사이트 화면

브라우저 폭이 900px 이상이면 PC 웹사이트 배치로, 그보다 좁으면 기존 모바일 배치로 자동 전환됩니다 (`css/style.css` 의 `@media (min-width: 900px)` 블록).

- 하단 탭바가 상단 메뉴(로고 + 홈 / 나의 예약 / 설정 + 로그아웃)로 바뀝니다.
- 메인 화면 맨 위: **로고(왼쪽) · 검색창(가운데) · 나의 예약/설정/로그아웃(오른쪽)**. 휴대폰에서는 검색창이 지도 위쪽에 있습니다.
- 검색창을 누르면 **최근 검색어**(최대 10개, 이 브라우저에만 저장)가 나옵니다. 글자를 치면 걸러지고, ↑↓·Enter 로 고를 수 있으며, X 로 하나씩, [전체 삭제]로 모두 지울 수 있습니다. AI 검색으로 찾은 기록에는 AI 표시가 붙고 다시 누르면 AI 검색으로 실행됩니다.
- 검색하면 결과가 **왼쪽 패널에 목록**으로 올라옵니다 (이름 / 1시간·종일 요금 / 거리 / 구분·주소 / 운영 중·종료 시각 / 전화 / 면수, 오른쪽 [예약] [경로] 버튼). [경로]는 카카오맵 길찾기를 새 창으로 엽니다. 목록을 누르면 같은 패널에 상세가 열리고, X 로 목록에 돌아옵니다.
- **AI 검색은 반드시 3단계 순서로 진행합니다** (각 단계는 앞 단계 결과만 받아 걸러냄, `parking/AiSearchService`).
  1. **키워드**: LLM(Gemini)이 문장에서 핵심 키워드를 뽑습니다. 예) "용산역 주변에 저렴한 주차장" → `용산역` · `저렴한` · `주차장`. 키워드를 조건으로 바꿔 **전체 주차장 중 조건에 맞는 곳**을 찾습니다.
     - 조건: 공영 / 민영(민간·사설), 무료 / 유료, 1시간 요금 상한(예: 3천원 이하), 대형차·SUV 가능, 노상 / 노외 / 부설, 24시간 운영, 앱 예약 가능(자리 여유·빈자리), 주차장 이름·운영사(예: 하이파킹).
     - "무료 제외", "공영 말고", "민영 빼고" 같은 부정 표현은 반대 조건으로 읽습니다. "대형마트"는 차종이 아닙니다.
     - Gemini 가 준 값이 우선이고, Gemini 가 비워 둔 값만 문장에서 직접 읽어 채웁니다. Gemini 를 쓸 수 없으면 같은 규칙으로 문장을 직접 분석합니다(안내에 "기본 분석" 표시).
  2. **반경 1km**: 1단계 결과 중 위치 키워드(용산역) 기준 **반경 1,000m** 안의 주차장만 남깁니다. "내 주변"처럼 위치를 말하지 않으면 지금 지도 가운데가 기준입니다. 위치를 말했는데 못 찾으면 엉뚱한 곳을 검색하지 않고 "'○○' 위치를 찾지 못했습니다"라고 알립니다.
  3. **정렬 (사용자 선택)**: 검색 결과 제목 오른쪽의 정렬 메뉴에서 고릅니다. 1·2단계를 통과한 주차장의 **순서만** 바뀝니다(다시 검색하지 않음, 고른 정렬은 기억).
     - **AI 추천순** (기본): 문장에서 읽은 의도대로. "저렴한/싼/가성비" → 저렴한 순, "가까운/걸어서" → 거리순, "자리 많은/여유" → 앱 예약 가능 자리 많은 순, 언급이 없으면 요금과 거리를 반반 섞은 점수 순.
     - **거리순**: 가까운 순 (같은 거리면 저렴한 순)
     - **저렴한순**: 무료 → 1시간 요금 낮은 순 → 하루 요금만 있는 곳 → 요금 정보 없는 곳 (같은 요금이면 가까운 순)
     - **높은가격순**: 1시간 요금 높은 순 → 하루 요금만 있는 곳 → 무료 → 요금 정보 없는 곳
     - 키워드 검색·[이 위치에서 검색] 결과에도 거리순 / 저렴한순 / 높은가격순 메뉴가 있습니다 (AI 추천순은 AI 검색에만).
     - API: `POST /parking/search/ai` 에 `"sort": "AI" | "DISTANCE" | "PRICE_ASC" | "PRICE_DESC"` (없으면 AI). 응답의 `aiOrder` 는 AI 추천 순서(lotId), `aiBasis` 는 그 기준. 1km 안 결과는 최대 300곳까지 보냄.
  - **AI 분석 안내 박스**(`키워드 …` / `① 조건 (N곳) → ② 용산역 1km (M곳) → ③ 고른 정렬`)와 검색 결과 제목 아래 설명 줄(`3곳 · 강남역 1km 안 · AI 추천 기준 …`)은 배포 버전에서 **숨김**입니다 (`application.yml` 의 `pnc.ui.show-ai-note: false`, 키워드·이 위치 결과의 설명 줄도 같이 숨김).
    - 개발 중 분석 결과를 눈으로 보고 싶으면 `true` 로 바꾸거나 실행 옵션 `--pnc.ui.show-ai-note=true` (IntelliJ 실행 구성의 Program arguments) 를 주세요. 서버만 다시 시작하면 됩니다.
    - 숨김 상태에서는 검색 중에 검색 버튼이 도는 원으로 바뀌고, "조건에 맞는 주차장이 없음" · "위치를 찾지 못해 지도 위치 기준" 같은 안내는 화면 아래 알림으로 잠깐 나옵니다.
  - 키워드 검색(AI 검색을 끈 상태)은 예전처럼 장소 주변을 가까운 순으로 보여 줍니다.
- **지명 → 좌표 (`parking/LocationResolver`)**: AI 검색과 일반 검색이 함께 씁니다. LLM 은 문장에서 장소 이름(글자)만 뽑고, 좌표는 서버가 아래 순서로 찾습니다.
  1. 미리 넣어 둔 장소 목록 (강남역·코엑스 등, 띄어쓰기 무시)
  2. **네이버 지역 검색** - "서울시청", "경복궁", "대구 반월당" 같은 장소 이름 (주소처럼 생긴 입력은 3번을 먼저)
  3. 네이버 Geocoding - "세종대로 110" 같은 주소
  4. 공공데이터 주차장의 **위도·경도** - 이름이나 주소에 그 말이 들어간 주차장 위치 ("대구 반월당" → 주소에 '대구'가 있고 이름에 '반월당'이 있는 주차장)
  - 같은 이름이 여러 곳(롯데월드 서울/부산 등)이면 지금 보고 있는 지도와 가까운 곳, 앞에 지역명("서울 롯데월드")이 있으면 그 지역을 고릅니다.
  - 찾은 결과는 6시간 동안 기억해 같은 검색은 API 를 다시 부르지 않습니다.
  - 2번은 `pnc-secret.yml` 의 `pnc.naver-search.client-id / client-secret` 가 있어야 동작합니다 (아래 "API 키" 표 참고). 비어 있으면 1·3·4번으로만 찾습니다.
- **즐겨찾기 (별)**: 검색창 바로 오른쪽 ☆ 버튼을 누르면 아래로 **즐겨찾기 목록**이 열리고, 저장한 순서대로(1, 2, 3 …) 나옵니다. 항목을 누르면 지도가 그 주차장으로 이동하고 상세가 열립니다. 목록의 별을 누르면 빠집니다.
  - 검색 결과 카드의 `총 52면 · 앱 예약 10면 · 대형차 가능` 줄 오른쪽 끝, 그리고 주차장 상세 제목 옆에 별이 있습니다. 누르면 저장(노란 별) / 다시 누르면 해제.
  - 서버(DB `favorite` 테이블)에 저장되므로 다른 PC·브라우저에서 로그인해도 그대로입니다. 회원·비회원 모두 사용 가능, 1인당 최대 100곳.
- **검색 결과 유지**: AI·키워드 검색 결과는 지도를 움직이거나 창 크기가 바뀌어도(절전 해제 포함) 그대로 남습니다. 새로고침·PNC 재시작 후에도 12시간 동안은 같은 결과가 다시 표시됩니다(이 브라우저에 저장).
  - 지도를 옮기면 [이 위치에서 검색] 버튼이 나오고, 누르면 AI 검색 결과가 해제되고 지금 지도 위치의 주차장이 나옵니다. 목록의 X 를 눌러도 해제됩니다.
  - 목록 아래 **지도 이동 시 결과 업데이트**는 [이 위치에서 검색] 결과에만 적용됩니다(체크 상태는 기억됨).
- 로그인·회원가입·찾기 화면은 가운데 카드(520px), 예약 화면은 760px 2열 입력, 나의 예약·과거예약조회·설정은 1080px 폭의 2열 배치입니다.
- 파일을 교체한 뒤에는 브라우저에서 Ctrl+F5 로 강력 새로고침해야 새 CSS/JS 가 적용됩니다.

## 1-1. 화면 흐름 (기획안 플로우차트 기준)

| 화면 | 파일 | 뒤로가기 / 이동 |
|---|---|---|
| 초기 화면 (회원가입 · 로그인) | `index.html` | 로그인 상태면 바로 메인으로 |
| 로그인 | `login.html` | ← 초기 화면. 실패 시 "아이디 또는 비밀번호가 틀리거나 등록되지 않았습니다." → 입력창 비움 |
| 아이디 및 비밀번호 찾기 | `find.html` | ← 로그인, 오른쪽 아래 [로그인화면] |
| 아이디 찾기 → 아이디 조회 | `find-id.html` | 이름·이메일 → [코드 보내기] → 코드 [확인] → 오른쪽 아래 [확인] |
| 비밀번호 찾기 → 새 비밀번호 생성 | `find-pw.html` | 이름·아이디 → 가입 이메일 코드 확인 → 새 비밀번호 [중복확인] → [새 비밀번호 생성] |
| 회원가입 | `signup.html` | 왼쪽 아래 [뒤로가기] → 로그인, 오른쪽 아래 [생성]. 중복이면 메시지 후 전체 초기화 |
| 메인 (지도 + 검색 + 하단 탭) | `main.html` | 처음 한 번만 자동으로 주차장 표시, 지도를 움직이면 상단에 [이 위치에서 검색] 버튼 → 누르면 보이는 영역의 주차장 표시(AI·키워드 검색 결과는 이 버튼을 누를 때까지 유지). 마커는 [1시간] 요금 카드(요금 정보 없으면 P). 하단 탭: 홈 / 나의 예약 / 설정. 주차장 아이콘 → 아래에서 상세 화면, 왼쪽 아래 캘린더(월·일 → 적용), 오른쪽 아래 [예약하기] |
| 예약 | `reserve.html` | 선불이면 [정산하기], 후불이면 [예약하기]. 결제 정보: 등록 카드 / 현장결제(후불만) / 결제수단 추가 |
| 정산 완료 · 예약 완료 · 결제 오류 · 예약 실패 | `reserve.html` 안 | 완료: [메인화면] / 실패: [뒤로가기](입력값 유지) · [취소](메인) |
| 나의 예약 | `my.html` | ← 메인. 들어오면 진행 중·예정 예약이 바로 보임(없으면 비어 있음), 예약 취소, 출차 정산, 아래 [과거예약조회] |
| 과거예약조회 | `my-history.html` | ← 나의 예약. 출차 완료·취소한 예약(바로), 그 밖에는 이용 종료 후 6시간이 지난 예약. [선택] → 왼쪽 [취소], 오른쪽 [전체선택], 맨 아래 [삭제] |
| 설정 | `settings.html` | 내 정보 수정, 차량 정보, 결제수단 관리, 비밀번호 변경, 지도 연결 진단, 로그아웃 |
| 지도 연결 진단 | `map-check.html` | 로그인 없이 열 수 있음 |
| 비회원 예약 (API 명세서의 비회원 인증) | `guest.html` | 초기 화면 아래 링크 |

기획안과 일부러 다르게 만든 부분:
- **비밀번호 찾기에 이메일 코드 확인을 한 단계 추가했습니다.** 이름+아이디만 맞으면 새 비밀번호를 만들 수 있으면, 남의 이름과 아이디만 알아도 비밀번호를 바꿀 수 있기 때문입니다.
- **새 비밀번호 "중복확인"은 다른 회원의 비밀번호와 비교하지 않습니다.** 비밀번호는 암호화(BCrypt)되어 저장되어 비교할 수 없고, "다른 사람이 쓰는 비밀번호"라고 알려주면 그 자체가 남의 비밀번호를 알려주는 셈이라서, 대신 규칙(영문+숫자 8~20자)과 "지금 비밀번호와 같은지"를 확인합니다.
- **회원가입의 결제수단:** 카드는 계정이 있어야 등록할 수 있어서, [생성] → "성공적으로 생성되었습니다" → 토스페이먼츠 카드 등록 창 → 로그인 화면 순서입니다. 토스페이·카카오페이 자동결제는 가맹점 계약이 필요해 목록에만 표시(선택 불가)했습니다.
- 차종은 기획안의 경차/소형/중형/대형/기타에 친환경 할인을 위한 **전기·친환경차**를 더했습니다.

## 1-2. 메인 지도가 비어 보일 때

이전 버전은 지도 인증이 실패해도 안내 문구가 **지도 레이어 뒤에 깔려서** 빈 회색 화면만 보였습니다. 지금은
① 공식 방식(`callback` 파라미터)으로 지도 준비를 기다리고 ② 인증 실패·지도 그림 미수신을 감지해 지도 위에 원인을 표시하며
③ 설정 > **지도 연결 진단**(`/map-check.html`)에서 실제로 지도를 띄워 보고 어디서 막혔는지 알려줍니다.

**진단은 정상인데 메인 화면만 비어 있던 문제(수정됨):** 네이버 지도는 지도 칸(`#map`)에 `position: relative` 를 직접 넣습니다.
이전 버전은 `#map` 자체를 `position: absolute; inset: 0` 으로 크기를 잡아서, 지도가 만들어지는 순간 높이가 0 이 되어 사라졌습니다.
지금은 바깥 칸(`.map-wrap`)이 크기를 정하고 `#map` 은 100% 로 채우며, 그래도 높이가 0 이면 `mapkit.js` 가 자동으로 바로잡습니다.

진단 결과별 조치:
- **인증 거부 / 지도 그림 없음** → NCP 콘솔 > Maps > Application 에서 Dynamic Map 체크, Web 서비스 URL 에 **포트 없이** `http://localhost` 등록(`127.0.0.1` 로 접속하면 `http://127.0.0.1` 도 따로 등록, 네이버 클라우드 공식 문제 해결 가이드: 포트·경로가 들어가면 인증 오류), Client ID 가 그 Application 의 것인지 확인. 저장 후 몇 분 기다리기.
- **다른 인증 방식(ncpClientId)으로는 성공** → `application.yml` 의 `pnc.naver.map-key-param: ncpClientId` 로 바꾸고 서버 재시작.
- **스크립트를 못 받음** → 학교/회사 방화벽, 광고 차단 확장 프로그램 확인.
- **Google 지도로 바꾸기** → `pnc-secret.yml` 의 `pnc.google.maps-key` 에 키를 넣고 `application.yml` 의 `pnc.map.provider: google` 로 바꾼 뒤 재시작.

## 1-3. 아이디/비밀번호 찾기 메일

기본값은 **개발 모드**(`pnc.mail.dev-mode: true`)라서 메일 서버 없이도 화면에 인증코드가 표시됩니다(시연용).
실제 메일을 보내려면 `pnc-secret.yml` 맨 아래 `spring.mail` 주석을 풀고 Gmail 주소와 **앱 비밀번호**(Google 계정 > 보안 > 2단계 인증 > 앱 비밀번호)를 넣으세요.
실제 서비스처럼 화면에 코드를 숨기려면 `pnc.mail.dev-mode: false`.

## 2. 외부 API 콘솔에서 해야 할 설정 (코드로는 해결할 수 없는 부분)

| 서비스 | 해야 할 일 |
|---|---|
| 네이버 API HUB (장소 이름 검색) | 2026-07-31 부터 검색 API 신규 키는 developers.naver.com 이 아니라 **네이버 클라우드 콘솔의 NAVER API HUB** 에서 발급합니다. 콘솔 > Services > Application Services > **NAVER API HUB** > 이용 신청(약관 동의) > **Application 등록**에서 **검색 > 지역** 선택 > 인증 정보의 Client ID / Client Secret 을 `pnc-secret.yml` 의 `pnc.naver-search.client-id`, `client-secret` 에 입력 후 서버 재시작. 지도(Maps) 키와 **다른 키**입니다. 현재 무료(한시적, 유료화 시 공지 예정). 넣지 않아도 실행은 되지만 "서울시청" 같은 장소 이름은 공공데이터 주차장 이름으로만 찾습니다. |
| 네이버 클라우드(NCP) | Console > Maps > Application 에서 **Dynamic Map**, **Geocoding** 을 체크하고, **Web 서비스 URL** 에 **포트 없이** `http://localhost`, `http://127.0.0.1` 을 등록 (`:8080` 을 붙이면 인증 오류). 등록하지 않으면 지도 대신 "인증 실패" 안내가 뜨고 검색 목록으로만 동작합니다. |
| 공공데이터포털 | 같은 인증키로 **전국주차장정보표준데이터(15012896)** 와 **한국교통안전공단_주차정보 제공 API(15099883)** 모두 활용신청 상태인지 확인. 승인 직후에는 1~2시간 동안 `SERVICE_KEY_IS_NOT_REGISTERED` 가 날 수 있습니다. |
| 토스페이먼츠 | 개발자센터의 **API 개별 연동 키(test_ck / test_sk)** 를 사용합니다. 자동결제(빌링)는 테스트 키로는 바로 동작하고, 실제 운영 전환 시에만 별도 계약이 필요합니다. |
| Gemini | AI Studio 키(AQ. 형식)를 그대로 사용. `gemini-3.5-flash` 는 현재 `gemini-3.6-flash` 로 자동 라우팅되며, 실패 시 서버가 fallback 모델 → 규칙 기반 파서 순으로 대체합니다. |

### 공공데이터(주차장 정보)가 안 보일 때

#### 공공데이터 연결 진단 프로그램 (서버를 켜지 않고 단독 실행)
IntelliJ 실행 구성에서 **PNC 공공데이터 진단** 을 실행하세요 (MySQL 을 쓰면 **PNC 공공데이터 진단 (MySQL)**). 터미널에서는 `./gradlew diagnoseData`.
PNC 서버가 켜져 있어도 됩니다. DB 는 읽기만 하고 아무것도 바꾸지 않습니다.

| 순서 | 확인하는 것 | 실패하면 알려주는 것 |
|---|---|---|
| 1 | `pnc-secret.yml` 의 서비스 키 (비었는지, 인코딩/디코딩 키, 따옴표·공백) | 키 넣는 위치 |
| 2 | 전국주차장정보표준데이터 API 1건 요청 (결과코드, 전체 건수, 응답 시간) | 키 미등록(30)·활용신청 안 됨(20)·하루 한도 초과(22)·기간 만료(31)·IP 제한(32) 등 원인별 조치 |
| 3 | 네트워크 (api.data.go.kr / apis.data.go.kr 주소 찾기, 443 포트) | DNS·방화벽·SSL(보안 프로그램) 문제 구분 |
| 4 | 1000건 속도 시험 (서버 동기화와 같은 크기), 위치 없는 건 비율 | 시간 초과 위험, 예상 동기화 시간 |
| 5 | 한국교통안전공단 실시간 잔여면 API (선택) | 활용신청 필요 여부 |
| 6 | DB: 출처별 주차장 건수, API 대비 적재율, 지역별 분포, 중복 주차장번호, 요금 정보 없음, 동기화 기록 | DB 파일 없음·잠김·버전 다름·MySQL 계정 오류 |

마지막에 **결론과 조치**를 번호로 보여 주고, `diagnostics/public-data-날짜-시각.txt` 에 같은 내용을 저장합니다(서비스 키는 가려짐). 문제가 남으면 이 파일을 공유하면 됩니다.

#### 앱 화면에서 확인
설정 > **공공데이터 연결 확인** (`/data-check.html`) 을 여세요. 서비스 키 → API 실제 응답 → DB 건수 → 마지막 동기화(끝까지 받았는지) → 실시간 잔여면 API 를 순서대로 보여 주고, [공공데이터 다시 받기] 버튼으로 백그라운드 재동기화를 할 수 있습니다.

- 전체 약 1.9만 건을 1000건씩 받습니다(1~5분). 페이지마다 3번까지 재시도하고, 한 페이지가 실패해도 다음 페이지를 계속 받습니다.
- 서버 시작 시: **끝까지 성공한 동기화 기록**(`data_sync_log` 테이블)이 없거나 30일(`pnc.public-data.resync-days`)이 지났으면 자동으로 다시 받습니다. (예전 버전은 1건이라도 있으면 건너뛰어, 첫 동기화가 중간에 끊기면 나머지가 영원히 안 들어왔습니다.)
- 공공데이터포털의 "인코딩 키"(%2B 등 포함)를 넣어도 자동으로 풀어서 사용합니다.
- 실시간 잔여면(한국교통안전공단) API 는 별도 활용신청이 필요합니다. 승인 안 돼 있어도 검색·예약은 정상 동작합니다.

외부 API 가 실패해도 서버는 멈추지 않습니다: 지도 → 목록 검색, Gemini → 규칙 기반 파서, 실시간 잔여면 → 앱 예약 현황, 공공데이터 → 이미 받아 둔 데이터로 계속 동작합니다.

## 3. DBeaver 연결

### 기본(H2 파일 DB): 서버가 연 접속 포트로 연결
DB 파일(`data/pnc.mv.db`)을 DBeaver 가 직접 열지 않습니다. PNC 서버가 이 PC 전용 접속 포트(9092)를 열어 두므로 그 주소로 붙습니다.

1. IntelliJ 에서 **PNC (local H2)** 를 실행합니다. 실행 로그에 아래 줄이 나오면 준비된 것입니다.
   ```
   [DBeaver] DB 파일 : C:\...\data\pnc.mv.db (있음)
   [DBeaver] 접속 URL: jdbc:h2:tcp://localhost:9092/pnc
   ```
2. DBeaver: 새 데이터베이스 연결 > **H2** (**H2 Embedded V.2** 선택, "V.1" 은 예전 1.4 버전이라 접속 불가) > 다음.
3. 연결 방식(Connect by)을 **URL** 로 바꾸고 `jdbc:h2:tcp://localhost:9092/pnc` 를 붙여 넣습니다.
4. 사용자 `sa`, 비밀번호는 비웁니다. 드라이버 파일 다운로드 창이 뜨면 다운로드 > 연결 테스트 > 완료.
5. 테이블은 `PNC > PUBLIC` 아래에 소문자 이름(users, parking_lot, reservation …)으로 보입니다.

PNC 서버를 끄면 DBeaver 연결도 끊깁니다(정상). 다시 서버를 켜고 DBeaver 에서 재연결하면 됩니다.

#### 연결이 안 될 때
| DBeaver / 서버 로그에 보이는 내용 | 원인 | 해결 |
|---|---|---|
| `Connection refused` / `Connection is broken` (localhost:9092) | PNC 서버가 꺼져 있음 | IntelliJ 에서 서버 실행 후 재연결 |
| 서버 로그 `[DBeaver] H2 접속 포트 9092 를 열지 못했습니다` | 서버를 두 번 실행했거나 다른 프로그램이 9092 사용 | 실행 창의 이전 실행을 모두 중지(빨간 사각형). 계속되면 `pnc-secret.yml` 에 `pnc: h2-tcp: port: 9093` 지정 후 URL 포트도 9093 으로 |
| `Database "…/pnc" not found` | URL 의 DB 이름이 틀림 | 서버 로그의 `접속 URL` 을 그대로 복사 |
| 연결은 되는데 테이블이 하나도 없음 | 예전 방식(파일 경로 직접 입력)으로 만든 연결이 다른 위치에 빈 DB 를 새로 만든 것 | 기존 DBeaver 연결 삭제 후 위 URL 로 새로 만들기. 경로를 잘못 넣어 생긴 빈 `*.mv.db` 파일은 지워도 됨 |
| `Unsupported database file version or invalid file header` | DBeaver 가 파일을 직접 열었고 드라이버 버전이 서버(2.3.232)와 다름 | 파일 경로(`jdbc:h2:file:`) 연결 대신 위 `jdbc:h2:tcp://` URL 사용 |
| 서버 시작 시 `Database may be already in use` | DBeaver 가 파일을 직접 열고 있음 | DBeaver 에서 그 연결 끊기(연결 해제) 후 서버 재시작 |
| `Wrong user name or password` | 사용자/비밀번호 | `sa` / 빈 칸 |
| DBeaver 에서 고친 값이 앱에 안 보이거나 앱이 멈춤 | DBeaver 가 수동 커밋 모드라 변경이 확정되지 않고 잠금을 잡고 있음 | 툴바의 Commit 누르기, 또는 자동 커밋(Auto-commit) 켜기 |

### MySQL 로 바꾸기
1. `src/main/resources/pnc-secret.yml` 의 `pnc-db.password` 를 본인 MySQL 비밀번호로 수정.
2. (선택) DBeaver 에서 `db/mysql-schema.sql` 실행 → ERD 와 같은 FK 포함 테이블 생성. 실행하지 않아도 서버가 테이블을 자동 생성합니다.
3. IntelliJ 실행 구성 **PNC (MySQL)** 로 실행 (`--spring.profiles.active=mysql`).
4. DBeaver: 새 연결 > **MySQL** > Host `localhost`, Port `3306`, Database `pnc`, 사용자/비밀번호는 `pnc-secret.yml` 의 `pnc-db` 값과 같게.
   `Public Key Retrieval is not allowed` 가 나오면 연결 편집 > 드라이버 속성에서 `allowPublicKeyRetrieval=true`, `useSSL=false` 로 설정.

확인용 쿼리는 `db/useful-queries.sql` 에 있습니다.

### Docker 의 MySQL 로 바꾸기 (권장: 팀원 모두 같은 DB 환경)
Docker Desktop 을 설치하고 프로젝트 폴더에서 실행합니다. 코드는 그대로이고 실행 구성만 바꾸면 됩니다.

```bash
docker compose up -d          # MySQL 8.4 컨테이너(pnc-mysql) 시작, 데이터는 pnc-mysql 볼륨에 보관
docker ps                     # pnc-mysql 이 (healthy) 가 되면 준비 완료 (처음엔 20~30초)
```

1. IntelliJ 실행 구성 **PNC (Docker MySQL)** 로 실행 (`--spring.profiles.active=docker`, 설정 파일 `application-docker.yml`).
   테이블은 서버가 자동으로 만들고, 공공데이터도 처음 실행 때 자동으로 받습니다(1~5분).
2. DBeaver: 새 연결 > **MySQL** > Host `localhost`, Port **3307**, Database `pnc`, 사용자 `pnc`, 비밀번호 `pncpass`.
   드라이버 속성에서 `allowPublicKeyRetrieval=true`, `useSSL=false`.
3. 연결 확인: 실행 구성 **PNC 공공데이터 진단 (Docker MySQL)**.

- 포트를 3307 로 연 이유: PC 에 이미 MySQL(3306)이 설치돼 있어도 부딪히지 않게.
- 비밀번호·포트를 바꾸려면 `.env.example` 을 `.env` 로 복사해서 고치세요(compose 와 앱이 같은 값을 씀).
- H2 에 있던 회원·예약은 자동으로 옮겨지지 않습니다. 새 DB 에서 다시 가입/예약하세요(공공데이터는 자동으로 다시 받음).
- 앱까지 Docker 로 실행: `docker compose --profile app up -d --build` → http://localhost:8080 .
  API 키 파일(`pnc-secret.yml`)은 이미지에 넣지 않고 실행할 때 연결합니다(`.dockerignore` 로 제외).
- 지우기: `docker compose --profile app down` (데이터 유지), `docker compose down -v` (DB 데이터까지 삭제).

### DB 비밀번호가 틀릴 때 (Access denied for user ...)
실행 방법마다 비밀번호를 읽는 곳이 다릅니다. DBeaver 도 **같은 DB 에 같은 계정**으로 붙어야 합니다.

| 실행 구성 | 접속하는 DB | 계정 / 비밀번호를 읽는 곳 |
|---|---|---|
| PNC (local H2) | 프로젝트 `data/pnc.mv.db` | `sa` / 비밀번호 없음 |
| PNC (MySQL) | PC 에 설치된 MySQL `localhost:3306` | `pnc-secret.yml` 의 `pnc-db.username` / `pnc-db.password` |
| PNC (Docker MySQL) | Docker 의 MySQL `localhost:3307` | 프로젝트 폴더 `.env` 의 `PNC_DB_USER` / `PNC_DB_PASSWORD` (없으면 `pnc` / `pncpass`). docker compose 도 같은 `.env` 를 읽습니다 |

- Docker MySQL 에 `pnc-secret.yml` 의 root 비밀번호로 붙으면 틀립니다. Docker 의 root 비밀번호는 `.env` 의 `PNC_DB_ROOT_PASSWORD` (없으면 `pncroot`) 입니다.
- 어떤 값으로 접속을 시도하는지는 실행 구성 **PNC 공공데이터 진단 (Docker MySQL)** 의 DB 항목에 나옵니다(`계정: pnc / 비밀번호 7자 ← ...`).

#### Docker DB 비밀번호 바꾸기 (또는 .env 를 바꿨더니 Access denied 가 날 때)
MySQL 컨테이너는 **처음 만들 때의 비밀번호를 계속 씁니다.** 나중에 `.env` 만 바꾸면 앱은 새 비밀번호, DB 는 옛 비밀번호라 접속이 거부됩니다.

1. 지금 DB 에 맞는 비밀번호 확인 (명령 프롬프트, 프로젝트 폴더에서):
   ```
   docker compose exec db mysql -upnc -ppncpass -e "select 1"
   ```
   `1` 이 나오면 DB 비밀번호는 `pncpass` 입니다. `.env` 의 `PNC_DB_PASSWORD` 를 이 값으로 되돌리면 바로 해결됩니다.
2. DB 비밀번호를 새 값으로 바꾸려면 (root 비밀번호도 처음 만들 때 값, 기본 `pncroot`):
   ```
   docker compose exec db mysql -uroot -ppncroot -e "ALTER USER 'pnc'@'%' IDENTIFIED BY '새비밀번호'; FLUSH PRIVILEGES;"
   ```
   그다음 `.env` 의 `PNC_DB_PASSWORD=새비밀번호` (따옴표 없이), IntelliJ 서버 재시작, DBeaver 연결의 비밀번호도 같이 변경.
3. DB 데이터를 지워도 되면 가장 간단한 방법: `docker compose down -v` → `docker compose up -d` (지금 `.env` 값으로 새로 만듦. 공공데이터는 서버 시작 시 다시 받음).

## 4. Postman

1. Postman > Import > `postman/PNC.postman_collection.json`, `postman/PNC.local.postman_environment.json`.
2. 오른쪽 위 환경을 **PNC Local** 로 선택.
3. 순서대로 실행: `1. 인증 > 회원가입` (토큰 자동 저장) → `3. 검색 > 지도 드래그 영역 주차장 조회` (lotId 자동 저장) → `5. 예약 > 후불 현장결제` (reservationId 자동 저장) → `6. 정산 > Express Pay`.
4. 카드 등록(빌링키 발급)은 토스 결제창이 필요하므로 웹 화면(설정 > 결제수단 관리 > 카드 등록, 또는 예약 화면의 "+ 결제수단 추가")에서 진행하세요.
5. `1-1. 아이디·비밀번호 찾기` 폴더는 위에서부터 순서대로 실행하면 코드(devCode)와 verifyToken 이 자동 저장됩니다.
   테스트 키 환경이므로 실제 금액은 청구되지 않습니다.

## 5. API 목록 (명세서 기준)

| 기능 | 방식 | Endpoint | 담당 |
|---|---|---|---|
| 회원 차량 정보 등록 및 관리 | POST | `/user/car` (조회 GET `/user/car`, `/user/me`) | 조우현 |
| 지도 드래그 영역 주차장 조회 | GET | `/parking/map?swLat&swLng&neLat&neLng` | 김상윤 |
| 주차장 상세 및 요금 조회 | GET | `/parking/{lotId}?date=` | 김상윤 |
| 주차장 실시간 잔여면 조회 | GET | `/parking/{lotId}/status` | 김상윤 |
| LLM 자연어 맞춤 주차장 검색 | POST | `/parking/search/ai` | 김상윤 |
| (추가) 키워드 검색 | GET | `/parking/search?keyword=` | 김상윤 |
| (추가) 즐겨찾기 | GET/POST/DELETE | `GET /favorite` (저장한 순서), `POST /favorite {"lotId"}`, `DELETE /favorite/{lotId}` (로그인 필요) | 김상윤 |
| DB 락 기반 주차면 예약 | POST | `/reservation` | 김상윤 / 조우현 |
| 예약 내역 및 상태 조회 | GET | `/reservation/{reservationId}`, `/reservation/my?scope=current\|past` | 김상윤 |
| (추가) 과거 예약 삭제 | POST | `/reservation/history/delete` | 김상윤 |
| (추가) 요금 미리보기 | GET | `/reservation/quote` | 김상윤 |
| 주차 예약 취소 및 환불 | PUT | `/reservation/{reservationId}/cancel` | 김상윤 |
| 로그인 | POST | `/auth/login` | 조우현 |
| 회원가입 및 비회원 인증 | POST | `/auth/signup` (+ `/auth/guest/sms/send`) | 조우현 |
| 토큰 재발급 | POST | `/auth/refresh` (+ `/auth/logout`) | 조우현 |
| (추가) 아이디 찾기 | POST | `/auth/find/id/code` → `/auth/find/id/verify` → `/auth/find/id` | 조우현 |
| (추가) 비밀번호 찾기 | POST | `/auth/find/pw/code` → `/auth/find/pw/verify` → `/auth/password/check` → `/auth/password/reset` | 조우현 |
| (추가) 설정 | PUT/POST | `PUT /user/profile`, `POST /user/password/check`, `PUT /user/password` | 조우현 |
| 결제 수단(빌링키) 등록 | POST | `/payment/card` (+ GET `/payment/card/prepare`, GET/DELETE `/payment/card`) | 조우현 |
| 출차 및 자동 후불 정산 | POST | `/payment/checkout` | 조우현 |
| 공통 코드 조회 | GET | `/common/code/{commTypCd}` | 김상윤 |
| (추가) 공공데이터 연결 상태 | GET | `/parking/data-status?check=true` (화면: `/data-check.html`) | 김상윤 |
| (추가) 공공데이터 다시 받기 | POST | `/admin/sync/parking/start` (백그라운드, 로그인 필요) / 기존 `/admin/sync/parking` (끝날 때까지 대기) | 김상윤 |

모든 응답 형식: `{ "success": true, "code": "OK", "message": "...", "data": { ... } }`
실패 시 `success:false` 와 `code`(예: `PARKING_FULL`, `PAYMENT_METHOD_REQUIRED`)가 옵니다.

## 6. 핵심 로직 위치

| 기획안 기능 | 파일 |
|---|---|
| DB 락 기반 오버부킹 차단 | `reservation/ReservationService.create()` + `parking/ParkingLotRepository.findByIdForUpdate()` (PESSIMISTIC_WRITE) |
| 자동 후불 정산 (Express Pay) | `payment/PaymentService.checkout()`, 초과 요금 `payment/OvertimeFee` — 주차장마다 공공데이터의 **추가단위시간/추가단위요금**으로 계산 (유예 10분). 정보가 없는 주차장만 1시간 요금에 비례 (`pnc.reservation.overtime-unit-*`) |
| 전략 패턴 복합 할인 | `payment/discount/*` (정책 추가 = `DiscountPolicy` 구현 클래스 하나 추가) |
| LLM Function Calling | `parking/external/GeminiClient`(키워드·조건 추출 스키마), `parking/AiSearchService` — **1단계** `stage1()` 키워드 조건에 맞는 주차장(전체 DB, 가벼운 조회) → **2단계** `stage2()` 위치 기준 반경 1,000m → **3단계** `stage3()` + 정렬(`aiOrder` / `nearestFirst` / `cheapestFirst` / `priciestFirst`). 응답의 `stages` 에 단계별 개수 |
| 즐겨찾기 | `favorite/*` (`Favorite` 엔티티, owner_key + lot_id 유일), 화면 `static/js/main.js` 의 즐겨찾기 부분 |
| 실시간 잔여면 보정 | `parking/external/KotsaParkingClient`, `ReservationService.checkRealtime()` |
| 같은 차량 중복예약 차단 | `ReservationService.create()` → `lockOwner()`(회원/비회원 행 잠금) → `assertNoDuplicate()`: 같은 차량 번호(공백 무시)가 같은 날 시간이 겹치는 예약(다른 주차장 포함)이 있으면 409 `DUPLICATE_RESERVATION`. 이미 생긴 중복은 `db/useful-queries.sql` 의 [중복예약 찾기] 쿼리로 확인 |
| 비회원 결제수단 자동 삭제 | `AuthService.logout()` / 비회원 인증(`guestSignup`) → `PaymentService.removeGuestMethods()`: 비회원 카드는 로그인 한 번 동안만 유지. 예약·결제에 안 쓰인 카드는 행 삭제, 이미 잡은 카드 예약이 쓰는 카드는 목록에서만 숨김(출차 자동결제는 예약에 저장된 카드로 정상 진행). 로그아웃 없이 창을 닫아도 다음 비회원 인증 때 정리 |
| 공공데이터 적재 | `admin/ParkingDataSyncService`, `admin/DataSeeder` |

ERD 대비 추가된 컬럼: `reservation.start_hour`(시간대 겹침 판단), `pay_method`, 할인/초과요금/출차 컬럼,
`parking_lot` 의 요금·면수·외부 ID 컬럼, 빌링키 저장용 `payment_method` 테이블. USER 는 예약어 충돌을 피하려고 `users` 테이블입니다.

## 7. 테스트

IntelliJ 에서 `src/test/java` 우클릭 > Run 'All Tests' (또는 `gradlew test`).
- `ReservationConcurrencyTest`: 예약 가능 1면에 20명이 동시에 예약 → 정확히 1건만 성공하는지 검증
- `PncFlowIntegrationTest`: 회원가입 → 검색 → 카드 등록(Mock) → 선불/후불 예약 → Express Pay → 취소·환불
- `AccountFlowIntegrationTest`: 회원가입 중복 → 로그인 실패 문구 → 아이디 찾기 → 비밀번호 찾기/새 비밀번호 → 설정(내 정보, 비밀번호 변경)
- `DiscountCalculatorTest`, `AiRuleParserTest`, `HourlyFeeTest`: 할인·자연어 파서·요금 환산 단위 테스트
