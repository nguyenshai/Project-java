package chatapp.server.service.user;

/** Settings for {@link LlmAssistant}: an OpenAI-compatible base URL such as {@code https://api.openai.com/v1}. */
public record LlmSettings(String url, String model, String apiKey, int timeoutMillis) {

    public static final int DEFAULT_TIMEOUT_MILLIS = 30_000;

    public LlmSettings(String url, String model, String apiKey) {
        this(url, model, apiKey, DEFAULT_TIMEOUT_MILLIS);
    }

    /** True when there is a URL and a model. The key may be blank (e.g. a local Ollama). */
    public boolean isConfigured() {
        return url != null && !url.isBlank() && model != null && !model.isBlank();
    }

    /** Never prints the API key. */
    @Override
    public String toString() {
        return "LlmSettings[url=" + url + ", model=" + model + ", apiKey=" + (apiKey == null || apiKey.isBlank() ? "(none)" : "***")
                + ", timeoutMillis=" + timeoutMillis + "]";
    }
}
