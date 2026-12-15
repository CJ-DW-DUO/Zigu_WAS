package com.zigu.ziguwas.kv;

import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 횟수 제한기 — 한도까지만 통과, 창이 끝나면 처음부터, 동시에 보내도 한도를 넘지 않는다. (kv 는 만료 없는 메모리 맵) */
class RateLimiterTest {

    MemoryKv kv = new MemoryKv();
    RateLimiter limiter = new RateLimiter(kv);

    @Test
    void 한도까지만_통과하고_넘으면_횟수를_올리지_않는다() {
        for (int i = 0; i < 3; i++) {
            assertTrue(limiter.tryAcquire("k", 3, 60_000));
        }
        assertFalse(limiter.tryAcquire("k", 3, 60_000));
        assertFalse(limiter.tryAcquire("k", 3, 60_000));
        assertTrue(kv.map.get("k").startsWith("3:"));
        // 다른 키는 따로 센다
        assertTrue(limiter.tryAcquire("other", 3, 60_000));
    }

    @Test
    void 창이_끝나면_처음부터_센다() {
        for (int i = 0; i < 3; i++) {
            limiter.tryAcquire("k", 3, 60_000);
        }
        // 시작 시각을 창보다 오래 전으로 돌린다
        kv.map.put("k", "3:" + (System.currentTimeMillis() - 61_000));

        assertTrue(limiter.tryAcquire("k", 3, 60_000));
        assertTrue(kv.map.get("k").startsWith("1:"));
    }

    @Test
    void increment_는_올린_뒤_횟수를_돌려주고_reset_은_지운다() {
        assertEquals(1, limiter.increment("k", 60_000));
        assertEquals(2, limiter.increment("k", 60_000));
        limiter.reset("k");
        assertEquals(1, limiter.increment("k", 60_000));
    }

    @Test
    void 동시에_보내도_한도를_넘어_통과하지_않는다() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        AtomicInteger passed = new AtomicInteger();
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                futures.add(pool.submit(() -> {
                    if (limiter.tryAcquire("k", 10, 60_000)) {
                        passed.incrementAndGet();
                    }
                }));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(10, passed.get());
    }
}
