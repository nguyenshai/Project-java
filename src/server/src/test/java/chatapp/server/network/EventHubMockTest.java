package chatapp.server.network;

import chatapp.common.net.ServerEvent;
import chatapp.common.net.ServerEvent.Type;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.mockito.Mockito.*;

/** Mock tests: the hub is checked by what it asks of its sessions, with no sockets. */
class EventHubMockTest {
    private static final ServerEvent EVENT = new ServerEvent(Type.MESSAGE, 7L);

    @Test
    void publishReachesEverySessionOfThatAccountOnly() {
        EventHub hub = new EventHub();
        Session first = mock(Session.class);
        Session second = mock(Session.class);
        Session other = mock(Session.class);
        hub.register(1L, first);
        hub.register(1L, second);
        hub.register(2L, other);

        hub.publish(1L, EVENT);

        verify(first).post(EVENT);
        verify(second).post(EVENT);
        verifyNoInteractions(other);
    }

    @Test
    void kickTellsTheAccountWhyBeforeClosing() {
        EventHub hub = new EventHub();
        Session session = mock(Session.class);
        hub.register(1L, session);

        hub.kick(1L, new ServerEvent(Type.ACCOUNT_LOCKED, 1L));

        InOrder order = inOrder(session);
        order.verify(session).post(any(ServerEvent.class));
        order.verify(session).closeAfterQueued();
    }

    @Test
    void anUnregisteredSessionNoLongerReceivesEvents() {
        EventHub hub = new EventHub();
        Session session = mock(Session.class);
        hub.register(1L, session);
        hub.unregister(1L, session);

        hub.publish(1L, EVENT);

        verify(session, never()).post(any());
    }
}
