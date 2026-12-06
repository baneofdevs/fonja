package com.fonja.user.repository;

import com.fonja.user.entity.AuthProvider;
import com.fonja.user.entity.User;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    Optional<User> findByEmailIgnoreCase(String email);

    long countByCreatedAtBetween(Instant from, Instant to);

    long countByVerifiedTrue();

    long countByRolesContaining(com.fonja.user.entity.Role role);

    List<User> findByRolesContaining(com.fonja.user.entity.Role role, Sort sort);

    /** Serializes balance-sensitive withdrawal requests on the creator row. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(Long id);

    /** Finds an OAuth2 user by provider and stable subject, not mutable email. */
    Optional<User> findByAuthProviderAndAuthProviderSub(
            AuthProvider authProvider, String authProviderSub);
}
