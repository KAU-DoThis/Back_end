package com.dothis.fintris.product.service;

import com.dothis.fintris.product.client.FssProductClient;
import com.dothis.fintris.product.client.FssProductClient.BaseInfo;
import com.dothis.fintris.product.client.FssProductClient.Option;
import com.dothis.fintris.product.client.FssProductClient.SavingPage;
import com.dothis.fintris.product.entity.Product;
import com.dothis.fintris.product.entity.ProductSector;
import com.dothis.fintris.product.entity.ProductType;
import com.dothis.fintris.product.entity.RateType;
import com.dothis.fintris.product.entity.ReserveType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 금융감독원 '금융상품 한눈에'의 은행·저축은행 적금을 모두 받아 products에 넣는다 (F-24)
// 하나라도 받지 못하면 DB는 그대로 둔다 (일부만 받은 채로 나머지 상품을 지우지 않게)
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductLoader {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    private final FssProductClient fssProductClient;
    private final ProductStore productStore;

    public void loadSavings() {
        if (!fssProductClient.isConfigured()) {
            log.info("FSS_API_KEY가 없어 금융상품을 받지 않습니다.");
            return;
        }
        List<Product> products;
        try {
            products = fetchSavings();
        } catch (FssProductClient.FssApiException e) {
            log.warn("금융상품을 받지 못해 기존 상품을 그대로 둡니다: {}", e.getMessage());
            return;
        }
        ProductStore.Result result = productStore.replaceAll(ProductType.SAVINGS, products);
        log.info("적금 상품을 받았습니다. 전체={}, 추가={}, 변경={}, 삭제={}",
                products.size(), result.created(), result.updated(), result.deleted());
    }

    List<Product> fetchSavings() {
        LocalDate today = LocalDate.now(KST);
        Map<String, Product> products = new LinkedHashMap<>();
        for (ProductSector sector : ProductSector.values()) {
            int maxPage = 1;
            for (int page = 1; page <= maxPage; page++) {
                SavingPage result = fssProductClient.fetchSavings(sector.getTopFinGrpNo(), page);
                maxPage = result.maxPageNo();
                Map<String, BaseInfo> bases = new HashMap<>();
                result.baseList().forEach(base -> bases.put(key(base.finCoNo(), base.finPrdtCd()), base));
                for (Option option : result.optionList()) {
                    Product product = toProduct(sector, bases.get(key(option.finCoNo(), option.finPrdtCd())), option, today);
                    if (product != null) {
                        products.putIfAbsent(product.optionKey(), product);
                    }
                }
            }
        }
        return new ArrayList<>(products.values());
    }

    // 기간·금리·유형을 알 수 없는 행은 비교할 수 없어 건너뛴다
    static Product toProduct(ProductSector sector, BaseInfo base, Option option, LocalDate today) {
        RateType rateType = switch (String.valueOf(option.intrRateType())) {
            case "S" -> RateType.SIMPLE;
            case "M" -> RateType.COMPOUND;
            default -> null;
        };
        ReserveType reserveType = switch (String.valueOf(option.rsrvType())) {
            case "S" -> ReserveType.FIXED;
            case "F" -> ReserveType.FREE;
            default -> null;
        };
        if (base == null || rateType == null || reserveType == null
                || option.saveTrm() == null || option.saveTrm() <= 0 || option.intrRate() == null) {
            return null;
        }
        return Product.builder()
                .type(ProductType.SAVINGS)
                .sector(sector)
                .finCoNo(base.finCoNo())
                .finPrdtCd(base.finPrdtCd())
                .institution(base.korCoNm())
                .name(base.finPrdtNm())
                .termMonths(option.saveTrm())
                .rateType(rateType)
                .reserveType(reserveType)
                .baseRate(option.intrRate())
                .maxRate(option.intrRate2())
                .conditions(base.spclCnd())
                .joinWay(base.joinWay())
                .joinMember(base.joinMember())
                .joinRestricted(!"1".equals(base.joinDeny()))
                .maxLimit(base.maxLimit())
                .baseDate(parseDay(base.dclsStrtDay(), today))
                .build();
    }

    private static LocalDate parseDay(String value, LocalDate fallback) {
        try {
            return value == null ? fallback : LocalDate.parse(value, DAY);
        } catch (DateTimeParseException e) {
            return fallback;
        }
    }

    private static String key(String finCoNo, String finPrdtCd) {
        return finCoNo + "|" + finPrdtCd;
    }
}
