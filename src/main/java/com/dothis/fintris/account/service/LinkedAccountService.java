package com.dothis.fintris.account.service;

import com.dothis.fintris.account.code.AccountErrorCode;
import com.dothis.fintris.account.dto.LinkedAccountCreateRequest;
import com.dothis.fintris.account.dto.LinkedAccountLinkResponse;
import com.dothis.fintris.account.dto.LinkedAccountLinkResponse.FailedInstitution;
import com.dothis.fintris.account.dto.LinkedAccountListResponse;
import com.dothis.fintris.account.dto.LinkedAccountResponse;
import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.entity.LinkedAccountType;
import com.dothis.fintris.account.entity.SupportedInstitution;
import com.dothis.fintris.account.exception.AccountLinkRejectedException;
import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.account.service.SmsAuthLinkStore.LoginExtras;
import com.dothis.fintris.account.service.SmsAuthLinkStore.PendingLink;
import com.dothis.fintris.account.service.SmsAuthLinkStore.Step;
import com.dothis.fintris.codef.client.CodefAccountClient;
import com.dothis.fintris.codef.client.CodefAccountClient.CodefAccountResult;
import com.dothis.fintris.codef.client.CodefBankAccountClient;
import com.dothis.fintris.codef.client.CodefBankAccountClient.BankAccountsResult;
import com.dothis.fintris.codef.client.CodefCardClient;
import com.dothis.fintris.codef.client.CodefCardClient.CardsResult;
import com.dothis.fintris.codef.client.CodefTwoWay;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.user.code.UserErrorCode;
import com.dothis.fintris.user.entity.Consent;
import com.dothis.fintris.user.entity.ConsentItem;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.repository.ConsentRepository;
import com.dothis.fintris.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

