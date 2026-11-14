package com.vela.consultopts;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The built-in choice lists for consultation steps 1-6. An admin can replace any list (ConsultationOptionList);
 * these are what every list starts as, and what "Reset to default" restores.
 *
 * Locked items can't be renamed or removed: the apps rely on their exact wording (the man-bun questions,
 * and the safety rules that look for box dye and henna).
 */
public final class ConsultationOptionDefaults {

    private ConsultationOptionDefaults() {
    }

    /** One choice. risk/desc are only used by the chemical-history list. */
    public record Item(String label, String risk, String desc) {
        static Item of(String label) {
            return new Item(label, null, null);
        }
    }

    /** audience: "all", "women" or "men" (which consultation focus shows the list). */
    public record Def(String title, int step, String audience, boolean withRisk, List<Item> items) {
    }

    public static final Set<String> RISKS = Set.of("Critical", "High", "Medium", "Low", "Safe");

    /** Items the apps depend on, by list key. */
    public static final Map<String, Set<String>> LOCKED = Map.of(
            "lifestyle.men.hairLength", Set.of("Long Hair / Man Bun"),
            "inspiration.finish", Set.of("Natural / air-dried finish", "Styled with heat (blowout, curls or straightened)", "Wet set or roller set"),
            "color.pastColor", Set.of("Box dye", "Henna or metallic dye", "Previously lightened"),
            "color.condition", Set.of("Porous", "Damaged", "Over-processed", "Fragile (breakage risk)"),
            "color.testPieceResult", Set.of("Lifted as expected", "Uneven lift", "Damage or breakage", "Skin or scalp reaction"),
            "texture.damage", Set.of("Moderate (breakage or weak elasticity)", "Severe (gummy or snapping strands)"),
            "history.treatments", Set.of("Box Dark Dye (6-12 months ago)", "Henna or Herbal Plant Compound",
                    "Virgin Hair (Zero Chemical History)"));

    public static final Map<String, Def> LISTS = build();

    private static List<Item> labels(String... l) {
        return java.util.Arrays.stream(l).map(Item::of).toList();
    }

