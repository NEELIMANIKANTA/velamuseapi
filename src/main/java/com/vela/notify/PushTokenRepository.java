package com.vela.notify;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface PushTokenRepository extends JpaRepository<PushToken, String> {

    List<PushToken> findByUserId(Long userId);

    long countByUserIdIn(java.util.Collection<Long> userIds);

    @Modifying
    @Query("delete from PushToken t where t.userId = :userId")
    int deleteForUser(@Param("userId") Long userId);
}
