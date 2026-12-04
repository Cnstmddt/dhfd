package com.example.draft;

import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

/**
HTTP-клиент
 */
public final class HttpSupport {

    private HttpSupport() {}

    public static HttpClient client(Duration connectTimeout) {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(connectTimeout);
        InetSocketAddress proxy = proxyAddress();
        if (proxy != null) builder.proxy(ProxySelector.of(proxy));
        return builder.build();
    }

    public static InetSocketAddress proxyAddress() {
        for (String name : new String[]{"HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy"}) {
            String value = System.getenv(name);
            if (value == null || value.isBlank()) continue;
            try {
                URI uri = URI.create(value.contains("://") ? value : "http://" + value);
                String host = uri.getHost();
                if (host == null || host.isBlank()) continue;
                int port = uri.getPort() > 0 ? uri.getPort() : 3128;
                return new InetSocketAddress(host, port);
            } catch (IllegalArgumentException ignored) {
                // некорректное значение — пробуем следующую переменную
            }
        }
        return null;
    }
}
