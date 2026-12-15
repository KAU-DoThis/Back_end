package com.dothis.fintris.block.entity;

import com.dothis.fintris.global.entity.BaseEntity;
import com.dothis.fintris.user.entity.User;
import jakarta.persistence.Column;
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
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;

@Entity
@Table(name = "blocks")
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Block extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "block_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BlockType type;

    @Column(nullable = false, length = 50)
    private String name;

    @Column(length = 50)
    private String icon;

    // 색을 고르기 전에 만든 블록은 null이라 colorOrDefault()로 읽는다
    @Enumerated(EnumType.STRING)
    @Column(length = 1)
    private BlockColor color;

    @Column(nullable = false)
    private long balance;

    @Column(nullable = false)
    private boolean isDefault; // 기본 사용형 블록, 삭제 불가

    private Long targetAmount; // 목표형만

    @Column(nullable = false)
    private LocalDate startDate;

    private LocalDate dueDate; // 사용형=기간 끝, 목표형=기한

    @JdbcTypeCode(SqlTypes.JSON)
    private BlockRule rule;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BlockStatus status = BlockStatus.SAFE;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private BlockCreatedBy createdBy = BlockCreatedBy.USER;

    @Column(nullable = false)
    private int displayOrder;

    @Version
    private Long version;

    private LocalDateTime deletedAt;

    public boolean isOwnedBy(Long userId) {
        return user.getId().equals(userId);
    }

    public BlockColor colorOrDefault() {
        return (color != null) ? color : BlockColor.defaultFor(type);
    }

    // null인 값은 바꾸지 않는다 (PATCH). rule은 서비스에서 병합한 결과를 받는다
    public void update(String name, String icon, BlockColor color, Long targetAmount,
                       LocalDate startDate, LocalDate dueDate, BlockRule rule) {
        if (name != null) this.name = name;
        if (icon != null) this.icon = icon;
        if (color != null) this.color = color;
        if (targetAmount != null) this.targetAmount = targetAmount;
        if (startDate != null) this.startDate = startDate;
        if (dueDate != null) this.dueDate = dueDate;
        if (rule != null) this.rule = rule;
    }

    // 잔액은 이동·배분으로만 바뀐다. 모자란지는 서비스에서 먼저 확인한다
    public void withdraw(long amount) {
        this.balance -= amount;
    }

    public void deposit(long amount) {
        this.balance += amount;
    }

    // 사용형은 매월 1일~말일이 한 기간이다 (F-04, API 명세 v4 사용형 rule)
    // 기간이 지났으면 오늘이 속한 달로 넘긴다. 잔액은 그대로 두고 기간만 바꾼다
    public boolean rollSpendingPeriod(LocalDate today) {
        if (type != BlockType.SPENDING || dueDate == null || !dueDate.isBefore(today)) {
            return false;
        }
        this.startDate = today.withDayOfMonth(1);
        this.dueDate = today.with(TemporalAdjusters.lastDayOfMonth());
        return true;
    }

    public void changeOrder(int displayOrder) {
        this.displayOrder = displayOrder;
    }

    // 소프트 삭제. 잔액은 0으로 만들고, 미배분으로 돌려보낼 금액을 반환한다
    public long delete(LocalDateTime now) {
        long returned = this.balance;
        this.balance = 0;
        this.deletedAt = now;
        return returned;
    }
}
