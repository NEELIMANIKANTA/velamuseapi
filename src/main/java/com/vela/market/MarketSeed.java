package com.vela.market;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The first time: a starting list of course categories and sub-categories (the Admin can change it) and the default fee. */
@Slf4j
@Component
@RequiredArgsConstructor
public class MarketSeed {

    static final Map<String, List<String>> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("Consultation", List.of("Consultation basics", "Client communication", "Recommendations and aftercare"));
        DEFAULTS.put("Haircutting", List.of("Women's cuts", "Men's cuts", "Textured and curly hair", "Razor and precision cutting"));
        DEFAULTS.put("Colour", List.of("Colour theory", "Blonding and highlights", "Corrective colour", "Grey coverage"));
        DEFAULTS.put("Styling", List.of("Blow-dry", "Upstyles and bridal", "Wet styling and finger waves", "Roller sets"));
        DEFAULTS.put("Chemical services", List.of("Perms", "Relaxers and smoothing"));
        DEFAULTS.put("Extensions", List.of("Tape-in", "Sew-in and wefts"));
        DEFAULTS.put("State board prep", List.of("Practical exam", "Written exam", "Safety and sanitation"));
        DEFAULTS.put("Business and career", List.of("Building a clientele", "Social media and portfolio", "Salon business"));
    }

    private final MarketCategoryRepository categories;
    private final MarketSettingsRepository settings;

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void seed() {
        try {
            if (categories.count() == 0) {
                int order = 1;
                for (Map.Entry<String, List<String>> e : DEFAULTS.entrySet()) {
                    MarketCategory top = categories.save(MarketCategory.builder().name(e.getKey()).sortOrder(order++).active(true).build());
                    int sub = 1;
                    for (String s : e.getValue()) {
                        categories.save(MarketCategory.builder().name(s).parentId(top.getId()).sortOrder(sub++).active(true).build());
                    }
                }
                log.info("Marketplace: added the starting course categories");
            }
            if (settings.findById(MarketSettings.SINGLETON_ID).isEmpty()) {
                settings.save(MarketSettings.builder().id(MarketSettings.SINGLETON_ID).platformFeePercent(MarketService.DEFAULT_FEE).build());
            }
        } catch (RuntimeException ex) {
            log.warn("Marketplace: could not add the starting categories: {}", ex.getMessage());
        }
    }
}
