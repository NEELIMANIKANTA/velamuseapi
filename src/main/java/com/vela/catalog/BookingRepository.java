package com.vela.catalog;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

public interface BookingRepository extends JpaRepository<Booking, String> {

    List<Booking> findByClientUserIdOrderByBookingDateDescStartTimeDesc(Long clientUserId);

    List<Booking> findBySalonIdAndBookingDateBetweenOrderByBookingDateAscStartTimeAsc(Long salonId, LocalDate from, LocalDate to);

    List<Booking> findByBookingDateBetweenOrderByBookingDateAscStartTimeAsc(LocalDate from, LocalDate to);

    List<Booking> findByStylistIdAndBookingDate(Long stylistId, LocalDate date);

    List<Booking> findBySalonIdAndBookingDate(Long salonId, LocalDate date);

    List<Booking> findByStatusAndBookingDateBetween(Booking.Status status, LocalDate from, LocalDate to);

    /** Any confirmed visit for this client from this day on. */
    boolean existsByClientUserIdAndStatusAndBookingDateGreaterThanEqual(Long clientUserId, Booking.Status status, LocalDate from);

    List<Booking> findByConsultationIdAndStatusOrderByBookingDateAsc(String consultationId, Booking.Status status);

    List<Booking> findByStatusAndRebookNudgeSentAtIsNullAndBookingDateBetween(Booking.Status status, LocalDate from, LocalDate to);

    long countByClientUserIdAndNoShowTrue(Long clientUserId);

    long countByClientUserIdAndLateCancelTrue(Long clientUserId);

    boolean existsByClientUserIdAndServiceIdAndStatusAndBookingDateGreaterThanEqual(Long clientUserId, Long serviceId,
                                                                                      Booking.Status status, LocalDate from);

    List<Booking> findByStylistIdAndStatusAndBookingDateGreaterThanEqual(Long stylistId, Booking.Status status, LocalDate from);

    List<Booking> findByPaymentStatusAndPaymentExpiresAtBefore(String paymentStatus, java.time.LocalDateTime before);

    /** Everyone who ever booked at this business. */
    @org.springframework.data.jpa.repository.Query("select distinct b.clientUserId from Booking b where b.salonId = :salonId and b.clientUserId is not null")
    List<Long> clientIdsAtSalon(@org.springframework.data.repository.query.Param("salonId") Long salonId);
}
