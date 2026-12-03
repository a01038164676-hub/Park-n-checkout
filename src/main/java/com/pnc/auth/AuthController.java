package com.pnc.auth;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.pnc.auth.AuthDtos.CodeSendResponse;
import com.pnc.auth.AuthDtos.FindIdCodeRequest;
import com.pnc.auth.AuthDtos.FindIdRequest;
import com.pnc.auth.AuthDtos.FindIdResponse;
import com.pnc.auth.AuthDtos.FindIdVerifyRequest;
import com.pnc.auth.AuthDtos.FindPwCodeRequest;
import com.pnc.auth.AuthDtos.FindPwVerifyRequest;
import com.pnc.auth.AuthDtos.LoginRequest;
import com.pnc.auth.AuthDtos.PasswordCheckRequest;
import com.pnc.auth.AuthDtos.PasswordCheckResponse;
import com.pnc.auth.AuthDtos.PasswordResetRequest;
import com.pnc.auth.AuthDtos.VerifyResponse;
import com.pnc.auth.AuthDtos.RefreshRequest;
import com.pnc.auth.AuthDtos.SignupRequest;
import com.pnc.auth.AuthDtos.SmsSendRequest;
import com.pnc.auth.AuthDtos.SmsSendResponse;
import com.pnc.auth.AuthDtos.TokenResponse;
import com.pnc.common.ApiResponse;

import jakarta.validation.Valid;

/** 담당: 조우현 - 인증 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public ApiResponse<TokenResponse> login(@Valid @RequestBody LoginRequest req) {
        return ApiResponse.ok("로그인 성공", authService.login(req));
    }

    @PostMapping("/signup")
    public ApiResponse<TokenResponse> signup(@Valid @RequestBody SignupRequest req) {
        return ApiResponse.ok("GUEST".equals(req.memberType()) ? "비회원 인증 완료" : "회원가입 완료", authService.signup(req));
    }

    @PostMapping("/refresh")
    public ApiResponse<TokenResponse> refresh(@Valid @RequestBody RefreshRequest req) {
        return ApiResponse.ok("토큰 재발급 완료", authService.refresh(req.refreshToken()));
    }

    /** 비회원 문자 인증번호 발송 (dev-mode 에서는 응답의 devCode 로 확인) */
    @PostMapping("/guest/sms/send")
    public ApiResponse<SmsSendResponse> sendSms(@Valid @RequestBody SmsSendRequest req) {
        return ApiResponse.ok("인증번호 발송", authService.sendGuestSms(req.phone()));
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(@AuthenticationPrincipal AuthPrincipal principal) {
        authService.logout(principal);
        return ApiResponse.ok("로그아웃 완료", null);
    }

    // ------------------------------------------------------------ 아이디 찾기

    /** 이름 + 이메일 -> 1회성 인증코드 메일 발송 */
    @PostMapping("/find/id/code")
    public ApiResponse<CodeSendResponse> findIdCode(@Valid @RequestBody FindIdCodeRequest req) {
        return ApiResponse.ok("입력한 이메일로 인증코드를 보냈습니다.", authService.sendFindIdCode(req.name(), req.email()));
    }

    /** 코드 확인 -> verified=true 면 verifyToken 발급 */
    @PostMapping("/find/id/verify")
    public ApiResponse<VerifyResponse> findIdVerify(@Valid @RequestBody FindIdVerifyRequest req) {
        VerifyResponse r = authService.verifyFindIdCode(req.email(), req.code());
        return ApiResponse.ok(r.message(), r);
    }

    /** 아이디 조회 */
    @PostMapping("/find/id")
    public ApiResponse<FindIdResponse> findId(@Valid @RequestBody FindIdRequest req) {
        return ApiResponse.ok("아이디를 찾았습니다.", authService.findId(req.name(), req.email(), req.verifyToken()));
    }

    // ------------------------------------------------------------ 비밀번호 찾기

    /** 이름 + 아이디가 일치하면 가입 이메일로 인증코드 발송 */
    @PostMapping("/find/pw/code")
    public ApiResponse<CodeSendResponse> findPwCode(@Valid @RequestBody FindPwCodeRequest req) {
        return ApiResponse.ok("가입한 이메일로 인증코드를 보냈습니다.", authService.sendFindPwCode(req.name(), req.userId()));
    }

    @PostMapping("/find/pw/verify")
    public ApiResponse<VerifyResponse> findPwVerify(@Valid @RequestBody FindPwVerifyRequest req) {
        VerifyResponse r = authService.verifyFindPwCode(req.userId(), req.code());
        return ApiResponse.ok(r.message(), r);
    }

    /** 새 비밀번호 사용 가능 여부 (중복확인 버튼) */
    @PostMapping("/password/check")
    public ApiResponse<PasswordCheckResponse> passwordCheck(@Valid @RequestBody PasswordCheckRequest req) {
        PasswordCheckResponse r = authService.checkNewPassword(req.verifyToken(), req.newPassword());
        return ApiResponse.ok(r.message(), r);
    }

    /** 새 비밀번호 생성 */
    @PostMapping("/password/reset")
    public ApiResponse<Void> passwordReset(@Valid @RequestBody PasswordResetRequest req) {
        authService.resetPassword(req.verifyToken(), req.newPassword(), req.newPasswordConfirm());
        return ApiResponse.ok("성공적으로 비밀번호가 생성되었습니다.", null);
    }
}
