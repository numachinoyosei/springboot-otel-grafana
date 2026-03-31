package com.example.demo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ProductRepository extends JpaRepository<Product, Long> {


    /**
     * エラークエリ: ゼロ除算で DB レベルのエラーを発生させる
     * Tempo 上でエラースパンとして可視化される
     */
    @Query(value = "SELECT p.* FROM products p WHERE p.id = (1 / 0)", nativeQuery = true)
    List<Product> findAllWithError();
}
