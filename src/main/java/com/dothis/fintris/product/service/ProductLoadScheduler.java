package com.dothis.fintris.product.service;

import com.dothis.fintris.product.entity.ProductType;
import com.dothis.fintris.product.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// 금융감독원 공시는 한 달에 한 번 바뀐다. 매달 2일 05시에 다시 받는다 (1일 공시가 늦게 올라오는 경우가 있다)
// 상품이 하나도 없으면(처음 띄운 DB) 서버가 뜰 때 바로 받는다
@Component
@RequiredArgsConstructor
public class ProductLoadScheduler {

    private final ProductRepository productRepository;
    private final ProductLoader productLoader;

    @Scheduled(cron = "0 0 5 2 * *", zone = "Asia/Seoul")
    public void loadMonthly() {
        productLoader.loadSavings();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void loadIfEmpty() {
        if (!productRepository.existsByType(ProductType.SAVINGS)) {
            productLoader.loadSavings();
        }
    }
}
