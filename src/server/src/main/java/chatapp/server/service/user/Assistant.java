package chatapp.server.service.user;

import java.util.List;

/** The AI assistant behind Suggest and Improve (F11h). */
public interface Assistant {

    /** Three different replies the signed-in user could send next, in the language of the conversation. */
    List<String> suggest(List<LlmMessage> recent);

    /** The draft rewritten in one of {@code UserService.TONES}, in the language of the draft. */
    String improve(String draft, String tone);
}
