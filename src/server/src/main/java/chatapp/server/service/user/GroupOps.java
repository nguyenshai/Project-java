package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Encryption.GroupKeys;
import chatapp.common.dto.user.Encryption.MemberKey;
import chatapp.common.dto.user.Encryption.WrappedKey;
import chatapp.common.dto.user.Views.Group;
import chatapp.common.dto.user.Views.Member;
import chatapp.common.enums.GroupEventKind;
import chatapp.common.net.ServerEvent;
import chatapp.common.service.UserService;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.Db;
import chatapp.server.dao.user.FriendDao;
import chatapp.server.dao.user.GroupDao;
import chatapp.server.dao.user.GroupDao.GroupRow;
import chatapp.server.dao.user.GroupDao.MemberRow;
import chatapp.server.model.Account;
import chatapp.server.model.Account.Status;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

final class GroupOps {
    private static final Logger LOG = LoggerFactory.getLogger(GroupOps.class);
    private static final int MAX_NAME = 60;
    private static final String NOT_MEMBER = "You are not a member of this group.";

    private final Session session;
    private final Db db;
    private final EventHub hub;
    private final AccountDao accounts;
    private final EncryptionOps keys;
    private final GroupDao dao = new GroupDao();
    private final FriendDao friends = new FriendDao();

    GroupOps(Session session, Db db, EventHub hub, AccountDao accounts, EncryptionOps keys) {
        this.session = session;
        this.db = db;
        this.hub = hub;
        this.accounts = accounts;
        this.keys = keys;
    }

    List<Group> groups(String query) {
        long me = AccountOps.requireUser(session);
        return db.read(c -> {
            var groups = new ArrayList<Group>();
            for (GroupRow row : dao.groups(c, me, null, query)) {
                groups.add(view(c, row));
            }
            return List.copyOf(groups);
        });
    }

    Group group(long id) {
        long me = AccountOps.requireUser(session);
        return db.read(c -> view(c, requireGroup(c, me, id)));
    }

    Group create(String name, Collection<String> usernames) {
        long me = AccountOps.requireUser(session);
        Map<String, String> errors = new LinkedHashMap<>();
        validateName(name, errors);
        Group created = db.tx(c -> {
            var others = new LinkedHashSet<Long>();
            for (String username : usernames == null ? List.<String>of() : usernames) {
                try {
                    Account account = target(c, username);
                    if (account.id() != me) {
                        validateTarget(c, me, account);
                        others.add(account.id());
                    }
                } catch (ServiceException e) {
                    errors.putIfAbsent("members", e.getMessage());
                }
            }
            if (others.isEmpty()) {
                errors.putIfAbsent("members", "Add at least one other member.");
            }
            if (!errors.isEmpty()) {
                throw new ServiceException(errors);
            }
            long id = dao.create(c, me, name.strip());
            dao.add(c, id, me, true);
            dao.event(c, id, me, null, GroupEventKind.CREATED, null, name.strip());
            for (long member : others) {
                dao.add(c, id, member, false);
                dao.event(c, id, me, member, GroupEventKind.MEMBER_ADDED, null, null);
            }
            return view(c, requireGroup(c, me, id));
        });
        publish(created, null);
        return created;
    }

    Group rename(long id, String name) {
        return change(id, "Only group admins can rename groups.", (c, me, row) -> {
            Map<String, String> errors = new LinkedHashMap<>();
            validateName(name, errors);
            if (!errors.isEmpty()) {
                throw new ServiceException(errors);
            }
            String updated = name.strip();
            if (!row.name().equals(updated)) {
                dao.rename(c, id, updated);
                dao.event(c, id, me, null, GroupEventKind.RENAMED, row.name(), updated);
            }
            return null;
        });
    }

