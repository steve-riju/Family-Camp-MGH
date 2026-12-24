package com.family.camp.audit;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Real visitor IP of the current request, or null outside a request. Resolved once per request by
 * {@code common.web.ClientIpFilter} (Cloudflare Tunnel / Pages forwarding aware); falls back to the socket address.
 */
public final class ClientIp {

    public static final String ATTRIBUTE = ClientIp.class.getName();

    private ClientIp() {
    }

    public static String current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            Object resolved = attrs.getRequest().getAttribute(ATTRIBUTE);
            return resolved instanceof String ip ? ip : attrs.getRequest().getRemoteAddr();
        }
        return null;
    }
}
