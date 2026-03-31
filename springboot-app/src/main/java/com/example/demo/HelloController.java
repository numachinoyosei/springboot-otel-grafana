package com.example.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class HelloController {

    private static final Logger log = LoggerFactory.getLogger(HelloController.class);

    @GetMapping("/hello")
    public Map<String, String> hello() {
        log.info("GET /hello called");
        return Map.of("message", "Hello, OpenTelemetry!");
    }

    @GetMapping("/hello/{name}")
    public Map<String, String> helloName(@PathVariable String name) {
        log.info("GET /hello/{} called", name);
        return Map.of("message", "Hello, " + name + "!");
    }

    /**
     * トレースの確認用に意図的に遅延させるエンドポイント
     */
    @GetMapping("/slow")
    public Map<String, String> slow() throws InterruptedException {
        log.warn("GET /slow called - this will take 500ms");
        Thread.sleep(500);
        log.info("GET /slow completed");
        return Map.of("message", "That was slow...");
    }
}
