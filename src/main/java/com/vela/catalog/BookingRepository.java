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
}
