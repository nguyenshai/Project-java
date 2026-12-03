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
            requests.add(new Seen(exchange.getRequestMethod(), exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Content-Type"), JSON.readTree(body)));
            try {
                if (delayMillis > 0) {
                    Thread.sleep(delayMillis);
                }
                byte[] out = (rawBody != null ? rawBody : wrap(answer)).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, out.length);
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
