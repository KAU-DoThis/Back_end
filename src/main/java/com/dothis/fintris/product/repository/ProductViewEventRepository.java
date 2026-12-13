package com.dothis.fintris.product.repository;

import com.dothis.fintris.product.entity.ProductViewEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductViewEventRepository extends JpaRepository<ProductViewEvent, Long> {
}
