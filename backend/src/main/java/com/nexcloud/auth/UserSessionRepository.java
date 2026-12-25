package com.nexcloud.auth;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface UserSessionRepository extends JpaRepository<UserSession, UUID> {

    @Query("select count(s) > 0 from UserSession s where s.id = :id and s.revokedAt is null and s.expiresAt > :now")
    boolean isActive(UUID id, Instant now);

    List<UserSession> findByUserIdAndRevokedAtIsNullAndExpiresAtAfterOrderByLastSeenAtDesc(UUID userId, Instant now);

    @Modifying
    @Query("update UserSession s set s.revokedAt = :now where s.id = :id and s.userId = :userId and s.revokedAt is null")
    int revoke(UUID id, UUID userId, Instant now);

    @Modifying
    @Query("update UserSession s set s.revokedAt = :now where s.userId = :userId and s.revokedAt is null")
    int revokeAll(UUID userId, Instant now);

    @Modifying
    @Query("update UserSession s set s.revokedAt = :now where s.userId = :userId and s.revokedAt is null and s.id <> :keep")
    int revokeOthers(UUID userId, UUID keep, Instant now);
}
