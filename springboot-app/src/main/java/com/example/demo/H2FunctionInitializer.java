package com.example.demo;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * H2 にスロークエリ再現用のカスタム関数を登録する
 * ApplicationReadyEvent のタイミングで実行されるため、HTTP リクエスト処理前に確実に登録される
 */
@Component
public class H2FunctionInitializer {

    private final JdbcTemplate jdbcTemplate;

    public H2FunctionInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void registerFunctions() {
        // sleep_ms(long ms): 指定ミリ秒待機して 0 を返す
        // WHERE 句に使えるよう int を返す設計にしている
        jdbcTemplate.execute(
            "CREATE ALIAS IF NOT EXISTS sleep_ms AS $$" +
            "  int sleepMs(long ms) throws Exception { Thread.sleep(ms); return 0; }" +
            "$$"
        );
    }
}
