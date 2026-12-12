package com.dothis.fintris.user.service;

import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.account.service.LinkedAccountService;
import com.dothis.fintris.user.dto.ConsentChangeRequest;
import com.dothis.fintris.user.entity.ConsentItem;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.repository.ConsentRepository;
import com.dothis.fintris.user.repository.UserRepository;
import com.dothis.fintris.user.repository.UserSettingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceConsentChangeTest {

    @Mock UserRepository userRepository;
    @Mock ConsentRepository consentRepository;
    @Mock UserSettingRepository userSettingRepository;
    @Mock LinkedAccountRepository linkedAccountRepository;
    @Mock LinkedAccountService linkedAccountService;
    @Mock ObjectProvider<UserService> self;

    UserService userService;

    @BeforeEach
    void setUp() {
        userService = new UserService(userRepository, consentRepository, userSettingRepository,
                linkedAccountRepository, linkedAccountService, self);
        when(self.getObject()).thenReturn(userService);
        when(userRepository.findById(1L)).thenReturn(Optional.of(mock(User.class)));
    }

    @Test
    @DisplayName("CODEF 철회를 재확인하면 동의를 저장하고 연동을 모두 끊는다")
    void confirmedCodefWithdrawalUnlinksAccounts() {
        userService.changeConsent(1L, "CODEF", new ConsentChangeRequest(false, ConsentItem.CURRENT_DOC_VERSION, true));

        verify(consentRepository).save(any());
        verify(linkedAccountService).unlinkAll(1L);
    }

    @Test
    @DisplayName("재확인 전 CODEF 철회는 영향만 알려 주고 연동을 끊지 않는다")
    void unconfirmedCodefWithdrawalKeepsAccounts() {
        userService.changeConsent(1L, "CODEF", new ConsentChangeRequest(false, ConsentItem.CURRENT_DOC_VERSION, false));

        verify(consentRepository, never()).save(any());
        verify(linkedAccountService, never()).unlinkAll(any());
    }
}
