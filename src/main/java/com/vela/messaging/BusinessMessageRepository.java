package com.vela.messaging;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;

public interface BusinessMessageRepository extends JpaRepository<BusinessMessage, Long> {
    List<BusinessMessage> findTop100BySalonIdOrderByIdDesc(Long salonId);

    List<BusinessMessage> findByStatusAndSendAtUtcLessThanEqual(BusinessMessage.Status status, LocalDateTime now);
}
