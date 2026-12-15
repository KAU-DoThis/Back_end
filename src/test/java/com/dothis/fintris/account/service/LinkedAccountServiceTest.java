package com.dothis.fintris.account.service;

import com.dothis.fintris.account.code.AccountErrorCode;
import com.dothis.fintris.account.dto.LinkedAccountCreateRequest;
import com.dothis.fintris.account.dto.LinkedAccountLinkResponse;
import com.dothis.fintris.account.dto.LinkedAccountListResponse;
import com.dothis.fintris.account.dto.LinkedAccountResponse;
import com.dothis.fintris.account.entity.LinkLoginType;
import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.entity.LinkedAccountType;
import com.dothis.fintris.account.entity.SupportedInstitution;
import com.dothis.fintris.account.exception.AccountLinkRejectedException;
import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.codef.client.CodefAccountClient;
import com.dothis.fintris.codef.client.CodefAccountClient.CodefAccountResult;
import com.dothis.fintris.codef.client.CodefBankAccountClient;
import com.dothis.fintris.codef.client.CodefBankAccountClient.BankAccount;
import com.dothis.fintris.codef.client.CodefBankAccountClient.BankAccountsResult;
import com.dothis.fintris.codef.client.CodefCardClient;
import com.dothis.fintris.codef.client.CodefCardClient.Card;
import com.dothis.fintris.codef.client.CodefCardClient.CardsResult;
import com.dothis.fintris.codef.client.CodefTwoWay;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.Consent;
import com.dothis.fintris.user.entity.ConsentItem;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.repository.ConsentRepository;
import com.dothis.fintris.user.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LinkedAccountServiceTest {

    private static final Long USER_ID = 1L;
    private static final String KOOKMIN = "0004";
    private static final String SHINHAN = "0088";
    private static final String SHINHAN_CARD = "0306";
    private static final String WOORI = "0020";
    private static final CodefTwoWay TWO_WAY = new CodefTwoWay("/path", Map.of(), Map.of());

    @Mock LinkedAccountRepository linkedAccountRepository;
    @Mock UserRepository userRepository;
    @Mock ConsentRepository consentRepository;
    @Mock CodefAccountClient codefAccountClient;
    @Mock CodefBankAccountClient codefBankAccountClient;
    @Mock CodefCardClient codefCardClient;
    @Spy SmsAuthLinkStore smsAuthLinkStore = new SmsAuthLinkStore();
    @InjectMocks LinkedAccountService service;

    private final User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();

    private LinkedAccountCreateRequest.Item item(String institutionCode) {
        LinkedAccountType type = SupportedInstitution.findByCode(institutionCode)
                .map(SupportedInstitution::getType).orElse(LinkedAccountType.BANK);
        return new LinkedAccountCreateRequest.Item(institutionCode, type, LinkLoginType.ID_PASSWORD,
                "codef", "ENC", "980225");
    }

    private LinkedAccountCreateRequest request(String... institutionCodes) {
        return new LinkedAccountCreateRequest(
                java.util.Arrays.stream(institutionCodes).map(this::item).toList());
    }

    private void givenUserAndExisting(List<LinkedAccount> existing) {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        givenCodefConsent(true);
        when(linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(USER_ID))
                .thenReturn(existing);
    }

    private void givenCodefConsent(boolean agreed) {
        when(consentRepository.findFirstByUser_IdAndItemOrderByIdDesc(USER_ID, ConsentItem.CODEF)).thenReturn(
                Optional.of(Consent.builder().user(user).item(ConsentItem.CODEF).agreed(agreed).docVersion("2026-10-01").build()));
    }

    private LinkedAccount existingAccount(String institutionCode, String connectedId) {
        return LinkedAccount.builder().user(user).institutionCode(institutionCode)
                .type(LinkedAccountType.BANK).connectedId(connectedId).build();
    }

    private void givenSavedEcho() {
        when(linkedAccountRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    @DisplayName("첫 연동이면 connectedId 없이 등록하고 계좌마다 한 행을 저장한다")
    void firstLinkCreatesConnectedIdAndSavesEachAccount() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(isNull(), eq(KOOKMIN), eq(LinkedAccountType.BANK),
                eq("codef"), eq("ENC"), eq("980225"), isNull(), isNull()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", KOOKMIN, null, null)).thenReturn(
                new BankAccountsResult(List.of(
                        new BankAccount("1002440001234", "입출금통장", 1_250_000L),
                        new BankAccount("1002440005678", "생활비통장", null)), null, null));
        givenSavedEcho();

        List<LinkedAccountResponse> responses = service.link(USER_ID, request(KOOKMIN)).linkedAccounts();

        ArgumentCaptor<List<LinkedAccount>> captor = ArgumentCaptor.captor();
        verify(linkedAccountRepository).saveAll(captor.capture());
        List<LinkedAccount> saved = captor.getValue();
        assertThat(saved).hasSize(2);
        assertThat(saved.get(0).getConnectedId()).isEqualTo("cid-1");
        assertThat(saved.get(0).getAccountNumber()).isEqualTo("1002440001234");
        assertThat(saved.get(0).getAccountNumberLast4()).isEqualTo("1234");
        assertThat(saved.get(0).getBalance()).isEqualTo(1_250_000L);
        assertThat(saved.get(0).getBalanceUpdatedAt()).isNotNull();
        // 잔액을 모르면 갱신 시각도 남기지 않는다
        assertThat(saved.get(1).getBalance()).isNull();
        assertThat(saved.get(1).getBalanceUpdatedAt()).isNull();

        assertThat(responses).extracting(LinkedAccountResponse::institutionName).containsOnly("국민은행");
        assertThat(responses).extracting(LinkedAccountResponse::accountNumberLast4).containsExactly("1234", "5678");
    }

    @Test
    @DisplayName("이미 connectedId가 있으면 그 값으로 기관을 추가한다")
    void additionalInstitutionReusesConnectedId() {
        givenUserAndExisting(List.of(existingAccount(KOOKMIN, "cid-1")));
        when(codefAccountClient.register(eq("cid-1"), eq(SHINHAN), eq(LinkedAccountType.BANK),
                anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", SHINHAN, null, null)).thenReturn(
                new BankAccountsResult(List.of(new BankAccount("110123456789", "신한 입출금", 5_000L)), null, null));
        givenSavedEcho();

        service.link(USER_ID, request(SHINHAN));

        verify(codefAccountClient).register(eq("cid-1"), eq(SHINHAN), eq(LinkedAccountType.BANK),
                anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    @DisplayName("지원하지 않는 기관코드는 CODEF를 호출하지 않고 거절한다")
    void rejectsUnsupportedInstitution() {
        givenUserAndExisting(List.of());

        assertThatThrownBy(() -> service.link(USER_ID, request("9999")))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.ACCOUNT_INSTITUTION_NOT_SUPPORTED);
        verifyNoInteractions(codefAccountClient, codefBankAccountClient);
    }

    @Test
    @DisplayName("이미 연동한 기관은 CODEF를 호출하지 않고 거절한다")
    void rejectsAlreadyLinkedInstitution() {
        givenUserAndExisting(List.of(existingAccount(KOOKMIN, "cid-1")));

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN)))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.ACCOUNT_ALREADY_LINKED);
        verifyNoInteractions(codefAccountClient, codefBankAccountClient);
    }

    @Test
    @DisplayName("기관이 인증을 거절하면 기관이 준 사유를 담아 던지고 저장하지 않는다")
    void deliversInstitutionRejectionReason() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(any(), anyString(), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult(null, "CF-12801", "비밀번호가 일치하지 않습니다."));

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN)))
                .isInstanceOfSatisfying(AccountLinkRejectedException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(AccountErrorCode.LINK_INSTITUTION_AUTH_FAILED);
                    assertThat(e.getInstitutionCode()).isEqualTo("CF-12801");
                    assertThat(e.getInstitutionMessage()).isEqualTo("비밀번호가 일치하지 않습니다.");
                });
        verify(linkedAccountRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("문자 인증 기관이 아니면 추가 인증(CF-03002)을 미지원 오류로 안내한다")
    void additionalAuthIsUnsupported() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(any(), anyString(), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult(null, "CF-03002", "추가 인증이 필요합니다.", TWO_WAY));

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN)))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.ACCOUNT_ADDITIONAL_AUTH_UNSUPPORTED);
        assertThat(smsAuthLinkStore.take(USER_ID)).isEmpty();
    }

    @Test
    @DisplayName("우리은행 등록에서 인증번호를 요구하면 기다렸다가, 인증번호를 받으면 이어서 연동한다")
    void wooriContinuesRegisterWithSmsAuth() {
        ReflectionTestUtils.setField(user, "id", USER_ID);
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(any(), eq(WOORI), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult(null, "CF-03002", "추가 인증이 필요합니다.", TWO_WAY));

        assertThatThrownBy(() -> service.link(USER_ID, request(WOORI)))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.ACCOUNT_SMS_AUTH_REQUIRED);

        when(codefAccountClient.continueRegister(TWO_WAY, "123456"))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", WOORI, null, null)).thenReturn(
                new BankAccountsResult(List.of(new BankAccount("1002123456789", "우리 입출금", 10_000L)), null, null));
        givenSavedEcho();

        LinkedAccountLinkResponse response = service.submitSmsAuth(USER_ID, "123456");

        assertThat(response.linkedAccounts()).singleElement()
                .satisfies(account -> assertThat(account.accountNumberLast4()).isEqualTo("6789"));
        assertThat(smsAuthLinkStore.take(USER_ID)).isEmpty();
    }

    @Test
    @DisplayName("우리은행 보유계좌 조회에서 인증번호를 요구하면 등록을 남겨 두고, 인증번호를 받으면 조회를 이어 간다")
    void wooriContinuesFetchWithSmsAuth() {
        ReflectionTestUtils.setField(user, "id", USER_ID);
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(any(), eq(WOORI), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", WOORI, null, null))
                .thenReturn(new BankAccountsResult(List.of(), "CF-03002", "추가 인증이 필요합니다.", TWO_WAY));

        assertThatThrownBy(() -> service.link(USER_ID, request(WOORI)))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.ACCOUNT_SMS_AUTH_REQUIRED);
        verify(codefAccountClient, never()).unregister(any(), any(), any());

        when(codefBankAccountClient.continueDemandDepositAccounts(TWO_WAY, "123456")).thenReturn(
                new BankAccountsResult(List.of(new BankAccount("1002123456789", "우리 입출금", 10_000L)), null, null));
        givenSavedEcho();

        LinkedAccountLinkResponse response = service.submitSmsAuth(USER_ID, "123456");

        assertThat(response.linkedAccounts()).hasSize(1);
    }

    @Test
    @DisplayName("기다리는 연동이 없으면 인증번호를 받지 않는다")
    void smsAuthWithoutPendingFails() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.submitSmsAuth(USER_ID, "123456"))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.ACCOUNT_SMS_AUTH_NOT_FOUND);
    }

    @Test
    @DisplayName("보유계좌 조회가 거절되면 그 사유를 전달하고 저장하지 않는다")
    void deliversAccountListFailureReason() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(any(), anyString(), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", KOOKMIN, null, null))
                .thenReturn(new BankAccountsResult(List.of(), "CF-02100", "조회 계좌로 등록된 계좌가 없습니다."));

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN)))
                .isInstanceOfSatisfying(AccountLinkRejectedException.class,
                        e -> assertThat(e.getInstitutionMessage()).isEqualTo("조회 계좌로 등록된 계좌가 없습니다."));
        verify(linkedAccountRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("연동할 입출금 계좌가 하나도 없으면 오류로 안내한다")
    void failsWhenNoEligibleAccount() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(any(), anyString(), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", KOOKMIN, null, null))
                .thenReturn(new BankAccountsResult(List.of(), null, null));

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN)))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.ACCOUNT_NO_ELIGIBLE_ACCOUNT);
        verify(linkedAccountRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("카드사는 보유카드를 조회해 카드마다 한 행을 저장하고, 잔액·미배분 포함은 비워 둔다")
    void linksCardsWithoutBalance() {
        givenUserAndExisting(List.of(existingAccount(KOOKMIN, "cid-1")));
        when(codefAccountClient.register(eq("cid-1"), eq(SHINHAN_CARD), eq(LinkedAccountType.CARD),
                anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefCardClient.fetchCards("cid-1", SHINHAN_CARD, "980225")).thenReturn(
                new CardsResult(List.of(
                        new Card("6056********0123", "OO체크카드", "체크/본인"),
                        new Card("6253********0456", "할인카드", "신용/본인")), null, null));
        givenSavedEcho();

        List<LinkedAccountResponse> responses = service.link(USER_ID, request(SHINHAN_CARD)).linkedAccounts();

        ArgumentCaptor<List<LinkedAccount>> captor = ArgumentCaptor.captor();
        verify(linkedAccountRepository).saveAll(captor.capture());
        List<LinkedAccount> saved = captor.getValue();
        assertThat(saved).hasSize(2);
        assertThat(saved).allSatisfy(card -> {
            assertThat(card.getType()).isEqualTo(LinkedAccountType.CARD);
            assertThat(card.getBalance()).isNull();
            assertThat(card.getBalanceUpdatedAt()).isNull();
            assertThat(card.isActive()).isFalse();
            assertThat(card.getConnectedId()).isEqualTo("cid-1");
        });
        assertThat(saved.get(0).getAccountNumber()).isEqualTo("6056********0123");
        assertThat(responses).extracting(LinkedAccountResponse::accountNumberLast4).containsExactly("0123", "0456");
        assertThat(responses).extracting(LinkedAccountResponse::institutionName).containsOnly("신한카드");
        verifyNoInteractions(codefBankAccountClient);
    }

    @Test
    @DisplayName("연동할 카드가 하나도 없으면 오류로 안내한다")
    void failsWhenNoCard() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(any(), anyString(), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefCardClient.fetchCards("cid-1", SHINHAN_CARD, "980225"))
                .thenReturn(new CardsResult(List.of(), null, null));

        assertThatThrownBy(() -> service.link(USER_ID, request(SHINHAN_CARD)))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.ACCOUNT_NO_ELIGIBLE_ACCOUNT);
        verify(linkedAccountRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("보유카드 조회가 거절되면 기관 코드와 사유를 전달한다")
    void deliversCardListFailure() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(any(), anyString(), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefCardClient.fetchCards("cid-1", SHINHAN_CARD, "980225"))
                .thenReturn(new CardsResult(List.of(), "CF-12801", "조회에 실패했습니다."));

        assertThatThrownBy(() -> service.link(USER_ID, request(SHINHAN_CARD)))
                .isInstanceOfSatisfying(AccountLinkRejectedException.class, e -> {
                    assertThat(e.getInstitutionCode()).isEqualTo("CF-12801");
                    assertThat(e.getInstitutionMessage()).isEqualTo("조회에 실패했습니다.");
                });
    }

    private void givenRegisteredBank() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(any(), anyString(), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
    }

    @Test
    @DisplayName("보유계좌 조회가 실패하면 방금 만든 CODEF 등록을 지우고 원래 사유를 전달한다")
    void rollsBackRegistrationWhenFetchFails() {
        givenRegisteredBank();
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", KOOKMIN, null, null))
                .thenReturn(new BankAccountsResult(List.of(), "CF-02100", "조회 계좌로 등록된 계좌가 없습니다."));
        when(codefAccountClient.unregister("cid-1", KOOKMIN, LinkedAccountType.BANK))
                .thenReturn(new CodefAccountResult(null, null, null));

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN)))
                .isInstanceOfSatisfying(AccountLinkRejectedException.class,
                        e -> assertThat(e.getInstitutionCode()).isEqualTo("CF-02100"));
        verify(codefAccountClient).unregister("cid-1", KOOKMIN, LinkedAccountType.BANK);
    }

    @Test
    @DisplayName("연동할 계좌가 없으면 CODEF 등록을 지운다")
    void rollsBackRegistrationWhenNoEligibleAccount() {
        givenRegisteredBank();
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", KOOKMIN, null, null))
                .thenReturn(new BankAccountsResult(List.of(), null, null));
        when(codefAccountClient.unregister("cid-1", KOOKMIN, LinkedAccountType.BANK))
                .thenReturn(new CodefAccountResult(null, null, null));

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN))).isInstanceOf(GeneralException.class);
        verify(codefAccountClient).unregister("cid-1", KOOKMIN, LinkedAccountType.BANK);
    }

    @Test
    @DisplayName("조회 중 예외가 나도 CODEF 등록을 지우고 그 예외를 그대로 던진다")
    void rollsBackRegistrationWhenFetchThrows() {
        givenRegisteredBank();
        RuntimeException timeout = new IllegalStateException("timeout");
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", KOOKMIN, null, null)).thenThrow(timeout);
        when(codefAccountClient.unregister("cid-1", KOOKMIN, LinkedAccountType.BANK))
                .thenReturn(new CodefAccountResult(null, null, null));

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN))).isSameAs(timeout);
        verify(codefAccountClient).unregister("cid-1", KOOKMIN, LinkedAccountType.BANK);
    }

    @Test
    @DisplayName("등록을 지우는 데 실패해도 원래 오류를 유지한다")
    void keepsOriginalErrorWhenRollbackFails() {
        givenRegisteredBank();
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", KOOKMIN, null, null))
                .thenReturn(new BankAccountsResult(List.of(), "CF-02100", "조회 계좌로 등록된 계좌가 없습니다."));
        when(codefAccountClient.unregister("cid-1", KOOKMIN, LinkedAccountType.BANK))
                .thenThrow(new IllegalStateException("codef down"));

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN)))
                .isInstanceOf(AccountLinkRejectedException.class);
    }

    @Test
    @DisplayName("저장이 실패하면 CODEF 등록을 지우고 그 예외를 그대로 던진다")
    void rollsBackRegistrationWhenSaveFails() {
        givenRegisteredBank();
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", KOOKMIN, null, null)).thenReturn(
                new BankAccountsResult(List.of(new BankAccount("1002440001234", "입출금통장", 1_000L)), null, null));
        RuntimeException dbDown = new IllegalStateException("db down");
        when(linkedAccountRepository.saveAll(any())).thenThrow(dbDown);
        when(codefAccountClient.unregister("cid-1", KOOKMIN, LinkedAccountType.BANK))
                .thenReturn(new CodefAccountResult(null, null, null));

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN))).isSameAs(dbDown);
        verify(codefAccountClient).unregister("cid-1", KOOKMIN, LinkedAccountType.BANK);
    }

    @Test
    @DisplayName("여러 기관을 보내면 첫 기관이 발급한 connectedId에 다음 기관을 추가한다")
    void linksSeveralInstitutionsWithOneConnectedId() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(isNull(), eq(KOOKMIN), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefAccountClient.register(eq("cid-1"), eq(SHINHAN), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", KOOKMIN, null, null)).thenReturn(
                new BankAccountsResult(List.of(new BankAccount("1002440001234", "입출금통장", 1_000L)), null, null));
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", SHINHAN, null, null)).thenReturn(
                new BankAccountsResult(List.of(new BankAccount("110123456789", "쏠통장", 2_000L)), null, null));
        givenSavedEcho();

        LinkedAccountLinkResponse response = service.link(USER_ID, request(KOOKMIN, SHINHAN));

        assertThat(response.linkedAccounts()).extracting(LinkedAccountResponse::institutionName)
                .containsExactly("국민은행", "신한은행");
        assertThat(response.failed()).isEmpty();
    }

    @Test
    @DisplayName("일부 기관만 실패하면 성공한 기관은 저장하고 실패는 failed에 담는다")
    void partialFailureGoesToFailedList() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(isNull(), eq(KOOKMIN), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefAccountClient.register(eq("cid-1"), eq(SHINHAN), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult(null, "CF-12801", "비밀번호가 일치하지 않습니다."));
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", KOOKMIN, null, null)).thenReturn(
                new BankAccountsResult(List.of(new BankAccount("1002440001234", "입출금통장", 1_000L)), null, null));
        givenSavedEcho();

        LinkedAccountLinkResponse response = service.link(USER_ID, request(KOOKMIN, SHINHAN));

        assertThat(response.linkedAccounts()).hasSize(1);
        assertThat(response.failed()).singleElement().satisfies(failure -> {
            assertThat(failure.institutionCode()).isEqualTo(SHINHAN);
            assertThat(failure.code()).isEqualTo("LINK_INSTITUTION_AUTH_FAILED");
            assertThat(failure.message()).isEqualTo("비밀번호가 일치하지 않습니다.");
        });
    }

    @Test
    @DisplayName("한 곳도 연동하지 못하면 첫 실패 사유로 오류를 던진다")
    void throwsFirstFailureWhenNothingLinked() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(any(), anyString(), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult(null, "CF-12801", "비밀번호가 일치하지 않습니다."));

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN, SHINHAN)))
                .isInstanceOfSatisfying(AccountLinkRejectedException.class,
                        e -> assertThat(e.getInstitutionMessage()).isEqualTo("비밀번호가 일치하지 않습니다."));
    }

    @Test
    @DisplayName("같은 기관을 한 요청에 두 번 보내면 두 번째는 실패로 담는다")
    void duplicateInstitutionInRequestFails() {
        givenUserAndExisting(List.of());
        when(codefAccountClient.register(isNull(), eq(KOOKMIN), any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new CodefAccountResult("cid-1", null, null));
        when(codefBankAccountClient.fetchDemandDepositAccounts("cid-1", KOOKMIN, null, null)).thenReturn(
                new BankAccountsResult(List.of(new BankAccount("1002440001234", "입출금통장", 1_000L)), null, null));
        givenSavedEcho();

        LinkedAccountLinkResponse response = service.link(USER_ID, request(KOOKMIN, KOOKMIN));

        assertThat(response.linkedAccounts()).hasSize(1);
        assertThat(response.failed()).extracting(LinkedAccountLinkResponse.FailedInstitution::code)
                .containsExactly("ACCOUNT_ALREADY_LINKED");
    }

    @Test
    @DisplayName("기관 종류(type)가 기관코드와 맞지 않으면 지원하지 않는 기관으로 본다")
    void typeMismatchIsUnsupported() {
        givenUserAndExisting(List.of());
        LinkedAccountCreateRequest.Item mismatched = new LinkedAccountCreateRequest.Item(
                KOOKMIN, LinkedAccountType.CARD, LinkLoginType.ID_PASSWORD, "codef", "ENC", "980225");

        assertThatThrownBy(() -> service.link(USER_ID, new LinkedAccountCreateRequest(List.of(mismatched))))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.ACCOUNT_INSTITUTION_NOT_SUPPORTED);
        verifyNoInteractions(codefAccountClient);
    }

    @Test
    @DisplayName("CODEF 동의를 철회한 상태면 CODEF를 호출하지 않고 거절한다")
    void rejectsWhenCodefConsentWithdrawn() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        givenCodefConsent(false);

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN)))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.LINK_CONSENT_REQUIRED);
        verifyNoInteractions(codefAccountClient);
    }

    @Test
    @DisplayName("CODEF 동의 기록이 없으면 거절한다")
    void rejectsWhenNoCodefConsent() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(consentRepository.findFirstByUser_IdAndItemOrderByIdDesc(USER_ID, ConsentItem.CODEF))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.link(USER_ID, request(KOOKMIN)))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.LINK_CONSENT_REQUIRED);
        verifyNoInteractions(codefAccountClient);
    }

    private LinkedAccount ownedAccount(Long id, String institutionCode) {
        User owner = User.builder().email("o@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(owner, "id", USER_ID);
        LinkedAccount account = LinkedAccount.builder().user(owner).institutionCode(institutionCode)
                .type(LinkedAccountType.BANK).connectedId("cid-1").build();
        ReflectionTestUtils.setField(account, "id", id);
        return account;
    }

    @Test
    @DisplayName("해제하면 CODEF 등록을 지우고 같은 기관의 항목만 모두 해제한다")
    void unlinkRemovesWholeInstitution() {
        LinkedAccount first = ownedAccount(10L, KOOKMIN);
        LinkedAccount second = ownedAccount(11L, KOOKMIN);
        LinkedAccount other = ownedAccount(12L, SHINHAN);
        when(linkedAccountRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(first));
        when(linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(USER_ID))
                .thenReturn(List.of(first, second, other));
        when(codefAccountClient.unregister("cid-1", KOOKMIN, LinkedAccountType.BANK))
                .thenReturn(new CodefAccountResult("cid-1", null, null));

        service.unlink(USER_ID, 10L);

        assertThat(first.getDeletedAt()).isNotNull();
        assertThat(first.isActive()).isFalse();
        assertThat(second.getDeletedAt()).isNotNull();
        assertThat(other.getDeletedAt()).isNull();
    }

    @Test
    @DisplayName("CODEF 삭제가 실패하면 DB는 그대로 두고 사유를 전달한다")
    void unlinkKeepsRowsWhenCodefFails() {
        LinkedAccount account = ownedAccount(10L, KOOKMIN);
        when(linkedAccountRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(account));
        when(linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(USER_ID))
                .thenReturn(List.of(account));
        when(codefAccountClient.unregister(anyString(), anyString(), any()))
                .thenReturn(new CodefAccountResult(null, "CF-04000", "삭제에 실패했습니다."));

        assertThatThrownBy(() -> service.unlink(USER_ID, 10L))
                .isInstanceOf(AccountLinkRejectedException.class);
        assertThat(account.getDeletedAt()).isNull();
        verify(linkedAccountRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("탈퇴 때는 기관마다 한 번씩 CODEF를 해제하고, 실패해도 모든 계좌를 해제한다")
    void unlinkAllIgnoresCodefFailure() {
        LinkedAccount first = ownedAccount(10L, KOOKMIN);
        LinkedAccount second = ownedAccount(11L, KOOKMIN);
        LinkedAccount other = ownedAccount(12L, SHINHAN);
        when(linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(USER_ID))
                .thenReturn(List.of(first, second, other));
        when(codefAccountClient.unregister(anyString(), anyString(), any()))
                .thenReturn(new CodefAccountResult(null, "CF-04000", "삭제에 실패했습니다."));

        service.unlinkAll(USER_ID);

        verify(codefAccountClient, times(2)).unregister(anyString(), anyString(), any());
        assertThat(List.of(first, second, other)).allMatch(account -> account.getDeletedAt() != null);
    }

    @Test
    @DisplayName("다른 사용자의 계좌는 해제할 수 없다")
    void unlinkRejectsOtherUsersAccount() {
        when(linkedAccountRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(ownedAccount(10L, KOOKMIN)));

        assertThatThrownBy(() -> service.unlink(999L, 10L))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.ACCOUNT_FORBIDDEN);
        verifyNoInteractions(codefAccountClient);
    }

    @Test
    @DisplayName("없거나 이미 해제된 계좌는 404로 안내한다")
    void unlinkRejectsMissingAccount() {
        when(linkedAccountRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.unlink(USER_ID, 10L))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.ACCOUNT_NOT_FOUND);
        verifyNoInteractions(codefAccountClient);
    }

    @Test
    @DisplayName("목록 조회는 응답에 connectedId와 전체 계좌번호를 담지 않는다")
    void listResponseHidesSecrets() {
        LinkedAccount account = LinkedAccount.builder().user(user).institutionCode(KOOKMIN)
                .type(LinkedAccountType.BANK).connectedId("secret-cid")
                .accountNumber("1002440001234").accountNumberLast4("1234").build();
        when(linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(USER_ID))
                .thenReturn(List.of(account));

        LinkedAccountListResponse response = service.getLinkedAccounts(USER_ID);

        assertThat(response.linkedAccounts()).hasSize(1);
        assertThat(response.toString()).doesNotContain("secret-cid").doesNotContain("1002440001234");
    }

    @Test
    @DisplayName("목록은 계산에 포함되는 계좌의 잔액 합과 가장 오래된 동기화 시각을 함께 준다")
    void listHasTotalBalanceAndOldestSyncTime() {
        LinkedAccount bank = LinkedAccount.builder().user(user).institutionCode(KOOKMIN)
                .type(LinkedAccountType.BANK).connectedId("cid").balance(2_000_000L)
                .lastSyncedAt(java.time.LocalDateTime.of(2026, 10, 14, 9, 0)).build();
        LinkedAccount other = LinkedAccount.builder().user(user).institutionCode(SHINHAN)
                .type(LinkedAccountType.BANK).connectedId("cid").balance(500_000L)
                .lastSyncedAt(java.time.LocalDateTime.of(2026, 10, 13, 6, 0)).build();
        LinkedAccount excluded = LinkedAccount.builder().user(user).institutionCode(SHINHAN)
                .type(LinkedAccountType.BANK).connectedId("cid").balance(9_000_000L).isActive(false).build();
        LinkedAccount card = LinkedAccount.builder().user(user).institutionCode(SHINHAN_CARD)
                .type(LinkedAccountType.CARD).connectedId("cid").isActive(false).build();
        when(linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(USER_ID))
                .thenReturn(List.of(bank, other, excluded, card));

        LinkedAccountListResponse response = service.getLinkedAccounts(USER_ID);

        assertThat(response.totalBalance()).isEqualTo(2_500_000L);
        assertThat(response.lastSyncedAt()).isEqualTo(java.time.LocalDateTime.of(2026, 10, 13, 6, 0));
        assertThat(response.linkedAccounts()).hasSize(4);
    }

    @Test
    @DisplayName("연동한 계좌가 없으면 잔액 합은 0이고 동기화 시각은 null이다")
    void emptyListHasZeroTotalAndNoSyncTime() {
        when(linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(USER_ID))
                .thenReturn(List.of());

        LinkedAccountListResponse response = service.getLinkedAccounts(USER_ID);

        assertThat(response.totalBalance()).isZero();
        assertThat(response.lastSyncedAt()).isNull();
        assertThat(response.linkedAccounts()).isEmpty();
    }
}
