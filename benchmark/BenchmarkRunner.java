import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Reproducible Live Performance Benchmark Runner for RedKross Sentinel.
 * Usage:
 *   java benchmark/BenchmarkRunner.java --url http://localhost:8080 --bind-ip 192.168.0.100 --counts 10,50,100
 */
public class BenchmarkRunner {

    public static void main(String[] args) throws Exception {
        String baseUrl = "http://localhost:8080";
        String bindIp = "192.168.0.100";
        String countsArg = "10,50,100";

        for (int i = 0; i < args.length; i++) {
            if ("--url".equals(args[i]) && i + 1 < args.length) baseUrl = args[++i];
            else if ("--bind-ip".equals(args[i]) && i + 1 < args.length) bindIp = args[++i];
            else if ("--counts".equals(args[i]) && i + 1 < args.length) countsArg = args[++i];
        }

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

        // 1. Authenticate as admin
        String loginJson = "{\"username\":\"admin\",\"password\":\"password123\"}";
        HttpResponse<String> loginRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/v1/auth/login"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(loginJson))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        if (loginRes.statusCode() != 200) {
            throw new IllegalStateException("Login failed: HTTP " + loginRes.statusCode() + " " + loginRes.body());
        }
        String token = extractJsonField(loginRes.body(), "accessToken");

        // 2. Start embedded mock target server for N endpoints
        AtomicInteger probeHits = new AtomicInteger(0);
        int mockPort = 19090;
        HttpServer mockServer = HttpServer.create(new InetSocketAddress(bindIp, mockPort), 0);
        mockServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        mockServer.createContext("/svc", exchange -> {
            probeHits.incrementAndGet();
            byte[] body = "{\"status\":\"UP\",\"cpu\":18.4,\"memory\":42.1}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockServer.start();
        System.out.printf("Mock target cluster listening on http://%s:%d/svc/{i}/health%n", bindIp, mockPort);

        try {
            for (String countStr : countsArg.split(",")) {
                int n = Integer.parseInt(countStr.trim());
                runTier(client, baseUrl, token, bindIp, mockPort, n, probeHits);
            }
        } finally {
            mockServer.stop(0);
        }
    }

    private static void runTier(
            HttpClient client, String baseUrl, String token, String bindIp, int mockPort, int count, AtomicInteger probeHits
    ) throws Exception {
        List<String> createdIds = new ArrayList<>();
        probeHits.set(0);
        long regStart = System.currentTimeMillis();

        for (int i = 0; i < count; i++) {
            String payload = String.format(
                    "{\"name\":\"bench-%d-%d\",\"healthEndpoint\":\"http://%s:%d/svc/%d/health\"," +
                    "\"monitoringIntervalSeconds\":5,\"expectedResponseTimeMs\":500,\"failureThreshold\":3," +
                    "\"recoveryPolicy\":{\"enabled\":false}}",
                    count, i, bindIp, mockPort, i
            );
            HttpResponse<String> res = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/v1/services"))
                            .header("Authorization", "Bearer " + token)
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(payload))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            if (res.statusCode() == 201) {
                createdIds.add(extractJsonField(res.body(), "id"));
            }
        }
        long regElapsed = System.currentTimeMillis() - regStart;

        // Observe 12 seconds of live monitoring cycles
        Thread.sleep(12_000);
        int hits = probeHits.get();
        double throughput = hits / 12.0;

        System.out.printf("TIER %d SERVICES -> registered=%d (%dms) | probes_observed=%d | throughput=%.2f probes/sec%n",
                count, createdIds.size(), regElapsed, hits, throughput);

        // Cleanup registered benchmark services
        for (String id : createdIds) {
            client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/v1/services/" + id))
                            .header("Authorization", "Bearer " + token)
                            .DELETE()
                            .build(),
                    HttpResponse.BodyHandlers.discarding()
            );
        }
    }

    private static String extractJsonField(String json, String field) {
        String key = "\"" + field + "\":\"";
        int idx = json.indexOf(key);
        if (idx < 0) return "";
        int start = idx + key.length();
        int end = json.indexOf("\"", start);
        return json.substring(start, end);
    }
}