    Group add(long id, String username, Integer version, WrappedKey share) {
        return change(id, "Only group admins can add members.", (c, me, row) -> {
            Account account = target(c, username);
            if (dao.members(c, id).stream().anyMatch(member -> member.id() == account.id())) {
                throw new ServiceException("@" + account.username() + " is already a member.");
            }
            validateTarget(c, me, account);
            if (row.encrypted() != (version != null)) {
                throw new ServiceException(EncryptionOps.STALE);
            }
            dao.add(c, id, account.id(), false);
            if (version != null) {
                keys.requireVersion(c, id, version);
                if (!keys.dao.sharedWith(c, id, version).contains(me)) {
                    throw new ServiceException("You do not have the active group key.");
                }
                keys.storeShare(c, id, version, account.id(), share);
            }
            dao.event(c, id, me, account.id(), GroupEventKind.MEMBER_ADDED, null, null);
            return account.id();
        });
    }

    Group promote(long id, long user) {
        return change(id, "Only group admins can make admins.", (c, me, row) -> {
            MemberRow member = requireMember(dao.members(c, id), user);
            if (member.admin()) {
                throw new ServiceException("This person is already a group admin.");
            }
            if (!member.status().equals("ACTIVE")) {
                throw new ServiceException("This account is locked. You can only remove it from the group.");
            }
            dao.promote(c, id, user);
            dao.event(c, id, me, user, GroupEventKind.ROLE_CHANGED, "MEMBER", "ADMIN");
            return user;
        });
    }

    Group remove(long id, long user, Integer version, List<WrappedKey> shares) {
        return change(id, "Only group admins can remove members.", (c, me, row) -> {
            if (user == me) {
                throw new ServiceException("You can't remove yourself.");
            }
            List<MemberRow> members = dao.members(c, id);
            MemberRow member = requireMember(members, user);
            if (members.size() <= UserService.MIN_GROUP_SIZE) {
                throw new ServiceException("A group needs at least " + UserService.MIN_GROUP_SIZE
                        + " people. Add someone before removing " + displayName(member) + ".");
            }
            if (row.encrypted() != (version != null)) {
                throw new ServiceException(EncryptionOps.STALE);
            }
            if (version != null) {
                keys.requireVersion(c, id, version);
                keys.rotate(c, id, me, version + 1, user, shares);
            }
            dao.remove(c, id, user);
            dao.event(c, id, me, user, GroupEventKind.MEMBER_REMOVED, null, null);
            return user;
        });
    }


    GroupKeys encryption(long id) {
        long me = AccountOps.requireUser(session);
        return db.read(c -> keys.state(c, me, requireGroup(c, me, id)));
    }

    MemberKey inviteKey(long id, String username) {
        long me = AccountOps.requireUser(session);
        return db.read(c -> {
            GroupRow row = requireGroup(c, me, id);
            if (!row.admin()) {
                throw new ServiceException("Only group admins can add members.");
            }
            Account account = target(c, username);
            validateTarget(c, me, account);
            String key = keys.dao.publicKey(c, account.id(), false);
            if (key == null) {
                throw new ServiceException(EncryptionOps.MISSING);
            }
            return new MemberKey(account.id(), key);
        });
    }

    Group enableEncryption(long id, int version, List<WrappedKey> shares) {
        return change(id, "Only group admins can change encryption.", (c, me, row) -> {
            keys.requireVersion(c, id, version);
            if (!row.encrypted()) {
                keys.rotate(c, id, me, version + 1, null, shares);
                keys.dao.setEncrypted(c, id, true);
                dao.event(c, id, me, null, GroupEventKind.ENCRYPTION_ON, null, null);
            }
            return null;
        });
    }

    Group disableEncryption(long id) {
        return change(id, "Only group admins can change encryption.", (c, me, row) -> {
            if (row.encrypted()) {
                keys.dao.setEncrypted(c, id, false);
                dao.event(c, id, me, null, GroupEventKind.ENCRYPTION_OFF, null, null);
            }
            return null;
        });
    }

