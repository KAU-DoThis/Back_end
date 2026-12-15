package com.dothis.fintris.codef.client;

import com.dothis.fintris.codef.client.CodefApiClient.CodefResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class CodefBankAccountClient {

    private static final String ACCOUNT_LIST_PATH = "/v1/kr/bank/p/account/account-list";
    // 거래내역 API가 수시입출 계좌만 지원하므로 10(미분류)·11(수시입출)만 다룬다
    private static final Set<String> DEMAND_DEPOSIT_TYPES = Set.of("10", "11");

    private final CodefApiClient codefApiClient;

    // 우리은행은 조회 때도 출금계좌번호·비밀번호를 요구하므로 있으면 함께 보낸다 (없으면 null)
    public BankAccountsResult fetchDemandDepositAccounts(String connectedId, String organization,
                                                         String withdrawAccountNo, String encryptedWithdrawAccountPassword) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("connectedId", connectedId);
        body.put("organization", organization);
        if (withdrawAccountNo != null) {
            body.put("withdrawAccountNo", withdrawAccountNo);
        }
        if (encryptedWithdrawAccountPassword != null) {
            body.put("withdrawAccountPassword", encryptedWithdrawAccountPassword);
        }
        CodefResponse response = codefApiClient.post(ACCOUNT_LIST_PATH, body);
        return toResult(response, CodefTwoWay.from(ACCOUNT_LIST_PATH, body, response));
    }

    // 문자 인증번호를 붙여 보유계좌 조회를 이어 보낸다
    public BankAccountsResult continueDemandDepositAccounts(CodefTwoWay twoWay, String smsAuthNo) {
        CodefResponse response = codefApiClient.post(twoWay.path(), twoWay.continueBody(smsAuthNo));
        return toResult(response, CodefTwoWay.from(twoWay.path(), twoWay.body(), response));
    }

    private BankAccountsResult toResult(CodefResponse response, CodefTwoWay twoWay) {
        if (!response.isSuccess()) {
            // 어떤 값이 빠졌는지 등 기관이 준 자세한 사유를 덧붙인다
            String message = response.result().message();
            String extra = response.result().extraMessage();
            if (message != null && extra != null && !extra.isBlank()) {
                message = message + " (" + extra + ")";
            }
            return BankAccountsResult.failure(response.result().code(), message, twoWay);
        }

        List<BankAccount> accounts = new ArrayList<>();
        JsonNode deposits = response.data() == null ? null : response.data().path("resDepositTrust");
        // 계좌가 하나면 배열이 아니라 객체로 온다
        if (deposits != null && deposits.isObject()) {
            addIfDemandDeposit(accounts, deposits);
        } else if (deposits != null && deposits.isArray()) {
            for (JsonNode deposit : deposits) {
                addIfDemandDeposit(accounts, deposit);
            }
        }
        return BankAccountsResult.success(accounts);
    }

    private void addIfDemandDeposit(List<BankAccount> accounts, JsonNode deposit) {
        String accountNumber = text(deposit, "resAccount");
        String depositType = text(deposit, "resAccountDeposit");
        // Set.of는 contains(null)에서 예외를 던지므로 null을 먼저 거른다
        if (accountNumber == null || depositType == null || !DEMAND_DEPOSIT_TYPES.contains(depositType)) {
            return;
        }
        accounts.add(new BankAccount(accountNumber, text(deposit, "resAccountName"),
                parseWon(text(deposit, "resAccountBalance"))));
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.stringValue().isBlank() ? value.stringValue() : null;
    }

    // 금액은 문자열로 오고 비어 있을 수 있다. 원 단위 정수로만 받는다
    private Long parseWon(String amount) {
        if (amount == null) {
            return null;
        }
        String digits = amount.replace(",", "");
        int dot = digits.indexOf('.');
        try {
            return Long.parseLong(dot < 0 ? digits : digits.substring(0, dot));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public record BankAccount(String accountNumber, String accountName, Long balance) {
    }

    // twoWay가 있으면 문자 인증번호를 받아 이어 보내야 한다
    public record BankAccountsResult(List<BankAccount> accounts, String failureCode, String failureMessage,
                                     CodefTwoWay twoWay) {

        public BankAccountsResult(List<BankAccount> accounts, String failureCode, String failureMessage) {
            this(accounts, failureCode, failureMessage, null);
        }

        static BankAccountsResult success(List<BankAccount> accounts) {
            return new BankAccountsResult(accounts, null, null);
        }

        static BankAccountsResult failure(String code, String message, CodefTwoWay twoWay) {
            return new BankAccountsResult(List.of(), code, message, twoWay);
        }

        public boolean isSuccess() {
            return failureCode == null;
        }
    }
}
