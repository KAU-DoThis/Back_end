package com.dothis.fintris.product.service;

import com.dothis.fintris.product.entity.Product;
import com.dothis.fintris.product.entity.ProductType;
import com.dothis.fintris.product.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

// 새로 받은 공시로 한 종류의 상품을 한 번에 바꾼다. 같은 상품은 고치고, 새 상품은 넣고, 공시에서 빠진 상품은 지운다
@Component
@RequiredArgsConstructor
public class ProductStore {

    private final ProductRepository productRepository;

    public record Result(int created, int updated, int deleted) {
    }

    @Transactional
    public Result replaceAll(ProductType type, List<Product> latest) {
        Map<String, Product> existing = productRepository.findAllByType(type).stream()
                .collect(Collectors.toMap(Product::optionKey, Function.identity()));
        List<Product> created = new ArrayList<>();
        int updated = 0;
        for (Product product : latest) {
            Product current = existing.remove(product.optionKey());
            if (current == null) {
                created.add(product);
            } else {
                current.refresh(product);
                updated++;
            }
        }
        productRepository.saveAll(created);
        productRepository.deleteAll(List.copyOf(existing.values()));
        return new Result(created.size(), updated, existing.size());
    }
}
