package com.example.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@Transactional(readOnly = true)
public class ProductService {

    private static final Logger log = LoggerFactory.getLogger(ProductService.class);

    private final ProductRepository productRepository;
    private final JdbcTemplate jdbcTemplate;

    public ProductService(ProductRepository productRepository, JdbcTemplate jdbcTemplate) {
        this.productRepository = productRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 通常クエリ: 全商品を取得する
     */
    public List<Product> findAll() {
        log.info("findAll: executing normal query");
        List<Product> products = productRepository.findAll();
        log.info("findAll: found {} products", products.size());
        return products;
    }

    /**
     * スロークエリ: sleep_ms(1500) を 1 回だけ呼んでから全件取得する
     * Hibernate のスロークエリログ閾値 (100ms) を超えるため WARN ログに記録される
     * Tempo 上では 2 本のスパン (sleep / findAll) として可視化される
     */
    public List<Product> findAllSlow() {
        log.warn("findAllSlow: start (sleep 1500ms + findAll)");
        // ① 1500ms かかる DB クエリ → スロークエリログに記録される
        jdbcTemplate.queryForObject("SELECT sleep_ms(1500)", Integer.class);
        // ② 通常の SELECT
        List<Product> products = productRepository.findAll();
        log.warn("findAllSlow: completed, found {} products", products.size());
        return products;
    }

    /**
     * エラークエリ: ゼロ除算で DB エラーを発生させる
     * Tempo のスパンにエラーステータスが記録される
     */
    public List<Product> findAllWithError() {
        log.error("findAllWithError: executing error query (division by zero)");
        return productRepository.findAllWithError();
    }
}
