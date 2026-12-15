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

    /** Per client at a business: first and last completed visit dates (client id, min date, max date). */
    @org.springframework.data.jpa.repository.Query("select b.clientUserId, min(b.bookingDate), max(b.bookingDate) from Booking b "
            + "where b.salonId = :salonId and b.clientUserId is not null and b.status = com.vela.catalog.Booking.Status.COMPLETED "
            + "group by b.clientUserId")
    List<Object[]> visitSpanBySalon(@org.springframework.data.repository.query.Param("salonId") Long salonId);

    /** Clients with a confirmed visit on or after the date. */
    @org.springframework.data.jpa.repository.Query("select distinct b.clientUserId from Booking b where b.salonId = :salonId "
            + "and b.clientUserId is not null and b.status = com.vela.catalog.Booking.Status.CONFIRMED and b.bookingDate >= :from")
    List<Long> clientsWithUpcoming(@org.springframework.data.repository.query.Param("salonId") Long salonId,
                                   @org.springframework.data.repository.query.Param("from") LocalDate from);

    /** Clients who had this service completed on or after the date. */
    @org.springframework.data.jpa.repository.Query("select distinct b.clientUserId from Booking b where b.salonId = :salonId "
            + "and b.serviceId = :serviceId and b.clientUserId is not null "
            + "and b.status = com.vela.catalog.Booking.Status.COMPLETED and b.bookingDate >= :from")
    List<Long> clientsWithService(@org.springframework.data.repository.query.Param("salonId") Long salonId,
                                  @org.springframework.data.repository.query.Param("serviceId") Long serviceId,
                                  @org.springframework.data.repository.query.Param("from") LocalDate from);

    @org.springframework.data.jpa.repository.Query("select distinct b.salonId from Booking b where b.clientUserId = :userId")
    List<Long> salonIdsOfClient(@org.springframework.data.repository.query.Param("userId") Long userId);
}
