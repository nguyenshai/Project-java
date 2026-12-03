package chatapp.server.service.user;

/** One chat line shown to the assistant; {@code mine} is true when the signed-in user wrote it. */
public record LlmMessage(boolean mine, String text) {
}
