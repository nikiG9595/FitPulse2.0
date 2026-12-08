package com.fitpulse.service;

import com.fitpulse.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Accounts whose signed-in sessions must end at once: blocked and deleted users.
 * Kept in memory (loaded from the database on first use), so the check on every request costs no query.
 * Each session remembers its user's ID (see RevokedSessionFilter), so a later rename or a new account
 * with a deleted user's name cannot slip past the check.
 */
@Service
public class AccountLockouts {
    /** Session attribute with the signed-in user's ID. */
    public static final String SESSION_USER_ID = AccountLockouts.class.getName() + ".USER_ID";

    private final UserRepository users;
    private final Set<UUID> revoked = ConcurrentHashMap.newKeySet();
    private volatile boolean loaded;

    public AccountLockouts(UserRepository users) {
        this.users = users;
    }

    public boolean isRevoked(UUID userId) {
        if (!loaded) load();
        return userId != null && revoked.contains(userId);
    }

    /** The user is blocked or deleted: every session of theirs ends at its next request. */
    public void revoke(UUID userId) {
        if (userId != null) revoked.add(userId);
    }

    /** The user was unblocked. */
    public void restore(UUID userId) {
        if (!loaded) load();
        if (userId != null) revoked.remove(userId);
    }

    public Optional<UUID> userId(String username) {
        return username == null ? Optional.empty() : users.idByUsername(username);
    }

    private synchronized void load() {
        if (loaded) return;
        revoked.addAll(users.blockedIds());
        loaded = true;
    }
}
