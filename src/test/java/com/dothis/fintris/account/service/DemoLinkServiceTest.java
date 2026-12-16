package com.dothis.fintris.account.service;

import com.dothis.fintris.account.code.AccountErrorCode;
import com.dothis.fintris.account.dto.LinkedAccountLinkResponse;
import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.entity.LinkedAccountType;
import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.global.config.properties.DemoLinkProperties;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.transaction.service.ManualSyncService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DemoLinkServiceTest {

    private static final Long USER_ID = 1L;
    private static final Long SOURCE_ID = 8L;

    @Mock LinkedAccountRepository linkedAccountRepository;
    @Mock LinkedAccountService linkedAccountService;
    @Mock ManualSyncService manualSyncService;

    private final DemoLinkProperties properties = new DemoLinkProperties();
    private DemoLinkService service;

    @BeforeEach
    void setUp() {
        service = new DemoLinkService(properties, linkedAccountRepository, linkedAccountService, manualSyncService);
    }

    private LinkedAccount source(boolean demo) {
        return LinkedAccount.builder().institutionCode("0020").type(LinkedAccountType.BANK)
                .connectedId("dev-cid").isDemo(demo).build();
    }

    private void assertDisabled() {
        assertThatThrownBy(() -> service.link(USER_ID))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.DEMO_LINK_DISABLED);
        verify(linkedAccountService, never()).linkDemo(any(), any());
        verify(manualSyncService, never()).start(any());
    }

    @Test
    @DisplayName("서버에서 꺼 두면 DEMO_LINK_DISABLED")
    void rejectsWhenDisabled() {
        properties.setSourceAccountId(SOURCE_ID);

        assertDisabled();
    }

    @Test
    @DisplayName("켜져 있어도 빌려줄 계좌가 없거나 해제됐으면 DEMO_LINK_DISABLED")
    void rejectsWhenSourceMissing() {
        properties.setEnabled(true);
        properties.setSourceAccountId(SOURCE_ID);
        when(linkedAccountRepository.findByIdAndDeletedAtIsNull(SOURCE_ID)).thenReturn(Optional.empty());

        assertDisabled();
    }

    @Test
    @DisplayName("빌려줄 계좌가 카드면 쓰지 않는다")
    void rejectsCardSource() {
        properties.setEnabled(true);
        properties.setSourceAccountId(SOURCE_ID);
        LinkedAccount card = LinkedAccount.builder().institutionCode("0309").type(LinkedAccountType.CARD)
                .connectedId("dev-cid").build();
        when(linkedAccountRepository.findByIdAndDeletedAtIsNull(SOURCE_ID)).thenReturn(Optional.of(card));

        assertDisabled();
    }

    @Test
    @DisplayName("빌려줄 계좌가 그 자체로 체험 연동이면 쓰지 않는다")
    void rejectsDemoSource() {
        properties.setEnabled(true);
        properties.setSourceAccountId(SOURCE_ID);
        when(linkedAccountRepository.findByIdAndDeletedAtIsNull(SOURCE_ID)).thenReturn(Optional.of(source(true)));

        assertDisabled();
    }

    @Test
    @DisplayName("켜져 있으면 개발자 계좌를 연결하고 거래를 가져오는 동기화를 시작한다")
    void linksAndStartsSync() {
        properties.setEnabled(true);
        properties.setSourceAccountId(SOURCE_ID);
        LinkedAccount source = source(false);
        LinkedAccountLinkResponse linked = new LinkedAccountLinkResponse(List.of(), List.of());
        when(linkedAccountRepository.findByIdAndDeletedAtIsNull(SOURCE_ID)).thenReturn(Optional.of(source));
        when(linkedAccountService.linkDemo(USER_ID, source)).thenReturn(linked);

        assertThat(service.link(USER_ID)).isSameAs(linked);
        verify(manualSyncService).start(USER_ID);
    }
}
