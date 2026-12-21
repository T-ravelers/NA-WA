# NA-WA API 응답 및 오류 코드 컨벤션

이 문서는 일반 JSON API의 성공·실패 응답, HTTP 상태와 오류 코드 계약을 정의합니다.
백엔드 개발자는 새 API와 도메인 오류를 구현할 때 이 계약을 사용하세요. 프론트엔드
개발자는 `success`와 `error.code`를 기준으로 응답을 처리하세요.

파일 다운로드, 스트리밍처럼 공통 JSON 형식을 사용하지 않는 응답은
[공통 형식을 사용하지 않는 응답](#공통-형식을-사용하지-않는-응답)에서 확인할 수
있습니다.

## 응답 계약

일반 JSON API는 `ApiResponse`를 사용합니다.

- API 응답 필드명은 camelCase를 사용합니다.
- HTTP 상태는 실제 요청 처리 결과에 맞게 반환합니다.
- 성공 응답에는 `data`를 사용합니다.
- 실패 응답에는 `error`를 사용합니다.
- 값이 없는 `data`와 `error`는 JSON에서 제외합니다.
- 프론트엔드는 오류 메시지가 아니라 `error.code`로 오류를 구분합니다.
- `error.message`에는 사용자에게 보여줄 수 있는 안내 문구만 작성합니다.
- 서버 내부 예외 메시지, stack trace, SQL, 개인정보와 인증 정보를 응답에 포함하지
  않습니다.

### 성공 응답

데이터가 있는 성공 응답은 다음 구조를 사용합니다.

```json
{
  "success": true,
  "data": {
    "memberId": 1,
    "nickname": "여행자"
  }
}
```

| 필드      | 타입              | 필수 | 설명              |
| --------- | ----------------- | ---: | ----------------- |
| `success` | boolean           |    O | 항상 `true`       |
| `data`    | object 또는 array |    O | API별 응답 데이터 |

Controller에서 `ApiResponse.success(data)`를 반환하세요.

```java
MemberResponse response = memberService.getMember(memberId);

return ApiResponse.success(response);
```

반환 데이터가 없지만 200 응답 본문이 필요하다면 `ApiResponse.success()`를
사용하세요.

```json
{
  "success": true
}
```

```java
return ApiResponse.success();
```

삭제 성공처럼 응답 본문이 필요하지 않다면 `204 No Content`를 사용할 수 있습니다.
204 응답에는 `ApiResponse`와 응답 본문을 사용하지 않습니다.

### 실패 응답

일반 API 실패 응답은 다음 구조를 사용합니다.

```json
{
  "success": false,
  "error": {
    "code": "MEMBER-001",
    "message": "회원을 찾을 수 없습니다."
  }
}
```

| 필드            | 타입    | 필수 | 설명                                       |
| --------------- | ------- | ---: | ------------------------------------------ |
| `success`       | boolean |    O | 항상 `false`                               |
| `error`         | object  |    O | 오류 정보                                  |
| `error.code`    | string  |    O | 프론트엔드가 오류를 구분하는 고유 코드     |
| `error.message` | string  |    O | 사용자에게 표시할 수 있는 안전한 안내 문구 |

실패 응답에는 `data`를 포함하지 않습니다. 프론트엔드는 `error.message` 문자열을
비교하지 않고 `error.code`를 기준으로 화면 이동, 재로그인과 알림 표시를
결정합니다.

## HTTP 상태 선택하기

`success` 값과 별개로 정확한 HTTP 상태를 반환하세요.

| 상태                        | 사용하는 경우                          |
| --------------------------- | -------------------------------------- |
| `200 OK`                    | 조회 또는 수정 성공                    |
| `201 Created`               | 새 리소스 생성 성공                    |
| `204 No Content`            | 응답 본문이 없는 성공                  |
| `400 Bad Request`           | 요청 형식 또는 입력값 오류             |
| `401 Unauthorized`          | 인증 정보가 없거나 유효하지 않음       |
| `403 Forbidden`             | 인증됐지만 요청할 권한이 없음          |
| `404 Not Found`             | 요청한 리소스가 존재하지 않음          |
| `405 Method Not Allowed`    | 지원하지 않는 HTTP Method 요청         |
| `409 Conflict`              | 중복 요청 또는 현재 데이터 상태와 충돌 |
| `500 Internal Server Error` | 예상하지 못한 서버 내부 오류           |

실패 응답의 HTTP 상태는 `ErrorCode`에 정의한 `HttpStatus`에서 가져옵니다.

## ErrorCode 구현하기

공통 오류 코드와 도메인 오류 코드는 `ErrorCode`를 구현합니다.

```java
public interface ErrorCode {

    HttpStatus getStatus();

    String getCode();

    String getMessage();
}
```

| 항목      | 역할                                     |
| --------- | ---------------------------------------- |
| `status`  | API 응답의 HTTP 상태                     |
| `code`    | 프론트엔드가 오류를 구분하는 고유 코드   |
| `message` | 사용자에게 노출할 수 있는 기본 안내 문구 |

Java enum 상수는 `UPPER_SNAKE_CASE`로 작성하세요.

```text
MEMBER_NOT_FOUND
DUPLICATE_EMAIL
JOURNEY_ACCESS_DENIED
```

외부 API에 반환하는 오류 코드는 별도 문자열로 관리합니다.

```text
MEMBER-001
MEMBER-002
JOURNEY-001
```

enum 상수 이름을 외부 오류 코드로 직접 사용하지 마세요.

## 오류 코드 이름 정하기

외부 오류 코드는 `{DOMAIN}-{3자리 번호}` 형식을 사용합니다.

| 도메인 | 코드 예시     |
| ------ | ------------- |
| 공통   | `COMMON-001`  |
| 인증   | `AUTH-001`    |
| 회원   | `MEMBER-001`  |
| 여행   | `JOURNEY-001` |
| 이벤트 | `EVENT-001`   |
| 탐색   | `EXPLORE-001` |
| 지도   | `MAP-001`     |
| 지갑   | `WALLET-001`  |
| 약속   | `APPOINTMENT-001` |
| 후기   | `REVIEW-001`  |
| 적재   | `INGEST-001`  |

- 같은 오류에는 항상 같은 코드를 사용합니다.
- 프론트엔드에서 다르게 처리할 오류는 코드를 분리합니다.
- HTTP 상태가 같더라도 원인이나 프론트엔드 처리가 다르면 코드를 분리할 수 있습니다.
- 외부에 공개한 코드의 문자열과 의미를 변경하지 않습니다.
- 삭제한 오류 코드 번호를 다른 오류에 다시 사용하지 않습니다.
- Java 예외 클래스 이름을 외부 오류 코드로 사용하지 않습니다.

## 공통 오류 코드 사용하기

모든 API에서 발생할 수 있고 특정 도메인에 속하지 않는 오류는
`CommonErrorCode`에 정의합니다.

| enum 상수               | 오류 코드    | HTTP 상태 | 의미                                         |
| ----------------------- | ------------ | --------: | -------------------------------------------- |
| `INVALID_INPUT`         | `COMMON-001` |       400 | 입력값이 올바르지 않음                       |
| `MALFORMED_JSON`        | `COMMON-002` |       400 | JSON 문법 오류 또는 요청 본문을 읽을 수 없음 |
| `METHOD_NOT_ALLOWED`    | `COMMON-003` |       405 | 지원하지 않는 HTTP Method 요청               |
| `PAYLOAD_TOO_LARGE`     | `COMMON-004` |       413 | 업로드 파일이 허용 크기를 초과함             |
| `INTERNAL_SERVER_ERROR` | `COMMON-999` |       500 | 예상하지 못한 서버 내부 오류                 |

회원, 여행과 지갑의 업무 규칙은 `CommonErrorCode`에 추가하지 마세요. 다음 오류는
각 도메인의 ErrorCode에 작성합니다.

```text
회원이 존재하지 않음
여행에 접근할 권한이 없음
이미 참가한 이벤트임
지갑 잔액이 부족함
```

## 도메인 오류 코드 추가하기

도메인 오류 코드는 각 도메인의 `exception` 패키지에 작성합니다.

```text
me.nawa.auth.exception.AuthErrorCode
me.nawa.member.exception.MemberErrorCode
me.nawa.journey.exception.JourneyErrorCode
me.nawa.event.exception.EventErrorCode
me.nawa.map.exception.MapErrorCode
me.nawa.wallet.exception.WalletErrorCode
```

기능을 구현하면서 실제로 필요한 오류 코드만 추가하세요. 사용하지 않는 오류 코드를
미리 만들지 마세요.

회원 도메인 오류 코드는 다음과 같이 구현할 수 있습니다.
(`DUPLICATE_EMAIL`/`MEMBER-999`는 형식을 보여주기 위한 예시일 뿐 실제 구현된 코드가
아닙니다. 실제 코드는 아래 표의 `MEMBER-001`~`MEMBER-011`을 참고하세요.)

```java
package me.nawa.member.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import me.nawa.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum MemberErrorCode implements ErrorCode {

    MEMBER_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "MEMBER-001",
        "회원을 찾을 수 없습니다."
    ),

    DUPLICATE_EMAIL(
        HttpStatus.CONFLICT,
        "MEMBER-999",
        "이미 사용 중인 이메일입니다."
    );

    private final HttpStatus status;
    private final String code;
    private final String message;
}
```

특별한 추가 데이터나 별도 처리가 없다면 `MemberNotFoundException`처럼 오류마다 예외
클래스를 만들지 않습니다. 공통 `BusinessException`을 사용하세요.

회원 도메인에는 다음 오류 코드가 실제로 구현돼 있습니다.

| enum 상수                   | 오류 코드    | HTTP 상태 | 의미                        |
| --------------------------- | ------------ | --------: | --------------------------- |
| `MEMBER_NOT_FOUND`          | `MEMBER-001` |       404 | 회원 정보를 찾을 수 없음     |
| `UNSUPPORTED_LANGUAGE`      | `MEMBER-002` |       400 | 지원하지 않는 언어           |
| `UNSUPPORTED_CURRENCY`      | `MEMBER-003` |       400 | 지원하지 않는 통화           |
| `NO_UPDATABLE_FIELD`        | `MEMBER-004` |       400 | 변경할 항목 없음             |
| `UNSUPPORTED_NATIONALITY`   | `MEMBER-005` |       400 | 지원하지 않는 국가 코드      |
| `INVALID_DISPLAY_NAME`      | `MEMBER-006` |       400 | 표시 이름 형식 오류          |
| `INVALID_PROFILE_IMAGE_URL` | `MEMBER-007` |       400 | 프로필 이미지 주소 형식 오류 |
| `ONBOARDING_FIELD_MISSING`  | `MEMBER-008` |       400 | 온보딩 필수 항목 누락        |
| `ALREADY_MERCHANT`          | `MEMBER-009` |       409 | 이미 가맹점으로 등록된 계정  |
| `APPOINTMENT_PROFILE_FORBIDDEN` | `MEMBER-010` |   403 | 같은 약속 참여자도, 모집 중 약속 참여자도 아님 |
| `WITHDRAWAL_BLOCKED` | `MEMBER-011` |   409 | 탈퇴를 막는 항목이 남아 있음 |

`PATCH /api/v1/members/me`가 `displayName`·`profileImageUrl`·`nationalityCode`·
`preferredLanguage`·`preferredCurrencyCode`를 부분 수정할 때, 그리고
`PATCH /api/v1/members/me/onboarding`이 온보딩 프로필을 저장·완료할 때 사용합니다.
언어 allow-list는 `en`, `ja`, `zh-TW`, `vi`이며 이 백엔드 목록이 정본입니다.
국적은 ISO 3166-1 alpha-2 코드만 받습니다.

`GET /api/v1/members/{memberId}/appointment-profile`은 본인 프로필을 항상 돌려줍니다.
다른 회원의 프로필은 다음 둘 중 하나일 때 돌려주고, 아니면 `MEMBER-010`을 돌려줍니다.

- 두 회원이 같은 약속에 `ACTIVE`로 함께 속해 있습니다. 결제 전(`PAYMENT_PENDING`)이거나
  취소된 약속은 이 판정에 쓰지 않습니다.
- 대상이 모집 중(`RECRUITING`) 약속에 `ACTIVE`로 속해 있습니다. 참가하기 전에 상대의
  평가를 확인할 수 있게 엽니다(#592). `FULL`은 더 참여할 수 없어 포함하지 않습니다.

대상이 없거나 활성 회원이 아니면 상태와 관계없이 `MEMBER-001`입니다.
다른 회원의 응답에는 `completionRate`·`noShowCount` 키가 없습니다(#173, #580).
요청자 자신이 정지·탈퇴 상태면 본인·타인 조회 모두 `AUTH-016`·`AUTH-017`입니다.

`DELETE /api/v1/members/me`는 탈퇴를 막는 항목이 하나라도 남아 있으면 `MEMBER-011`을
돌려줍니다. 실패 응답에는 항목 목록을 싣지 않으므로, 화면은
`GET /api/v1/members/me/withdrawal-blockers`로 남은 항목을 확인합니다. 자세한 것은
[회원 탈퇴 API](MEMBER_WITHDRAWAL_API.md)를 참고하세요.

약속 도메인에는 다음 오류 코드가 구현돼 있습니다.

| enum 상수 | 오류 코드 | HTTP 상태 | 의미 |
| --- | --- | ---: | --- |
| `APPOINTMENT_NOT_FOUND` | `APPOINTMENT-001` | 404 | 약속을 찾을 수 없음 |
| `JOIN_NOT_AVAILABLE` | `APPOINTMENT-002` | 409 | 현재 상태·기한·정원상 참여 불가 |
| `ALREADY_JOINED` | `APPOINTMENT-003` | 409 | 이미 `PENDING`/`ACTIVE`로 참여 중 (참여 취소 후 재참여는 허용) |
| `APPOINTMENT_FORBIDDEN` | `APPOINTMENT-004` | 403 | 약속 처리 권한 없음 |
| `APPOINTMENT_MEMBER_NOT_FOUND` | `APPOINTMENT-005` | 404 | 참여 정보를 찾을 수 없음 |
| `INVALID_ATTENDANCE_CONFIRMATION` | `APPOINTMENT-006` | 409 | 출석 확정 조건 불충족 |
| `CANCELLATION_NOT_AVAILABLE` | `APPOINTMENT-007` | 409 | 약속 참여 취소 조건 불충족 |
| `PAYMENT_INTEGRATION_REQUIRED` | `APPOINTMENT-008` | 409 | 약속 생성·참여·출석 확정이 모두 실제로 구현된 뒤로는 코드에만 남아있고 어디서도 던지지 않음 |
| `ATTENDANCE_NOT_ENDED` | `APPOINTMENT-009` | 409 | 활동 종료 시각 전이라 출석을 확정할 수 없음 |
| `APPOINTMENT_TIME_OVERLAP` | `APPOINTMENT-010` | 409 | 같은 여정에서 자리를 잡은 약속과 활동 시간이 겹침 |

후기 도메인에는 다음 오류 코드가 구현돼 있습니다.

| enum 상수 | 오류 코드 | HTTP 상태 | 의미 |
| --- | --- | ---: | --- |
| `REVIEW_NOT_ALLOWED` | `REVIEW-001` | 403 | 후기 작성 자격 또는 상태 조건 불충족 |
| `REVIEW_DUPLICATE` | `REVIEW-002` | 409 | 동일 회원에게 이미 후기를 작성함 |

## BusinessException 발생시키기

Service에서 비즈니스 오류를 판단하고 `BusinessException`을 발생시킵니다.

```java
Member member = memberMapper.findById(memberId);

if (member == null) {
    throw new BusinessException(MemberErrorCode.MEMBER_NOT_FOUND);
}
```

다음 규칙 위반은 Service에서 판단합니다.

- 요청한 리소스가 존재하지 않음
- 이미 등록된 정보임
- 현재 상태에서는 요청을 수행할 수 없음
- 요청한 리소스에 접근할 권한이 없음

Controller와 Mapper에서 비즈니스 오류를 결정하지 마세요. Mapper가 `null`을
반환하면 Service가 결과를 확인하고 알맞은 ErrorCode를 선택합니다.

## GlobalExceptionHandler 처리 흐름

Service에서 발생한 `BusinessException`은 Controller 밖으로 전달됩니다. Spring MVC는
`GlobalExceptionHandler`에서 처리할 메서드를 찾아 공통 실패 응답으로 변환합니다.

```text
사용자 요청
→ Controller
→ Service
→ BusinessException
→ Spring MVC
→ GlobalExceptionHandler
→ ErrorCode의 HTTP 상태, 코드와 메시지 확인
→ ApiResponse 실패 JSON 반환
```

Controller에서 비즈니스 예외를 반복해서 `try-catch`하지 마세요.

| 발생한 예외                              | 변환할 오류 코드                       |
| ---------------------------------------- | -------------------------------------- |
| `BusinessException`                      | 예외가 가진 도메인 또는 공통 ErrorCode |
| `HttpMessageNotReadableException`        | `COMMON-002`                           |
| `HttpRequestMethodNotSupportedException` | `COMMON-003`                           |
| `MultipartException`                     | `COMMON-004`                           |
| 별도로 처리하지 않은 `Exception`         | `COMMON-999`                           |

예상하지 못한 예외는 stack trace와 함께 서버 로그에 기록합니다. 클라이언트에는 실제
예외 메시지 대신 다음 응답을 반환합니다.

```json
{
  "success": false,
  "error": {
    "code": "COMMON-999",
    "message": "시스템 내부 오류가 발생했습니다."
  }
}
```

## Spring Security 예외 처리하기

Spring Security Filter의 인증·권한 예외는 Controller가 실행되기 전에 발생할 수
있습니다. 인증 기능을 구현할 때 다음 구성요소에서 공통 실패 응답으로 변환하세요.

| 구성요소                   | 처리할 응답              |
| -------------------------- | ------------------------ |
| `AuthenticationEntryPoint` | 인증되지 않은 요청의 401 |
| `AccessDeniedHandler`      | 권한이 부족한 요청의 403 |

Security에서 반환하는 오류도 `ApiResponse` 실패 구조를 사용합니다.

## 오류 응답에서 보호할 정보

API 응답에 다음 정보를 포함하지 마세요.

- Java 예외 클래스 이름과 실제 `getMessage()` 결과
- stack trace
- SQL, 테이블 구조와 데이터베이스 접속 정보
- JWT와 인증 토큰
- 비밀번호와 인증번호
- 개인정보
- 서버 내부 파일 경로

예상하지 못한 오류의 원인은 서버 로그에서 확인하세요. 로그에도 비밀번호, 토큰과
인증 헤더를 기록하지 않습니다.

## 공통 형식을 사용하지 않는 응답

다음 응답에는 공통 JSON 응답을 적용하지 않습니다.

- `204 No Content`
- 파일과 이미지 다운로드
- 바이너리 응답
- 동영상 또는 파일 스트리밍
- 서버에서 직접 렌더링하는 HTML
- 외부 서비스가 형식을 지정한 Webhook과 Callback
- Swagger와 정적 리소스

공통 형식을 사용하지 않는 API는 실제 응답 형식을 Swagger에 별도로 명시하세요.

## 프론트엔드에서 응답 처리하기

- `success`로 성공과 실패를 구분합니다.
- 성공하면 `data`를 사용합니다.
- 실패하면 `error.code`로 오류를 처리합니다.
- `error.message`는 사용자 안내 문구로 사용할 수 있습니다.
- `error.message` 문자열을 비교해 화면 로직을 분기하지 않습니다.
- 알 수 없는 오류 코드를 받으면 공통 오류 메시지나 오류 화면을 표시합니다.
- 오류 코드를 변경할 때 프론트엔드와 백엔드가 함께 검토합니다.

다음 표는 대표 응답을 빠르게 찾기 위한 참조입니다.

| 상황                      | HTTP 상태 | 응답                         |
| ------------------------- | --------- | ---------------------------- |
| 회원 조회 성공            | 200       | `success: true`, `data` 포함 |
| 회원을 찾을 수 없음       | 404       | `MEMBER-001`                 |
| 지원하지 않는 언어        | 400       | `MEMBER-002`                 |
| Event를 찾을 수 없음      | 404       | `EXPLORE-001`                |
| Place를 찾을 수 없음      | 404       | `EXPLORE-002`                |
| 탐색 항목을 찾을 수 없음  | 404       | `EXPLORE-003`                |
| 약속을 찾을 수 없음       | 404       | `APPOINTMENT-001`            |
| 약속 재참여 요청          | 409       | `APPOINTMENT-003`            |
| 후기 중복 작성            | 409       | `REVIEW-002`                 |
| 변경할 항목 없음          | 400       | `MEMBER-004`                 |
| 지원하지 않는 HTTP Method | 405       | `COMMON-003`                 |
| 업로드 파일 크기 초과     | 413       | `COMMON-004`                 |
| 예상하지 못한 서버 오류   | 500       | `COMMON-999`                 |

정산 API에서 추가로 사용하는 오류 코드는 다음과 같습니다.

| 오류 코드 | HTTP 상태 | 의미 |
| --- | ---: | --- |
| `SETTLEMENT-001` | 404 | 정산 정보를 찾을 수 없음 |
| `SETTLEMENT-002` | 409 | 현재 상태에서 정산 지급을 진행할 수 없음 |
| `SETTLEMENT-003` | 403 | 현재 사용자의 정산 부담금을 찾을 수 없음 |
| `SETTLEMENT-004` | 404 | 정산 가능한 원거래를 찾을 수 없음 |
| `SETTLEMENT-005` | 400 | 정산 생성 정보가 올바르지 않음 |
| `SETTLEMENT-009` | 409 | 같은 멱등성 키의 요청 지문이 기존 요청과 다름 |
| `SETTLEMENT-010` | 409 | 원거래가 이미 다른 정산에 사용됨 |
| `SETTLEMENT-014` | 409 | 정산 지급이 이미 다른 멱등성 키로 처리됨 |
| `SETTLEMENT-015` | 400 | 멱등성 키가 비었거나 길이 제한을 초과함 |
| `SETTLEMENT-016` | 400 | 영수증 이미지 형식이 허용 목록에 없거나 내용과 다름 |
| `SETTLEMENT-017` | 409 | 남이 올렸거나 이미 사용된 영수증을 연결하려 함 |
| `SETTLEMENT-018` | 404 | 정산에 연결된 영수증이 없거나 조회 권한이 없음 |
| `SETTLEMENT-019` | 503 | 영수증 저장소를 사용할 수 없음 |
| `SETTLEMENT-020` | 410 | 영수증 보관 기한이 지나 저장소에서 사라짐 |
| `SETTLEMENT-021` | 500 | 올라온 영수증 파일을 서버가 읽지 못함 |
| `SETTLEMENT-022` | 400 | 글자 인식이 다루지 못하는 이미지 형식(webp) |
| `SETTLEMENT-023` | 422 | 사진에서 품목을 하나도 읽지 못함 |
| `SETTLEMENT-024` | 504 | 글자 인식이 정해진 시간 안에 끝나지 않음 |
| `SETTLEMENT-025` | 503 | 글자 인식 서비스에 닿지 못했거나, 설정되지 않았거나, 알 수 없는 응답을 보냄 |
