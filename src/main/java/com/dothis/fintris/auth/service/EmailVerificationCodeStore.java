package com.dothis.fintris.auth.service;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// 가입 인증번호를 메모리에 둔다. 서버가 다시 뜨면 사라지지만, 로그인하면 새 번호를 다시 보낸다
@Component
public class EmailVerificationCodeStore {

    private static final long EXPIRE_MINUTES = 10;
    private static final int MAX_FAILURES = 5;

    private final SecureRandom random = new SecureRandom();
    private final Map<Long, Entry> codes = new ConcurrentHashMap<>();

    public enum Result { MATCHED, WRONG, EXPIRED }

    private record Entry(String code, LocalDateTime expiresAt, int failures) {
    }

    // 새 번호를 만들면 전에 보낸 번호는 쓸 수 없다
    public String issue(Long userId, LocalDateTime now) {
        codes.values().removeIf(e -> !e.expiresAt().isAfter(now));
        String code = String.format("%06d", random.nextInt(1_000_000));
        codes.put(userId, new Entry(code, now.plusMinutes(EXPIRE_MINUTES), 0));
        return code;
    }

    // 맞으면 지운다. 5번 틀리면 번호를 지워서 더 맞혀 볼 수 없게 한다
    public Result check(Long userId, String code, LocalDateTime now) {
        Result[] result = {Result.EXPIRED};
        codes.computeIfPresent(userId, (id, e) -> {
            if (!e.expiresAt().isAfter(now)) {
                return null;
            }
            if (MessageDigest.isEqual(e.code().getBytes(StandardCharsets.UTF_8), code.getBytes(StandardCharsets.UTF_8))) {
                result[0] = Result.MATCHED;
                return null;
            }
            int failures = e.failures() + 1;
            result[0] = failures >= MAX_FAILURES ? Result.EXPIRED : Result.WRONG;
            return failures >= MAX_FAILURES ? null : new Entry(e.code(), e.expiresAt(), failures);
        });
        return result[0];
    }
}
