# 와트잇 (Watt it)

Pleos Connect(Android Automotive) 차량용 전기차 충전 도우미 앱입니다. Kotlin과 Jetpack Compose로 만든 네이티브 앱이며 WebView를 쓰지 않습니다.

## 저장소 구성

- `app/`: 차량 앱(Kotlin, Jetpack Compose). 빌드와 실행 방법은 아래 "빌드"와 "실행" 절에 있습니다.
- `server/`: 앱이 부르는 서버(Python, FastAPI)입니다. 요금 엔진, 충전 계획 API, 충전소 API가 들어 있습니다. 실행·테스트 방법은 [`server/README.md`](server/README.md), API 명세는 [`server/docs/car-api.md`](server/docs/car-api.md)에 있습니다.
- `apk/TRIO_wattit_release.apk`: 서명된 release APK. 에뮬레이터에 바로 설치할 수 있습니다.
- `third_party/pretendard/`: 앱에 넣은 글꼴의 라이선스와 글꼴을 줄이는 스크립트입니다.

## 기능

### 시동 브리핑

- 앱이 시작되면(시동 ON) 한 번, 차량 잔량과 용량으로 서버에 브리핑을 요청합니다(`POST /api/car/briefing`).
- 왼쪽에는 오늘 밤 예약 구간, 지금 요금과 싸지는 시각, 예약하면 아끼는 금액을 보여 줍니다.
- 오른쪽에는 서버가 만든 안내 문장을 한 문장씩 읽어 주고, 읽고 있는 문장을 진하게 표시합니다.
- "예약 값 보기"를 누르면 브리핑이 가정한 출발 시각으로 충전 계획 화면을 엽니다. "닫기"를 누르면 읽기를 멈춥니다.
- 기어가 P에서 다른 단으로 바뀌면 10초 뒤 화면을 닫습니다(읽기는 이어집니다). 기어를 읽을 수 없으면 자동으로 닫지 않고, "운전을 시작하면 10초 뒤 닫혀요" 문구도 보이지 않습니다.
- 차량 값을 읽지 못했거나 서버가 20초 안에 답하지 않으면 브리핑 없이 충전 계획 화면으로 넘어갑니다.

### 충전 계획 화면

- 차량에서 배터리 잔량과 배터리 용량을 읽어 서버에 충전 계획을 요청합니다. 서버는 계절·요일·시간대 요금을 따져 가장 싼 충전 구간을 계산합니다.
- 화면에 보여 주는 것
  - 언제 꽂을지 한 줄로: "오늘은 밤 10시에 꽂으세요."
  - 예약 충전 구간과 목표 충전량(80%)
  - 오늘과 내일의 시간대별 요금 그래프(좌우로 넘겨 보기). 경부하 구간, 할인 시간(있는 날), 예약 구간을 함께 표시합니다.
  - 바로 충전할 때보다 아끼는 금액
- 잔량이 이미 목표(80%) 이상이면 서버에 묻지 않고 "충전하지 않아도 돼요"를 보여 줍니다. 그래프 아래에는 앞으로 24시간 중 가장 싼 시간과 그 단가를 서버 시간별 단가에서 골라 보여 줍니다. 봄·가을 주말·공휴일에는 경부하보다 낮 할인 시간이 더 쌀 수 있어서, 경부하를 그대로 "가장 싼 시간"이라고 부르지 않습니다.
- 브리핑이 없었을 때만, 계획을 처음 받으면 서버가 만든 안내 문장을 Pleos TextToSpeech로 한 번 읽어 줍니다.
- 출발 시각은 다음 오전 8시를 기준으로 계산하고, 화면에 "내일 오전 8시 출발 기준"처럼 표시합니다.

### 목표 충전량

- "목표 충전량 정하기"를 누르면 다음 이동에 맞는 목표를 서버에 묻습니다(`POST /api/car/charge-target`).
- 전비는 차량의 충전 후 평균 전비(Pleos `getSinceChargeEvEfficiency`)를 쓰고, 0.5~20km/kWh 밖이면 보내지 않습니다.
- 거리는 내비 목적지까지 남은 거리(NaviHelper `getDestinationInfo`)를 쓰고, 경로가 없으면 운전자가 고릅니다(모름, 50~500km).
- 잔량은 기어가 P일 때만 보냅니다.
- "N%로 충전 계획 다시 계산"을 누르면 그 목표로 충전 계획을 다시 받습니다. "평소대로"를 누르면 평소 목표로 돌아갑니다.

### 돈이 새고 있어요

