package com.fitpulse.repository;

import com.fitpulse.model.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select u from User u where u.id=:id")
    Optional<User> lockForLibrary(@org.springframework.data.repository.query.Param("id") UUID id);
    Optional<User> findByGoogleSubject(String subject);
    Optional<User> findByUsername(String username);

    // Administration of users (/admin/users).
    @org.springframework.data.jpa.repository.Query("select u from User u where (:q is null or lower(u.username) like :q or lower(u.email) like :q or lower(coalesce(u.displayName, '')) like :q) and (:blocked is null or u.blocked = :blocked)")
    org.springframework.data.domain.Page<User> adminSearch(@org.springframework.data.repository.query.Param("q") String q,
                                                         @org.springframework.data.repository.query.Param("blocked") Boolean blocked,
                                                         org.springframework.data.domain.Pageable pageable);

    /** Locks every administrator row, so two admins cannot remove the last active administrator at the same time. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select u from User u where u.role = com.fitpulse.model.enums.UserRole.ADMIN")
    List<User> lockAdmins();

    @org.springframework.data.jpa.repository.Query("select u.id from User u where u.blocked = true")
    List<UUID> blockedIds();

    @org.springframework.data.jpa.repository.Query("select u.id from User u where u.username = :username")
    Optional<UUID> idByUsername(@org.springframework.data.repository.query.Param("username") String username);

    long countByBlockedTrue();
    long countByCreatedAtAfter(java.time.LocalDateTime time);
    List<User> findTop2ByEmailIgnoreCase(String email);

    boolean existsByUsername(String username);

    @org.springframework.data.jpa.repository.Query("select count(u) > 0 from User u where lower(u.email) = lower(:email)")
    boolean existsByEmail(@org.springframework.data.repository.query.Param("email") String email);

    boolean existsByUsernameAndIdNot(String username, UUID id);

    @org.springframework.data.jpa.repository.Query("select count(u) > 0 from User u where lower(u.email) = lower(:email) and u.id <> :id")
    boolean existsByEmailAndIdNot(@org.springframework.data.repository.query.Param("email") String email,
                                  @org.springframework.data.repository.query.Param("id") UUID id);
}
