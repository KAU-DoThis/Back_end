package com.dothis.fintris.account.entity;

import com.dothis.fintris.global.entity.BaseEntity;
import com.dothis.fintris.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

@Entity
@Table(name = "linked_accounts")
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LinkedAccount extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "linked_account_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, length = 10)
    private String institutionCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private LinkedAccountType type;

    // 암호화해서 저장하는 CODEF connectedId. 응답에 노출하지 않는다
    @Convert(converter = EncryptedStringConverter.class)
    @Column(nullable = false, length = 512)
    private String connectedId;

    @Column(length = 100)
    private String accountName;

    // 거래내역 조회에 전체 계좌번호가 필요해 암호화해서 저장한다. 응답에는 노출하지 않는다
    @Convert(converter = EncryptedStringConverter.class)
    @Column(length = 512)
    private String accountNumber; // 카드는 null

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 4)
    private String accountNumberLast4; // 화면 표시용

    // 우리은행은 거래내역을 조회할 때마다 출금계좌번호·비밀번호를 요구해 이 기관만 예외로 저장한다.
    // 비밀번호는 원문이 아니라 CODEF 공개키로 암호화된 값(CODEF만 풀 수 있음)을 한 번 더 암호화한 것이다. 응답·로그에 노출하지 않는다
    @Convert(converter = EncryptedStringConverter.class)
    @Column(length = 512)
    private String withdrawAccountNo;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(length = 1024)
    private String withdrawAccountPassword;

    private Long balance; // 카드는 null

    private LocalDateTime balanceUpdatedAt;

    @Builder.Default
    @Column(nullable = false)
    private boolean isActive = true; // 미배분 잔액 계산 포함 여부

    // 개발자 계좌 체험으로 빌린 연동. CODEF 등록은 개발자 것이라 해제·탈퇴해도 지우지 않는다
    @Builder.Default
    @Column(nullable = false)
    private boolean isDemo = false;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private LinkedAccountStatus status = LinkedAccountStatus.ACTIVE;

    private LocalDateTime lastSyncedAt;

    private LocalDateTime deletedAt;

    // 연동을 끊으면 더는 조회하지 않으므로 출금계좌 정보도 지운다
    public void unlink(LocalDateTime now) {
        this.deletedAt = now;
        this.isActive = false;
        this.withdrawAccountNo = null;
        this.withdrawAccountPassword = null;
    }

    // 잔액을 모르면 기존 값을 둔다. 동기화에 성공했으면 이전의 만료·오류 상태는 풀린다
    public void markSynced(LocalDateTime now, Long latestBalance) {
        this.lastSyncedAt = now;
        this.status = LinkedAccountStatus.ACTIVE;
        if (latestBalance != null) {
            this.balance = latestBalance;
            this.balanceUpdatedAt = now;
        }
    }

    public void markSyncFailed(LinkedAccountStatus failedStatus) {
        this.status = failedStatus;
    }

    public boolean isOwnedBy(Long userId) {
        return user.getId().equals(userId);
    }
}
