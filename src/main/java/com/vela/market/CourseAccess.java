package com.vela.market;

import com.vela.billing.BillingService;
import com.vela.entity.Role;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * Who may open a marketplace course and its media. Used by the marketplace and by the Academy's video player
 * (course videos and files are their own media kinds, so a lesson rule never opens them).
 */
@Component
@RequiredArgsConstructor
public class CourseAccess {

    /** Plan feature code: the plan includes marketplace courses marked "Included in a plan". */
    public static final String FEATURE = "MARKETPLACE";

    private final CourseRepository courses;
    private final CourseStepRepository steps;
    private final CoursePurchaseRepository purchases;
    private final CourseEnrolmentRepository enrolments;
    private final EducatorRepository educators;

    @Autowired
    @Lazy
    private BillingService billing;

    public Educator educatorOf(Long userId) {
        return userId == null ? null : educators.findByUserId(userId).orElse(null);
    }

    /** The Admin, or an approved educator. */
    public boolean isPublisher(UserPrincipal p) {
        if (AccessRules.isAdmin(p)) return true;
        Educator e = educatorOf(p.getUserId());
        return e != null && e.getStatus() == Educator.Status.APPROVED;
    }

    /** The Admin, whoever made the course, or the educator it belongs to. */
    public boolean owns(UserPrincipal p, Course c) {
        if (AccessRules.isAdmin(p) || Objects.equals(c.getCreatedByUserId(), p.getUserId())) return true;
        if (c.getEducatorId() == null) return false;
        Educator e = educatorOf(p.getUserId());
        return e != null && Objects.equals(e.getId(), c.getEducatorId());
    }

    /** A live plan (personal or the school's) that includes marketplace courses. Not waived when plans aren't required. */
    public boolean planIncludes(UserPrincipal p) {
        if (AccessRules.isAdmin(p)) return true;
        BillingService.Access a = billing.accessFor(p);
        return a.active() && a.features().contains(FEATURE);
    }

    /** Bought (or given) for this person, or for their school or salon. */
    public boolean bought(UserPrincipal p, Long courseId) {
        return purchases.findByCourseIdOrderByIdDesc(courseId).stream()
                .filter(x -> x.getStatus() == CoursePurchase.Status.PAID || x.getStatus() == CoursePurchase.Status.GIVEN)
                .anyMatch(x -> x.getSalonId() == null
                        ? Objects.equals(x.getBuyerUserId(), p.getUserId())
                        : Objects.equals(x.getSalonId(), p.getSalonId()));
    }

    public boolean boughtForSalon(Long salonId, Long courseId) {
        return salonId != null && purchases.findByCourseIdOrderByIdDesc(courseId).stream()
                .anyMatch(x -> Objects.equals(x.getSalonId(), salonId)
                        && (x.getStatus() == CoursePurchase.Status.PAID || x.getStatus() == CoursePurchase.Status.GIVEN));
    }

    /** Their school gave them the course (the school had access when it did). */
    public boolean assigned(UserPrincipal p, Long courseId) {
        return enrolments.findByCourseIdAndUserId(courseId, p.getUserId())
                .map(e -> e.getSource() == CourseEnrolment.Source.ASSIGNED).orElse(false);
    }

    /** Why this person can open the course: OWNER, FREE, ASSIGNED, PLAN, BOUGHT, or null when they can't. */
    @Transactional(readOnly = true)
    public String accessReason(UserPrincipal p, Course c) {
        if (owns(p, c)) return "OWNER";
        boolean published = c.getStatus() == Course.Status.PUBLISHED;
        boolean archived = c.getStatus() == Course.Status.ARCHIVED;
        if (!published && !archived) return null;
        if (assigned(p, c.getId())) return "ASSIGNED";
        if (bought(p, c.getId())) return "BOUGHT";
        if (archived) {
            // Retired courses stay open to people already taking them.
            return enrolments.findByCourseIdAndUserId(c.getId(), p.getUserId()).isPresent() ? "ENROLLED" : null;
        }
        if (c.getAccess() == Course.Access.FREE) return "FREE";
        if (c.getAccess() == Course.Access.PLAN && planIncludes(p)) return "PLAN";
        return null;
    }

    public boolean canOpen(UserPrincipal p, Course c) {
        return accessReason(p, c) != null;
    }

    public boolean canOpenStep(UserPrincipal p, Course c, CourseStep s) {
        return canOpen(p, c) || (c.getStatus() == Course.Status.PUBLISHED && Boolean.TRUE.equals(s.getPreview()));
    }

    /** A course video, file or cover picture: open when its step (or course, for a cover) is open to this person. */
    @Transactional(readOnly = true)
    public boolean canOpenMedia(UserPrincipal p, String mediaId) {
        for (Course c : courses.findByCoverId(mediaId)) {
            if (c.getStatus() == Course.Status.PUBLISHED || owns(p, c)) return true;
        }
        List<CourseStep> found = new java.util.ArrayList<>(steps.findByVideoId(mediaId));
        steps.findByFileIdsContaining(mediaId).stream().filter(s -> s.fileIdList().contains(mediaId)).forEach(found::add);
        for (CourseStep s : found) {
            Course c = courses.findById(s.getCourseId()).orElse(null);
            if (c != null && canOpenStep(p, c, s)) return true;
        }
        return false;
    }

    /** Plain clients see the marketplace only if they are educators. */
    public boolean mayBrowse(UserPrincipal p) {
        if (p.getActiveRole() != Role.ROLE_CLIENT) return true;
        return educatorOf(p.getUserId()) != null;
    }
}
