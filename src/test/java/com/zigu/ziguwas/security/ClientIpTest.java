package com.zigu.ziguwas.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** X-Forwarded-For 는 소켓 주소가 서버 안쪽(루프백·사설망)일 때만 믿는다. 밖에서 직접 보낸 헤더로 IP 를 위조하지 못해야 한다. */
class ClientIpTest {

    private MockHttpServletRequest request(String remote, String forwarded) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remote);
        if (forwarded != null) {
            request.addHeader("X-Forwarded-For", forwarded);
        }
        return request;
    }

    @Test
    void 루프백이면_XFF_첫_값() {
        assertEquals("203.0.113.7", ClientIp.of(request("127.0.0.1", "203.0.113.7")));
        assertEquals("203.0.113.7", ClientIp.of(request("0:0:0:0:0:0:0:1", "203.0.113.7, 10.0.0.2")));
    }

    @Test
    void Docker_브리지_같은_사설_주소도_서버_안쪽으로_본다() {
        assertEquals("203.0.113.7", ClientIp.of(request("172.18.0.1", "203.0.113.7")));
    }

    @Test
    void 밖에서_온_요청의_XFF_는_무시하고_소켓_주소를_쓴다() {
        assertEquals("198.51.100.9", ClientIp.of(request("198.51.100.9", "1.2.3.4")));
    }

    @Test
    void 소켓_주소가_없거나_비면_XFF_를_믿지_않는다() {
        assertNull(ClientIp.of(request(null, "1.2.3.4")));
        assertEquals("", ClientIp.of(request("", "1.2.3.4")));
    }

    @Test
    void XFF_가_없거나_이상하면_소켓_주소() {
        assertEquals("127.0.0.1", ClientIp.of(request("127.0.0.1", null)));
        assertEquals("127.0.0.1", ClientIp.of(request("127.0.0.1", "")));
        assertEquals("127.0.0.1", ClientIp.of(request("127.0.0.1", "'; drop table kv_entry;--")));
        assertEquals("127.0.0.1", ClientIp.of(request("127.0.0.1", "a".repeat(100))));
    }
}
