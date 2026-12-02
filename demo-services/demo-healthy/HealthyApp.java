import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;

public class HealthyApp {
    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8081"));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());

        server.createContext("/health", exchange -> {
            double cpu = Math.round((12.0 + ThreadLocalRandom.current().nextDouble(8.0)) * 10.0) / 10.0;
            double mem = Math.round((28.0 + ThreadLocalRandom.current().nextDouble(6.0)) * 10.0) / 10.0;
            long uptimeSec = ManagementFactory.getRuntimeMXBean().getUptime() / 1000;

            String json = String.format(
                "{\"service\":\"demo-healthy\",\"status\":\"UP\",\"cpu\":%.1f,\"memory\":%.1f,\"uptimeSeconds\":%d,\"timestamp\":\"%s\"}",
                cpu, mem, uptimeSec, Instant.now()
            );

            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        server.start();
        System.out.println("demo-healthy started on port " + port);
    }
}
