package com.vela.catalog;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Service menu, bookings and reviews. Rules live in {@link CatalogService}. */
@RestController
@RequestMapping("/api/v1/catalog")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class CatalogController {

    private final CatalogService catalog;

    // ---- categories

    public record CategoryRequest(String name, String description, String iconName, Boolean active) {}

    @GetMapping("/categories")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> categories() {
        return ResponseEntity.ok(ApiResponse.ok(catalog.listCategories(), "Categories"));
    }

    @PostMapping("/categories")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createCategory(@RequestBody CategoryRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(
                catalog.saveCategory(null, r.name(), r.description(), r.iconName(), r.active()), "Category created"));
    }

    @PutMapping("/categories/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateCategory(@PathVariable("id") Long id, @RequestBody CategoryRequest r) {
        return ResponseEntity.ok(ApiResponse.ok(
                catalog.saveCategory(id, r.name(), r.description(), r.iconName(), r.active()), "Category updated"));
    }

    @DeleteMapping("/categories/{id}")
    public ResponseEntity<ApiResponse<String>> deleteCategory(@PathVariable("id") Long id) {
        catalog.deleteCategory(id);
        return ResponseEntity.ok(ApiResponse.ok("deleted", "Category deleted"));
    }

    // ---- services

    @GetMapping("/services")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> services(
            @RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.listServices(salonId), "Services"));
    }

    @PostMapping("/services")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createService(@RequestBody CatalogService.ServiceInput in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(catalog.saveService(null, in), "Service created"));
    }

    @PutMapping("/services/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateService(@PathVariable("id") Long id,
                                                                          @RequestBody CatalogService.ServiceInput in) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.saveService(id, in), "Service updated"));
    }

    @DeleteMapping("/services/{id}")
    public ResponseEntity<ApiResponse<String>> deleteService(@PathVariable("id") Long id) {
        catalog.deleteService(id);
        return ResponseEntity.ok(ApiResponse.ok("deleted", "Service deleted"));
    }

    /** Active salons, nearest first when lat/lng are given. */
    @GetMapping("/salons")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> salons(
            @RequestParam(name = "lat", required = false) Double lat,
            @RequestParam(name = "lng", required = false) Double lng) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.salons(lat, lng), "Salons"));
    }

    @GetMapping("/salons/{id}/schedule")
    public ResponseEntity<ApiResponse<Map<String, Object>>> schedule(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.schedule(id), "Salon schedule"));
    }

    @PutMapping("/salons/{id}/schedule")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveSchedule(@PathVariable("id") Long id,
                                                                         @RequestBody CatalogService.ScheduleInput in) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.saveSchedule(id, in), "Salon hours saved"));
    }

    @GetMapping("/stylists")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> stylists(
            @RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.stylists(salonId), "Stylists"));
    }

    @GetMapping("/services/{id}/availability")
    public ResponseEntity<ApiResponse<Map<String, Object>>> availability(
            @PathVariable("id") Long id,
            @RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(name = "stylistId", required = false) Long stylistId,
            @RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.availability(id, date, stylistId, salonId), "Available times"));
    }

    @GetMapping("/packages/{id}/availability")
    public ResponseEntity<ApiResponse<Map<String, Object>>> packageAvailability(
            @PathVariable("id") Long id,
            @RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(name = "stylistId", required = false) Long stylistId,
            @RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.packageAvailability(id, date, stylistId, salonId), "Available times"));
    }

    @GetMapping("/services/{id}/reviews")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> reviews(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.reviewsFor(id), "Reviews"));
    }

    // ---- bookings

    /** reschedule: the client is moving this visit to a new time (not counted as a late cancellation). */
    public record StatusRequest(Booking.Status status, Boolean reschedule) {}

    public record NoShowRequest(Boolean noShow) {}

    public record ReviewRequest(Integer rating, String text) {}

    @PostMapping("/bookings")
    public ResponseEntity<ApiResponse<Map<String, Object>>> book(@RequestBody CatalogService.BookingInput in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(catalog.book(in), "Booked"));
    }

    @GetMapping("/bookings/mine")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> mine() {
        return ResponseEntity.ok(ApiResponse.ok(catalog.myBookings(), "My bookings"));
    }

    @GetMapping("/bookings")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> salonBookings(
            @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(name = "salonId", required = false) Long salonId,
            @RequestParam(name = "mine", defaultValue = "false") boolean mine) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.salonBookings(from, to, salonId, mine), "Salon bookings"));
    }

    public record CashRequest(Double amount) {
    }

    /** Staff record that the client paid cash at the studio. */
    @PostMapping("/bookings/{id}/cash")
    public ResponseEntity<ApiResponse<Map<String, Object>>> cash(@PathVariable("id") String id, @RequestBody CashRequest r) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.markPaidCash(id, r.amount()), "Cash payment recorded"));
    }

    @PostMapping("/bookings/{id}/status")
    public ResponseEntity<ApiResponse<Map<String, Object>>> status(@PathVariable("id") String id, @RequestBody StatusRequest r) {
        if (r.status() == null) throw new IllegalArgumentException("Status is required");
        return ResponseEntity.ok(ApiResponse.ok(catalog.setStatus(id, r.status(), Boolean.TRUE.equals(r.reschedule())),
                "Booking updated"));
    }

    @PostMapping("/bookings/{id}/no-show")
    public ResponseEntity<ApiResponse<Map<String, Object>>> noShow(@PathVariable("id") String id, @RequestBody NoShowRequest r) {
        boolean on = r == null || r.noShow() == null || r.noShow();
        return ResponseEntity.ok(ApiResponse.ok(catalog.markNoShow(id, on), on ? "Marked as no-show" : "No-show undone"));
    }

    // ---- waitlist

    @PostMapping("/waitlist")
    public ResponseEntity<ApiResponse<Map<String, Object>>> joinWaitlist(@RequestBody CatalogService.WaitlistInput in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(catalog.joinWaitlist(in), "You're on the waitlist"));
    }

    @GetMapping("/waitlist/mine")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> myWaitlist() {
        return ResponseEntity.ok(ApiResponse.ok(catalog.myWaitlist(), "My waitlist"));
    }

    @PostMapping("/waitlist/{id}/leave")
    public ResponseEntity<ApiResponse<Map<String, Object>>> leaveWaitlist(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.leaveWaitlist(id), "Left the waitlist"));
    }

    @GetMapping("/waitlist")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> salonWaitlist(
            @RequestParam(name = "date", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.salonWaitlist(date, salonId), "Waitlist"));
    }

    @PostMapping("/bookings/{id}/review")
    public ResponseEntity<ApiResponse<Map<String, Object>>> review(@PathVariable("id") String id, @RequestBody ReviewRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(catalog.addReview(id, r.rating(), r.text()), "Thanks for your review"));
    }

    @PostMapping("/reviews/{id}/helpful")
    public ResponseEntity<ApiResponse<Map<String, Object>>> helpful(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(catalog.markHelpful(id), "Thanks"));
    }
}
