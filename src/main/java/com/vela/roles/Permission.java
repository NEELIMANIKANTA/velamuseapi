package com.vela.roles;

import com.vela.entity.Role;

import java.util.Set;

/**
 * What a role may do. Every permission here is checked by the server.
 * <p>
 * A person with no custom role gets the defaults of their built-in role, which is exactly how the
 * app worked before custom roles. A custom role replaces those defaults with its own list, limited to
 * the permissions its base role may hold.
 */
public enum Permission {

    LEAVE_VIEW("Leave", "See who is on leave", "See the salon's leave calendar.",
            Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST), Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST)),
    LEAVE_APPROVE_STAFF("Leave", "Approve stylists' leave", "Approve or reject leave asked for by stylists.",
            Set.of(Role.ROLE_MANAGER), Set.of(Role.ROLE_MANAGER)),
    LEAVE_APPROVE_STUDENTS("Leave", "Approve any student's leave", "Approve or reject leave for every student in the salon.",
            Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST), Set.of(Role.ROLE_MANAGER)),
    LEAVE_APPROVE_MENTEES("Leave", "Approve their own students' leave", "Approve or reject leave for the students assigned to them.",
            Set.of(Role.ROLE_STYLIST), Set.of(Role.ROLE_STYLIST)),

    STUDENTS_MANAGE("Students", "Add and remove students",
            "Add students one by one, from a file or with the registration link, approve sign-ups, and put students on hold, finish, withdraw or restore them.",
            Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST), Set.of(Role.ROLE_MANAGER)),
    MENTORS_ASSIGN("Students", "Assign mentors to students", "Choose each student's mentor or instructor.",
            Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST), Set.of(Role.ROLE_MANAGER)),
    CONSULT_APPROVE("Students", "Approve student consultations",
            "Review and approve consultations that students send for approval. Stylists also need a verified licence.",
            Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST), Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST)),
    LESSONS_MANAGE("Students", "Create and assign lessons", "Upload lesson videos, add lessons to the library and assign them to students.",
            Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST), Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST)),
    PRACTICE_GRADE("Students", "Grade practice work", "Grade students' practice work and give feedback. Stylists also need a verified licence.",
            Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST), Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST)),
    FLOOR_HELP("Students", "Answer help requests and run the floor",
            "Get help requests from students and stylists, open the floor dashboard and set timers for others.",
            Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST), Set.of(Role.ROLE_MANAGER)),
    ATTENDANCE_CONFIRM("Students", "Confirm attendance and hours",
            "Confirm students' clock-ins and missed days, add or correct hours, and move students along the roadmap.",
            Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST), Set.of(Role.ROLE_MANAGER)),
    PLACEMENTS_MANAGE("Students", "Place students at partner salons",
            "At a school: ask salons to be partners, place students there and end placements. At a salon: accept partner schools and placed students, choose each student's mentor and confirm their hours and services.",
            Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST), Set.of(Role.ROLE_MANAGER)),
    MESSAGES_SEND("Salon", "Send announcements and reminders",
            "Send announcements and scheduled reminders. Managers and directors can reach staff, students and clients; instructors reach students.",
            Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST), Set.of(Role.ROLE_MANAGER)),

    TEAM_MANAGE("Salon", "Manage the team", "Add, edit and deactivate team members, verify licences and change their roles.",
            Set.of(Role.ROLE_MANAGER), Set.of(Role.ROLE_MANAGER)),
    ROLES_MANAGE("Salon", "Manage roles", "Create roles like Instructor, choose what they can do and give them to people.",
            Set.of(Role.ROLE_MANAGER), Set.of(Role.ROLE_MANAGER)),
    ANALYTICS_VIEW("Salon", "See analytics", "See the salon's analytics and AI usage.",
            Set.of(Role.ROLE_MANAGER), Set.of(Role.ROLE_MANAGER)),
    SALON_SETTINGS("Salon", "Change hours and chairs", "Edit the salon's details, opening hours and chairs.",
            Set.of(Role.ROLE_MANAGER), Set.of(Role.ROLE_MANAGER)),
    CONTENT_MANAGE("Salon", "Edit home page and packages", "Edit the banners, packages and styles that clients see.",
            Set.of(Role.ROLE_MANAGER), Set.of(Role.ROLE_MANAGER)),
    MEMBERSHIPS_MANAGE("Salon", "Edit memberships", "Create and change the salon's client memberships.",
            Set.of(Role.ROLE_MANAGER), Set.of(Role.ROLE_MANAGER)),
    MARKETING_MANAGE("Salon", "Run marketing", "Send offers and news to clients by app, email, text or WhatsApp, set up automatic messages and the business's own sending keys.",
            Set.of(Role.ROLE_MANAGER), Set.of(Role.ROLE_MANAGER));

    /** Spring authority given to people who hold the permission, for @PreAuthorize. */
    public static final String PREFIX = "PERM_";

    /** Built-in roles that can have custom roles. Clients and admins can't. */
    public static final Set<Role> CUSTOMISABLE = Set.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST, Role.ROLE_STUDENT);

    private final String group;
    private final String label;
    private final String description;
    private final Set<Role> allowedFor;
    private final Set<Role> defaultFor;

    Permission(String group, String label, String description, Set<Role> allowedFor, Set<Role> defaultFor) {
        this.group = group;
        this.label = label;
        this.description = description;
        this.allowedFor = allowedFor;
        this.defaultFor = defaultFor;
    }

    public String group() { return group; }

    public String label() { return label; }

    public String description() { return description; }

    public Set<Role> allowedFor() { return allowedFor; }

    public Set<Role> defaultFor() { return defaultFor; }

    public String authority() { return PREFIX + name(); }
}
