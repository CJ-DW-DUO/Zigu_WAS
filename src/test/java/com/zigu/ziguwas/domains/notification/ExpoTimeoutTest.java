package com.zigu.ziguwas.domains.notification;

import com.sun.net.httpserver.HttpServer;
import com.zigu.ziguwas.push.PushConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** C-04 — Expo 호출용 RestTemplate 은 응답이 없으면 읽기 타임아웃(5초)에 끊긴다. (끊기지 않으면 알림 스레드가 무한정 묶인다) */
class ExpoTimeoutTest {

    @Test
    void 응답이_없으면_5초쯤에_끊긴다() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                Thread.sleep(15_000); // 응답하지 않는 서버
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try {
            RestTemplate restTemplate = new PushConfig().expoRestTemplate(new RestTemplateBuilder());
            long start = System.currentTimeMillis();

            assertThrows(ResourceAccessException.class,
                    () -> restTemplate.postForObject("http://127.0.0.1:" + server.getAddress().getPort() + "/", "{}", String.class));

            long elapsedMs = System.currentTimeMillis() - start;
            assertTrue(elapsedMs < 8_000, "타임아웃이 5초 근처여야 한다 — 실제 " + elapsedMs + "ms");
        } finally {
            server.stop(0);
        }
    }
}
