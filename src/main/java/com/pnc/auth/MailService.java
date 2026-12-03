package com.pnc.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import com.pnc.common.BusinessException;
import com.pnc.common.ErrorCode;
import com.pnc.config.PncProperties;

/**
 * 인증코드 메일 발송.
 * pnc-secret.yml 에 spring.mail.* (예: Gmail SMTP + 앱 비밀번호)를 넣으면 실제 메일이 나가고,
 * 설정이 없으면 메일을 보내지 않습니다(개발 모드에서는 화면에 코드가 표시됨).
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final PncProperties props;

    public MailService(ObjectProvider<JavaMailSender> mailSenderProvider, PncProperties props) {
        this.mailSenderProvider = mailSenderProvider;
        this.props = props;
    }

    public boolean isConfigured() {
        return mailSenderProvider.getIfAvailable() != null;
    }

    /** @return 실제로 발송했으면 true. 메일 설정이 없으면 false. 발송 실패 시 개발 모드면 false, 아니면 예외 */
    public boolean send(String to, String subject, String text) {
        JavaMailSender sender = mailSenderProvider.getIfAvailable();
        if (sender == null) {
            log.info("[메일] spring.mail 설정이 없어 {} 로 메일을 보내지 않았습니다.", to);
            return false;
        }
        try {
            SimpleMailMessage m = new SimpleMailMessage();
            m.setTo(to);
            String from = props.getMail().getFrom();
            if (from != null && !from.isBlank()) m.setFrom(from);
            m.setSubject(subject);
            m.setText(text);
            sender.send(m);
            return true;
        } catch (Exception e) {
            log.warn("[메일] {} 로 발송 실패: {}", to, e.getMessage());
            if (props.getMail().isDevMode()) return false;
            throw new BusinessException(ErrorCode.MAIL_SEND_FAILED);
        }
    }
}
