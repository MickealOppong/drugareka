package com.pages.repository;

import com.pages.model.AppUser;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface AppUserRepo extends JpaRepository<AppUser,Long> {

    boolean existsByIdAndStripeCustomerIdIsNotNull(Long userId);
    Optional<AppUser> findByGoogleId(String googleId);

    Optional<AppUser> findByUsernameIgnoreCase(String email);
    boolean existsByGoogleId(String googleId);
    Optional<AppUser> findByUsername(String username);
    Optional<AppUser> findByPasswordResetToken(String token);
    boolean existsByUsername(String username);
    long countByCreatedAtBefore(Instant date);
    List<AppUser> findAllByCreatedAtBetween(Instant start, Instant end);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM AppUser u WHERE u.id = :userId")
    Optional<AppUser> findByIdForUpdate(@Param("userId") Long userId);
}