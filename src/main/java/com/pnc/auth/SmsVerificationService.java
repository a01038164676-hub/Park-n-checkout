package com.pnc.auth;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.pnc.config.PncProperties;

/**
 * 비회원 문자 인증.
 * 실제 SMS 발송사(예: NCP SENS, 알리고) 연동 전까지 dev-mode 에서는 인증번호를 응답과 서버 로그로 제공합니다.
 */
@Service
public class SmsVerificationService {

    private static final Logger log = LoggerFactory.getLogger(SmsVerificationService.class);

    private record Pending(String code, LocalDateTime expiresAt) {
    }

    private final Map<String, Pending> store = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final PncProperties props;

    public SmsVerificationService(PncProperties props) {
        this.props = props;
    }

    /** @return dev-mode 이면 인증번호, 아니면 null */
    public String send(String phone) {
        String code = String.format("%06d", random.nextInt(1_000_000));
        store.put(normalize(phone), new Pending(code, LocalDateTime.now().plusMinutes(props.getSms().getCodeValidMinutes())));
        log.info("[SMS 인증] {} -> 인증번호 {}", phone, code);
        return props.getSms().isDevMode() ? code : null;
    }

    public boolean verify(String phone, String code) {
        if (code == null) return false;
        String key = normalize(phone);
        Pending p = store.get(key);
        if (p == null || p.expiresAt().isBefore(LocalDateTime.now())) {
            store.remove(key);
            return false;
        }
        boolean ok = p.code().equals(code.trim());
        if (ok) store.remove(key);
        return ok;
    }

    public static String normalize(String phone) {
        return phone == null ? "" : phone.replaceAll("[^0-9]", "");
    }
}
