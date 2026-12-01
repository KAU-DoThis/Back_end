package com.dothis.fintris.saving.entity;

import com.dothis.fintris.category.entity.Category;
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
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

// 절약 후보 (기능명세서 F-02). 조회 때마다 다시 계산하고, 같은 달·카테고리면 같은 행을 고쳐 ID를 유지한다
@Entity
@Table(name = "saving_suggestions",
        uniqueConstraints = @UniqueConstraint(name = "uk_saving_suggestions_month",
                columnNames = {"user_id", "category_id", "base_month"}))
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SavingSuggestion extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "saving_suggestion_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Column(nullable = false, length = 7, columnDefinition = "CHAR(7)")
    private String baseMonth; // yyyy-MM

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SuggestionReason reason;

    @Column(name = "action_text", nullable = false)
    private String action;

    @Column(nullable = false)
    private long baseAmount;

    @Column(name = "expected_saving_amount", nullable = false)
    private long expectedSaving;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SuggestionStatus status = SuggestionStatus.PENDING;

    public boolean isOwnedBy(Long userId) {
        return user.getId().equals(userId);
    }

    // 다시 계산한 값으로 고친다. 상태(관심 없음·목표 설정)는 그대로 둔다
    public void refresh(SuggestionReason reason, String action, long baseAmount, long expectedSaving) {
        this.reason = reason;
        this.action = action;
        this.baseAmount = baseAmount;
        this.expectedSaving = expectedSaving;
    }

    public void changeStatus(SuggestionStatus status) {
        this.status = status;
    }
}
