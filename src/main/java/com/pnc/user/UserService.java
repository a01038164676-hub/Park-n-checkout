package com.pnc.user;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.pnc.auth.AuthDtos.PasswordCheckResponse;
import com.pnc.auth.AuthPrincipal;
import com.pnc.auth.AuthService;
import com.pnc.auth.LoginSessionRepository;
import com.pnc.auth.Guest;
import com.pnc.auth.GuestRepository;
import com.pnc.auth.User;
import com.pnc.auth.UserRepository;
import com.pnc.common.BusinessException;
import com.pnc.common.CarType;
import com.pnc.common.ErrorCode;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final GuestRepository guestRepository;
    private final LoginSessionRepository sessionRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthService authService;

    public UserService(UserRepository userRepository, GuestRepository guestRepository,
                       LoginSessionRepository sessionRepository, PasswordEncoder passwordEncoder,
                       AuthService authService) {
        this.userRepository = userRepository;
        this.guestRepository = guestRepository;
        this.sessionRepository = sessionRepository;
        this.passwordEncoder = passwordEncoder;
        this.authService = authService;
    }

    /** 설정 > 내 정보 수정 (전화번호, 이메일, 생년월일) */
    public record ProfileRequest(
            @NotBlank(message = "전화번호를 입력하세요") @Pattern(regexp = "^[0-9\\-]{9,15}$", message = "전화번호 형식 오류") String phone,
            @NotBlank(message = "이메일을 입력하세요") @Email(message = "이메일 형식이 올바르지 않습니다") String email,
            java.time.LocalDate birthDate) {
    }

    /** 설정 > 비밀번호 변경 */
    public record PasswordChangeRequest(
            @NotBlank(message = "현재 비밀번호를 입력하세요") String currentPassword,
            @NotBlank(message = "새 비밀번호를 입력하세요") String newPassword,
            @NotBlank(message = "비밀번호 확인을 입력하세요") String newPasswordConfirm) {
    }

    public record CarRequest(
            @NotBlank(message = "차량 번호를 입력하세요") @Size(max = 15) String carNumber,
            String carType) {
    }

    public record MeResponse(String memberType, String id, String name, String phone, String email,
                             String carNumber, String carType, String carTypeLabel,
                             java.time.LocalDate birthDate, java.time.LocalDate joinedAt) {
    }

    @Transactional(readOnly = true)
    public MeResponse me(AuthPrincipal p) {
        if (p.isUser()) {
            User u = userRepository.findById(p.userId()).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
            CarType t = u.getCarType() == null ? CarType.GENERAL : u.getCarType();
            return new MeResponse("USER", u.getUserId(), u.getName(), u.getPhone(), u.getEmail(),
                    u.getCarNumber(), t.name(), t.getLabel(), u.getBirthDate(),
                    u.getCreatedAt() == null ? null : u.getCreatedAt().toLocalDate());
        }
        Guest g = guestRepository.findById(p.guestId()).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        CarType t = g.getCarType() == null ? CarType.GENERAL : g.getCarType();
        return new MeResponse("GUEST", String.valueOf(g.getGuestId()), "비회원", g.getPhone(), null,
                g.getCarNumber(), t.name(), t.getLabel(), null, null);
    }

    @Transactional
    public MeResponse updateCar(AuthPrincipal p, CarRequest req) {
        CarType type = CarType.from(req.carType());
        String number = req.carNumber().trim();
        if (p.isUser()) {
            userRepository.findById(p.userId()).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND))
                    .updateCar(number, type);
        } else {
            guestRepository.findById(p.guestId()).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND))
                    .updateCar(number, type);
        }
        return me(p);
    }

    @Transactional
    public MeResponse updateProfile(AuthPrincipal p, ProfileRequest req) {
        if (!p.isUser()) throw new BusinessException(ErrorCode.FORBIDDEN, "비회원은 내 정보를 수정할 수 없습니다.");
        User u = userRepository.findById(p.userId()).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        String phone = req.phone().replaceAll("[^0-9]", "");
        String email = req.email().trim().toLowerCase();
        java.util.List<String> dup = new java.util.ArrayList<>();
        if (userRepository.existsByPhoneAndUserIdNot(phone, u.getUserId())) dup.add("전화번호");
        if (userRepository.existsByEmailAndUserIdNot(email, u.getUserId())) dup.add("이메일");
        if (!dup.isEmpty()) {
            throw new BusinessException(ErrorCode.DUPLICATE_DATA, "이미 다른 회원이 사용 중인 " + String.join(", ", dup) + "입니다.");
        }
        u.updateContact(phone, email);
        if (req.birthDate() != null) u.updateBirthDate(req.birthDate());
        return me(p);
    }

    /** 새 비밀번호 사용 가능 여부 (설정 화면의 중복확인 버튼) */
    @Transactional(readOnly = true)
    public PasswordCheckResponse checkPassword(AuthPrincipal p, String newPassword) {
        if (!p.isUser()) throw new BusinessException(ErrorCode.FORBIDDEN);
        User u = userRepository.findById(p.userId()).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        return authService.checkPassword(u, newPassword);
    }

    @Transactional
    public void changePassword(AuthPrincipal p, PasswordChangeRequest req) {
        if (!p.isUser()) throw new BusinessException(ErrorCode.FORBIDDEN, "비회원은 비밀번호가 없습니다.");
        User u = userRepository.findById(p.userId()).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        if (!passwordEncoder.matches(req.currentPassword(), u.getPassword())) {
            throw new BusinessException(ErrorCode.CURRENT_PASSWORD_WRONG);
        }
        if (!req.newPassword().equals(req.newPasswordConfirm())) throw new BusinessException(ErrorCode.PASSWORD_MISMATCH);
        PasswordCheckResponse check = authService.checkPassword(u, req.newPassword());
        if (!check.usable()) throw new BusinessException(ErrorCode.PASSWORD_POLICY, check.message());
        u.changePassword(passwordEncoder.encode(req.newPassword()));
        sessionRepository.deactivateAllOfUser(u.getUserId(), p.sessionId());   // 지금 기기 말고 다른 로그인은 해제
    }
}