    private static Map<String, Def> build() {
        Map<String, Def> m = new LinkedHashMap<>();
        m.put("intake.languages", new Def("Consultation language", 1, "all", false,
                labels("English", "Hindi", "Spanish", "French")));

        m.put("vision.loves.women", new Def("What the client loves about their hair", 2, "women", false,
                labels("Natural wave pattern", "Healthy roots", "Current length", "Natural thickness", "Hairline shape")));
        m.put("vision.loves.men", new Def("What the client loves about their hair", 2, "men", false,
                labels("Natural hairline", "Thick crown density", "Beard connection", "Natural texture/wave", "Jawline contour")));
        m.put("vision.vibes.women", new Def("The look they want", 2, "women", false,
                labels("Soft", "Effortless", "Polished", "Voluminous", "Sleek & Chic", "Bold & Edgy")));
        m.put("vision.vibes.men", new Def("The look they want", 2, "men", false,
                labels("Sharp & Crisp", "Executive Clean", "Textured & Casual", "Low Maintenance", "Rugged & Defined", "Modern Street")));
        m.put("vision.dealbreakers.women", new Def("Deal-breakers", 2, "women", false,
                labels("No high-maintenance bleaching", "No short choppy layers", "No daily styling requirement",
                        "No thinning shears", "No warm brassy tones")));
        m.put("vision.dealbreakers.men", new Def("Deal-breakers", 2, "men", false,
                labels("No high skin fades", "No thinning on crown", "No harsh square hairline",
                        "No beard length reduction", "No greasy product finish")));
        m.put("vision.fades", new Def("Fade style", 2, "men", false,
                labels("Low Taper", "Mid Fade", "Skin / Bald Fade", "Drop Fade", "Classic Scissor Cut")));
        m.put("vision.beards", new Def("Beard style", 2, "men", false,
                labels("Clean Shaven", "Heavy Stubble", "Boxed Full Beard", "Faded Beard", "Goatee & Mustache", "Beard Sculpt & Lineup")));

        m.put("inspiration.likes.women", new Def("Liked in the inspiration photos", 3, "women", false,
                labels("Face Framing", "Caramel Tone", "Soft Volume", "Blended Roots", "Glossy Finish", "Curtain Fringe")));
        m.put("inspiration.likes.men", new Def("Liked in the inspiration photos", 3, "men", false,
                labels("Clean Skin Fade", "Textured Crop", "Beard Blending", "Natural Hairline", "Matte Finish", "Tapered Neckline")));
        m.put("inspiration.dislikes.women", new Def("Disliked in the inspiration photos", 3, "women", false,
                labels("Ashy Grey", "Wispy Bangs", "Blunt Ends", "Choppy Layers", "High Maintenance")));
        m.put("inspiration.dislikes.men", new Def("Disliked in the inspiration photos", 3, "men", false,
                labels("Sharp Square Lineup", "Thinning Crown Exposure", "Overly High Fade", "Patchy Cheeks", "Greasy Finish")));

        m.put("inspiration.finish", new Def("How the inspiration photo is finished", 3, "all", false,
                labels("Natural / air-dried finish", "Styled with heat (blowout, curls or straightened)", "Wet set or roller set")));
        m.put("men.fadeHeight", new Def("Fade height", 2, "men", false, labels("Low", "Mid", "High")));
        m.put("men.fadeStart", new Def("Where the fade starts", 2, "men", false,
                labels("At the hairline (skin)", "Just above the ear", "At the temple", "Below the crown")));
        m.put("men.neckline", new Def("Neckline", 2, "men", false, labels("Tapered", "Blocked (squared)", "Rounded")));
        m.put("men.guards", new Def("Clipper guard sizes", 2, "men", false,
                labels("0 (skin)", "0.5", "1", "1.5", "2", "3", "4", "5", "6", "7", "8", "Scissor only")));
        m.put("lifestyle.men.hairLength", new Def("Hair length profile", 4, "men", false,
                labels("Short Fade / Taper", "Medium Texture / Crop", "Long Hair / Man Bun")));
        m.put("lifestyle.men.manBunFrequency", new Def("Man bun frequency", 4, "men", false,
                labels("Daily", "Workouts only", "Occasionally")));
        m.put("lifestyle.men.washFrequency", new Def("Shampoo & scalp wash frequency", 4, "men", false,
                labels("Daily Shampoo Wash", "2-3x / week (Balanced)", "Water Only / Co-Wash")));
        m.put("lifestyle.men.sweatFrequency", new Def("Workout & scalp sweat frequency", 4, "men", false,
                labels("Daily Heavy Sweat (Gym/Run)", "2-3x / week Active", "Light / Rare")));
        m.put("lifestyle.men.capHelmet", new Def("Helmet, hardhat or cap wear", 4, "men", false,
                labels("Daily Motorcycle / Sports Cap", "Occasionally Outdoors", "Never / Rare")));
        m.put("lifestyle.men.stylingProduct", new Def("Daily styling product", 4, "men", false,
                labels("Matte Clay", "Pomade / High Shine", "Texture Paste / Powder", "Beard Oil Only", "No Product")));
        m.put("lifestyle.men.beardRoutine", new Def("Beard & shave routine", 4, "men", false,
                labels("Full Beard Grooming", "Short Stubble Care", "Clean Shaved (Razor Care)", "No Facial Hair")));
        m.put("lifestyle.women.ponytailFrequency", new Def("Ponytail & tie frequency", 4, "women", false,
                labels("Daily", "2-3x / week", "Rarely / Special Occasions", "Never")));
        m.put("lifestyle.women.ponytailHeight", new Def("Ponytail height", 4, "women", false,
                labels("High Crown", "Mid-Height", "Low Nape")));
        m.put("lifestyle.women.heatTools", new Def("Heat tool frequency", 4, "women", false,
                labels("Daily Flat Iron / Curling Wand", "Blow Dryer 2-3x / week", "Occasional Styling Only", "Air Dry Only (Heat-free)")));
        m.put("lifestyle.women.washCadence", new Def("Hair wash cadence", 4, "women", false,
                labels("Daily Wash", "Every 2-3 Days", "Once Weekly")));

        m.put("history.treatments", new Def("Past chemical treatments", 5, "all", true, List.of(
                new Item("Box Dark Dye (6-12 months ago)", "Critical", "Contains heavy metallic dyes; lift resistant; causes horizontal brass banding"),
                new Item("Balayage / Bleach Highlights (Past year)", "Medium", "Pre-lightened mid-shaft and ends; requires low-developer overlapping protection"),
                new Item("Keratin / Amino Smoothing Treatment", "Low", "Protein seal on cuticle; can resist semi-permanent gloss penetration"),
                new Item("Henna or Herbal Plant Compound", "Critical", "Metallic salts react violently with alkaline persulfates; smoke & melting risk"),
                new Item("Permanent Wave / Chemical Perm", "High", "Altered cystine bonds; fragile elasticity under tension or heat"),
                new Item("Chemical Relaxer / Japanese Straightening", "Critical", "Sodium hydroxide or thioglycolate bonds; high risk of chemical shear if bleached"),
                new Item("Virgin Hair (Zero Chemical History)", "Safe", "Intact cuticle and natural cortex; predictable lift and processing time"))));

        m.put("texture.curlPattern", new Def("Natural texture", 6, "all", false,
                labels("Straight (Type 1)", "Wavy (2A to 2C)", "Curly (3A to 3C)", "Coily (4A to 4C)")));
        m.put("texture.damage", new Def("Current damage", 6, "all", false,
                labels("Healthy", "Mild (some dryness or split ends)", "Moderate (breakage or weak elasticity)",
                        "Severe (gummy or snapping strands)")));
        m.put("texture.heatHistory", new Def("Heat use", 6, "all", false,
                labels("Rarely uses heat", "Heat styles weekly", "Heat styles daily", "Recent heat damage")));
        m.put("color.zoneNames", new Def("Color zone names (first three are used)", 6, "all", false,
                labels("Zone 1 · Roots (first inch from the scalp)", "Zone 2 · Mid-lengths", "Zone 3 · Ends")));
        m.put("color.pastColor", new Def("Past color in a zone", 6, "all", false,
                labels("Virgin (never colored)", "Previously colored", "Previously lightened", "Box dye", "Henna or metallic dye")));
        m.put("color.condition", new Def("Zone condition", 6, "all", false, labels("Healthy", "Dry", "Porous", "Damaged", "Over-processed", "Fragile (breakage risk)")));
        m.put("color.developer", new Def("Developer", 6, "all", false, labels("10 vol", "20 vol", "30 vol", "40 vol")));
        m.put("color.applicationOrder", new Def("Application order", 6, "all", false,
                labels("Roots, then mid-lengths, then ends", "Mid-lengths and ends first, roots last", "Mid-lengths, then ends, then roots")));
        m.put("color.testPieceResult", new Def("Test piece result", 6, "all", false,
                labels("Lifted as expected", "Uneven lift", "Damage or breakage", "Skin or scalp reaction")));
        m.put("assessment.porosity", new Def("Cuticle porosity", 6, "all", false,
                labels("Low (Resistant)", "Medium (Balanced)", "High (Porous / Over-processed)")));
        m.put("assessment.density", new Def("Hair strand density", 6, "all", false,
                labels("Fine (Fragile)", "Medium (Average)", "Coarse (Heavy / Thick)")));
        m.put("assessment.scalp", new Def("Scalp health", 6, "all", false,
                labels("Healthy / Normal", "Sensitive / Reactive", "Flaking / Dry", "Oily")));
        return java.util.Collections.unmodifiableMap(m);
    }
}
