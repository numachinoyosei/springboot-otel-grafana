package com.example.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/products")
public class ProductController {

    private static final Logger log = LoggerFactory.getLogger(ProductController.class);

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    /** 通常クエリ */
    @GetMapping
    public List<Product> findAll() {
        return productService.findAll();
    }

    /** スロークエリ (H2 SLEEP 3秒) */
    @GetMapping("/slow")
    public List<Product> findAllSlow() {
        return productService.findAllSlow();
    }

    /** エラークエリ (ゼロ除算) */
    @GetMapping("/error")
    public List<Product> findAllWithError() {
        return productService.findAllWithError();
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleError(Exception ex) {
        log.error("Request failed: {}", ex.getMessage(), ex);
        return ResponseEntity.internalServerError()
                .body(Map.of("error", ex.getClass().getSimpleName(), "message", ex.getMessage()));
    }
}
