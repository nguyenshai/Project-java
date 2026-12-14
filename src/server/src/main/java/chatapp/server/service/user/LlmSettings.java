package chatapp.server.service.user;

import java.util.Arrays;
import java.util.List;

/**
 * Settings for {@link LlmAssistant}: an OpenAI-compatible base URL such as {@code https://api.openai.com/v1}.
 * {@code model} is one model name or a comma-separated list, tried in order.
 */
public record LlmSettings(String url, String model, String apiKey, int timeoutMillis) {

    public static final int DEFAULT_TIMEOUT_MILLIS = 30_000;

    public LlmSettings(String url, String model, String apiKey) {
        this(url, model, apiKey, DEFAULT_TIMEOUT_MILLIS);
    }

    /** True when there is a URL and a model. The key may be blank (e.g. a local Ollama). */
    public boolean isConfigured() {
        return url != null && !url.isBlank() && !models().isEmpty();
    }

    /** The model names in the order to try them. */
    public List<String> models() {
        return model == null ? List.of()
                : Arrays.stream(model.split(",")).map(String::strip).filter(name -> !name.isEmpty()).toList();
    }

    /** Never prints the API key. */
    @Override
    public String toString() {
        return "LlmSettings[url=" + url + ", model=" + model + ", apiKey=" + (apiKey == null || apiKey.isBlank() ? "(none)" : "***")
                + ", timeoutMillis=" + timeoutMillis + "]";
    }
}
