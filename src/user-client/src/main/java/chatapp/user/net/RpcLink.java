package chatapp.user.net;

import chatapp.common.ServiceException;
import chatapp.common.net.ClientConfig;
import chatapp.common.net.RpcClient;
import chatapp.common.net.ServerEvent;
import chatapp.common.service.UserService;
import java.util.function.Consumer;

/** A {@link Link} over a real {@link RpcClient}. Connects when it is created. */
public final class RpcLink implements Link {

    private final RpcClient client;
    private final UserService service;

    /** @throws ServiceException with code CONNECTION when the server cannot be reached */
    public RpcLink(ClientConfig config) {
        this.client = new RpcClient(config);
        this.service = client.service(UserService.class);
    }

    @Override
    public UserService service() {
        return service;
    }

    @Override
    public boolean isConnected() {
        return client.isConnected();
    }

    @Override
    public void onEvent(Consumer<ServerEvent> listener) {
        client.onEvent(listener);
    }

    @Override
    public void close() {
        client.close();
    }
}
