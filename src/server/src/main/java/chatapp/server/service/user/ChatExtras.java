package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.dto.user.Views.Chat;
import chatapp.common.service.UserService;
import chatapp.server.dao.Db;
import chatapp.server.dao.user.ChatDao;
import chatapp.server.dao.user.SpamDao;
import chatapp.server.network.Session;

import java.util.List;

final class ChatExtras {
    private static final String AI_ENCRYPTED = "The AI assistant can't read encrypted conversations.";

    private final Session session;
    private final Db db;
    private final ChatOps chats;
    private final Assistant assistant;
    private final ChatDao history = new ChatDao();
    private final SpamDao reports = new SpamDao();

    ChatExtras(Session session, Db db, ChatOps chats, Assistant assistant) {
        this.session = session;
        this.db = db;
        this.chats = chats;
        this.assistant = assistant;
    }

    List<String> suggest(long id) {
        long me = AccountOps.requireUser(session);
        requireAssistantChat(id);
        List<LlmMessage> recent = db.read(c -> history.recentPlain(c, me, id, LlmAssistant.MAX_LINES)).reversed()
                .stream().map(line -> new LlmMessage(line.senderId() == me, line.text())).toList();
        if (recent.isEmpty()) {
            throw new ServiceException("There is nothing to reply to yet.");
        }
        return assistant.suggest(recent);
    }

    String improve(long id, String draft, String tone) {
        requireAssistantChat(id);
        if (draft == null || draft.isBlank()) {
            throw new ServiceException("Type a draft to improve.");
        }
        if (tone == null || !UserService.TONES.contains(tone)) {
            throw new ServiceException("Choose a tone.");
        }
        return assistant.improve(draft, tone);
    }

    void report(long id, String reason) {
        report(null, id, reason, null);
    }

    void report(Long conversation, long id, String reason, String plainText) {
        long me = AccountOps.requireUser(session);
        db.tx(c -> {
            var message = history.visibleMessage(c, me, id)
                    .orElseThrow(() -> new ServiceException(ChatOps.NOT_IN_CHAT));
            if (conversation != null && conversation != message.conversationId()) {
                throw new ServiceException(ChatOps.NOT_IN_CHAT);
            }
            if (message.senderId() == me) {
                throw new ServiceException("You can only report messages from other people.");
            }
            if (reason == null || reason.isBlank()) {
                throw new ServiceException("Choose a reason.");
            }
            if (reason.indexOf(0) >= 0 || reason.length() > 2_000) {
                throw new ServiceException("Use a reason of at most 2000 characters without control characters.");
            }
            if (message.keyVersion() != null && (conversation == null || plainText == null || plainText.isBlank()
                    || plainText.indexOf(0) >= 0 || plainText.codePointCount(0, plainText.length()) > ChatOps.MAX_MESSAGE)) {
                throw new ServiceException("This message must be decrypted before it can be reported.");
            }
            String reportedContent = message.keyVersion() == null ? null : plainText;
            if (!reports.add(c, me, message.senderId(), id, reason.strip(), reportedContent)) {
                throw new ServiceException("You already reported this message.");
            }
            return null;
        });
    }

    private void requireAssistantChat(long id) {
        Chat chat = chats.chat(id);
        if (chat.encrypted()) {
            throw new ServiceException(AI_ENCRYPTED);
        }
        ChatOps.refuseClosed(chat.access());
    }
}
