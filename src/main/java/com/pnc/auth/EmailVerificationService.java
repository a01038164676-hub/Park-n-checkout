package com.pnc.auth;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.pnc.common.BusinessException;
import com.pnc.common.ErrorCode;
import com.pnc.config.PncProperties;

/**
 * 아이디/비밀번호 찾기용 1회성 이메일 인증코드.
 * 1) issue  : 6자리 코드 생성 후 메일 발송
 * 2) verify : 코드가 맞으면 다음 단계에서 쓸 1회용 verifyToken 발급 (10분 유효)
 * 3) resolve/consume : 다음 단계 API 에서 토큰으로 인증 여부 확인
 * 서버 메모리에 보관하므로 서버를 다시 시작하면 진행 중인 인증은 처음부터 다시 해야 합니다.
 */
@Service
public class EmailVerificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);
    private static final int MAX_FAILURES = 5;
    private static final long TOKEN_VALID_MINUTES = 10;

    public enum Purpose { FIND_ID, RESET_PW }

    public record IssueResult(boolean mailSent, String devCode) {
    }

    private record Pending(String code, LocalDateTime expiresAt, int failures) {
    }

    private record Verified(Purpose purpose, String key, LocalDateTime expiresAt) {
    }

    private final Map<String, Pending> codes = new ConcurrentHashMap<>();
    private final Map<String, Verified> tokens = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final MailService mailService;
    private final PncProperties props;

    public EmailVerificationService(MailService mailService, PncProperties props) {
        this.mailService = mailService;
        this.props = props;
    }

    /**
     * 코드 생성 + 발송
     * @param deliver false 면 메일을 보내지 않음(입력한 정보가 회원과 일치하지 않을 때 - 응답은 동일하게 유지)
     */
    public IssueResult issue(Purpose purpose, String key, String email, boolean deliver) {
        cleanup();
        String code = String.format("%06d", random.nextInt(1_000_000));
        long minutes = props.getMail().getCodeValidMinutes();
        codes.put(slot(purpose, key), new Pending(code, LocalDateTime.now().plusMinutes(minutes), 0));

        boolean sent = false;
        if (deliver && email != null) {
            String title = purpose == Purpose.FIND_ID ? "아이디 찾기" : "비밀번호 찾기";
            sent = mailService.send(email, "[Park N Checkout] " + title + " 인증코드",
                    "Park N Checkout " + title + " 인증코드는 " + code + " 입니다.\n"
                            + minutes + "분 안에 화면의 코드 입력창에 입력해 주세요.\n"
                            + "본인이 요청하지 않았다면 이 메일을 무시하세요.");
        }
        boolean dev = props.getMail().isDevMode();
        if (dev) log.info("[이메일 인증 - 개발 모드] {} {} -> 코드 {}", purpose, key, code);
        return new IssueResult(sent, dev ? code : null);
    }

    /** @return 코드가 맞으면 verifyToken, 틀리면 null */
    public String verify(Purpose purpose, String key, String code) {
        String slot = slot(purpose, key);
        Pending p = codes.get(slot);
        if (p == null || code == null) return null;
        if (p.expiresAt().isBefore(LocalDateTime.now())) {
            codes.remove(slot);
            return null;
        }
        if (!p.code().equals(code.trim())) {
            if (p.failures() + 1 >= MAX_FAILURES) codes.remove(slot);   // 5번 틀리면 코드 폐기
            else codes.put(slot, new Pending(p.code(), p.expiresAt(), p.failures() + 1));
            return null;
        }
        codes.remove(slot);
        String token = UUID.randomUUID().toString();
        tokens.put(token, new Verified(purpose, normalize(purpose, key), LocalDateTime.now().plusMinutes(TOKEN_VALID_MINUTES)));
        return token;
    }

    /** 토큰이 가리키는 key(이메일 또는 아이디). 유효하지 않으면 VERIFY_REQUIRED */
    public String resolve(Purpose purpose, String token) {
        Verified v = token == null ? null : tokens.get(token);
        if (v == null || v.purpose() != purpose || v.expiresAt().isBefore(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.VERIFY_REQUIRED);
        }
        return v.key();
    }

    public void consume(String token) {
        if (token != null) tokens.remove(token);
    }

    private String slot(Purpose purpose, String key) {
        return purpose.name() + ":" + normalize(purpose, key);
    }

    private static String normalize(Purpose purpose, String key) {
        String k = key == null ? "" : key.trim();
        return purpose == Purpose.FIND_ID ? k.toLowerCase() : k;
    }

    private void cleanup() {
        LocalDateTime now = LocalDateTime.now();
        codes.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
        tokens.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
    }
}
