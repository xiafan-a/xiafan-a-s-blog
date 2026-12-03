package com.xiafan.agent.common;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Shared factory for {@link HttpClient} instances.
 *
 * <p>The JDK HttpClient keeps idle keep-alive connections pooled for 20 minutes by default, but
 * gateways, proxies and NATs in front of our backends usually drop them much sooner. A request
 * sent after a period of inactivity then reuses a half-closed socket and fails with
 * {@code java.io.IOException: Connection reset}. Expiring idle connections early makes the
 * client open a fresh socket instead of reusing a dead one.</p>
 *
 * <p>The system property is read once when the JDK connection pool is initialized, so it must be
 * set before the first {@link HttpClient} is created in the JVM. This class is the single place
 * that creates clients, and its static initializer runs before {@link #create(Duration)}.</p>
 */
public final class HttpClients {

    /** Seconds an idle connection may stay in the pool before it is discarded. */
    private static final int KEEP_ALIVE_TIMEOUT_SECONDS = 30;

    static {
        if (System.getProperty("jdk.httpclient.keepalive.timeout") == null) {
            System.setProperty("jdk.httpclient.keepalive.timeout", String.valueOf(KEEP_ALIVE_TIMEOUT_SECONDS));
        }
    }

    private HttpClients() {
    }

    public static HttpClient create(Duration connectTimeout) {
        return HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .build();
    }
}
