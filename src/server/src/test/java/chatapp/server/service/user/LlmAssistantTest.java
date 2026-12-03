package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.service.UserService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class LlmAssistantTest {

    private static final String KEY = "test-key";
    private static final List<LlmMessage> CHAT = List.of(
            new LlmMessage(false, "Are we still meeting tomorrow?"),
            new LlmMessage(true, "Yes, 9am at the cafe."),
            new LlmMessage(false, "Great, see you there!"));

    private static LlmAssistant assistant(FakeLlm llm) {
        return new LlmAssistant(new LlmSettings(llm.baseUrl(), "test-model", KEY, 5000));
    }

    private static ServiceException fails(Code code, Runnable call) {
        ServiceException e = assertThrows(ServiceException.class, call::run);
        assertEquals(code, e.code());
        return e;
    }

    // ------------------------------------------------------------------ suggest

    @Test
    void suggestSendsTheRightRequestAndReturnsThreeReplies() throws Exception {
        try (FakeLlm llm = new FakeLlm().answers("[\"Yes, see you!\", \"Can we make it 9:30?\", \"Sounds good.\"]")) {
            List<String> replies = assistant(llm).suggest(CHAT);

            assertEquals(List.of("Yes, see you!", "Can we make it 9:30?", "Sounds good."), replies);
            FakeLlm.Seen seen = llm.last();
            assertEquals("POST", seen.method());
            assertEquals("Bearer " + KEY, seen.authorization());
            assertTrue(seen.contentType().startsWith("application/json"));
            JsonNode body = seen.body();
            assertEquals("test-model", body.path("model").asText());
            assertFalse(body.has("temperature"));
            assertFalse(body.has("max_tokens"));
            assertEquals("system", body.path("messages").path(0).path("role").asText());
            assertEquals("user", body.path("messages").path(1).path("role").asText());
            String user = body.path("messages").path(1).path("content").asText();
            assertTrue(user.contains("Them: Are we still meeting tomorrow?"));
            assertTrue(user.contains("Me: Yes, 9am at the cafe."));
        }
    }

    @Test
    void suggestAcceptsFencesNumberedListsAndKeepsTheFirstThree() throws Exception {
        try (FakeLlm llm = new FakeLlm()) {
            LlmAssistant ai = assistant(llm);

            llm.answers("```json\n[\"a one\", \"b two\", \"c three\"]\n```");
            assertEquals(List.of("a one", "b two", "c three"), ai.suggest(CHAT));

            llm.answers("1. \"first\"\n2) second\n- third\n* fourth");
            assertEquals(List.of("first", "second", "third"), ai.suggest(CHAT));

            llm.answers("[\"1\", \"2\", \"3\", \"4\", \"5\"]");
            assertEquals(List.of("1", "2", "3"), ai.suggest(CHAT));

            llm.answers("[\"only\", \"two\"]");
            assertEquals("The AI service gave an answer that could not be used.", fails(Code.SERVER, () -> ai.suggest(CHAT)).getMessage());

            llm.answers("Sorry, I cannot help with that.");
            assertEquals("The AI service gave an answer that could not be used.", fails(Code.SERVER, () -> ai.suggest(CHAT)).getMessage());

            llm.rawBody = "not json at all";
            fails(Code.SERVER, () -> ai.suggest(CHAT));
            llm.rawBody = "{\"choices\":[]}";
            fails(Code.SERVER, () -> ai.suggest(CHAT));
        }
    }

    @Test
    void aLongConversationSendsOnlyTheLast20LinesCutTo500Characters() throws Exception {
        try (FakeLlm llm = new FakeLlm().answers("[\"a\", \"b\", \"c\"]")) {
            List<LlmMessage> chat = new ArrayList<>();
            for (int i = 1; i <= 30; i++) {
                chat.add(new LlmMessage(i % 2 == 0, "m" + i + "-" + "x".repeat(600)));
            }
            assistant(llm).suggest(chat);

            String user = llm.last().body().path("messages").path(1).path("content").asText();
            List<String> lines = user.lines().filter(l -> l.startsWith("Me: ") || l.startsWith("Them: ")).toList();
            assertEquals(20, lines.size());
            assertTrue(lines.getFirst().contains("m11-"), "starts at line 11");
            assertTrue(lines.getLast().contains("m30-"));
            assertFalse(user.contains("m10-"));
            for (String line : lines) {
                assertEquals(500, line.substring(line.indexOf(' ') + 1).length());
            }
        }
    }

    // ------------------------------------------------------------------ improve

    @Test
    void improveSendsTheToneAndTheDraftAndRemovesSurroundingQuotes() throws Exception {
        try (FakeLlm llm = new FakeLlm().answers("\"Could you please send me your message tomorrow?\"")) {
            String improved = assistant(llm).improve("pls send me ur msg tmr", "Formal");

            assertEquals("Could you please send me your message tomorrow?", improved);
            JsonNode messages = llm.last().body().path("messages");
            assertTrue(messages.path(0).path("content").asText().contains("Formal"));
            assertEquals("pls send me ur msg tmr", messages.path(1).path("content").asText());
        }
    }

    @Test
    void improveCutsTheDraftTo2000CharactersAndRejectsABlankAnswer() throws Exception {
        try (FakeLlm llm = new FakeLlm().answers("ok")) {
            assistant(llm).improve("d".repeat(5000), "Shorter");
            assertEquals(2000, llm.last().body().path("messages").path(1).path("content").asText().length());

            llm.answers("  \"\"  ");
            fails(Code.SERVER, () -> assistant(llm).improve("hello", "Friendly"));
        }
    }

    // ------------------------------------------------------------------ errors and options

    @Test
    void anHttpErrorNamesTheStatusButNotTheKey() throws Exception {
        try (FakeLlm llm = new FakeLlm()) {
            llm.status = 401;
            llm.rawBody = "{\"error\":{\"message\":\"Bad key " + KEY + "\"}}";
            ServiceException e = fails(Code.SERVER, () -> assistant(llm).suggest(CHAT));
            assertEquals("The AI service returned an error (HTTP 401).", e.getMessage());
            assertFalse(e.getMessage().contains(KEY));
        }
    }

    @Test
    void aSlowServerIsATimeoutError() throws Exception {
        try (FakeLlm llm = new FakeLlm().answers("[\"a\", \"b\", \"c\"]")) {
            llm.delayMillis = 1500;
            LlmAssistant ai = new LlmAssistant(new LlmSettings(llm.baseUrl(), "test-model", KEY, 500));
            long start = System.nanoTime();
            ServiceException e = fails(Code.SERVER, () -> ai.suggest(CHAT));
            assertEquals("The AI service took too long to answer.", e.getMessage());
            assertTrue((System.nanoTime() - start) / 1_000_000 < 2000);
        }
    }

    @Test
    void anUnreachableServerIsAServerError() {
        LlmAssistant ai = new LlmAssistant(new LlmSettings("http://127.0.0.1:1/v1", "m", KEY, 2000));
        assertEquals("Cannot reach the AI service.", fails(Code.SERVER, () -> ai.suggest(CHAT)).getMessage());
    }

    @Test
    void noKeyMeansNoAuthorizationHeaderAndUrlsAreTolerant() throws Exception {
        try (FakeLlm llm = new FakeLlm().answers("[\"a\", \"b\", \"c\"]")) {
            new LlmAssistant(new LlmSettings(llm.baseUrl(), "m", "", 5000)).suggest(CHAT);
            assertNull(llm.last().authorization());
            new LlmAssistant(new LlmSettings(llm.baseUrl(), "m", null, 5000)).suggest(CHAT);
            assertNull(llm.last().authorization());

            new LlmAssistant(new LlmSettings(llm.baseUrl() + "/", "m", KEY, 5000)).suggest(CHAT);
            new LlmAssistant(new LlmSettings(llm.baseUrl() + "/chat/completions", "m", KEY, 5000)).suggest(CHAT);
            new LlmAssistant(new LlmSettings(llm.baseUrl() + "/chat/completions/", "m", KEY)).suggest(CHAT);
            assertEquals(5, llm.requests().size());
        }
    }

    @Test
    void notConfiguredAndBadInputAreReportedWithTheRightCodes() {
        LlmAssistant off = new LlmAssistant(new LlmSettings("", "", ""));
        assertEquals("The AI assistant is not set up on this server.", fails(Code.SERVER, () -> off.suggest(CHAT)).getMessage());
        assertEquals("The AI assistant is not set up on this server.", fails(Code.SERVER, () -> off.improve("hi", "Formal")).getMessage());
        assertFalse(new LlmSettings("http://x/v1", " ", "k").isConfigured());
        assertTrue(new LlmSettings("http://x/v1", "m", "").isConfigured());

        LlmAssistant ai = new LlmAssistant(new LlmSettings("http://127.0.0.1:1/v1", "m", ""));
        assertEquals("There is nothing to reply to yet.", fails(Code.RULE, () -> ai.suggest(List.of())).getMessage());
        assertEquals("There is nothing to reply to yet.", fails(Code.RULE, () -> ai.suggest(null)).getMessage());
        assertEquals("Type a draft to improve.", fails(Code.RULE, () -> ai.improve("   ", "Formal")).getMessage());
        assertEquals("Type a draft to improve.", fails(Code.RULE, () -> ai.improve(null, "Formal")).getMessage());
        assertEquals("Choose a tone.", fails(Code.RULE, () -> ai.improve("hi", "Angry")).getMessage());
        assertEquals("Choose a tone.", fails(Code.RULE, () -> ai.improve("hi", null)).getMessage());
        for (String tone : UserService.TONES) {
            assertTrue(UserService.TONES.contains(tone));
        }
    }
}
