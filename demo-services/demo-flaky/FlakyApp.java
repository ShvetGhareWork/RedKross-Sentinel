import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class FlakyApp {
    private static final AtomicBoolean forceFail = new AtomicBoolean(false);
    private static final AtomicInteger failNextCount = new AtomicInteger(0);
    private static final AtomicInteger injectedDelayMs = new AtomicInteger(0);

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8082"));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());

        server.createContext("/health", exchange -> {
            int delay = injectedDelayMs.get();
            if (delay > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            boolean shouldFail = forceFail.get() || failNextCount.getAndUpdate(c -> c > 0 ? c - 1 : 0) > 0;
            if (shouldFail) {
                sendJson(exchange, 500, String.format(
                    "{\"service\":\"demo-flaky\",\"status\":\"DOWN\",\"error\":\"Simulated intermittent 500 error\",\"timestamp\":\"%s\"}",
                    Instant.now()
                ));
                return;
            }

            double cpu = Math.round((35.0 + ThreadLocalRandom.current().nextDouble(15.0)) * 10.0) / 10.0;
            double mem = Math.round((45.0 + ThreadLocalRandom.current().nextDouble(10.0)) * 10.0) / 10.0;
            sendJson(exchange, 200, String.format(
                "{\"service\":\"demo-flaky\",\"status\":\"UP\",\"cpu\":%.1f,\"memory\":%.1f,\"delayMs\":%d,\"timestamp\":\"%s\"}",
                cpu, mem, delay, Instant.now()
            ));
        });

        // Toggle persistent failure mode
        server.createContext("/chaos/toggle", exchange -> {
            boolean newState = !forceFail.get();
            forceFail.set(newState);
            sendJson(exchange, 200, String.format("{\"service\":\"demo-flaky\",\"forceFail\":%b}", newState));
        });

        // Fail only the next N health checks (defaults to 1 for temporary failure test)
        server.createContext("/chaos/fail-next", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            int count = 1;
            if (query != null && query.startsWith("count=")) {
                count = Integer.parseInt(query.substring(6));
            }
            failNextCount.set(count);
            sendJson(exchange, 200, String.format("{\"service\":\"demo-flaky\",\"failNextCount\":%d}", count));
        });

        // Inject artificial latency jitter (ms)
        server.createContext("/chaos/jitter", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            int ms = 0;
            if (query != null && query.startsWith("ms=")) {
                ms = Integer.parseInt(query.substring(3));
            }
            injectedDelayMs.set(ms);
            sendJson(exchange, 200, String.format("{\"service\":\"demo-flaky\",\"injectedDelayMs\":%d}", ms));
        });

        server.start();
        System.out.println("demo-flaky started on port " + port);
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
