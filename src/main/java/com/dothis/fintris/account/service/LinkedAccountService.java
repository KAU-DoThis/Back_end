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
import com.dothis.fintris.codef.client.CodefAccountClient;
import com.dothis.fintris.codef.client.CodefAccountClient.CodefAccountResult;
import com.dothis.fintris.codef.client.CodefBankAccountClient;
import com.dothis.fintris.codef.client.CodefBankAccountClient.BankAccountsResult;
import com.dothis.fintris.codef.client.CodefCardClient;
import com.dothis.fintris.codef.client.CodefCardClient.CardsResult;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.user.code.UserErrorCode;
import com.dothis.fintris.user.entity.Consent;
import com.dothis.fintris.user.entity.ConsentItem;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.repository.ConsentRepository;
import com.dothis.fintris.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    private final LinkedAccountRepository linkedAccountRepository;
    private final UserRepository userRepository;
    private final ConsentRepository consentRepository;
    private final CodefAccountClient codefAccountClient;
    private final CodefBankAccountClient codefBankAccountClient;
    private final CodefCardClient codefCardClient;

    @Transactional(readOnly = true)
    public LinkedAccountListResponse getLinkedAccounts(Long userId) {
        return LinkedAccountListResponse.from(
                linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId));
    }

    public LinkedAccountLinkResponse link(Long userId, LinkedAccountCreateRequest request) {
        User user = userWithCodefConsent(userId);

        List<LinkedAccount> existing = linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId);
        Set<String> linkedCodes = existing.stream().map(LinkedAccount::getInstitutionCode)
                .collect(Collectors.toCollection(HashSet::new));
        // connectedId는 사용자마다 하나이므로 이미 있으면 기관만 추가(add)한다. 체험으로 빌린 연동의 connectedId는 개발자 것이라 쓰지 않는다
        String connectedId = existing.stream().filter(account -> !account.isDemo()).findFirst()
                .map(LinkedAccount::getConnectedId).orElse(null);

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
        if (!registered.isSuccess()) {
            throw toLinkException(registered.failureCode(), registered.failureMessage());
        }

        FetchResult fetched;
        try {
            fetched = fetchTargets(institution, registered.connectedId(), item);
        } catch (RuntimeException e) {
            rollbackRegistration(registered.connectedId(), institution);
            throw e;
        }
        if (!fetched.isSuccess()) {
            log.warn("등록은 됐지만 계좌·카드 조회 실패: institution={}, code={}", institution.getCode(), fetched.failureCode());
            rollbackRegistration(registered.connectedId(), institution);
            throw toLinkException(fetched.failureCode(), fetched.failureMessage());
        }
        if (fetched.targets().isEmpty()) {
            rollbackRegistration(registered.connectedId(), institution);
            throw GeneralException.of(AccountErrorCode.ACCOUNT_NO_ELIGIBLE_ACCOUNT);
        }

        LocalDateTime now = LocalDateTime.now(KST);
        List<LinkedAccount> saved;
        try {
            saved = linkedAccountRepository.saveAll(fetched.targets().stream()
                    .map(target -> toEntity(user, institution, registered.connectedId(), item, target, now))
                    .toList());
        } catch (RuntimeException e) {
            rollbackRegistration(registered.connectedId(), institution);
            throw e;
        }
        return new LinkOutcome(registered.connectedId(), saved);
    }

    // 개발자 계좌를 이 사용자에게 연결한다. 같은 CODEF 등록에 묶인 개발자의 은행 계좌·카드를 모두 복사한다
    // CODEF 등록은 개발자 것을 같이 쓰고, 거래는 동기화가 사용자마다 따로 가져온다. 이미 연동한 기관은 건너뛴다
    public LinkedAccountLinkResponse linkDemo(Long userId, LinkedAccount source) {
        User user = userWithCodefConsent(userId);
        Set<String> linkedCodes = linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId).stream()
                .map(LinkedAccount::getInstitutionCode)
                .collect(Collectors.toSet());
        List<LinkedAccount> copies = linkedAccountRepository
                .findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(source.getUser().getId()).stream()
                .filter(account -> !account.isDemo() && account.getConnectedId().equals(source.getConnectedId()))
                .filter(account -> !linkedCodes.contains(account.getInstitutionCode()))
                .map(account -> demoCopy(user, account))
                .toList();
        if (copies.isEmpty()) {
            throw GeneralException.of(AccountErrorCode.ACCOUNT_ALREADY_LINKED);
        }

        List<LinkedAccount> saved = linkedAccountRepository.saveAll(copies);
        return new LinkedAccountLinkResponse(saved.stream().map(LinkedAccountResponse::from).toList(), List.of());
    }

    private LinkedAccount demoCopy(User user, LinkedAccount source) {
        return LinkedAccount.builder()
                .user(user)
                .institutionCode(source.getInstitutionCode())
                .type(source.getType())
                .connectedId(source.getConnectedId())
                .accountName(source.getAccountName())
                .accountNumber(source.getAccountNumber())
                .accountNumberLast4(source.getAccountNumberLast4())
                .withdrawAccountNo(source.getWithdrawAccountNo())
                .withdrawAccountPassword(source.getWithdrawAccountPassword())
                .balance(source.getBalance())
                .balanceUpdatedAt(source.getBalanceUpdatedAt())
                .isActive(source.isActive())
                .isDemo(true)
                .build();
    }

    // CODEF 등록을 먼저 지우고 성공하면 같은 기관의 계좌·카드를 모두 해제한다. 체험 연동은 개발자 등록이라 지우지 않는다
    public void unlink(Long userId, Long linkedAccountId) {
        LinkedAccount target = linkedAccountRepository.findByIdAndDeletedAtIsNull(linkedAccountId)
                .orElseThrow(() -> GeneralException.of(AccountErrorCode.ACCOUNT_NOT_FOUND));
        if (!target.isOwnedBy(userId)) {
            throw GeneralException.of(AccountErrorCode.ACCOUNT_FORBIDDEN);
        }

        // 체험 연동과 실제 연동은 CODEF 등록이 달라 서로의 행은 건드리지 않는다
        List<LinkedAccount> sameInstitution = linkedAccountRepository
                .findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId).stream()
                .filter(account -> account.getInstitutionCode().equals(target.getInstitutionCode()))
                .filter(account -> account.isDemo() == target.isDemo())
                .toList();

        if (!target.isDemo()) {
            CodefAccountResult result = codefAccountClient.unregister(
                    target.getConnectedId(), target.getInstitutionCode(), target.getType());
            if (!result.isSuccess()) {
                throw toLinkException(result.failureCode(), result.failureMessage());
            }
        }

        LocalDateTime now = LocalDateTime.now(KST);
        sameInstitution.forEach(account -> account.unlink(now));
        linkedAccountRepository.saveAll(sameInstitution);
    }

    // 탈퇴·CODEF 동의 철회 때 모든 연동을 끊는다. CODEF 해제에 실패해도 막지 않고 기관 코드만 로그로 남긴다
    // 체험 연동은 개발자 등록이라 CODEF에서 지우지 않는다
    public void unlinkAll(Long userId) {
        List<LinkedAccount> accounts = linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId);
        accounts.stream()
                .filter(account -> !account.isDemo())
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

    // 동의는 바뀔 때마다 행이 쌓이므로 가장 최근 행으로 판단한다
    private User userWithCodefConsent(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> GeneralException.of(UserErrorCode.USER_NOT_FOUND));
        boolean codefAgreed = consentRepository.findFirstByUser_IdAndItemOrderByIdDesc(userId, ConsentItem.CODEF)
                .map(Consent::isAgreed)
                .orElse(false);
        if (!codefAgreed) {
            throw GeneralException.of(AccountErrorCode.LINK_CONSENT_REQUIRED);
        }
        return user;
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
    private FetchResult fetchTargets(SupportedInstitution institution, String connectedId,
                                     LinkedAccountCreateRequest.Item item) {
        if (institution.getType() == LinkedAccountType.CARD) {
            CardsResult cards = codefCardClient.fetchCards(connectedId, institution.getCode(), item.birthDate());
            return new FetchResult(
                    cards.cards().stream().map(card -> new LinkTarget(card.cardNumber(), card.cardName(), null)).toList(),
                    cards.failureCode(), cards.failureMessage());
        }
        BankAccountsResult accounts = codefBankAccountClient.fetchDemandDepositAccounts(connectedId, institution.getCode(),
                item.withdrawAccountNo(), item.encryptedWithdrawAccountPassword());
        return new FetchResult(
                accounts.accounts().stream()
                        .map(account -> new LinkTarget(account.accountNumber(), account.accountName(), account.balance()))
                        .toList(),
                accounts.failureCode(), accounts.failureMessage());
    }

    private LinkedAccount toEntity(User user, SupportedInstitution institution, String connectedId,
                                   LinkedAccountCreateRequest.Item item, LinkTarget target, LocalDateTime now) {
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
                .withdrawAccountNo(keepWithdraw ? item.withdrawAccountNo() : null)
                .withdrawAccountPassword(keepWithdraw ? item.encryptedWithdrawAccountPassword() : null)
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

    // 추가 인증은 아직 지원하지 않고, 그 밖의 거절은 기관이 준 사유를 그대로 전달한다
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

    private record FetchResult(List<LinkTarget> targets, String failureCode, String failureMessage) {

        boolean isSuccess() {
            return failureCode == null;
        }
    }
}