- 충전 중일 때 지금 충전 방식으로 새는 돈을 서버에 묻습니다(`POST /api/car/leak-check`).
- 집·회사에서는 시간대 때문에 새는 돈과 예약 충전 구간, 시간대별 요금 그래프를 보여 줍니다.
- 공공 충전기에서는 결제 방식(회원가, 로밍가, 비회원가)과 충전기(완속, 급속)를 운전자에게 묻고, 회원가와의 차이를 보여 줍니다.
- 충전 상태는 Android 표준 `EV_CHARGE_STATE`로 압니다. 이 권한(`android.car.permission.CAR_ENERGY`)은 위험 권한이라, 운전자가 "충전 중이에요"를 처음 누를 때 묻습니다.
  - 허용하면 다음부터는 충전이 시작될 때 자동으로 확인합니다. 이때는 돈이 샐 때만 화면을 띄웁니다.
  - 거부하거나 차가 이 값을 주지 않으면 "충전 중이에요" 버튼이 남고, 누를 때마다 결과를 보여 줍니다.

### 충전소

- **주변 충전소:** "충전소" 탭에서 차 주변 10km의 충전소를 가까운 순으로 보여 줍니다(`GET /api/chargers`).
  - 기본은 "지금 빈 곳만"(`available_only=true`)과 "50kW 이상"(`min_kw=50`)이고, "전부"와 "완속 포함"으로 넓힐 수 있습니다.
  - 위치는 내비 현재 위치를 먼저 쓰고, 없으면 Pleos FusedLocation의 마지막 위치를 씁니다. 위치 권한은 충전소 탭을 처음 열 때 묻습니다. 거부했고 내비 위치도 없으면 "권한 확인" 안내를 보여 줍니다.
  - 빈 충전기 수와 최고 출력은 서버가 준 그 충전소의 충전기 목록에서 그대로 셉니다. 상태가 60분 넘게 오래된 충전소는 "확인 안 됨"으로 둡니다.
  - "길 안내"를 누르면 내비에 그 충전소로 길 안내를 요청합니다(NaviHelper `requestRoute`).
- **경로 위 충전소:** "경로 위 보기"를 누르면 내비 목적지까지 가는 길의 빈 급속충전기를 찾습니다(`POST /api/car/chargers/along-route`).
  - 보내는 값: 현재 위치, 목적지, 경유지(`RoutePointType.WAYPOINT`만, 최대 50개), 도착 예상 잔량(`TripInfo.estimatedSocAtDest`), 남은 거리, 전비, 배터리 용량
  - 서버가 고른 충전소를 먼저 보여 주고, "경유지로 추가"를 누르면 내비 첫 경유지로 넣습니다(NaviHelper `addWaypoint`).
- 내비에 넣을 때 주소는 서버가 준 충전소 주소를 쓰고, 주소가 없으면 빈 문자열과 좌표, 이름으로 요청합니다. 내비가 오류를 알리면 "내비에서 직접 검색해 주세요"와 충전소 이름을 보여 줍니다.

### 절약 리포트

- 확정된 절감 기록의 달·해 합계를 보여 줍니다(`GET /api/car/savings/summary`). 고른 달을 먼저 받고, 월별 막대를 그리려고 그해의 이전 달들을 한 달씩 받습니다. "이전 달", "다음 달"과 막대로 달을 옮깁니다.
- 원인별 금액(충전 시간, 결제 방식)은 서버 `by_cause`(지금까지 전체)이고, 서버 `note`를 함께 보여 줍니다.
- **확정:** 운전자가 마지막으로 들은 계획(충전 계획, 시동 브리핑, 집 돈이 새고 있어요)의 `saving_id`를 기억합니다. 차를 P에 둘 때 잔량을 저장하고, 다음 시동 때 잔량이 그보다 올라 있으면 그 기록 하나만 확정합니다(`POST /api/car/savings/{id}/confirm`). 404·410은 버리고, 5xx·연결 실패는 백오프로 다시 보내며, 429는 `Retry-After`를 따릅니다.

### 출발 시각

- 그날(KST) 처음 P에서 벗어난 시각만 출발 기록으로 보냅니다(`POST /api/car/departures`). 앱이 운전 중에 시작됐으면 보내지 않습니다. 보내지 못한 기록은 기기에 쌓아 두었다가 다음에 보내고(하루 10건까지, 90일 안), 422는 버립니다.
- 충전 계획 화면의 "출발 시각 바꾸기"를 누르면 내일 평소 출발 시각을 서버에 묻습니다(`GET /api/car/departures/suggest`). "네"를 누르거나 10분 단위로 고른 시각으로 충전 계획을 다시 계산합니다. 서버는 이 시각을 운전자가 말한 출발로 기록합니다.

