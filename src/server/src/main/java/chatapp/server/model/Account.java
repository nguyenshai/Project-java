package chatapp.server.model;

import chatapp.server.network.Role;

/** One row of {@code user_account} as the server needs it. Server only: never sent to a client. */
public record Account(long id, String username, String passwordHash, String fullName, Role role, Status status) {

    public enum Status { ACTIVE, LOCKED, DELETED }

    @Override
    public String toString() { // keep the hash out of logs
        return "Account[id=" + id + ", username=" + username + ", role=" + role + ", status=" + status + "]";
    }
}
