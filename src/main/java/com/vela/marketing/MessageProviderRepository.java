package com.vela.marketing;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface MessageProviderRepository extends JpaRepository<MessageProvider, Long> {
    Optional<MessageProvider> findByScopeKeyAndChannel(String scopeKey, String channel);
}
