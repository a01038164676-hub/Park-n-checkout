package com.pnc.common;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력값이 올바르지 않습니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 리소스를 찾을 수 없습니다."),

    LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호가 틀리거나 등록되지 않았습니다."),
    INVALID_TOKEN(HttpStatus.UNAUTHORIZED, "유효하지 않은 토큰입니다."),
    SESSION_EXPIRED(HttpStatus.UNAUTHORIZED, "로그인 세션이 만료되었습니다. 다시 로그인해 주세요."),
    DUPLICATE_USER_ID(HttpStatus.CONFLICT, "이미 사용 중인 아이디입니다."),
    DUPLICATE_PHONE(HttpStatus.CONFLICT, "이미 가입된 전화번호입니다."),
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "이미 가입된 이메일입니다."),
    SMS_CODE_INVALID(HttpStatus.BAD_REQUEST, "인증번호가 올바르지 않거나 만료되었습니다."),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "회원 정보를 찾을 수 없습니다."),
    DUPLICATE_DATA(HttpStatus.CONFLICT, "중복되는 내용이 있습니다. 다시 작성해주세요"),
    ACCOUNT_NOT_MATCHED(HttpStatus.NOT_FOUND, "정보가 일치하지 않습니다. 다시 작성해주세요"),
    VERIFY_REQUIRED(HttpStatus.BAD_REQUEST, "이메일 인증이 완료되지 않았거나 인증 시간이 지났습니다. 처음부터 다시 진행해 주세요."),
    PASSWORD_MISMATCH(HttpStatus.BAD_REQUEST, "일치하지 않습니다. 다시 작성해주세요"),
    PASSWORD_POLICY(HttpStatus.BAD_REQUEST, "비밀번호는 영문과 숫자를 포함해 8~20자로 입력해 주세요."),
    PASSWORD_SAME_AS_OLD(HttpStatus.BAD_REQUEST, "지금 쓰고 있는 비밀번호와 같습니다. 다른 비밀번호를 입력해 주세요."),
    CURRENT_PASSWORD_WRONG(HttpStatus.BAD_REQUEST, "현재 비밀번호가 올바르지 않습니다."),
    MAIL_SEND_FAILED(HttpStatus.BAD_GATEWAY, "인증코드 메일을 보내지 못했습니다. 잠시 후 다시 시도해 주세요."),

    LOT_NOT_FOUND(HttpStatus.NOT_FOUND, "주차장을 찾을 수 없습니다."),
    LOCATION_NOT_FOUND(HttpStatus.NOT_FOUND, "검색한 위치를 찾을 수 없습니다."),

    INVALID_RESERVATION_TIME(HttpStatus.BAD_REQUEST, "예약 시간이 올바르지 않습니다."),
    PARKING_FULL(HttpStatus.CONFLICT, "선택한 시간대의 예약 가능 자리가 모두 찼습니다."),
    DUPLICATE_RESERVATION(HttpStatus.CONFLICT, "같은 차량으로 시간이 겹치는 예약이 이미 있습니다."),
    PARKING_FULL_REALTIME(HttpStatus.CONFLICT, "현재 실시간 잔여면이 없어 예약할 수 없습니다."),
    LOCK_TIMEOUT(HttpStatus.CONFLICT, "예약 요청이 몰려 처리하지 못했습니다. 잠시 후 다시 시도해 주세요."),
    RESERVATION_NOT_FOUND(HttpStatus.NOT_FOUND, "예약 내역을 찾을 수 없습니다."),
    RESERVATION_NOT_ACTIVE(HttpStatus.BAD_REQUEST, "진행 중인 예약이 아닙니다."),
    CANCEL_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "이용 시작 시각이 지난 예약은 취소할 수 없습니다."),
    ALREADY_CHECKED_OUT(HttpStatus.CONFLICT, "이미 출차 정산이 완료된 예약입니다."),

    PAYMENT_METHOD_REQUIRED(HttpStatus.BAD_REQUEST, "등록된 결제수단이 없습니다. 카드를 먼저 등록해 주세요."),
    PAYMENT_METHOD_NOT_FOUND(HttpStatus.NOT_FOUND, "결제수단을 찾을 수 없습니다."),
    PAYMENT_FAILED(HttpStatus.PAYMENT_REQUIRED, "결제에 실패했습니다."),
    CUSTOMER_KEY_MISMATCH(HttpStatus.BAD_REQUEST, "결제수단 등록 정보가 로그인 사용자와 일치하지 않습니다."),

    EXTERNAL_API_ERROR(HttpStatus.BAD_GATEWAY, "외부 API 호출에 실패했습니다."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 내부 오류가 발생했습니다.");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus getStatus() { return status; }
    public String getMessage() { return message; }
}