// CODEF 호출이 오래 걸릴 수 있어 DB 트랜잭션을 걸지 않고, 저장만 saveAll의 트랜잭션으로 묶는다
@Slf4j
@Service
@RequiredArgsConstructor
public class LinkedAccountService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String ADDITIONAL_AUTH_REQUIRED = "CF-03002";
    // CODEF 추가 인증 제한 시간에 맞춘 값. 지나면 CODEF도 이어 보내기를 받지 않는다
    private static final Duration SMS_AUTH_TIMEOUT = Duration.ofMinutes(5);

    private final LinkedAccountRepository linkedAccountRepository;
    private final UserRepository userRepository;
    private final ConsentRepository consentRepository;
    private final CodefAccountClient codefAccountClient;
    private final CodefBankAccountClient codefBankAccountClient;
    private final CodefCardClient codefCardClient;
    private final SmsAuthLinkStore smsAuthLinkStore;

    @Transactional(readOnly = true)
    public LinkedAccountListResponse getLinkedAccounts(Long userId) {
        return LinkedAccountListResponse.from(
                linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId));
    }

    public LinkedAccountLinkResponse link(Long userId, LinkedAccountCreateRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> GeneralException.of(UserErrorCode.USER_NOT_FOUND));
        // 동의는 바뀔 때마다 행이 쌓이므로 가장 최근 행으로 판단한다
        boolean codefAgreed = consentRepository.findFirstByUser_IdAndItemOrderByIdDesc(userId, ConsentItem.CODEF)
                .map(Consent::isAgreed)
                .orElse(false);
        if (!codefAgreed) {
            throw GeneralException.of(AccountErrorCode.LINK_CONSENT_REQUIRED);
        }

        List<LinkedAccount> existing = linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId);
        Set<String> linkedCodes = existing.stream().map(LinkedAccount::getInstitutionCode)
                .collect(Collectors.toCollection(HashSet::new));
        // connectedId는 사용자마다 하나이므로 이미 있으면 기관만 추가(add)한다
        String connectedId = existing.isEmpty() ? null : existing.get(0).getConnectedId();

        List<LinkedAccountResponse> linked = new ArrayList<>();
        List<FailedInstitution> failed = new ArrayList<>();
        GeneralException firstFailure = null;
        for (LinkedAccountCreateRequest.Item item : request.institutions()) {
            try {
                LinkOutcome outcome = linkOne(user, item, connectedId, linkedCodes);
                connectedId = outcome.connectedId();
                linkedCodes.add(item.institutionCode());
                outcome.accounts().stream().map(LinkedAccountResponse::from).forEach(linked::add);
            } catch (GeneralException e) {
                failed.add(FailedInstitution.of(item.institutionCode(), e));
                if (firstFailure == null) {
                    firstFailure = e;
                }
            }
        }
        // 하나도 연동하지 못했으면 첫 실패 사유로 오류 응답을 준다
        if (linked.isEmpty() && firstFailure != null) {
            throw firstFailure;
        }
        return new LinkedAccountLinkResponse(linked, failed);
    }

    private LinkOutcome linkOne(User user, LinkedAccountCreateRequest.Item item, String connectedId,
                                Set<String> linkedCodes) {
        SupportedInstitution institution = SupportedInstitution.findByCode(item.institutionCode())
                .filter(found -> found.getType() == item.type())
                .orElseThrow(() -> GeneralException.of(AccountErrorCode.ACCOUNT_INSTITUTION_NOT_SUPPORTED));
        if (linkedCodes.contains(institution.getCode())) {
            throw GeneralException.of(AccountErrorCode.ACCOUNT_ALREADY_LINKED);
        }

        CodefAccountResult registered = codefAccountClient.register(connectedId, institution.getCode(),
                institution.getType(), item.loginId(), item.encryptedPassword(), item.birthDate(),
                item.withdrawAccountNo(), item.encryptedWithdrawAccountPassword());
        return afterRegister(user, institution, new LoginExtras(item.birthDate(), item.withdrawAccountNo(),
                item.encryptedWithdrawAccountPassword()), registered);
    }

    // 문자 인증번호를 받아 기다리던 연동을 이어 간다. 인증번호를 또 요구하면 다시 기다린다
    public LinkedAccountLinkResponse submitSmsAuth(Long userId, String smsAuthNo) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> GeneralException.of(UserErrorCode.USER_NOT_FOUND));
        PendingLink pending = smsAuthLinkStore.take(userId)
                .orElseThrow(() -> GeneralException.of(AccountErrorCode.ACCOUNT_SMS_AUTH_NOT_FOUND));
        if (pending.isExpired(LocalDateTime.now(KST))) {
            discard(pending);
            throw GeneralException.of(AccountErrorCode.ACCOUNT_SMS_AUTH_NOT_FOUND);
        }

        LinkOutcome outcome;
        if (pending.step() == Step.REGISTER) {
            outcome = afterRegister(user, pending.institution(), pending.extras(),
                    codefAccountClient.continueRegister(pending.twoWay(), smsAuthNo));
        } else {
            FetchResult fetched;
            try {
                fetched = FetchResult.from(codefBankAccountClient.continueDemandDepositAccounts(pending.twoWay(), smsAuthNo));
            } catch (RuntimeException e) {
                rollbackRegistration(pending.connectedId(), pending.institution());
                throw e;
            }
            outcome = afterFetch(user, pending.institution(), pending.connectedId(), pending.extras(), fetched);
        }
        return new LinkedAccountLinkResponse(outcome.accounts().stream().map(LinkedAccountResponse::from).toList(),
                List.of());
    }

    // 인증번호를 받지 못하고 시간이 지난 연동을 지운다
    @Scheduled(fixedDelay = 60_000)
    public void discardExpiredSmsAuth() {
        smsAuthLinkStore.removeExpired(LocalDateTime.now(KST)).forEach(this::discard);
    }

    private LinkOutcome afterRegister(User user, SupportedInstitution institution, LoginExtras extras,
                                      CodefAccountResult registered) {
        if (registered.twoWay() != null && institution.isSmsAuthRequired()) {
            throw waitForSmsAuth(user.getId(), new PendingLink(institution, Step.REGISTER, null, extras,
                    registered.twoWay(), LocalDateTime.now(KST).plus(SMS_AUTH_TIMEOUT)));
        }
        if (!registered.isSuccess()) {
            throw toLinkException(registered.failureCode(), registered.failureMessage());
        }

        FetchResult fetched;
        try {
            fetched = fetchTargets(institution, registered.connectedId(), extras);
        } catch (RuntimeException e) {
            rollbackRegistration(registered.connectedId(), institution);
            throw e;
        }
        return afterFetch(user, institution, registered.connectedId(), extras, fetched);
    }

    private LinkOutcome afterFetch(User user, SupportedInstitution institution, String connectedId, LoginExtras extras,
                                   FetchResult fetched) {
        // 등록은 CODEF에 남겨 두고 인증번호를 기다린다. 시간이 지나면 등록을 지운다
        if (fetched.twoWay() != null && institution.isSmsAuthRequired()) {
            throw waitForSmsAuth(user.getId(), new PendingLink(institution, Step.FETCH, connectedId, extras,
                    fetched.twoWay(), LocalDateTime.now(KST).plus(SMS_AUTH_TIMEOUT)));
        }
        if (!fetched.isSuccess()) {
            log.warn("등록은 됐지만 계좌·카드 조회 실패: institution={}, code={}", institution.getCode(), fetched.failureCode());
            rollbackRegistration(connectedId, institution);
            throw toLinkException(fetched.failureCode(), fetched.failureMessage());
        }
        if (fetched.targets().isEmpty()) {
            rollbackRegistration(connectedId, institution);
            throw GeneralException.of(AccountErrorCode.ACCOUNT_NO_ELIGIBLE_ACCOUNT);
        }

        LocalDateTime now = LocalDateTime.now(KST);
        List<LinkedAccount> saved;
        try {
            saved = linkedAccountRepository.saveAll(fetched.targets().stream()
                    .map(target -> toEntity(user, institution, connectedId, extras, target, now))
                    .toList());
        } catch (RuntimeException e) {
            rollbackRegistration(connectedId, institution);
            throw e;
        }
        return new LinkOutcome(connectedId, saved);
    }

    // 같은 사용자가 기다리던 연동이 있으면 버리고 새로 기다린다
    private GeneralException waitForSmsAuth(Long userId, PendingLink pending) {
        smsAuthLinkStore.put(userId, pending).ifPresent(this::discard);
        return GeneralException.of(AccountErrorCode.ACCOUNT_SMS_AUTH_REQUIRED);
    }

    // 보유계좌 조회에서 멈춘 연동은 CODEF에 등록이 남아 있으므로 지운다
    private void discard(PendingLink pending) {
        if (pending.step() == Step.FETCH) {
            rollbackRegistration(pending.connectedId(), pending.institution());
        }
    }

    // CODEF 등록을 먼저 지우고 성공하면 같은 기관의 계좌·카드를 모두 해제한다
    public void unlink(Long userId, Long linkedAccountId) {
        LinkedAccount target = linkedAccountRepository.findByIdAndDeletedAtIsNull(linkedAccountId)
                .orElseThrow(() -> GeneralException.of(AccountErrorCode.ACCOUNT_NOT_FOUND));
        if (!target.isOwnedBy(userId)) {
            throw GeneralException.of(AccountErrorCode.ACCOUNT_FORBIDDEN);
        }

        List<LinkedAccount> sameInstitution = linkedAccountRepository
                .findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId).stream()
                .filter(account -> account.getInstitutionCode().equals(target.getInstitutionCode()))
                .toList();

        CodefAccountResult result = codefAccountClient.unregister(
                target.getConnectedId(), target.getInstitutionCode(), target.getType());
        if (!result.isSuccess()) {
            throw toLinkException(result.failureCode(), result.failureMessage());
        }

        LocalDateTime now = LocalDateTime.now(KST);
        sameInstitution.forEach(account -> account.unlink(now));
        linkedAccountRepository.saveAll(sameInstitution);
    }

    // 탈퇴·CODEF 동의 철회 때 모든 연동을 끊는다. CODEF 해제에 실패해도 막지 않고 기관 코드만 로그로 남긴다
    public void unlinkAll(Long userId) {
        List<LinkedAccount> accounts = linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId);
        accounts.stream()
                .collect(Collectors.toMap(LinkedAccount::getInstitutionCode, account -> account, (a, b) -> a))
                .values()
                .forEach(account -> {
                    try {
                        CodefAccountResult result = codefAccountClient.unregister(
                                account.getConnectedId(), account.getInstitutionCode(), account.getType());
                        if (!result.isSuccess()) {
                            log.warn("전체 연동 해제 중 CODEF 해제 실패: institution={}, code={}", account.getInstitutionCode(), result.failureCode());
                        }
                    } catch (RuntimeException e) {
                        log.warn("전체 연동 해제 중 CODEF 예외: institution={}", account.getInstitutionCode());
                    }
                });

        LocalDateTime now = LocalDateTime.now(KST);
        accounts.forEach(account -> account.unlink(now));
        linkedAccountRepository.saveAll(accounts);
    }

    // 저장하지 못한 채 CODEF에만 남는 등록을 지운다. 실패해도 원래 오류를 유지하고 로그에는 기관 코드만 남긴다
    private void rollbackRegistration(String connectedId, SupportedInstitution institution) {
        try {
            CodefAccountResult result = codefAccountClient.unregister(connectedId, institution.getCode(), institution.getType());
            if (!result.isSuccess()) {
                log.warn("CODEF 등록 보상 해제 실패: institution={}, code={}", institution.getCode(), result.failureCode());
            }
        } catch (RuntimeException e) {
            log.warn("CODEF 등록 보상 해제 중 예외: institution={}", institution.getCode());
        }
    }

    // 은행은 수시입출 계좌를, 카드는 보유 카드를 가져와 같은 모양으로 맞춘다
    private FetchResult fetchTargets(SupportedInstitution institution, String connectedId, LoginExtras extras) {
        if (institution.getType() == LinkedAccountType.CARD) {
            CardsResult cards = codefCardClient.fetchCards(connectedId, institution.getCode(), extras.birthDate());
            return new FetchResult(
                    cards.cards().stream().map(card -> new LinkTarget(card.cardNumber(), card.cardName(), null)).toList(),
                    cards.failureCode(), cards.failureMessage(), null);
        }
        return FetchResult.from(codefBankAccountClient.fetchDemandDepositAccounts(connectedId, institution.getCode(),
                extras.withdrawAccountNo(), extras.encryptedWithdrawAccountPassword()));
    }

    private LinkedAccount toEntity(User user, SupportedInstitution institution, String connectedId,
                                   LoginExtras extras, LinkTarget target, LocalDateTime now) {
        // 조회마다 출금계좌를 요구하는 기관만 남긴다. 다른 기관은 받았더라도 저장하지 않는다
        boolean keepWithdraw = institution.isWithdrawAccountRequired();
        return LinkedAccount.builder()
                .user(user)
                .institutionCode(institution.getCode())
                .type(institution.getType())
                .connectedId(connectedId)
                .accountName(target.name())
                .accountNumber(target.number())
                .accountNumberLast4(last4(target.number()))
                .withdrawAccountNo(keepWithdraw ? extras.withdrawAccountNo() : null)
                .withdrawAccountPassword(keepWithdraw ? extras.encryptedWithdrawAccountPassword() : null)
                .balance(target.balance())
                .balanceUpdatedAt(target.balance() == null ? null : now)
                // 카드는 잔액이 없어 미배분 잔액 계산에 넣지 않는다
                .isActive(institution.getType() == LinkedAccountType.BANK)
                .build();
    }

    private String last4(String accountNumber) {
        String digits = accountNumber.replaceAll("\\D", "");
        return digits.length() <= 4 ? digits : digits.substring(digits.length() - 4);
    }

    // 문자 인증 기관이 아니면 추가 인증은 지원하지 않고, 그 밖의 거절은 기관이 준 사유를 그대로 전달한다
    private GeneralException toLinkException(String code, String message) {
        if (ADDITIONAL_AUTH_REQUIRED.equals(code)) {
            return GeneralException.of(AccountErrorCode.ACCOUNT_ADDITIONAL_AUTH_UNSUPPORTED);
        }
        return new AccountLinkRejectedException(code, message);
    }

    private record LinkOutcome(String connectedId, List<LinkedAccount> accounts) {
    }

    private record LinkTarget(String number, String name, Long balance) {
    }

    private record FetchResult(List<LinkTarget> targets, String failureCode, String failureMessage,
                               CodefTwoWay twoWay) {

        static FetchResult from(BankAccountsResult accounts) {
            return new FetchResult(
                    accounts.accounts().stream()
                            .map(account -> new LinkTarget(account.accountNumber(), account.accountName(), account.balance()))
                            .toList(),
                    accounts.failureCode(), accounts.failureMessage(), accounts.twoWay());
        }

        boolean isSuccess() {
            return failureCode == null;
        }
    }
}
