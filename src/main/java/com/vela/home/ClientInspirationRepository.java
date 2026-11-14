package com.vela.home;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ClientInspirationRepository extends JpaRepository<ClientInspiration, Long> {

    List<ClientInspiration> findByClientUserIdOrderByIdDesc(Long clientUserId);

    long countByClientUserIdAndKind(Long clientUserId, String kind);

    List<ClientInspiration> findByLookId(Long lookId);
}
