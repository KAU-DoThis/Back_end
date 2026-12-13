package com.dothis.fintris.transaction.client;

import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ClassifyAiRequestTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    @DisplayName("연동명세 칸 이름(camelCase)과 +09:00 시각으로 보내고 잔액은 보내지 않는다")
    void serializesAsSpec() {
        Transaction transaction = Transaction.builder()
                .id(101L)
                .occurredAt(LocalDateTime.of(2026, 10, 1, 9, 30, 15))
                .amount(4500)
                .direction(TransactionDirection.OUT)
                .merchantOrPayee("스타벅스 강남R점")
                .merchantType("커피전문점")
                .balanceAfter(100000L)
                .isCanceled(true)
                .build();

        JsonNode item = mapper.valueToTree(ClassifyAiRequest.of(1L, List.of(transaction), Set.of(101L))).path("transactions").get(0);

        assertThat(item.path("transactionId").asLong()).isEqualTo(101L);
        assertThat(item.path("occurredAt").asString()).isEqualTo("2026-10-01T09:30:15+09:00");
        assertThat(item.path("direction").asString()).isEqualTo("OUT");
        assertThat(item.path("isCanceled").asBoolean()).isTrue();
        assertThat(item.path("isOwnAccountTransfer").asBoolean()).isTrue();
        assertThat(item.path("accountType").isNull()).isTrue();
        assertThat(item.has("balanceAfter")).isFalse();
    }

    @Test
    @DisplayName("응답에 모르는 칸이 있어도 읽는다")
    void ignoresUnknownResponseFields() {
        String json = """
                {"results": [{"transactionId": 101, "categoryCode": "CAFE", "classifyStage": 1, "confidence": 0.9,
                  "classifiedBy": "AUTO", "status": "CONFIRMED", "excluded": false, "needsQuestion": false,
                  "questionType": null, "questionOptions": [], "matchedKeyword": "스타벅스"}]}
                """;

        ClassifyAiResponse response = mapper.readValue(json, ClassifyAiResponse.class);

        assertThat(response.results()).singleElement()
                .satisfies(result -> assertThat(result.categoryCode()).isEqualTo("CAFE"));
    }
}
