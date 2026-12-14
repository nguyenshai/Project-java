package chatapp.server.service.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** A fake OpenAI-compatible server for tests: answers {@code /v1/chat/completions} with canned JSON and records requests. */
final class FakeLlm implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** What the server saw in one request. */
    record Seen(String method, String authorization, String contentType, JsonNode body) {
    }

    volatile int status = 200;
    volatile String rawBody;          // if set, sent as is instead of the wrapped answer
    volatile long delayMillis;
    volatile int busyRequests;        // this many requests are answered 503 first
    final Map<String, Integer> statusByModel = new ConcurrentHashMap<>(); // overrides status for one model
    final Map<String, Long> delayByModel = new ConcurrentHashMap<>();     // overrides delayMillis for one model
    private volatile String answer = "";
    private final List<Seen> requests = new CopyOnWriteArrayList<>();
    private final HttpServer server;

    FakeLlm() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-llm");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/v1/chat/completions", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode request = JSON.readTree(body);
            String model = request.path("model").asText();
            requests.add(new Seen(exchange.getRequestMethod(), exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Content-Type"), request));
            int number = requests.size();
            try {
                long delay = delayByModel.getOrDefault(model, delayMillis);
                if (delay > 0) {
                    Thread.sleep(delay);
                }
                byte[] out = (rawBody != null ? rawBody : wrap(answer)).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(number <= busyRequests ? 503 : statusByModel.getOrDefault(model, status),
                        out.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(out);
                }
            } catch (InterruptedException | IOException e) {
                // the client gave up (timeout test)
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    /** The assistant's reply text for the next requests. */
    FakeLlm answers(String content) {
        this.answer = content;
        return this;
    }

    /** Base URL as a user would configure it, e.g. {@code http://127.0.0.1:1234/v1}. */
    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    List<Seen> requests() {
        return requests;
    }

    /** The model asked for, request by request. */
    List<String> models() {
        return requests.stream().map(r -> r.body().path("model").asText()).toList();
    }

    Seen last() {
        return requests.get(requests.size() - 1);
    }

    private static String wrap(String content) throws IOException {
        return JSON.writeValueAsString(Map.of("choices", List.of(Map.of("message", Map.of("role", "assistant", "content", content)))));
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
