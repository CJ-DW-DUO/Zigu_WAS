package com.zigu.ziguwas.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A-03·C-02: CORS 는 운영 도메인과 로컬 출처만. C-05: 메일 서버 대기 시간 제한. */
class CorsAndMailConfigTest {

    private CorsConfiguration cors() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/login");
        return new CorsConfig().corsConfigurationSource().getCorsConfiguration(request);
    }

    @Test
    void 운영_도메인과_로컬_출처만_허용() {
        CorsConfiguration cors = cors();

        assertEquals("https://ziguwas.duckdns.org", cors.checkOrigin("https://ziguwas.duckdns.org"));
        assertEquals("http://localhost:8081", cors.checkOrigin("http://localhost:8081"));
        assertEquals("http://127.0.0.1:19006", cors.checkOrigin("http://127.0.0.1:19006"));
    }

    @Test
    void 그_밖의_출처는_거절() {
        CorsConfiguration cors = cors();

        assertNull(cors.checkOrigin("https://evil.example"));
        assertNull(cors.checkOrigin("http://ziguwas.duckdns.org"));
        assertNull(cors.checkOrigin("https://ziguwas.duckdns.org.evil.example"));
        assertNull(cors.checkOrigin("https://evil.example/http://localhost:3000"));
        assertNull(cors.checkOrigin("http://localhost.evil.example:3000"));
        assertNull(cors.checkOrigin("null"));
    }

    @Test
    void 메일_서버_연결_읽기_쓰기_대기는_5초() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        Properties p = yaml.getObject();

        assertNotNull(p);
        for (String key : new String[]{"connectiontimeout", "timeout", "writetimeout"}) {
            assertEquals("5000", p.getProperty("spring.mail.properties.mail.smtp." + key), key);
        }
        assertTrue(p.containsKey("spring.mail.properties.mail.smtp.starttls.enable"));
    }
}
