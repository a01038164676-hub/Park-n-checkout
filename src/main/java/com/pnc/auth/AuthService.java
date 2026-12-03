package com.pnc.auth;

import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.pnc.auth.AuthDtos.CodeSendResponse;
import com.pnc.auth.AuthDtos.FindIdResponse;
import com.pnc.auth.AuthDtos.LoginRequest;
import com.pnc.auth.AuthDtos.PasswordCheckResponse;
import com.pnc.auth.AuthDtos.SignupRequest;
import com.pnc.auth.AuthDtos.VerifyResponse;
import com.pnc.auth.EmailVerificationService.IssueResult;
import com.pnc.auth.EmailVerificationService.Purpose;
import com.pnc.auth.AuthDtos.SmsSendResponse;
import com.pnc.auth.AuthDtos.TokenResponse;
import com.pnc.common.BusinessException;
import com.pnc.common.CarType;
import com.pnc.common.ErrorCode;
import com.pnc.config.PncProperties;
import com.pnc.payment.PaymentService;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final GuestRepository guestRepository;
    private final LoginSessionRepository sessionRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtProvider jwtProvider;
    private final SmsVerificationService smsService;
    private final EmailVerificationService emailVerification;
    private final PncProperties props;
    private final PaymentService paymentService;

    public AuthService(UserRepository userRepository, GuestRepository guestRepository,
                       LoginSessionRepository sessionRepository, PasswordEncoder passwordEncoder,
                       JwtProvider jwtProvider, SmsVerificationService smsService,
                       EmailVerificationService emailVerification, PncProperties props,
                       PaymentService paymentService) {
        this.paymentService = paymentService;
        this.userRepository = userRepository;
        this.guestRepository = guestRepository;
        this.sessionRepository = sessionRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtProvider = jwtProvider;
        this.smsService = smsService;
        this.emailVerification = emailVerification;
        this.props = props;
    }

    /** 회원 로그인. 실패 시 세션을 저장하지 않습니다. */
    @Transactional
    public TokenResponse login(LoginRequest req) {
        User user = userRepository.findById(req.userId().trim())
                .orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_FAILED));
        if (!passwordEncoder.matches(req.password(), user.getPassword())) {
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        }
        LoginSession session = sessionRepository.save(
                LoginSession.forUser(UUID.randomUUID().toString(), user.getUserId(), refreshExpiry()));
        return issueTokens(new AuthPrincipal("USER", user.getUserId(), session.getSessionId()), user.getName());
    }

    /** 회원가입(USER) 또는 비회원 인증(GUEST). 성공하면 바로 로그인 토큰을 발급합니다. */
    @Transactional
    public TokenResponse signup(SignupRequest req) {
        if ("GUEST".equals(req.memberType())) {
            return guestSignup(req);
        }
        return userSignup(req);
    }

    private TokenResponse userSignup(SignupRequest req) {
        if (isBlank(req.userId()) || isBlank(req.password()) || isBlank(req.name()) || isBlank(req.email())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "회원가입에는 userId, password, name, phone, email 이 필요합니다.");
        }
        if (!PasswordPolicy.isValid(req.password())) throw new BusinessException(ErrorCode.PASSWORD_POLICY);
        if (req.passwordConfirm() != null && !req.passwordConfirm().equals(req.password())) {
            throw new BusinessException(ErrorCode.PASSWORD_MISMATCH, "비밀번호 확인이 일치하지 않습니다.");
        }
        String userId = req.userId().trim();
        String phone = SmsVerificationService.normalize(req.phone());
        String email = req.email().trim().toLowerCase();
        // 기획안: 아이디·전화번호·이메일 중 하나라도 이미 있으면 "중복되는 내용이 있습니다"
        java.util.List<String> dup = new java.util.ArrayList<>();
        if (userRepository.existsById(userId)) dup.add("아이디");
        if (userRepository.existsByPhone(phone)) dup.add("전화번호");
        if (userRepository.existsByEmail(email)) dup.add("이메일");
        if (!dup.isEmpty()) {
            throw new BusinessException(ErrorCode.DUPLICATE_DATA,
                    "중복되는 내용이 있습니다. 다시 작성해주세요 (이미 등록된 " + String.join(", ", dup) + ")");
        }

        User user = new User(userId, passwordEncoder.encode(req.password()), req.name().trim(), req.birthDate(),
                phone, email, req.address(), CarType.from(req.carType()), trimOrNull(req.carNumber()));
        userRepository.save(user);

        LoginSession session = sessionRepository.save(
                LoginSession.forUser(UUID.randomUUID().toString(), userId, refreshExpiry()));
        return issueTokens(new AuthPrincipal("USER", userId, session.getSessionId()), user.getName());
    }

    private TokenResponse guestSignup(SignupRequest req) {
        String phone = SmsVerificationService.normalize(req.phone());
        if (!smsService.verify(phone, req.verificationCode())) {
            throw new BusinessException(ErrorCode.SMS_CODE_INVALID);
        }
        // 같은 번호로 인증한 비회원이 있으면 재사용(차량정보만 갱신)
        Guest guest = guestRepository.findFirstByPhoneOrderByGuestIdDesc(phone)
                .orElseGet(() -> new Guest(phone, null, CarType.GENERAL, false));
        if (!isBlank(req.carNumber()) || !isBlank(req.carType())) {
            guest.updateCar(isBlank(req.carNumber()) ? guest.getCarNumber() : req.carNumber().trim(),
                    isBlank(req.carType()) ? guest.getCarType() : CarType.from(req.carType()));
        }
        guest.markVerified();
        guest = guestRepository.save(guest);
        // 비회원 결제수단은 한 번의 로그인 동안만 유지: 지난번에 로그아웃 없이 창을 닫았거나
        // 로그아웃 요청이 실패해 남아 있던 카드도 여기서 정리 (같은 번호로 다시 인증해도 이전 카드가 보이지 않음)
        paymentService.removeGuestMethods(guest.getGuestId());

        LoginSession session = sessionRepository.save(
                LoginSession.forGuest(UUID.randomUUID().toString(), guest.getGuestId(), refreshExpiry()));
        return issueTokens(new AuthPrincipal("GUEST", String.valueOf(guest.getGuestId()), session.getSessionId()), "비회원");
    }

    public SmsSendResponse sendGuestSms(String phone) {
        String dev = smsService.send(phone);
        return new SmsSendResponse(SmsVerificationService.normalize(phone), props.getSms().getCodeValidMinutes(), dev);
    }

    // ------------------------------------------------------------------ 아이디 찾기

    /** 이름 + 이메일 -> 인증코드 발송. 일치하는 회원이 없어도 같은 응답(가입 여부 노출 방지), 메일만 보내지 않음 */
    @Transactional(readOnly = true)
    public CodeSendResponse sendFindIdCode(String name, String email) {
        String mail = email.trim().toLowerCase();
        boolean matched = userRepository.findFirstByEmail(mail)
                .map(u -> u.getName().equals(name.trim()))
                .orElse(false);
        IssueResult r = emailVerification.issue(Purpose.FIND_ID, mail, mail, matched);
        return new CodeSendResponse(maskEmail(mail), props.getMail().getCodeValidMinutes(), r.mailSent(), r.devCode());
    }

    public VerifyResponse verifyFindIdCode(String email, String code) {
        String token = emailVerification.verify(Purpose.FIND_ID, email.trim().toLowerCase(), code);
        return token == null
                ? new VerifyResponse(false, "일치하지 않습니다. 이메일을 확인하세요", null)
                : new VerifyResponse(true, "확인되었습니다.", token);
    }

    /** 인증 완료 토큰 + 이름 + 이메일 -> 아이디 조회 */
    @Transactional(readOnly = true)
    public FindIdResponse findId(String name, String email, String verifyToken) {
        String mail = email.trim().toLowerCase();
        String verifiedEmail = emailVerification.resolve(Purpose.FIND_ID, verifyToken);
        if (!verifiedEmail.equals(mail)) throw new BusinessException(ErrorCode.ACCOUNT_NOT_MATCHED);
        User user = userRepository.findFirstByEmail(mail)
                .filter(u -> u.getName().equals(name.trim()))
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_MATCHED));
        emailVerification.consume(verifyToken);
        return new FindIdResponse(user.getUserId(), user.getName(), user.getCreatedAt().toLocalDate());
    }

    // ------------------------------------------------------------------ 비밀번호 찾기

    /** 이름 + 아이디가 DB 와 일치하면 가입 이메일로 인증코드 발송 */
    @Transactional(readOnly = true)
    public CodeSendResponse sendFindPwCode(String name, String userId) {
        User user = userRepository.findById(userId.trim())
                .filter(u -> u.getName().equals(name.trim()))
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_MATCHED));
        IssueResult r = emailVerification.issue(Purpose.RESET_PW, user.getUserId(), user.getEmail(), true);
        return new CodeSendResponse(maskEmail(user.getEmail()), props.getMail().getCodeValidMinutes(), r.mailSent(), r.devCode());
    }

    public VerifyResponse verifyFindPwCode(String userId, String code) {
        String token = emailVerification.verify(Purpose.RESET_PW, userId.trim(), code);
        return token == null
                ? new VerifyResponse(false, "일치하지 않습니다. 이메일을 확인하세요", null)
                : new VerifyResponse(true, "확인되었습니다.", token);
    }

    /**
     * 새 비밀번호 "중복확인".
     * 다른 회원의 비밀번호와 비교하는 것은 안전하지 않아서(비밀번호는 암호화 저장되고, 겹친다고 알려주면 남의 비밀번호가 노출됨)
     * 규칙(영문+숫자 8~20자)과 지금 쓰는 비밀번호와 같은지만 확인합니다.
     */
    @Transactional(readOnly = true)
    public PasswordCheckResponse checkNewPassword(String verifyToken, String newPassword) {
        String userId = emailVerification.resolve(Purpose.RESET_PW, verifyToken);
        User user = userRepository.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        return checkPassword(user, newPassword);
    }

    @Transactional
    public void resetPassword(String verifyToken, String newPassword, String confirm) {
        String userId = emailVerification.resolve(Purpose.RESET_PW, verifyToken);
        if (!newPassword.equals(confirm)) throw new BusinessException(ErrorCode.PASSWORD_MISMATCH);
        User user = userRepository.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        PasswordCheckResponse check = checkPassword(user, newPassword);
        if (!check.usable()) throw new BusinessException(ErrorCode.PASSWORD_POLICY, check.message());
        user.changePassword(passwordEncoder.encode(newPassword));
        sessionRepository.deactivateAllOfUser(userId, null);   // 다른 기기 로그인 모두 해제
        emailVerification.consume(verifyToken);
    }

    /** 사용 가능 여부 (설정 화면 비밀번호 변경에서도 사용) */
    public PasswordCheckResponse checkPassword(User user, String newPassword) {
        if (!PasswordPolicy.isValid(newPassword)) {
            return new PasswordCheckResponse(false, "사용불가 - 영문과 숫자를 포함해 8~20자로 입력해 주세요.");
        }
        if (passwordEncoder.matches(newPassword, user.getPassword())) {
            return new PasswordCheckResponse(false, "사용불가 - 지금 쓰고 있는 비밀번호와 같습니다.");
        }
        return new PasswordCheckResponse(true, "사용가능");
    }

    static String maskEmail(String email) {
        if (email == null) return "";
        int at = email.indexOf('@');
        if (at <= 0) return email;
        String local = email.substring(0, at);
        String shown = local.length() <= 2 ? local.substring(0, 1) : local.substring(0, 2);
        return shown + "***" + email.substring(at);
    }

    /** 리프레시 토큰으로 액세스 토큰 재발급 */
    @Transactional(readOnly = true)
    public TokenResponse refresh(String refreshToken) {
        AuthPrincipal p = jwtProvider.parse(refreshToken, JwtProvider.TOKEN_REFRESH);
        LoginSession session = sessionRepository.findById(p.sessionId())
                .orElseThrow(() -> new BusinessException(ErrorCode.SESSION_EXPIRED));
        if (!session.isUsable()) throw new BusinessException(ErrorCode.SESSION_EXPIRED);
        String name = p.isUser()
                ? userRepository.findById(p.id()).map(User::getName).orElse("")
                : "비회원";
        return new TokenResponse(p.type(), p.id(), name, jwtProvider.createAccessToken(p), refreshToken,
                jwtProvider.getAccessExpiresInSeconds());
    }

    /** 로그아웃: 세션 비활성화 (is_active = false). 비회원이면 등록한 결제수단도 삭제 */
    @Transactional
    public void logout(AuthPrincipal p) {
        sessionRepository.findById(p.sessionId()).ifPresent(LoginSession::deactivate);
        if (p.isGuest()) {
            paymentService.removeGuestMethods(p.guestId());
        }
    }

    private TokenResponse issueTokens(AuthPrincipal p, String name) {
        return new TokenResponse(p.type(), p.id(), name,
                jwtProvider.createAccessToken(p), jwtProvider.createRefreshToken(p),
                jwtProvider.getAccessExpiresInSeconds());
    }

    private LocalDateTime refreshExpiry() {
        return LocalDateTime.now().plusDays(jwtProvider.getRefreshDays());
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String trimOrNull(String s) {
        return isBlank(s) ? null : s.trim();
    }
}
