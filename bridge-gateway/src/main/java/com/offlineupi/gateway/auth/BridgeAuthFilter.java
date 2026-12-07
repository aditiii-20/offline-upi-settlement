package com.offlineupi.gateway.auth;

import com.offlineupi.common.protocol.BridgeAuth;
import com.offlineupi.gateway.config.GatewayProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates bridge uploads before any parsing: known bridge id, fresh timestamp, and an HMAC that covers
 * the exact body bytes. The verified body is then replayed to the controller.
 */
@Component
public class BridgeAuthFilter extends OncePerRequestFilter {

    public static final String BRIDGE_ID_ATTRIBUTE = "offlineupi.bridgeId";

    private final GatewayProperties properties;
    private final Clock clock;

    public BridgeAuthFilter(GatewayProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/v1/bridge/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String bridgeId = request.getHeader(BridgeAuth.HEADER_BRIDGE_ID);
        String timestampHeader = request.getHeader(BridgeAuth.HEADER_TIMESTAMP);
        String signature = request.getHeader(BridgeAuth.HEADER_SIGNATURE);
        String secret = bridgeId == null ? null : properties.bridges().get(bridgeId);
        if (secret == null || timestampHeader == null || signature == null) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "UNKNOWN_BRIDGE", "Unknown bridge or missing headers");
            return;
        }
        long timestamp;
        try {
            timestamp = Long.parseLong(timestampHeader);
        } catch (NumberFormatException e) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "BAD_TIMESTAMP", "Timestamp must be epoch millis");
            return;
        }
        if (Math.abs(clock.millis() - timestamp) > properties.timestampSkew().toMillis()) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "STALE_REQUEST", "Timestamp outside allowed window");
            return;
        }
        byte[] body = request.getInputStream().readNBytes(properties.maxBodyBytes() + 1);
        if (body.length > properties.maxBodyBytes()) {
            reject(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "BODY_TOO_LARGE", "Upload too large");
            return;
        }
        if (!BridgeAuth.verify(secret, timestamp, body, signature)) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "BAD_SIGNATURE", "Signature does not match");
            return;
        }
        request.setAttribute(BRIDGE_ID_ATTRIBUTE, bridgeId);
        chain.doFilter(new CachedBodyRequest(request, body), response);
    }

    private static void reject(HttpServletResponse response, int status, String code, String detail)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("{\"status\":" + status + ",\"code\":\"" + code + "\",\"detail\":\""
                + detail + "\"}");
    }

    private static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("Synchronous body only");
                }

                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return in.read(buffer, offset, length);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
