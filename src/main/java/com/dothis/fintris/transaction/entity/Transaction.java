package com.dothis.fintris.transaction.entity;

import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.block.entity.Block;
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
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Set;

// classify_stage는 AI 내부 단계라 BE에서 쓰게 되면 추가한다
@Entity
@Table(name = "transactions", uniqueConstraints = @UniqueConstraint(
        name = "uk_transactions_external_key", columnNames = {"user_id", "external_key"}))
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Transaction extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "transaction_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "linked_account_id") // 현금 빠른 입력은 null
    private LinkedAccount linkedAccount;

    @Column(nullable = false)
    private LocalDateTime occurredAt;

    @Column(nullable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 5)
    private TransactionDirection direction;

    private String merchantOrPayee;

    @Column(length = 100)
    private String merchantType; // 카드 가맹점 업종. 은행·현금은 null

    private Long balanceAfter;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionSource source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionStatus status;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category; // 분류 전 null

    @Column(precision = 4, scale = 3)
    private BigDecimal confidence; // 분류 신뢰도 0~1

    @Column(length = 30)
    private String contextTag; // 맥락 질문 답변 태그 (F-15)

    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private ClassifiedBy classifiedBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "block_id")
    private Block block; // 블록 반영 전 null

    private Long blockAmount; // 반영 블록에서 실제로 뺀 금액. 블록이 0에서 멈추면 거래 금액보다 작다

    private Long fundAmount; // 블록이 0에서 멈춰 모자란 금액 중 나눌 돈에서 뺀 금액 (#59). 없으면 null

    @Column(nullable = false)
    private boolean excluded; // 자기 계좌 간 이동 등 소비 집계 제외

    // 체크카드 결제의 은행 쪽 출금. 카드 승인과 같은 결제라 거래 목록에서 뺀다
    @Column(nullable = false)
    private boolean checkCardDuplicate;

    @Column(nullable = false)
    private boolean isCanceled;

    // 야근·업무로 답해 절약 후보에서 뺀 거래를 사용자가 다시 넣었다 (F-02)
    @Column(nullable = false)
    private boolean savingIncluded;

    // CODEF 중복 판정 키 (v5). 사용자 안에서 유일하다
    private String externalKey;

    // 블록 잔액은 BlockReflector가 바꾸고, 거래에는 어디서 얼마를 뺐는지만 남긴다
    public void reflectTo(Block block, long deducted) {
        reflectTo(block, deducted, 0);
    }

    public void reflectTo(Block block, long deducted, long fromFunds) {
        this.block = block;
        this.blockAmount = deducted;
        this.fundAmount = fromFunds > 0 ? fromFunds : null;
    }

    public void releaseBlock() {
        this.block = null;
        this.blockAmount = null;
        this.fundAmount = null;
    }

    // 취소·금액 변경 뒤 블록 잔액은 BlockReflector의 정리 단계에서 다시 맞춘다
    public void cancel() {
        this.isCanceled = true;
    }

    // 체크카드 중복 등 쓴 돈으로 세지 않을 거래
    public void excludeFromSpending() {
        this.excluded = true;
    }

    // 체크카드 결제의 은행 쪽 출금: 쓴 돈에서 빼고 거래 목록에도 보이지 않게 한다
    public void markCheckCardDuplicate() {
        this.excluded = true;
        this.checkCardDuplicate = true;
    }

    // 부분 취소로 남은 금액만 남긴다
    public void changeAmount(long amount) {
        this.amount = amount;
    }

    // 사용자가 고친 분류는 자동 분류보다 우선한다 (F-20)
    public void changeCategoryByUser(Category category) {
        this.category = category;
        this.classifiedBy = ClassifiedBy.USER;
    }

    // AI 자동 분류 결과 (F-20). 카테고리를 못 정했으면 null로 두고, 소비 제외면 제외로 바꾼다
    // 사용자·규칙이 정한 분류는 덮어쓰지 않도록 부르는 쪽이 classifiedBy가 비어 있을 때만 부른다
    public void classifyAuto(Category category, BigDecimal confidence, TransactionStatus status, boolean excluded) {
        this.category = category;
        this.confidence = confidence;
        this.classifiedBy = ClassifiedBy.AUTO;
        // 빠른 입력 임시 거래(PROVISIONAL)는 실제 거래와 맞춰질 때까지 상태를 그대로 둔다
        if (this.status != TransactionStatus.PROVISIONAL && status != null) {
            this.status = status;
        }
        if (excluded) {
            this.excluded = true;
        }
    }

    // 저장된 "묻지 않기" 규칙의 답으로 분류한다 (F-15)
    public void applyRule(Category category) {
        this.category = category;
        this.classifiedBy = ClassifiedBy.RULE;
        if (this.status == TransactionStatus.NEEDS_REVIEW) {
            this.status = TransactionStatus.CONFIRMED;
        }
    }

    // 확인 필요 거래를 사용자가 맞다고 확인했다
    public void confirmReview() {
        this.status = TransactionStatus.CONFIRMED;
    }

    // 야간 배달 질문에 야근으로 답한 거래는 줄일 수 없는 지출로 보고 절약 후보에서 뺀다 (F-02-2)
    // TODO: 답 코드가 AI와 정해지면(BE↔AI 연동 명세 6절 3번) 그 값만 남긴다. 지금 AI는 한글 "야근"을 준다
    public static final Set<String> UNAVOIDABLE_TAGS = Set.of("야근", "OVERTIME");

    public boolean isSavingExcluded() {
        return contextTag != null && UNAVOIDABLE_TAGS.contains(contextTag) && !savingIncluded;
    }

    public void includeInSaving() {
        this.savingIncluded = true;
    }

    // 카테고리는 그대로 두고 맥락(야간 배달 이유 등)만 남긴다 (F-15)
    public void tagContext(String tag) {
        this.contextTag = tag;
    }

    public boolean isOwnedBy(Long userId) {
        return user.getId().equals(userId);
    }
}
