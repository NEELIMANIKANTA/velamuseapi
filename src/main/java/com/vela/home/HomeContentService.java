package com.vela.home;

import com.vela.billing.BillingService;
import com.vela.catalog.ServiceOffering;
import com.vela.catalog.ServiceOfferingRepository;
import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.repository.SalonRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

/**
 * What clients see on Home besides the service menu: carousel slides and packages. Admins manage everything
 * (and the "every studio" items); a salon manager manages their own studio's.
 */
@Service
@RequiredArgsConstructor
public class HomeContentService {

    static final int MAX_BUNDLE_SERVICES = 6;
    static final int MAX_BUNDLE_MINUTES = 12 * 60;

    private final HomeBannerRepository banners;
    private final ServicePackageRepository packages;
    private final PackagePurchaseRepository purchases;
    private final ServiceOfferingRepository services;
    private final SalonRepository salons;
    private final BillingService billing;
    private final AccessRules access;

    // ------------------------------------------------------------------ who may change what

    /** Admins: anything. A salon manager: only their own studio's (never the "every studio" ones). */
    void requireCanManage(Long salonId) {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p)) return;
        boolean manager = p.getActiveRole() == Role.ROLE_MANAGER || AccessRules.has(p, Role.ROLE_MANAGER);
        if (!manager || salonId == null || !salonId.equals(p.getSalonId())) {
            throw new AccessDeniedException(salonId == null
                    ? "Only an admin can add items shown at every studio."
                    : "You can only change your own studio's Home.");
        }
    }

    /** The studio a manager works with (admins may pass any, or none for "every studio"). */
    Long scopeFor(Long requested) {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p)) return requested;
        return p.getSalonId();
    }

    // ------------------------------------------------------------------ public Home

    /**
     * Sample Home carousel slides for test and demo menus, shown at every studio. Only when there are no slides at all,
     * so slides a studio made are never touched. [serviceIds]: service name to id, for slides that open a service.
     */
    @Transactional
    public void seedSampleBanners(Map<String, Long> serviceIds) {
        if (banners.count() > 0) return;
        record Slide(String title, String subtitle, long photo, String button, HomeBanner.LinkType type, String service) {}
        List<Slide> slides = List.of(
                new Slide("Your look, planned together", "A consultation with your stylist before every service.", 1654834,
                        "Book a visit", HomeBanner.LinkType.BOOK, null),
                new Slide("Color that cares", "Highlights and gloss with bond protection, matched to your hair.", 3993323,
                        "See highlights", HomeBanner.LinkType.SERVICE, "Full Highlights"),
                new Slide("Sharp cuts for men", "Classic cuts, beard line-ups and hot towel shaves.", 3998417,
                        "Book a cut", HomeBanner.LinkType.SERVICE, "Classic Men's Cut"),
                new Slide("Curls, loved", "Hydration and definition for curly and coily hair.", 1858175,
                        "See curl care", HomeBanner.LinkType.SERVICE, "Curl Hydration Treatment"));
        int order = 0;
        for (Slide s : slides) {
            Long service = s.service() == null ? null : serviceIds.get(s.service());
            boolean opensService = s.type() == HomeBanner.LinkType.SERVICE;
            if (opensService && service == null) continue;
            HomeBanner b = new HomeBanner();
            b.setSalonId(null);
            b.setTitle(s.title());
            b.setSubtitle(s.subtitle());
            b.setImageUrl("https://images.pexels.com/photos/" + s.photo() + "/pexels-photo-" + s.photo() + ".jpeg?auto=compress&cs=tinysrgb&w=1400");
            b.setButtonText(s.button());
            b.setLinkType(s.type());
            b.setLinkValue(opensService ? String.valueOf(service) : null);
            b.setActive(true);
            b.setSortOrder(order++);
            banners.save(b);
        }
        org.slf4j.LoggerFactory.getLogger(HomeContentService.class).info("Added {} sample Home slides", order);
    }

    /** Carousel slides and packages for a studio's Home (including the ones shown at every studio). */
    @Transactional(readOnly = true)
    public Map<String, Object> publicHome(Long salonId) {
        LocalDate today = LocalDate.now();
        Map<Long, String> names = salonNames();
        List<Map<String, Object>> slides = banners.findAllByOrderBySortOrderAscIdAsc().stream()
                .filter(b -> Boolean.TRUE.equals(b.getActive()))
                .filter(b -> b.getSalonId() == null || b.getSalonId().equals(salonId))
                .filter(b -> (b.getStartsOn() == null || !today.isBefore(b.getStartsOn())) && (b.getEndsOn() == null || !today.isAfter(b.getEndsOn())))
                .map(b -> bannerView(b, names)).toList();
        List<Map<String, Object>> pkgs = packages.findAllByOrderBySortOrderAscIdAsc().stream()
                .filter(x -> Boolean.TRUE.equals(x.getActive()))
                .filter(x -> x.getSalonId() == null || x.getSalonId().equals(salonId))
                .map(x -> packageView(x, names, false))
                .filter(v -> Boolean.TRUE.equals(v.get("available")))
                .toList();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("banners", slides);
        m.put("packages", pkgs);
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> publicPackage(Long id) {
        ServicePackage p = packages.findById(id).filter(x -> Boolean.TRUE.equals(x.getActive()))
                .orElseThrow(() -> new IllegalArgumentException("That package isn't available."));
        return packageView(p, salonNames(), false);
    }

    // ------------------------------------------------------------------ carousel slides

    public record BannerInput(Long salonId, String title, String subtitle, String imageUrl, String buttonText,
                              HomeBanner.LinkType linkType, String linkValue, LocalDate startsOn, LocalDate endsOn,
                              Boolean active, Integer sortOrder) {
    }

    /** All slides an admin (optionally one studio's) or a manager (their studio's) can manage. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> manageBanners(Long salonId) {
        Long scope = scopeFor(salonId);
        boolean admin = AccessRules.isAdmin(access.current());
        Map<Long, String> names = salonNames();
        return banners.findAllByOrderBySortOrderAscIdAsc().stream()
                .filter(b -> admin && scope == null || Objects.equals(b.getSalonId(), scope) || (!admin && b.getSalonId() == null))
                .map(b -> {
                    Map<String, Object> v = bannerView(b, names);
                    v.put("canEdit", admin || Objects.equals(b.getSalonId(), access.current().getSalonId()));
                    return v;
                }).toList();
    }

    @Transactional
    public Map<String, Object> saveBanner(Long id, BannerInput in) {
        HomeBanner b = id == null ? new HomeBanner() : banners.findById(id).orElseThrow(() -> new IllegalArgumentException("Slide not found"));
        if (id != null) requireCanManage(b.getSalonId());
        Long salonId = AccessRules.isAdmin(access.current()) ? in.salonId() : access.current().getSalonId();
        requireCanManage(salonId);
        if (salonId != null && salons.findById(salonId).isEmpty()) throw new IllegalArgumentException("Studio not found");
        String title = trim(in.title());
        if (title == null) throw new IllegalArgumentException("Give the slide a title.");
        if (title.length() > 80) throw new IllegalArgumentException("Keep the title under 80 characters.");
        String subtitle = trim(in.subtitle());
        if (subtitle != null && subtitle.length() > 200) throw new IllegalArgumentException("Keep the text under 200 characters.");
        String button = trim(in.buttonText());
        if (button != null && button.length() > 30) throw new IllegalArgumentException("Keep the button text under 30 characters.");
        String image = trim(in.imageUrl());
        if (image != null && (image.length() > 500 || !(image.startsWith("https://") || image.startsWith("http://") || image.startsWith("/")))) {
            throw new IllegalArgumentException("Upload a picture, or paste a picture link that starts with https://");
        }
        HomeBanner.LinkType type = in.linkType() == null ? HomeBanner.LinkType.NONE : in.linkType();
        String link = trim(in.linkValue());
        switch (type) {
            case SERVICE -> {
                Long sid = parseId(link, "Choose the service the button opens.");
                ServiceOffering s = services.findById(sid).orElseThrow(() -> new IllegalArgumentException("That service wasn't found."));
                if (salonId != null && s.getSalonId() != null && !s.getSalonId().equals(salonId)) {
                    throw new IllegalArgumentException("Choose one of this studio's services.");
                }
            }
            case PACKAGE -> {
                Long pid = parseId(link, "Choose the package the button opens.");
                ServicePackage p = packages.findById(pid).orElseThrow(() -> new IllegalArgumentException("That package wasn't found."));
                if (salonId != null && p.getSalonId() != null && !p.getSalonId().equals(salonId)) {
                    throw new IllegalArgumentException("Choose one of this studio's packages.");
                }
            }
            case PAGE -> {
                if (link == null || !HomeBanner.PAGES.contains(link.toLowerCase(java.util.Locale.ROOT))) {
                    throw new IllegalArgumentException("Choose the page the button opens.");
                }
                link = link.toLowerCase(java.util.Locale.ROOT);
            }
            case CATEGORY -> {
                if (link == null || link.length() > 80) throw new IllegalArgumentException("Choose the category the button opens.");
                String cat = link;
                if (services.findAll().stream().noneMatch(s -> cat.equalsIgnoreCase(s.getCategory()))) {
                    throw new IllegalArgumentException("That category has no services yet.");
                }
            }
            case URL -> {
                if (link == null || !(link.startsWith("https://") || link.startsWith("http://")) || link.length() > 500) {
                    throw new IllegalArgumentException("Enter a web address that starts with https://");
                }
            }
            default -> link = null;
        }
        if (in.startsOn() != null && in.endsOn() != null && in.endsOn().isBefore(in.startsOn())) {
            throw new IllegalArgumentException("The end date is before the start date.");
        }
        b.setSalonId(salonId);
        b.setTitle(title);
        b.setSubtitle(subtitle);
        b.setImageUrl(image);
        b.setButtonText(type == HomeBanner.LinkType.NONE ? null : button);
        b.setLinkType(type);
        b.setLinkValue(link);
        b.setStartsOn(in.startsOn());
        b.setEndsOn(in.endsOn());
        b.setActive(in.active() == null || in.active());
        b.setSortOrder(in.sortOrder() == null ? 0 : in.sortOrder());
        if (id == null) b.setCreatedBy(access.current().getUserId());
        return bannerView(banners.save(b), salonNames());
    }

    @Transactional
    public Map<String, Object> deleteBanner(Long id) {
        HomeBanner b = banners.findById(id).orElseThrow(() -> new IllegalArgumentException("Slide not found"));
        requireCanManage(b.getSalonId());
        banners.delete(b);
        return Map.of("deleted", true);
    }

    Map<String, Object> bannerView(HomeBanner b, Map<Long, String> names) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", b.getId());
        m.put("salonId", b.getSalonId());
        m.put("salonName", b.getSalonId() == null ? null : names.get(b.getSalonId()));
        m.put("title", b.getTitle());
        m.put("subtitle", b.getSubtitle());
        m.put("imageUrl", b.getImageUrl());
        m.put("buttonText", b.getButtonText());
        m.put("linkType", b.getLinkType() == null ? HomeBanner.LinkType.NONE : b.getLinkType());
        m.put("linkValue", b.getLinkValue());
        m.put("startsOn", b.getStartsOn());
        m.put("endsOn", b.getEndsOn());
        m.put("active", Boolean.TRUE.equals(b.getActive()));
        m.put("sortOrder", b.getSortOrder() == null ? 0 : b.getSortOrder());
        LocalDate today = LocalDate.now();
        m.put("showingNow", Boolean.TRUE.equals(b.getActive())
                && (b.getStartsOn() == null || !today.isBefore(b.getStartsOn())) && (b.getEndsOn() == null || !today.isAfter(b.getEndsOn())));
        return m;
    }

    // ------------------------------------------------------------------ packages

    public record PackageItem(Long serviceId, Integer quantity) {
    }

    public record PackageInput(Long salonId, String name, String description, String imageUrl, ServicePackage.Kind kind,
                               List<PackageItem> items, Double price, Integer validDays, Boolean active, Integer sortOrder) {
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> managePackages(Long salonId) {
        Long scope = scopeFor(salonId);
        boolean admin = AccessRules.isAdmin(access.current());
        Map<Long, String> names = salonNames();
        return packages.findAllByOrderBySortOrderAscIdAsc().stream()
                .filter(p -> admin && scope == null || Objects.equals(p.getSalonId(), scope) || (!admin && p.getSalonId() == null))
                .map(p -> {
                    Map<String, Object> v = packageView(p, names, true);
                    v.put("canEdit", admin || Objects.equals(p.getSalonId(), access.current().getSalonId()));
                    return v;
                }).toList();
    }

    @Transactional
    public Map<String, Object> savePackage(Long id, PackageInput in) {
        ServicePackage p = id == null ? new ServicePackage() : packages.findById(id).orElseThrow(() -> new IllegalArgumentException("Package not found"));
        if (id != null) requireCanManage(p.getSalonId());
        Long salonId = AccessRules.isAdmin(access.current()) ? in.salonId() : access.current().getSalonId();
        requireCanManage(salonId);
        if (salonId != null && salons.findById(salonId).isEmpty()) throw new IllegalArgumentException("Studio not found");
        String name = trim(in.name());
        if (name == null) throw new IllegalArgumentException("Give the package a name.");
        if (name.length() > 80) throw new IllegalArgumentException("Keep the name under 80 characters.");
        String description = trim(in.description());
        if (description != null && description.length() > 600) throw new IllegalArgumentException("Keep the description under 600 characters.");
        String image = trim(in.imageUrl());
        if (image != null && (image.length() > 500 || !(image.startsWith("https://") || image.startsWith("http://") || image.startsWith("/")))) {
            throw new IllegalArgumentException("Upload a picture, or paste a picture link that starts with https://");
        }
        if (in.kind() == null) throw new IllegalArgumentException("Choose the package type.");
        boolean bundle = in.kind() == ServicePackage.Kind.BUNDLE;
        if (id != null && p.getKind() != null && p.getKind() != in.kind() && purchases.existsByPackageId(id)) {
            throw new IllegalArgumentException("People have bought this package, so its type can't change. Create a new one instead.");
        }
        // Items: existing, active services this studio offers (every-studio packages need every-studio services).
        Map<Long, Integer> items = new LinkedHashMap<>();
        for (PackageItem it : in.items() == null ? List.<PackageItem>of() : in.items()) {
            if (it == null || it.serviceId() == null) continue;
            int qty = it.quantity() == null ? 1 : it.quantity();
            if (qty < 1 || qty > 50) throw new IllegalArgumentException("Each service can be included 1 to 50 times.");
            items.merge(it.serviceId(), qty, Integer::sum);
        }
        if (items.isEmpty()) throw new IllegalArgumentException("Add at least one service to the package.");
        if (bundle && items.size() < 2) throw new IllegalArgumentException("A one-visit package needs at least two services.");
        if (bundle && items.size() > MAX_BUNDLE_SERVICES) throw new IllegalArgumentException("A one-visit package can have up to " + MAX_BUNDLE_SERVICES + " services.");
        int minutes = 0;
        for (Map.Entry<Long, Integer> e : items.entrySet()) {
            ServiceOffering s = services.findById(e.getKey()).orElseThrow(() -> new IllegalArgumentException("A chosen service wasn't found."));
            if (!Boolean.TRUE.equals(s.getActive())) throw new IllegalArgumentException(s.getName() + " isn't offered right now.");
            if (salonId == null && s.getSalonId() != null) {
                throw new IllegalArgumentException(s.getName() + " is only offered at one studio, so it can't be in a package for every studio.");
            }
            if (salonId != null && s.getSalonId() != null && !s.getSalonId().equals(salonId)) {
                throw new IllegalArgumentException(s.getName() + " belongs to another studio.");
            }
            if (bundle && e.getValue() != 1) throw new IllegalArgumentException("In a one-visit package each service is included once.");
            minutes += s.getDurationMinutes() == null ? 0 : s.getDurationMinutes();
        }
        if (bundle && minutes > MAX_BUNDLE_MINUTES) throw new IllegalArgumentException("A one-visit package can last up to 12 hours.");
        if (in.price() == null || in.price() < 0.5 || in.price() > 100000) throw new IllegalArgumentException("Enter a price between $0.50 and $100,000.");
        Integer validDays = bundle ? null : in.validDays();
        if (validDays != null && (validDays < 1 || validDays > 1095)) throw new IllegalArgumentException("Visits can be valid for 1 to 1,095 days.");

        p.setSalonId(salonId);
        p.setName(name);
        p.setDescription(description);
        p.setImageUrl(image);
        p.setKind(in.kind());
        p.setItems(formatItems(items));
        p.setPrice(Math.round(in.price() * 100) / 100.0);
        p.setValidDays(validDays);
        p.setActive(in.active() == null || in.active());
        p.setSortOrder(in.sortOrder() == null ? 0 : in.sortOrder());
        if (id == null) p.setCreatedBy(access.current().getUserId());
        return packageView(packages.save(p), salonNames(), true);
    }

    /** Deletes a package; one that people have bought is hidden instead, so their visits stay usable. */
    @Transactional
    public Map<String, Object> deletePackage(Long id) {
        ServicePackage p = packages.findById(id).orElseThrow(() -> new IllegalArgumentException("Package not found"));
        requireCanManage(p.getSalonId());
        if (purchases.existsByPackageId(id)) {
            p.setActive(false);
            packages.save(p);
            return Map.of("deleted", false, "hidden", true,
                    "message", "People have bought this package, so it's hidden instead. Their visits still work.");
        }
        banners.findAllByOrderBySortOrderAscIdAsc().stream()
                .filter(b -> b.getLinkType() == HomeBanner.LinkType.PACKAGE && String.valueOf(id).equals(b.getLinkValue()))
                .forEach(b -> {
                    b.setLinkType(HomeBanner.LinkType.NONE);
                    b.setLinkValue(null);
                    b.setButtonText(null);
                    banners.save(b);
                });
        packages.delete(p);
        return Map.of("deleted", true);
    }

    Map<String, Object> packageView(ServicePackage p, Map<Long, String> names, boolean forManagers) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("salonId", p.getSalonId());
        m.put("salonName", p.getSalonId() == null ? null : names.get(p.getSalonId()));
        m.put("name", p.getName());
        m.put("description", p.getDescription());
        m.put("imageUrl", p.getImageUrl());
        m.put("kind", p.getKind());
        List<Map<String, Object>> items = new ArrayList<>();
        double regular = 0;
        int minutes = 0;
        int visits = 0;
        boolean available = true;
        for (Map.Entry<Long, Integer> e : parseItems(p.getItems()).entrySet()) {
            ServiceOffering s = services.findById(e.getKey()).orElse(null);
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("serviceId", e.getKey());
            it.put("quantity", e.getValue());
            if (s == null || !Boolean.TRUE.equals(s.getActive())) {
                available = false;
                it.put("serviceName", s == null ? "Removed service" : s.getName());
                it.put("available", false);
            } else {
                double each = s.getDiscountPrice() != null ? s.getDiscountPrice() : (s.getPrice() == null ? 0 : s.getPrice());
                it.put("serviceName", s.getName());
                it.put("category", s.getCategory());
                it.put("durationMinutes", s.getDurationMinutes());
                it.put("price", each);
                it.put("imageUrl", s.getImageUrl());
                it.put("available", true);
                regular += each * e.getValue();
                minutes += s.getDurationMinutes() == null ? 0 : s.getDurationMinutes();
            }
            visits += e.getValue();
            items.add(it);
        }
        m.put("items", items);
        m.put("price", p.getPrice());
        m.put("regularPrice", Math.round(regular * 100) / 100.0);
        m.put("savings", Math.max(0, Math.round((regular - (p.getPrice() == null ? 0 : p.getPrice())) * 100) / 100.0));
        m.put("durationMinutes", p.getKind() == ServicePackage.Kind.BUNDLE ? minutes : null);
        m.put("visits", p.getKind() == ServicePackage.Kind.PREPAID ? visits : 1);
        m.put("validDays", p.getValidDays());
        m.put("active", Boolean.TRUE.equals(p.getActive()));
        m.put("sortOrder", p.getSortOrder() == null ? 0 : p.getSortOrder());
        m.put("available", available);
        m.put("canBuyOnline", p.getKind() == ServicePackage.Kind.PREPAID && !billing.sellerKey(p.getSalonId()).isEmpty());
        if (forManagers) {
            m.put("purchases", purchases.findByPackageIdOrderByIdDesc(p.getId()).stream()
                    .filter(x -> x.getStatus() != PackagePurchase.Status.PENDING && x.getStatus() != PackagePurchase.Status.CANCELED).count());
        }
        return m;
    }

    // ------------------------------------------------------------------ one-visit packages as a "service" for booking

    /**
     * A one-visit package seen as one combined service (all its services' time, the package price), so booking and
     * free times work like for any service. The result is never saved.
     */
    @Transactional(readOnly = true)
    public ServiceOffering bundleAsService(Long packageId, Long salonId) {
        ServicePackage p = packages.findById(packageId).filter(x -> Boolean.TRUE.equals(x.getActive()))
                .orElseThrow(() -> new IllegalArgumentException("That package isn't available."));
        if (p.getKind() != ServicePackage.Kind.BUNDLE) throw new IllegalArgumentException("This package is bought first, then each visit is booked.");
        Long at = p.getSalonId() != null ? p.getSalonId() : salonId;
        if (p.getSalonId() != null && salonId != null && !p.getSalonId().equals(salonId)) {
            throw new IllegalArgumentException("This package is offered at another studio.");
        }
        int minutes = 0;
        Long firstId = null;
        for (Long sid : parseItems(p.getItems()).keySet()) {
            ServiceOffering s = services.findById(sid).filter(x -> Boolean.TRUE.equals(x.getActive()))
                    .orElseThrow(() -> new IllegalArgumentException("A service in this package isn't offered right now."));
            minutes += s.getDurationMinutes() == null ? 0 : s.getDurationMinutes();
            if (firstId == null) firstId = sid;
        }
        return ServiceOffering.builder().id(firstId).name(p.getName()).category("Package").price(p.getPrice())
                .durationMinutes(minutes).salonId(at).active(true).imageUrl(p.getImageUrl()).build();
    }

    @Transactional(readOnly = true)
    public String packageName(Long packageId) {
        return packages.findById(packageId).map(ServicePackage::getName).orElse("Package");
    }

    // ------------------------------------------------------------------ helpers

    static Map<Long, Integer> parseItems(String s) {
        Map<Long, Integer> out = new LinkedHashMap<>();
        if (s == null || s.isBlank()) return out;
        for (String part : s.split(",")) {
            String[] kv = part.trim().split(":");
            try {
                out.put(Long.valueOf(kv[0].trim()), kv.length > 1 ? Integer.parseInt(kv[1].trim()) : 1);
            } catch (NumberFormatException ignored) {
                // skip a damaged entry
            }
        }
        return out;
    }

    static String formatItems(Map<Long, Integer> items) {
        StringJoiner j = new StringJoiner(",");
        items.forEach((k, v) -> j.add(k + ":" + v));
        return j.toString();
    }

    Map<Long, String> salonNames() {
        Map<Long, String> m = new HashMap<>();
        for (Salon s : salons.findAll()) m.put(s.getSalonId(), s.getName());
        return m;
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static Long parseId(String s, String message) {
        try {
            return Long.valueOf(Objects.requireNonNull(s).trim());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(message);
        }
    }
}
