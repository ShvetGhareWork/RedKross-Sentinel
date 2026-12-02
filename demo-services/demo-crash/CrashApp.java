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

public class CrashApp {
    private static final AtomicBoolean degraded = new AtomicBoolean(false);

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8083"));
        boolean crashOnBoot = Boolean.parseBoolean(System.getenv().getOrDefault("CRASH_ON_BOOT", "false"));
        if (crashOnBoot) {
            System.err.println("CRASH_ON_BOOT enabled - simulating fatal startup failure!");
            System.exit(1);
        }

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());

        server.createContext("/health", exchange -> {
            if (degraded.get()) {
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                sendJson(exchange, 200, String.format(
                    "{\"service\":\"demo-crash\",\"status\":\"DEGRADED\",\"cpu\":94.5,\"memory\":89.2,\"timestamp\":\"%s\"}",
                    Instant.now()
                ));
                return;
            }

            double cpu = Math.round((20.0 + ThreadLocalRandom.current().nextDouble(10.0)) * 10.0) / 10.0;
            double mem = Math.round((32.0 + ThreadLocalRandom.current().nextDouble(8.0)) * 10.0) / 10.0;
            sendJson(exchange, 200, String.format(
                "{\"service\":\"demo-crash\",\"status\":\"UP\",\"cpu\":%.1f,\"memory\":%.1f,\"timestamp\":\"%s\"}",
                cpu, mem, Instant.now()
            ));
        });

        server.createContext("/chaos/degrade", exchange -> {
            boolean next = !degraded.get();
            degraded.set(next);
            sendJson(exchange, 200, String.format("{\"service\":\"demo-crash\",\"degraded\":%b}", next));
        });

        server.createContext("/chaos/crash", exchange -> {
            sendJson(exchange, 200, "{\"service\":\"demo-crash\",\"message\":\"Simulating fatal process crash...\"}");
            System.err.println("Chaos crash triggered! Exiting with status 1.");
            // Brief async delay so HTTP response flushes before JVM exits
            Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(150);
                } catch (InterruptedException ignored) {
                }
                System.exit(1);
            });
        });

        server.start();
        System.out.println("demo-crash started on port " + port);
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
