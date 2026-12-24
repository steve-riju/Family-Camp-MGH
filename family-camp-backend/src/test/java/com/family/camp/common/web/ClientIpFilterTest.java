package com.family.camp.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.family.camp.audit.ClientIp;

class ClientIpFilterTest {

    private static final String SECRET = "test-proxy-secret-value";
    private final ClientIpFilter filter = new ClientIpFilter(SECRET);

    private static MockHttpServletRequest from(String remote) {
        MockHttpServletRequest r = new MockHttpServletRequest("GET", "/api/v1/public/settings");
        r.setRemoteAddr(remote);
        return r;
    }

    @Test
    void localDevelopmentUsesSocketAddress() {
        assertThat(filter.resolve(from("127.0.0.1"))).isEqualTo("127.0.0.1");
        assertThat(filter.resolve(from("192.168.1.20"))).isEqualTo("192.168.1.20");
    }

    @Test
    void cloudflareHeaderTrustedOnlyFromLoopback() {
        MockHttpServletRequest viaTunnel = from("127.0.0.1");
        viaTunnel.addHeader("CF-Connecting-IP", "49.37.10.5");
        assertThat(filter.resolve(viaTunnel)).isEqualTo("49.37.10.5");

        MockHttpServletRequest ipv6Tunnel = from("0:0:0:0:0:0:0:1");
        ipv6Tunnel.addHeader("CF-Connecting-IP", "2401:4900:1c2a::5");
        assertThat(filter.resolve(ipv6Tunnel)).isEqualTo("2401:4900:1c2a:0:0:0:0:5");

        MockHttpServletRequest lan = from("192.168.1.20");
        lan.addHeader("CF-Connecting-IP", "8.8.8.8");
        assertThat(filter.resolve(lan)).isEqualTo("192.168.1.20");
    }

    @Test
    void visitorIpFromPagesFunctionNeedsTheSecret() {
        MockHttpServletRequest proxied = from("127.0.0.1");
        proxied.addHeader("CF-Connecting-IP", "2a06:98c0:3600::103"); // Cloudflare Workers egress
        proxied.addHeader("X-Visitor-IP", "49.37.10.5");
        proxied.addHeader("X-Proxy-Secret", SECRET);
        assertThat(filter.resolve(proxied)).isEqualTo("49.37.10.5");

        MockHttpServletRequest forged = from("127.0.0.1");
        forged.addHeader("CF-Connecting-IP", "2a06:98c0:3600::103");
        forged.addHeader("X-Visitor-IP", "1.2.3.4");
        forged.addHeader("X-Proxy-Secret", "guess");
        assertThat(filter.resolve(forged)).isEqualTo("2a06:98c0:3600:0:0:0:0:103");

        MockHttpServletRequest noSecretConfigured = from("127.0.0.1");
        noSecretConfigured.addHeader("X-Visitor-IP", "1.2.3.4");
        noSecretConfigured.addHeader("X-Proxy-Secret", "");
        assertThat(new ClientIpFilter("").resolve(noSecretConfigured)).isEqualTo("127.0.0.1");
    }

    @Test
    void malformedHeadersAreIgnoredWithoutDnsLookups() {
        MockHttpServletRequest r = from("127.0.0.1");
        r.addHeader("X-Visitor-IP", "evil.example.com");
        r.addHeader("X-Proxy-Secret", SECRET);
        r.addHeader("CF-Connecting-IP", "999.1.1.1");
        assertThat(filter.resolve(r)).isEqualTo("127.0.0.1");
        assertThat(ClientIpFilter.literalIp("1.2.3.4, 5.6.7.8")).isNull();
        assertThat(ClientIpFilter.literalIp("localhost")).isNull();
    }

    @Test
    void clientIpReadsTheResolvedAddress() throws Exception {
        MockHttpServletRequest r = from("127.0.0.1");
        r.addHeader("CF-Connecting-IP", "49.37.10.5");
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(r, new MockHttpServletResponse(), chain);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes((MockHttpServletRequest) chain.getRequest()));
        try {
            assertThat(ClientIp.current()).isEqualTo("49.37.10.5");
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }
}
