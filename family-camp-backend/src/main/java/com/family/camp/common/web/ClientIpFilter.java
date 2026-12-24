package com.family.camp.common.web;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.family.camp.audit.ClientIp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Resolves the real visitor IP once per request (used for per-IP rate limits and hashed audit/security IPs).
 *
 * <p>In production every request reaches the app through Cloudflare Tunnel, i.e. from {@code cloudflared} on this
 * machine, so the socket address is always loopback. Headers are therefore trusted <b>only</b> when the connection
 * comes from loopback (nothing outside this PC can forge them):
 * <ol>
 * <li>{@code X-Visitor-IP} - set by the Cloudflare Pages forwarding function for browser API calls; accepted only
 * with the matching {@code X-Proxy-Secret} (env {@code API_PROXY_SECRET}). Without the secret anyone could deploy
 * their own Worker and pick any IP.</li>
 * <li>{@code CF-Connecting-IP} - set by Cloudflare itself for direct calls to api.familycamp.in (e.g. webhooks);
 * Cloudflare overwrites any client-supplied value.</li>
 * <li>Otherwise the socket address (local development, LAN calls).</li>
 * </ol>
 * Malformed values are ignored. Runs before Spring Security so login failures record the right address.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class ClientIpFilter extends OncePerRequestFilter {

    static final String VISITOR_IP_HEADER = "X-Visitor-IP";
    static final String PROXY_SECRET_HEADER = "X-Proxy-Secret";
    static final String CLOUDFLARE_IP_HEADER = "CF-Connecting-IP";

    private static final Pattern IPV4 = Pattern.compile("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})");
    private static final Pattern IPV6 = Pattern.compile("[0-9A-Fa-f:.]{2,45}");

    private final byte[] proxySecret;

    public ClientIpFilter(@Value("${app.proxy.secret:}") String proxySecret) {
        this.proxySecret = proxySecret == null || proxySecret.isBlank()
                ? null
                : proxySecret.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        request.setAttribute(ClientIp.ATTRIBUTE, resolve(request));
        chain.doFilter(request, response);
    }

    String resolve(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (!isLoopback(remote)) {
            return remote;
        }
        if (proxySecret != null && secretMatches(request.getHeader(PROXY_SECRET_HEADER))) {
            String visitor = literalIp(request.getHeader(VISITOR_IP_HEADER));
            if (visitor != null) {
                return visitor;
            }
        }
        String cloudflare = literalIp(request.getHeader(CLOUDFLARE_IP_HEADER));
        return cloudflare != null ? cloudflare : remote;
    }

    private boolean secretMatches(String supplied) {
        return supplied != null
                && MessageDigest.isEqual(proxySecret, supplied.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isLoopback(String address) {
        InetAddress parsed = parseLiteral(address);
        return parsed != null && parsed.isLoopbackAddress();
    }

    /** The normalised address if {@code value} is a plain IPv4/IPv6 literal, else null. Never does DNS. */
    static String literalIp(String value) {
        InetAddress parsed = parseLiteral(value == null ? null : value.trim());
        return parsed == null ? null : parsed.getHostAddress();
    }

    private static InetAddress parseLiteral(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        var v4 = IPV4.matcher(value);
        boolean literal;
        if (v4.matches()) {
            literal = true;
            for (int i = 1; i <= 4; i++) {
                literal &= Integer.parseInt(v4.group(i)) <= 255;
            }
        } else {
            // A host name can never contain ':', so this cannot trigger a DNS lookup.
            literal = value.indexOf(':') >= 0 && IPV6.matcher(value).matches();
        }
        if (!literal) {
            return null;
        }
        try {
            return InetAddress.getByName(value);
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
