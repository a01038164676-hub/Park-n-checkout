package com.pnc.auth;

import java.time.LocalDate;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 인증 API 요청/응답 DTO 모음 */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank(message = "아이디를 입력하세요") String userId,
            @NotBlank(message = "비밀번호를 입력하세요") String password) {
    }

    /**
     * 회원가입 및 비회원 인증 (POST /auth/signup)
     * memberType = USER  : userId, password, name, phone, email 필수
     * memberType = GUEST : phone, verificationCode 필수 (먼저 /auth/guest/sms/send 호출)
     */
    public record SignupRequest(
            @NotBlank(message = "memberType 은 USER 또는 GUEST") @Pattern(regexp = "USER|GUEST", message = "USER 또는 GUEST") String memberType,
            @Size(min = 4, max = 20, message = "아이디는 4~20자") String userId,
            @Size(min = 8, max = 50, message = "비밀번호는 8자 이상") String password,
            @Size(max = 30) String name,
            LocalDate birthDate,
            @NotBlank(message = "전화번호를 입력하세요") @Pattern(regexp = "^[0-9\\-]{9,15}$", message = "전화번호 형식 오류") String phone,
            @Size(max = 100) String email,
            @Size(max = 200) String address,
            @Size(max = 15) String carNumber,
            String carType,
            String verificationCode,
            /** 비밀번호 확인 입력값 (화면에서 보낼 때만 검사, Postman 등에서 생략 가능) */
            String passwordConfirm) {
    }

    public record RefreshRequest(@NotBlank String refreshToken) {
    }

    public record SmsSendRequest(
            @NotBlank @Pattern(regexp = "^[0-9\\-]{9,15}$", message = "전화번호 형식 오류") String phone) {
    }

    public record SmsSendResponse(String phone, long validMinutes, String devCode) {
    }

    public record TokenResponse(
            String memberType,
            String id,
            String name,
            String accessToken,
            String refreshToken,
            long expiresIn) {
    }

    // ------------------------------------------------------------ 아이디 찾기

    public record FindIdCodeRequest(
            @NotBlank(message = "이름을 입력하세요") String name,
            @NotBlank(message = "이메일을 입력하세요") @Email(message = "이메일 형식이 올바르지 않습니다") String email) {
    }

    public record FindIdVerifyRequest(
            @NotBlank(message = "이메일을 입력하세요") String email,
            @NotBlank(message = "코드를 입력하세요") String code) {
    }

    public record FindIdRequest(
            @NotBlank(message = "이름을 입력하세요") String name,
            @NotBlank(message = "이메일을 입력하세요") String email,
            @NotBlank(message = "이메일 인증을 먼저 완료해 주세요") String verifyToken) {
    }

    public record FindIdResponse(String userId, String name, LocalDate joinedAt) {
    }

    // ------------------------------------------------------------ 비밀번호 찾기

    public record FindPwCodeRequest(
            @NotBlank(message = "이름을 입력하세요") String name,
            @NotBlank(message = "아이디를 입력하세요") String userId) {
    }

    public record FindPwVerifyRequest(
            @NotBlank(message = "아이디를 입력하세요") String userId,
            @NotBlank(message = "코드를 입력하세요") String code) {
    }

    public record PasswordCheckRequest(
            @NotBlank(message = "이메일 인증을 먼저 완료해 주세요") String verifyToken,
            @NotBlank(message = "새 비밀번호를 입력하세요") String newPassword) {
    }

    public record PasswordCheckResponse(boolean usable, String message) {
    }

    public record PasswordResetRequest(
            @NotBlank(message = "이메일 인증을 먼저 완료해 주세요") String verifyToken,
            @NotBlank(message = "새 비밀번호를 입력하세요") String newPassword,
            @NotBlank(message = "비밀번호 확인을 입력하세요") String newPasswordConfirm) {
    }

    // ------------------------------------------------------------ 공통 응답

    /**
     * 인증코드 발송 결과
     * @param target     코드를 보낸 이메일 (가려서 표시, 예: ab***@gmail.com)
     * @param mailSent   실제 메일 발송 여부 (메일 서버 미설정이면 false)
     * @param devCode    개발 모드일 때만 코드 (pnc.mail.dev-mode=true)
     */
    public record CodeSendResponse(String target, long validMinutes, boolean mailSent, String devCode) {
    }

    /** 코드 확인 결과 - verified=false 여도 HTTP 200 (화면에 "일치하지 않습니다" 표시) */
    public record VerifyResponse(boolean verified, String message, String verifyToken) {
    }
}
