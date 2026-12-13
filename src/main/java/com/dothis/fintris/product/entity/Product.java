package com.dothis.fintris.product.entity;

import com.dothis.fintris.global.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;

// 금융상품 (F-24). 상품·저축 기간·금리 유형·적립 방식마다 한 행
@Entity
@Table(name = "products")
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Product extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "product_id")
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProductType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProductSector sector;

    @Column(nullable = false, length = 20)
    private String finCoNo;

    @Column(nullable = false, length = 50)
    private String finPrdtCd;

    @Column(nullable = false, length = 100)
    private String institution;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false)
    private int termMonths;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private RateType rateType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private ReserveType reserveType;

    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal baseRate;

    @Column(precision = 5, scale = 2)
    private BigDecimal maxRate;

    @Column(columnDefinition = "TEXT")
    private String conditions;

    private String joinWay;

    private String joinMember;

    @Column(nullable = false)
    private boolean joinRestricted; // 공시의 가입 제한(서민전용·일부제한)

    private Long maxLimit;

    @Column(nullable = false)
    private LocalDate baseDate;

    // 같은 상품을 다시 받으면 공시 내용만 바꾼다
    public void refresh(Product latest) {
        this.institution = latest.institution;
        this.name = latest.name;
        this.baseRate = latest.baseRate;
        this.maxRate = latest.maxRate;
        this.conditions = latest.conditions;
        this.joinWay = latest.joinWay;
        this.joinMember = latest.joinMember;
        this.joinRestricted = latest.joinRestricted;
        this.maxLimit = latest.maxLimit;
        this.baseDate = latest.baseDate;
    }

    // 상품을 가리키는 키. 이 키가 같으면 같은 행이다
    public String optionKey() {
        return String.join("|", type.name(), finCoNo, finPrdtCd, String.valueOf(termMonths),
                rateType.name(), reserveType.name());
    }
}
