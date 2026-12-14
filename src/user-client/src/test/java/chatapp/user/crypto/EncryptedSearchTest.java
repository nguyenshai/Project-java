package chatapp.user.crypto;

import chatapp.common.dto.user.Encryption.GroupKeys;
import chatapp.common.dto.user.Views.*;
import chatapp.common.service.UserService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** Search in a group that uses encryption runs on the client, so the client applies the 200 cap. */
class EncryptedSearchTest {
    @Test
    void searchInAnEncryptedGroupKeepsTheNewest200OldestFirst() {
        LocalDateTime start = LocalDateTime.of(2026, 1, 1, 0, 0);
        List<Message> history = IntStream.rangeClosed(1, 230).mapToObj(i -> new Message(i, 7, 1, "Maya", true,
                "cap " + i, false, start.plusSeconds(i), null, Delivery.SENT, false, null)).toList();
        UserService remote = (UserService) Proxy.newProxyInstance(UserService.class.getClassLoader(),
                new Class<?>[]{UserService.class}, (self, method, args) -> switch (method.getName()) {
                    case "chat" -> new Chat(7, true, "Team", "", start, false, true, Access.OPEN);
                    case "groupEncryption" -> new GroupKeys(1, true, false, List.of(), List.of(), List.of());
                    case "messages" -> history;
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        try (var service = new EncryptingUserService(remote)) {
            List<SearchHit> hits = service.service().search(7, "cap");

            assertEquals(200, hits.size());
            assertEquals("cap 31", hits.getFirst().message().text());
            assertEquals("cap 230", hits.getLast().message().text());
        }
    }
}