### 설정

- 충전 장소(집, 공공), 집 충전기 출력(7kW, 11kW), 집 전기 요금(저압 `self_low`, 고압 `self_high`), 평소 목표(70, 80, 90%)를 기기에 저장하고, 바꾸면 충전 계획을 다시 계산합니다.
- 차에서 읽은 값(차종, 배터리 용량, 충전 후 평균 전비)과 운전자가 정하는 권한(위치, 충전 상태)의 허용 여부를 보여 줍니다.
- "출발 기록 지우기"는 `DELETE /api/car/departures`입니다. "절약 기록 새로 시작"은 출발 기록을 지운 뒤 기기 토큰을 버려, 다음 요청부터 새 기기로 등록합니다. 둘 다 확인 창을 거칩니다.

### 숫자는 서버 계산값

시각, 금액, 잔량 %, 단가는 모두 서버가 계산하거나 차량이 알려 준 값을 그대로 표시합니다. 앱은 요금을 계산하지 않습니다. 값을 읽지 못하면 기본값이나 예시 숫자를 쓰지 않고, 무엇을 읽지 못했는지와 "다시 시도" 버튼을 보여 줍니다.

- 계산하는 중: 숫자 자리에 회색 막대만 보여 줍니다.
- 차량 잔량이나 용량을 읽지 못함: "배터리 잔량을 읽지 못했어요." 같은 안내와 "권한 확인"(앱 설정 화면), "다시 읽기". 서버에 요청하지 않습니다.
- 서버에 충전 계획 기능이 아직 없음(404): "서버 준비 중이에요."
- 연결 실패, 시간 초과(연결 8초, 응답 15초), 서버 오류(5xx): "지금은 계산할 수 없어요."와 "다시 시도"
- 서버에 닿지 않을 때는 화면이 열려 있는 동안만 자동으로 다시 시도합니다. 첫 대기 30초, 실패할 때마다 두 배, 최대 30분이고 실제 대기는 0부터 그 값 사이에서 무작위로 고릅니다(full jitter). 앱이 백그라운드로 가면 멈춥니다.
- 서버가 이유를 들어 거절한 요청(422)은 다시 보내지 않습니다.

### 기기 토큰

- 처음 실행할 때 서버에서 기기 토큰을 한 번 받습니다(`POST /api/car/devices`). 개인정보는 보내지 않습니다.
- 토큰은 Android Keystore의 앱 전용 AES-256-GCM 키로 암호화해 `noBackupFilesDir`에 저장합니다. 자동 백업에 들어가지 않습니다.
- 저장한 토큰을 읽을 수 없으면(키 없음, 파일 손상) 파일을 지우고 다시 받습니다. 받지 못하면(오프라인, 발급 한도) 토큰 없이 계산하고 다음 요청 때 다시 시도합니다.
- 충전 계획과 브리핑 요청에 `Authorization: Bearer`로 붙입니다. 토큰은 로그에 남기지 않습니다.

## 개발 환경

- 에뮬레이터: Pleos Connect 2.1.0 시스템 이미지 (Android 14, API 34)
- minSdk 28, targetSdk 34, compileSdk 34
- Gradle 8.11.1 (wrapper 포함), Android Gradle Plugin 8.7.3, Kotlin 2.0.21, JDK 17

## 화면 규격

