package com.dothis.fintris.global.config;

import com.dothis.fintris.account.dto.LinkedAccountCreateRequest;
import com.dothis.fintris.block.dto.BlockProposalConfirmRequest;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiConfigTest {

    @Test
    void 이름이_같은_안쪽_record도_DTO마다_다른_스키마가_된다() {
        ModelConverters converters = new ModelConverters(true);
        converters.addConverter(new OpenApiConfig().nestedNameModelResolver());

        Map<String, Schema> schemas = new HashMap<>();
        schemas.putAll(converters.readAll(BlockProposalConfirmRequest.class));
        schemas.putAll(converters.readAll(LinkedAccountCreateRequest.class));

        assertThat(schemas).containsKeys("BlockProposalConfirmRequest", "BlockProposalConfirmRequestItem",
                "LinkedAccountCreateRequest", "LinkedAccountCreateRequestItem");
        assertThat(schemas).doesNotContainKey("Item");
    }
}
