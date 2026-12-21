package com.healthbridge.oauth.identity;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface IdentityAccounts extends JpaRepository<IdentityAccount, String> {
  Optional<IdentityAccount> findByEmail(String email);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select u from IdentityAccount u where u.id = :id")
  Optional<IdentityAccount> lockAccount(String id);
}
