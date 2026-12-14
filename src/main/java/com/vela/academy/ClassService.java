package com.vela.academy;

import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Classes: groups of students in one school. Anyone who can create and assign lessons manages them;
 * all educators can see them (to filter students and assign a lesson to a whole class).
 */
@Service
@RequiredArgsConstructor
public class ClassService {

    static final int MAX_CLASSES = 100;
    static final int MAX_NAME = 80;

    private final StudentClassRepository classes;
    private final StudentClassMemberRepository members;
    private final UserRepository users;
    private final AccessRules access;

    private UserPrincipal viewer() {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p) || AccessRules.has(p, Role.ROLE_MANAGER) || AccessRules.has(p, Role.ROLE_STYLIST)) return p;
        throw new AccessDeniedException("Only staff can see classes");
    }

    private UserPrincipal manager() {
        UserPrincipal p = access.current();
        if (!AccessRules.can(p, Permission.LESSONS_MANAGE)) throw new AccessDeniedException("Your role doesn't allow managing classes");
        return p;
    }

    /** Classes of the caller's salon (admins: the given salon, or all). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long salonId) {
        UserPrincipal p = viewer();
        Long salon = AccessRules.isAdmin(p) ? salonId : p.getSalonId();
        List<StudentClass> list = salon != null ? classes.findBySalonIdOrderByNameAsc(salon)
                : AccessRules.isAdmin(p) ? classes.findAllByOrderBySalonIdAscNameAsc() : List.of();
        Map<Long, List<Long>> byClass = new HashMap<>();
        if (!list.isEmpty()) {
            for (StudentClassMember m : members.findByClassIdIn(list.stream().map(StudentClass::getId).toList())) {
                byClass.computeIfAbsent(m.getClassId(), k -> new ArrayList<>()).add(m.getStudentUserId());
            }
        }
        Map<Long, String> names = new HashMap<>();
        byClass.values().stream().flatMap(List::stream).distinct()
                .forEach(id -> users.findById(id).ifPresent(u -> names.put(id, u.getFullName())));
        return list.stream().map(c -> json(c, byClass.getOrDefault(c.getId(), List.of()), names)).toList();
    }

    public record ClassInput(String name, String description, List<Long> studentIds) {}

    @Transactional
    public Map<String, Object> create(ClassInput in) {
        UserPrincipal p = manager();
        Long salon = p.getSalonId();
        if (salon == null) throw new IllegalArgumentException("Classes belong to a salon. Sign in with a salon account.");
        if (classes.countBySalonId(salon) >= MAX_CLASSES) throw new IllegalArgumentException("A salon can have at most " + MAX_CLASSES + " classes");
        StudentClass c = StudentClass.builder().salonId(salon).createdByName(p.getFullName()).build();
        apply(c, in, true);
        c = classes.save(c);
        setMembers(c, in.studentIds() == null ? List.of() : in.studentIds());
        return one(c);
    }

    @Transactional
    public Map<String, Object> update(Long id, ClassInput in) {
        UserPrincipal p = manager();
        StudentClass c = mine(p, id);
        apply(c, in, false);
        c = classes.save(c);
        if (in.studentIds() != null) setMembers(c, in.studentIds());
        return one(c);
    }

    @Transactional
    public void delete(Long id) {
        UserPrincipal p = manager();
        StudentClass c = mine(p, id);
        members.deleteByClassId(c.getId());
        classes.delete(c);
    }

    /** Students of the given classes (for assigning a lesson to a whole class). Same-salon only. */
    @Transactional(readOnly = true)
    public Set<Long> studentsOf(Collection<Long> classIds, UserPrincipal p) {
        Set<Long> out = new LinkedHashSet<>();
        if (classIds == null || classIds.isEmpty()) return out;
        for (Long id : classIds) {
            StudentClass c = classes.findById(id).orElseThrow(() -> new IllegalArgumentException("Class not found"));
            if (!AccessRules.isAdmin(p) && !Objects.equals(c.getSalonId(), p.getSalonId())) {
                throw new AccessDeniedException("This class belongs to another salon");
            }
        }
        members.findByClassIdIn(classIds).forEach(m -> out.add(m.getStudentUserId()));
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private StudentClass mine(UserPrincipal p, Long id) {
        StudentClass c = classes.findById(id).orElseThrow(() -> new IllegalArgumentException("Class not found"));
        if (!AccessRules.isAdmin(p) && !Objects.equals(c.getSalonId(), p.getSalonId())) {
            throw new AccessDeniedException("This class belongs to another salon");
        }
        return c;
    }

    private void apply(StudentClass c, ClassInput in, boolean isNew) {
        if (isNew || in.name() != null) {
            String name = in.name() == null ? "" : in.name().trim().replaceAll("\\s+", " ");
            if (name.isEmpty()) throw new IllegalArgumentException("Give the class a name, for example Juniors");
            if (name.length() > MAX_NAME) throw new IllegalArgumentException("Keep the name under " + MAX_NAME + " characters");
            if (!name.equalsIgnoreCase(c.getName()) && classes.existsBySalonIdAndNameIgnoreCase(c.getSalonId(), name)) {
                throw new IllegalArgumentException("There is already a class called " + name);
            }
            c.setName(name);
        }
        if (in.description() != null) {
            String d = in.description().trim();
            c.setDescription(d.isEmpty() ? null : d.length() > 300 ? d.substring(0, 300) : d);
        }
    }

    private void setMembers(StudentClass c, List<Long> studentIds) {
        members.deleteByClassId(c.getId());
        for (Long sid : new LinkedHashSet<>(studentIds)) {
            User s = users.findById(sid).orElseThrow(() -> new IllegalArgumentException("Student not found: " + sid));
            if (!s.hasRole(Role.ROLE_STUDENT)) throw new IllegalArgumentException(s.getFullName() + " is not a student");
            Long salon = s.getSalon() != null ? s.getSalon().getSalonId() : null;
            if (!Objects.equals(salon, c.getSalonId())) throw new IllegalArgumentException(s.getFullName() + " is in another salon");
            members.save(StudentClassMember.builder().classId(c.getId()).studentUserId(sid).build());
        }
    }

    private Map<String, Object> one(StudentClass c) {
        List<Long> ids = members.findByClassId(c.getId()).stream().map(StudentClassMember::getStudentUserId).toList();
        Map<Long, String> names = new HashMap<>();
        ids.forEach(id -> users.findById(id).ifPresent(u -> names.put(id, u.getFullName())));
        return json(c, ids, names);
    }

    private static Map<String, Object> json(StudentClass c, List<Long> ids, Map<Long, String> names) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("salonId", c.getSalonId());
        m.put("name", c.getName());
        m.put("description", c.getDescription());
        m.put("studentIds", ids);
        m.put("students", ids.stream().map(id -> Map.of("userId", id, "fullName", names.getOrDefault(id, "Student"))).toList());
        m.put("createdByName", c.getCreatedByName());
        return m;
    }
}
