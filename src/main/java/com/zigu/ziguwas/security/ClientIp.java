package com.zigu.ziguwas.security;

import jakarta.servlet.http.HttpServletRequest;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * 요청을 보낸 클라이언트 IP.
 *
 * 운영은 Caddy 뒤라 소켓 주소(getRemoteAddr)가 프록시 쪽 주소다. 소켓 주소가 서버 안쪽(루프백·사설망, 8080 은 127.0.0.1 에만 열려 있다)일 때만
 * X-Forwarded-For 첫 값을 쓴다. 그렇지 않으면 밖에서 헤더를 직접 보내 IP 를 위조해 횟수 제한을 피할 수 있다.
 *
 * ponytail: 프록시 한 단(Caddy, trusted_proxies 미설정 — 들어온 X-Forwarded-For 를 버리고 접속자 IP 하나로 덮어쓴다) 전제라 첫 값을 쓴다.
 *           앞에 CDN·로드밸런서를 더하거나 Caddy 에 trusted_proxies 를 켜면 첫 값은 위조될 수 있으니, 오른쪽에서 첫 비신뢰 IP 를 고르도록 바꾼다.
 */
public final class ClientIp {

    // IPv4·IPv6 글자만 허용 — 아무 문자열이나 횟수 제한 키로 들어오지 않게 한다
    private static final Pattern IP_CHARS = Pattern.compile("^[0-9a-fA-F:.]{2,45}$");

    private ClientIp() {
    }

    public static String of(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        String forwarded = request.getHeader("X-Forwarded-For");

        if (forwarded == null || !isInternal(remote)) {
            return remote;
        }

        String first = forwarded.split(",")[0].trim();
        return IP_CHARS.matcher(first).matches() ? first : remote;
    }

    // Docker 로 8080 을 열면 컨테이너 안에서는 호스트의 Caddy 가 루프백이 아니라 브리지 주소(172.x)로 보일 수 있어 사설 주소도 서버 안쪽으로 본다.
    private static boolean isInternal(String address) {
        if (address == null || address.isBlank()) {
            return false; // getByName(null) 은 루프백을 돌려줘서 위조 통로가 된다
        }
        try {
            InetAddress ip = InetAddress.getByName(address);
            return ip.isLoopbackAddress() || ip.isSiteLocalAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
