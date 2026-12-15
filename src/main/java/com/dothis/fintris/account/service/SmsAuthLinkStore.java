package com.dothis.fintris.account.service;

import com.dothis.fintris.account.entity.SupportedInstitution;
import com.dothis.fintris.codef.client.CodefTwoWay;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

// 문자 인증번호를 기다리는 연동. 처음 요청 본문(암호화된 비밀번호)이 들어 있어 메모리에만 잠깐 두고 DB에 저장하지 않는다
// 사용자마다 하나만 둔다
@Component
public class SmsAuthLinkStore {

    private final Map<Long, PendingLink> pendings = new ConcurrentHashMap<>();

    // 같은 사용자가 기다리던 연동이 있으면 바꾸고 이전 것을 돌려준다
    public Optional<PendingLink> put(Long userId, PendingLink pending) {
        return Optional.ofNullable(pendings.put(userId, pending));
    }

    public Optional<PendingLink> take(Long userId) {
        return Optional.ofNullable(pendings.remove(userId));
    }

    public List<PendingLink> removeExpired(LocalDateTime now) {
        List<PendingLink> expired = new ArrayList<>();
        pendings.forEach((userId, pending) -> {
            if (pending.isExpired(now) && pendings.remove(userId, pending)) {
                expired.add(pending);
            }
        });
        return expired;
    }

    // 등록 뒤 조회에도 다시 보내야 하는 값. 출금계좌는 우리은행처럼 요구하는 기관만 있다 (없으면 null)
    public record LoginExtras(String birthDate, String withdrawAccountNo, String encryptedWithdrawAccountPassword) {

        @Override
        public String toString() {
            return "LoginExtras[]";
        }
    }

    // REGISTER: 계정 등록에서 인증번호를 요구함, FETCH: 등록 뒤 보유계좌 조회에서 요구함 (CODEF에 등록이 남아 있음)
    public enum Step { REGISTER, FETCH }

    // connectedId는 FETCH일 때만 있다
    public record PendingLink(SupportedInstitution institution, Step step, String connectedId, LoginExtras extras,
                              CodefTwoWay twoWay, LocalDateTime expiresAt) {

        boolean isExpired(LocalDateTime now) {
            return !now.isBefore(expiresAt);
        }

        @Override
        public String toString() {
            return "PendingLink[institution=" + institution + ", step=" + step + "]";
        }
    }
}
