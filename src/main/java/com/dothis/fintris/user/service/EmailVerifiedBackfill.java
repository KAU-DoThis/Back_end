package com.dothis.fintris.user.service;

import com.dothis.fintris.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// 이메일 인증이 생기기 전에 가입한 계정이 로그인을 못 하지 않도록 앱이 뜰 때 인증된 것으로 바꾼다
// 인증 전 새 계정은 로그인한 적이 없어 건드리지 않으므로 매번 돌아도 된다
@Slf4j
@Component
@RequiredArgsConstructor
public class EmailVerifiedBackfill implements ApplicationRunner {

    private final UserRepository userRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        int filled = userRepository.backfillEmailVerified();
        if (filled > 0) {
            log.info("이메일 인증 전에 가입한 계정을 인증된 것으로 바꿨습니다: {}건", filled);
        }
    }
}
