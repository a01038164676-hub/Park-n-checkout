package com.pnc.user;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.pnc.auth.AuthPrincipal;
import com.pnc.common.ApiResponse;
import com.pnc.auth.AuthDtos.PasswordCheckResponse;
import com.pnc.user.UserService.CarRequest;
import com.pnc.user.UserService.MeResponse;
import com.pnc.user.UserService.PasswordChangeRequest;
import com.pnc.user.UserService.ProfileRequest;

import jakarta.validation.Valid;

/** 담당: 조우현 - 회원 */
@RestController
@RequestMapping("/user")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    /** 내 정보 (회원/비회원 공통) */
    @GetMapping("/me")
    public ApiResponse<MeResponse> me(@AuthenticationPrincipal AuthPrincipal p) {
        return ApiResponse.ok(userService.me(p));
    }

    /** 회원 차량 정보 등록 및 관리 */
    @PostMapping("/car")
    public ApiResponse<MeResponse> registerCar(@AuthenticationPrincipal AuthPrincipal p, @Valid @RequestBody CarRequest req) {
        return ApiResponse.ok("차량 정보가 저장되었습니다.", userService.updateCar(p, req));
    }

    @GetMapping("/car")
    public ApiResponse<MeResponse> car(@AuthenticationPrincipal AuthPrincipal p) {
        return ApiResponse.ok(userService.me(p));
    }

    /** 설정 > 내 정보 수정 */
    @PutMapping("/profile")
    public ApiResponse<MeResponse> updateProfile(@AuthenticationPrincipal AuthPrincipal p, @Valid @RequestBody ProfileRequest req) {
        return ApiResponse.ok("내 정보가 저장되었습니다.", userService.updateProfile(p, req));
    }

    /** 설정 > 새 비밀번호 사용 가능 여부 */
    @PostMapping("/password/check")
    public ApiResponse<PasswordCheckResponse> checkPassword(@AuthenticationPrincipal AuthPrincipal p,
                                                            @RequestBody java.util.Map<String, String> body) {
        PasswordCheckResponse r = userService.checkPassword(p, body == null ? null : body.get("newPassword"));
        return ApiResponse.ok(r.message(), r);
    }

    /** 설정 > 비밀번호 변경 */
    @PutMapping("/password")
    public ApiResponse<Void> changePassword(@AuthenticationPrincipal AuthPrincipal p, @Valid @RequestBody PasswordChangeRequest req) {
        userService.changePassword(p, req);
        return ApiResponse.ok("비밀번호가 변경되었습니다.", null);
    }
}
