package com.vela.market;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** The Vela Muse marketplace: courses, educators and their services, schools' courses, the Admin's review and sales. */
@RestController
@RequestMapping("/api/v1/market")
@RequiredArgsConstructor
public class MarketController {

    private final MarketService market;
    private final MarketPayments pay;

    static <T> ResponseEntity<ApiResponse<T>> ok(T body, String message) {
        return ResponseEntity.ok(ApiResponse.ok(body, message));
    }

    static ResponseEntity<ApiResponse<Map<String, Object>>> said(Map<String, Object> body, String fallback) {
        return ResponseEntity.ok(ApiResponse.ok(body, String.valueOf(body.getOrDefault("message", fallback))));
    }

    public record DoneInput(Boolean done) {}

    // ---------------------------------------------------------------- browsing and learning

    @GetMapping("/home")
    public ResponseEntity<ApiResponse<Map<String, Object>>> home() {
        return ok(market.home(), "Marketplace");
    }

    @GetMapping("/categories")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> categories() {
        market.viewer();
        return ok(market.categoryTree(false), "Categories");
    }

    @GetMapping("/courses")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> courses(
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "categoryId", required = false) Long categoryId,
            @RequestParam(name = "subCategoryId", required = false) Long subCategoryId,
            @RequestParam(name = "level", required = false) Course.Level level,
            @RequestParam(name = "access", required = false) Course.Access accessType,
            @RequestParam(name = "educatorId", required = false) Long educatorId) {
        return ok(market.browse(new MarketService.Filter(q, categoryId, subCategoryId, level, accessType, educatorId)), "Courses");
    }

    @GetMapping("/courses/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> course(@PathVariable("id") Long id) {
        return ok(market.detail(id), "Course");
    }

    @GetMapping("/courses/{id}/steps/{stepId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> step(@PathVariable("id") Long id, @PathVariable("stepId") Long stepId) {
        return ok(market.step(id, stepId), "Step");
    }

    @PostMapping("/courses/{id}/start")
    public ResponseEntity<ApiResponse<Map<String, Object>>> start(@PathVariable("id") Long id) {
        return ok(market.start(id), "Course started");
    }

    @PostMapping("/courses/{id}/steps/{stepId}/done")
    public ResponseEntity<ApiResponse<Map<String, Object>>> done(@PathVariable("id") Long id, @PathVariable("stepId") Long stepId,
                                                                 @RequestBody(required = false) DoneInput in) {
        return said(market.markStep(id, stepId, in == null || in.done() == null || in.done()), "Saved");
    }

    @GetMapping("/mine")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> mine() {
        return ok(market.mine(), "My courses");
    }

    @PostMapping("/courses/{id}/buy")
    public ResponseEntity<ApiResponse<Map<String, Object>>> buy(@PathVariable("id") Long id, @RequestBody(required = false) MarketPayments.BuyInput in) {
        return ok(pay.buy(id, in), "Checkout");
    }

    @GetMapping("/purchases")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> purchases() {
        return ok(pay.myPurchases(), "Purchases");
    }

    // ---------------------------------------------------------------- a school's Academy

    @GetMapping("/school")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> school() {
        return ok(market.schoolCourses(), "School courses");
    }

    @PostMapping("/courses/{id}/school")
    public ResponseEntity<ApiResponse<Map<String, Object>>> addToSchool(@PathVariable("id") Long id) {
        return said(market.addToSchool(id), "Added");
    }

    @DeleteMapping("/courses/{id}/school")
    public ResponseEntity<ApiResponse<Map<String, Object>>> removeFromSchool(@PathVariable("id") Long id) {
        return said(market.removeFromSchool(id), "Removed");
    }

    @PostMapping("/courses/{id}/assign")
    public ResponseEntity<ApiResponse<Map<String, Object>>> assign(@PathVariable("id") Long id, @RequestBody MarketService.AssignInput in) {
        return said(market.assign(id, in), "Assigned");
    }

    @GetMapping("/courses/{id}/progress")
    public ResponseEntity<ApiResponse<Map<String, Object>>> progress(@PathVariable("id") Long id) {
        return ok(market.progress(id), "Progress");
    }

    // ---------------------------------------------------------------- educators and services

    @GetMapping("/educators")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> educators() {
        return ok(market.approvedEducators(), "Educators");
    }

    @GetMapping("/educators/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> educator(@PathVariable("id") Long id) {
        return ok(market.educatorProfile(id), "Educator");
    }

    @GetMapping("/services")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> services(@RequestParam(name = "q", required = false) String q,
                                                                           @RequestParam(name = "kind", required = false) EducatorOffer.Kind kind) {
        return ok(market.browseOffers(q, kind), "Services");
    }

    @PostMapping("/services/{id}/ask")
    public ResponseEntity<ApiResponse<Map<String, Object>>> ask(@PathVariable("id") Long id, @RequestBody MarketService.AskInput in) {
        return said(market.ask(id, in), "Sent");
    }

    @GetMapping("/requests/mine")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> myRequests() {
        return ok(market.myRequests(), "My requests");
    }

    // ---------------------------------------------------------------- teaching (educators and the Admin)

    @GetMapping("/educator/me")
    public ResponseEntity<ApiResponse<Map<String, Object>>> educatorMe() {
        return ok(market.educatorMe(), "Educator");
    }

    @PostMapping("/educator/apply")
    public ResponseEntity<ApiResponse<Map<String, Object>>> apply(@RequestBody MarketService.ApplyInput in) {
        return said(market.apply(in), "Saved");
    }

    @GetMapping("/teach/courses")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> teachCourses() {
        return ok(market.teachCourses(), "Your courses");
    }

    @PostMapping("/teach/courses")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createCourse(@RequestBody MarketService.CourseInput in) {
        return ok(market.createCourse(in), "Course created");
    }

    @GetMapping("/teach/courses/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> teachCourse(@PathVariable("id") Long id) {
        return ok(market.teachDetail(id), "Course");
    }

    @PutMapping("/teach/courses/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateCourse(@PathVariable("id") Long id, @RequestBody MarketService.CourseInput in) {
        return ok(market.updateCourse(id, in), "Saved");
    }

    @PostMapping("/teach/courses/{id}/steps")
    public ResponseEntity<ApiResponse<Map<String, Object>>> addStep(@PathVariable("id") Long id, @RequestBody MarketService.StepInput in) {
        return ok(market.addStep(id, in), "Step added");
    }

    @PutMapping("/teach/courses/{id}/steps/{stepId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateStep(@PathVariable("id") Long id, @PathVariable("stepId") Long stepId,
                                                                       @RequestBody MarketService.StepInput in) {
        return ok(market.updateStep(id, stepId, in), "Step saved");
    }

    @DeleteMapping("/teach/courses/{id}/steps/{stepId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> deleteStep(@PathVariable("id") Long id, @PathVariable("stepId") Long stepId) {
        return ok(market.deleteStep(id, stepId), "Step removed");
    }

    @PostMapping("/teach/courses/{id}/steps/order")
    public ResponseEntity<ApiResponse<Map<String, Object>>> reorder(@PathVariable("id") Long id, @RequestBody MarketService.OrderInput in) {
        return ok(market.reorder(id, in.stepIds()), "Order saved");
    }

    @PostMapping("/teach/courses/{id}/submit")
    public ResponseEntity<ApiResponse<Map<String, Object>>> submit(@PathVariable("id") Long id) {
        return said(market.submit(id), "Sent");
    }

    @PostMapping("/teach/courses/{id}/archive")
    public ResponseEntity<ApiResponse<Map<String, Object>>> archive(@PathVariable("id") Long id) {
        return said(market.archive(id), "Retired");
    }

    @GetMapping("/teach/services")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> myServices() {
        return ok(market.myOffers(), "Your services");
    }

    @PostMapping("/teach/services")
    public ResponseEntity<ApiResponse<Map<String, Object>>> addService(@RequestBody MarketService.OfferInput in) {
        return ok(market.saveOffer(null, in), "Service added");
    }

    @PutMapping("/teach/services/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveService(@PathVariable("id") Long id, @RequestBody MarketService.OfferInput in) {
        return ok(market.saveOffer(id, in), "Service saved");
    }

    @GetMapping("/teach/requests")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> requests() {
        return ok(market.incomingRequests(), "Requests");
    }

    @PostMapping("/teach/requests/{id}/reply")
    public ResponseEntity<ApiResponse<Map<String, Object>>> reply(@PathVariable("id") Long id, @RequestBody MarketService.ReplyInput in) {
        return said(market.reply(id, in), "Saved");
    }

    @GetMapping("/teach/payouts")
    public ResponseEntity<ApiResponse<Map<String, Object>>> payouts() {
        return ok(pay.payouts(), "Payouts");
    }

    @PostMapping("/teach/payouts/start")
    public ResponseEntity<ApiResponse<Map<String, Object>>> startPayouts() {
        return ok(pay.startPayouts(), "Stripe sign-up");
    }

    @PostMapping("/teach/payouts/dashboard")
    public ResponseEntity<ApiResponse<Map<String, Object>>> payoutsDashboard() {
        return ok(pay.payoutsDashboard(), "Stripe dashboard");
    }

    @GetMapping("/teach/earnings")
    public ResponseEntity<ApiResponse<Map<String, Object>>> earnings() {
        return ok(pay.earnings(), "Earnings");
    }

    // ---------------------------------------------------------------- Admin

    @GetMapping("/admin/courses")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> adminCourses(@RequestParam(name = "status", required = false) String status) {
        return ok(market.adminCourses(status), "Courses");
    }

    @PostMapping("/admin/courses/{id}/publish")
    public ResponseEntity<ApiResponse<Map<String, Object>>> publish(@PathVariable("id") Long id) {
        return said(market.review(id, true, null), "Published");
    }

    @PostMapping("/admin/courses/{id}/send-back")
    public ResponseEntity<ApiResponse<Map<String, Object>>> sendBack(@PathVariable("id") Long id, @RequestBody MarketService.NoteInput in) {
        return said(market.review(id, false, in.note()), "Sent back");
    }

    @GetMapping("/admin/educators")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> adminEducators() {
        return ok(market.allEducators(), "Educators");
    }

    @PostMapping("/admin/educators/{id}/{action}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> answerEducator(@PathVariable("id") Long id, @PathVariable("action") String action,
                                                                           @RequestBody(required = false) MarketService.NoteInput in) {
        return said(market.answerEducator(id, action, in == null ? null : in.note()), "Saved");
    }

    @PutMapping("/admin/educators/{id}/fee")
    public ResponseEntity<ApiResponse<Map<String, Object>>> fee(@PathVariable("id") Long id, @RequestBody MarketService.FeeInput in) {
        return ok(market.setEducatorFee(id, in.feePercent()), "Fee saved");
    }

    @GetMapping("/admin/settings")
    public ResponseEntity<ApiResponse<Map<String, Object>>> settings() {
        return ok(market.adminSettings(), "Marketplace settings");
    }

    @PutMapping("/admin/settings")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveSettings(@RequestBody MarketService.SettingsInput in) {
        return ok(market.saveSettings(in), "Saved");
    }

    @PostMapping("/admin/categories")
    public ResponseEntity<ApiResponse<Map<String, Object>>> addCategory(@RequestBody MarketService.CategoryInput in) {
        return ok(market.saveCategory(null, in), "Category added");
    }

    @PutMapping("/admin/categories/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveCategory(@PathVariable("id") Long id, @RequestBody MarketService.CategoryInput in) {
        return ok(market.saveCategory(id, in), "Category saved");
    }

    @GetMapping("/admin/sales")
    public ResponseEntity<ApiResponse<Map<String, Object>>> sales() {
        return ok(pay.sales(), "Sales");
    }

    @PostMapping("/admin/sales/{id}/refund")
    public ResponseEntity<ApiResponse<Map<String, Object>>> refund(@PathVariable("id") Long id) {
        return said(pay.refund(id), "Refunded");
    }

    @PostMapping("/admin/give")
    public ResponseEntity<ApiResponse<Map<String, Object>>> give(@RequestBody MarketService.GiveInput in) {
        return said(pay.give(in), "Given");
    }
}
