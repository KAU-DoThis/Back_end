package com.dothis.fintris.product.repository;

import com.dothis.fintris.product.entity.Product;
import com.dothis.fintris.product.entity.ProductType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProductRepository extends JpaRepository<Product, Long> {

    List<Product> findAllByType(ProductType type);

    boolean existsByType(ProductType type);

    // 목표 기한 안에 만기가 오는 기간의 상품만
    List<Product> findAllByTypeAndTermMonthsLessThanEqual(ProductType type, int termMonths);
}
