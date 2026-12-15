package com.dothis.fintris.auth.mail;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

// 사용자 저장이 확정된 뒤에만 보낸다. 메일이 실패해도 가입은 그대로 두고, 로그인할 때 다시 보낸다
@Slf4j
@Component
public class VerificationMailSender {

    private final JavaMailSender mailSender;
    private final String username;
    private final String from;

    public VerificationMailSender(
            JavaMailSender mailSender,
            @Value("${spring.mail.username:}") String username,
            @Value("${email-verification.from}") String from) {
        this.mailSender = mailSender;
        this.username = username;
        this.from = from.isBlank() ? username : from; // compose가 빈 값을 넘길 수 있어 여기서 채운다
    }

    @TransactionalEventListener
    public void onRequested(VerificationMailRequested event) {
        if (username.isBlank()) {
            log.info("메일 계정이 없어 인증번호를 로그로 남깁니다: {}", event.code());
            return;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(event.email());
        message.setSubject("[FINTRIS] 이메일 인증번호 " + event.code());
        message.setText("""
                FINTRIS에 가입해 주셔서 고마워요.
                앱에 아래 인증번호 6자리를 입력하면 이메일 인증이 끝나요. 10분 동안 쓸 수 있어요.

                %s

                직접 가입하지 않았다면 이 메일은 무시해 주세요.
                """.formatted(event.code()));
        try {
            mailSender.send(message);
        } catch (MailException e) {
            log.warn("인증 메일 발송에 실패했습니다. type={}", e.getClass().getSimpleName());
        }
    }
}