Pleos 문서 [폼 팩터 테스트 가이드](https://document.pleos.ai/docs/pleos-only/app-test-guide/form-factor-test-guide)의 FormFactorConsole 가상 디스플레이를 기준으로 맞췄습니다. 아래 dp·DPI·px 값은 그 문서의 화면 캡처에 적힌 값입니다.

- **기준: 가로형 차량 디스플레이 (14.6인치 Landscape 폼팩터)**
  - 프리셋 "Connect-S · 14.6" · 200 DPI · 2048 × 1152", 테스트 화면 크기 1360 × 948 dp (200 DPI, 1700 × 1185 px)
  - 충전 계획과 요금 그래프를 좌우로 나란히 놓습니다.
- **세로 (12.9인치 Portrait 폼팩터)**
  - 프리셋 "Connect-S · 12.9" · 160 DPI · 1920 × 1080", 테스트 화면 크기 628 × 855 dp (160 DPI, 628 × 855 px)
  - 충전 계획을 위에, 요금 그래프를 아래에 쌓고 세로로 스크롤합니다. 상단 칩 4개는 제목 아래 한 줄에 같은 폭으로 놓습니다.
- **배치 기준:** 화면 폭이 1000 dp 이상이고 가로가 세로보다 길면 좌우 배치, 그 밖에는 위아래 배치입니다(`WideLayoutMinWidth`). 앱은 방향을 고정하지 않습니다.
- **렌더 확인:** 에뮬레이터가 없는 빌드 서버에서 Paparazzi(layoutlib)로 위 두 크기를 그대로 그려 확인했습니다. 가로 1700 × 1185 px @200 DPI, 세로 628 × 855 px @160 DPI입니다.
- **확인 필요:** 에뮬레이터 기본 화면(가상 디스플레이를 만들기 전 메인 디스플레이)의 해상도와 DPI는 문서에서 찾지 못했습니다. 실제 에뮬레이터에서 FormFactorConsole로 두 폼팩터를 띄워 본 적도 아직 없습니다.

## 사용 SDK와 권한

| SDK / API | 용도 | 권한 |
| --- | --- | --- |
| Pleos Vehicle 2.3.2 `EvBattery.getEvBatteryStateOfCharge` | 배터리 잔량(%) | `pleos.car.permission.CAR_ENERGY` |
| Android Automotive `CarPropertyManager` `INFO_EV_BATTERY_CAPACITY` | 배터리 용량(Wh) | `android.car.permission.CAR_INFO` |
| Android Automotive `CarPropertyManager` `INFO_MODEL` | 차량 칩에 표시할 차종 이름 | `android.car.permission.CAR_INFO` |
| Android Automotive `CarPropertyManager` `GEAR_SELECTION` | 운전 시작(P 해제) 뒤 시동 브리핑 닫기 | `android.car.permission.CAR_POWERTRAIN` |
| Pleos TextToSpeech 3.3.1 (`Mode.ON_DEVICE`) | 브리핑과 계획 안내 문장 읽기. 앱 등록이 필요 없는 온디바이스 모드 | 없음 |
| Pleos Vehicle `EvBattery.getSinceChargeEvEfficiency` | 충전 후 평균 전비(km/kWh) | `pleos.car.permission.CAR_ENERGY` |
| Android Automotive `CarPropertyManager` `EV_CHARGE_STATE` | 충전 시작 감지(돈이 새고 있어요) | `android.car.permission.CAR_ENERGY` (위험 권한, 처음 쓸 때 요청) |
| Pleos NaviHelper 3.0.5 `getDestinationInfo`, `getCurrentLocationInfo`, `requestTrip` | 목적지까지 남은 거리(목표 충전량), 현재 위치, 경유지와 도착 예상 잔량(경로 위 충전소) | `pleos.car.permission.NAVI_ROUTE` |
| Pleos NaviHelper 3.0.5 `requestRoute`, `addWaypoint` | 충전소로 길 안내, 경유지 추가 | `pleos.car.permission.NAVI_ROUTE_SEARCH` |
| Pleos FusedLocation 1.1.3 `getLastKnownLocation` | 내비 위치가 없을 때 주변 충전소 위치 | `pleos.car.permission.FUSED_LOCATION` (위험 권한, 처음 쓸 때 요청) |
| Android Automotive `CarPropertyManager` `GEAR_SELECTION` | 그날 첫 출발(P 해제), 주차할 때 잔량 저장(절감 확정) | `android.car.permission.CAR_POWERTRAIN` |
| Android Keystore | 기기 토큰 암호화 키 | 없음 |
| 서버 API | 기기 토큰(`POST /api/car/devices`), 시동 브리핑(`POST /api/car/briefing`), 충전 계획(`POST /api/car/plan`), 시간대별 요금(`GET /api/timeline`), 목표 충전량(`POST /api/car/charge-target`), 돈이 새고 있어요(`POST /api/car/leak-check`), 주변 충전소(`GET /api/chargers`), 경로 위 충전소(`POST /api/car/chargers/along-route`), 절약 리포트와 확정(`GET /api/car/savings/summary`, `POST /api/car/savings/{id}/confirm`), 출발 기록(`POST`·`DELETE /api/car/departures`, `GET /api/car/departures/suggest`) | `android.permission.INTERNET` |

Pleos Vehicle의 배터리 용량 함수(`getEvBatteryCapacity`)와 기어 함수(`Gear`)는 SDK 소스에서 `@hide`이고 폐기 예정으로 표시되어 있습니다. 그래서 SDK 주석이 안내하는 Android 표준 속성(`INFO_EV_BATTERY_CAPACITY`, `GEAR_SELECTION`)을 씁니다. 숨김 처리되었거나 폐기 예정인 Pleos API는 쓰지 않습니다.

Pleos SDK는 공개 저장소 `https://nexus-playground.pleos.ai/repository/maven-releases/`에서 받습니다(`settings.gradle.kts`).

- 이 저장소에서는 `ai.pleos` 그룹만 받습니다.
- Gradle 배포본은 공식 SHA-256으로 확인합니다(`gradle/wrapper/gradle-wrapper.properties`).

## 실행

1. Android Studio에서 Pleos Connect 2.1.0 시스템 이미지(API 34)로 에뮬레이터(AVD)를 만들어 실행합니다.
2. release APK를 설치합니다.

   ```bash
   adb install -r apk/TRIO_wattit_release.apk
   ```

3. 앱 목록에서 "와트잇"을 엽니다. 배터리 잔량과 용량은 에뮬레이터의 Virtual Console(Energy)에서 바꿀 수 있습니다(`adb forward tcp:8088 tcp:8088` 후 `http://127.0.0.1:8088/`).

앱은 인터넷으로 서버(기본값: 운영 서버)에 연결합니다. 서버 없이 열면 "서버에 연결하지 못했어요"와 "다시 시도"가 보입니다.

## 빌드

```bash
./gradlew assembleDebug testDebugUnitTest
```

디버그 APK: `app/build/outputs/apk/debug/app-debug.apk`

### release APK

release 서명 키는 저장소 밖에 두고, 경로와 비밀번호를 환경 변수로 넘깁니다.

```bash
export WATTIT_KEYSTORE_FILE=/path/to/wattit-release.jks
export WATTIT_KEYSTORE_PASSWORD=...
export WATTIT_KEY_ALIAS=wattit
export WATTIT_KEY_PASSWORD=...
./gradlew assembleRelease
cp app/build/outputs/apk/release/app-release.apk apk/TRIO_wattit_release.apk
```

- 환경 변수가 없으면 release APK는 서명되지 않은 채로 만들어지고, debug 빌드에는 영향이 없습니다.
- release 빌드는 R8로 쓰지 않는 코드를 걷어 내고, keep 규칙 밖의 이름을 바꿉니다(난독화). 코드를 고치지는(최적화) 않습니다. Pleos SDK, JNA, Gson은 이름을 그대로 둡니다.
  - Pleos SDK의 클래스는 모두 남깁니다(`app/proguard-rules.pro`).
  - 끄려면 `-PwattitMinify=false`를 붙입니다.
- 포함하는 ABI는 `arm64-v8a`(실차, Apple Silicon 에뮬레이터)와 `x86_64`(Intel 에뮬레이터)입니다.

### 서버 주소 설정

서버 주소는 빌드할 때 `BuildConfig.API_BASE_URL`로 들어가며, 기본값은 운영 서버입니다. 다른 서버를 쓰려면 빌드 때 지정합니다.

```bash
./gradlew assembleDebug -PwattitApiBaseUrl=https://example.test
./gradlew assembleRelease -PwattitApiBaseUrl=https://example.test   # release APK도 같습니다
```

Android는 기본 설정에서 `http://` 주소를 막으므로 HTTPS 주소를 지정해 주세요.

앱과 저장소에는 비밀값(API 키, 토큰)이 들어 있지 않습니다.

## 구조

- `app/src/main/java/app/wattit/car/car`: 차량 값(잔량, 용량, 차종, 기어), TTS, Keystore 토큰 저장
- `data`: 서버 요청과 응답 모델, 기기 토큰
- `domain`: 화면 상태, 한국어 시각 표기("23:00" → "밤 11시"), 요금 그래프 라벨
- `ui`: Compose 화면

단위 테스트(`app/src/test`)는 순수 Kotlin입니다. 응답 해석(실제 서버 응답을 저장한 파일), 시각 표기, 오류 상태, 브리핑 흐름(자동 닫힘, 20초 상한), 토큰 저장·재발급, 재시도 간격을 확인하고, 차량 값이 없을 때 서버에 요청을 보내지 않는지도 확인합니다.

## 글꼴

Pretendard(SIL Open Font License 1.1)를 앱에 포함했습니다. 라이선스 전문은 `third_party/pretendard/LICENSE.txt`에 있습니다.

- 앱 크기를 줄이려고, 화면에 쓰는 4개 굵기만 넣었습니다.
- 굵기마다 KS X 1001 한글 2,350자와 영문·기호만 남겼습니다(굵기당 약 370KB).
- 이 범위 밖의 글자는 시스템 한글 글꼴로 표시됩니다.
- 글자를 줄인 글꼴은 OFL에서 수정본으로 봅니다. "Pretendard"가 예약 이름이라 글꼴 이름을 Wattit Sans로 바꿨습니다.
- 만드는 방법은 `third_party/pretendard/README.md`에 있습니다.
