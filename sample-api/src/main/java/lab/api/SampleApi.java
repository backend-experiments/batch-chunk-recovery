package lab.api;

import com.sun.net.httpserver.HttpServer;

import java.io.BufferedWriter;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;

/**
 * 리소스 사용량 표본을 JSON 배열로 돌려주는 API.
 * GET /samples?from=<epoch 초>&to=<epoch 초> : [from, to) 의 표본을 시각, 리소스 순서로 내보낸다.
 * 값은 (리소스 번호, 시각)으로 정해지므로 저장된 값을 SQL 로 대조할 수 있다.
 */
public class SampleApi {

    static final int RESOURCES = Integer.parseInt(System.getenv().getOrDefault("RESOURCES", "120"));
    static final int INTERVAL_SECONDS = Integer.parseInt(System.getenv().getOrDefault("INTERVAL_SECONDS", "15"));

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/samples", exchange -> {
            Map<String, Long> query = new TreeMap<>();
            for (String pair : exchange.getRequestURI().getQuery().split("&")) {
                String[] kv = pair.split("=", 2);
                query.put(kv[0], Long.parseLong(kv[1]));
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            try (BufferedWriter out = new BufferedWriter(
                    new OutputStreamWriter(exchange.getResponseBody(), StandardCharsets.UTF_8), 1 << 16)) {
                write(out, query.get("from"), query.get("to"));
            }
        });
        server.start();
        System.out.println("sample-api started resources=" + RESOURCES + " interval_seconds=" + INTERVAL_SECONDS);
    }

    static void write(BufferedWriter out, long from, long to) throws java.io.IOException {
        out.write('[');
        boolean first = true;
        for (long t = from; t < to; t += INTERVAL_SECONDS) {
            String at = Instant.ofEpochSecond(t).toString();
            long k = t / INTERVAL_SECONDS;
            for (int i = 1; i <= RESOURCES; i++) {
                if (!first) out.write(',');
                first = false;
                out.write("{\"resourceId\":\"resource-" + String.format("%03d", i) + "\",\"sampledAt\":\"" + at
                        + "\",\"cpuUsage\":" + ((i * 37 + k * 11) % 10000) / 100.0
                        + ",\"memoryUsage\":" + ((i * 53 + k * 17) % 10000) / 100.0 + "}");
            }
        }
        out.write(']');
    }
}
