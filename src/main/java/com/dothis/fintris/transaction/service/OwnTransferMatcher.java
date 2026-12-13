package com.dothis.fintris.transaction.service;

import com.dothis.fintris.transaction.entity.Transaction;

import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

// 내 계좌끼리 옮긴 거래 찾기 (AI 분류 요청의 isOwnAccountTransfer)
// 연동한 서로 다른 계좌에서 같은 금액의 출금과 입금이 10분 안에 있으면 짝으로 본다. 짝은 한 번만 쓴다
final class OwnTransferMatcher {

    static final Duration WINDOW = Duration.ofMinutes(10);

    private OwnTransferMatcher() {
    }

    // targets 중 짝이 있는 거래 ID. candidates에는 targets도 들어 있어야 한다
    static Set<Long> match(Collection<Transaction> targets, List<Transaction> candidates) {
        Set<Long> used = new HashSet<>();
        Set<Long> matched = new HashSet<>();
        for (Transaction target : targets) {
            if (target.getId() == null || used.contains(target.getId()) || target.isCanceled()
                    || target.getLinkedAccount() == null) {
                continue;
            }
            candidates.stream()
                    .filter(other -> isPair(target, other) && !used.contains(other.getId()))
                    .findFirst()
                    .ifPresent(other -> {
                        used.add(target.getId());
                        used.add(other.getId());
                        matched.add(target.getId());
                        matched.add(other.getId());
                    });
        }
        matched.retainAll(targets.stream().map(Transaction::getId).toList());
        return matched;
    }

    private static boolean isPair(Transaction a, Transaction b) {
        return b.getId() != null && !b.getId().equals(a.getId())
                && b.getLinkedAccount() != null
                && !Objects.equals(a.getLinkedAccount().getId(), b.getLinkedAccount().getId())
                && a.getDirection() != b.getDirection()
                && b.getDirection() != null && a.getDirection() != null
                && a.getAmount() == b.getAmount()
                && !b.isCanceled()
                && Duration.between(a.getOccurredAt(), b.getOccurredAt()).abs().compareTo(WINDOW) <= 0;
    }
}