    void shareEncryption(long id, int version, List<WrappedKey> shares) {
        change(id, "Only group admins can share encryption keys.", (c, me, row) -> {
            keys.requireVersion(c, id, version);
            if (!row.encrypted() || !keys.dao.sharedWith(c, id, version).contains(me)) {
                throw new ServiceException("You do not have the active group key.");
            }
            var recipients = new LinkedHashSet<Long>();
            keys.dao.members(c, id).forEach(member -> recipients.add(member.userId()));
            if (shares == null || shares.size() > recipients.size()) {
                throw new ServiceException(EncryptionOps.STALE);
            }
            for (WrappedKey share : shares) {
                if (share == null || !recipients.remove(share.userId())) {
                    throw new ServiceException(EncryptionOps.STALE);
                }
                keys.storeShare(c, id, version, share.userId(), share);
            }
            return null;
        });
    }

    private interface Change {
        Long apply(Connection c, long me, GroupRow row) throws SQLException;
    }

    private record Changed(Group group, Long affectedUser) {}

    private Group change(long id, String denied, Change change) {
        long me = AccountOps.requireUser(session);
        Changed updated = db.tx(c -> {
            requireGroup(c, me, id);
            dao.lock(c, id);
            GroupRow row = requireGroup(c, me, id);
            if (!row.admin()) {
                throw new ServiceException(denied);
            }
            Long affected = change.apply(c, me, row);
            return new Changed(view(c, requireGroup(c, me, id)), affected);
        });
        publish(updated.group(), updated.affectedUser());
        return updated.group();
    }

    private GroupRow requireGroup(Connection c, long me, long id) throws SQLException {
        return dao.groups(c, me, id, null).stream().findFirst()
                .orElseThrow(() -> new ServiceException(Code.FORBIDDEN, NOT_MEMBER));
    }

    private static MemberRow requireMember(List<MemberRow> members, long user) {
        return members.stream().filter(member -> member.id() == user).findFirst()
                .orElseThrow(() -> new ServiceException("This person is not in the group."));
    }

    private Account target(Connection c, String username) throws SQLException {
        String handle = username == null ? "" : username.strip().replaceFirst("^@", "");
        return accounts.findByUsername(c, handle).filter(account -> account.role() == Role.USER)
                .orElseThrow(() -> new ServiceException("No account uses @" + handle + "."));
    }

    private void validateTarget(Connection c, long me, Account target) throws SQLException {
        if (friends.isBlocked(c, me, target.id()) || friends.isBlocked(c, target.id(), me)) {
            throw new ServiceException("You can't add @" + target.username() + " to a group.");
        }
        if (target.status() == Status.LOCKED) {
            throw new ServiceException("@" + target.username() + " is locked and can't be added.");
        }
    }

    private static void validateName(String name, Map<String, String> errors) {
        if (name == null || name.isBlank()) {
            errors.put("name", "Enter a group name.");
        } else if (name.strip().length() > MAX_NAME) {
            errors.put("name", "Use at most " + MAX_NAME + " characters.");
        } else if (name.indexOf(0) >= 0) {
            errors.put("name", "This name contains a character that can't be stored.");
        }
    }

    private Group view(Connection c, GroupRow row) throws SQLException {
        List<Member> members = dao.members(c, row.id()).stream()
                .map(m -> new Member(m.id(), displayName(m), m.status().equals("DELETED") ? "" : m.username(),
                        m.admin(), m.status().equals("ACTIVE") && hub.isOnline(m.id()),
                        !m.status().equals("ACTIVE"), m.joinedAt()))
                .toList();
        return new Group(row.id(), row.name(), row.encrypted(), row.createdAt(), row.creatorName(),
                row.admin(), members);
    }

    private static String displayName(MemberRow member) {
        return member.status().equals("DELETED") ? ChatOps.DELETED_ACCOUNT : member.name();
    }

    private void publish(Group group, Long affected) {
        var recipients = new LinkedHashSet<Long>();
        group.members().forEach(member -> recipients.add(member.userId()));
        if (affected != null) {
            recipients.add(affected);
        }
        try {
            hub.publish(recipients, new ServerEvent(ServerEvent.Type.GROUP, group.id()));
        } catch (RuntimeException e) {
            LOG.warn("Could not publish a group event: {}", e.getClass().getSimpleName());
        }
    }
}
