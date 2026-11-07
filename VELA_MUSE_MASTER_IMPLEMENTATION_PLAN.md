# VELA MUSE — Master Technical Implementation Plan & Architecture Specification

> **AI-Assisted Beauty Consultation & Education Platform**  
> *"Where vision becomes understanding — a smarter, kinder way to consult."*  
> **Core Principle:** *"AI assists. The professional decides."*

---

## 1. Executive Summary & Core Philosophy

**VELA MUSE** bridges the universal communication, liability, and expectation gap between salon clients and beauty professionals. 

Clients often lack the technical terminology to describe what they want and bring unrealistic inspiration photos without knowing their hair's chemical history or daily maintenance limits. Stylists, on the other hand, carry the legal and financial liability of chemical hair breakage, color disasters, or client dissatisfaction.

```
       [ Client Vision, Lifestyle & History ] 
                         │
                         ▼
       ┌────────────────────────────────────┐
       │   VELA MUSE Clarity AI Engine      │ ◄─── (Claude 3.5 Sonnet / GPT-4o)
       │   (Cross-references Chemistry      │      Flags chemical conflicts &
       │    Limits & Lifestyle Feasibility) │      lifestyle maintenance gaps
       └─────────────────┬──────────────────┘
                         ▼
        [ Professional Tactile Assessment ] ──────► Hands-on Diagnosis (Elasticity 1–5,
                         │                          Porosity, Density, Scalp Health)
                         ▼
       ┌────────────────────────────────────┐
       │     Shared Summary & Agreement     │ ◄─── Both parties sign before scissors
       │     (Mutual 5-Star Confidence)     │      or bleach touch hair
       └────────────────────────────────────┘
```

### The Non-Negotiable System Rule
1. **AI Never Diagnoses Hair**: AI cannot physically touch hair strands, measure tensile elasticity, or judge scalp sensitivity. The hands-on diagnosis belongs **100% to the licensed human stylist**.
2. **AI Highlights Feasibility & Conflicts**: AI cross-examines client desires against physical hair limits and daily maintenance habits (e.g. *Client wants platinum blonde + washes daily + has 6 months of dark supermarket box dye + elasticity is 2/5*).
3. **Professional Override**: The stylist always has the final authority to dismiss, modify, or customize AI-generated pathways.

---

## 2. Roles & Responsibilities Matrix (RACI)

VELA MUSE supports **5 distinct user roles**:

```
┌────────────────────────────────────────────────────────────────────────┐
│                              SUPER ADMIN                               │
│       (Platform governance, LLM provider switching, Global logs)       │
└──────────────────────────────────┬─────────────────────────────────────┘
                                   │
┌──────────────────────────────────▼─────────────────────────────────────┐
│                       SALON MANAGER / EDUCATOR                         │
│           (Salon pilot metrics, Student grading, Menu configs)         │
└──────────────┬──────────────────────────────────────────┬──────────────┘
               │                                          │
┌──────────────▼─────────────┐              ┌─────────────▼──────────────┐
│  BEAUTY PRO (STYLIST)      │              │  STUDENT / APPRENTICE      │
│  (Tactile checks, Pathway  │              │  (Education mode, Why-AI   │
│   formulation, Sign-off)   │              │   explanations, Shadowing) │
└──────────────┬─────────────┘              └─────────────┬──────────────┘
               │                                          │
               └───────────────────┬──────────────────────┘
                                   │
                     ┌─────────────▼──────────────┐
                     │      CLIENT / GUEST        │
                     │  (Vision, Photos, Lifestyle│
                     │   Chemical history, Sign)  │
                     └────────────────────────────┘
```

### Detailed Role Definitions:

#### Role 1: Client / Guest (`ROLE_CLIENT`)
* **Persona**: Salon customer or beauty academy clinic patron.
* **Objective**: Express personal aesthetic desires clearly without intimidation.
* **Responsibilities**:
  1. **Select Service Goal**: Choose category (`Cut`, `Color`, `Styling`, `Texture`, `Extensions`).
  2. **Articulate Vision**: Share likes, dislikes, and emotional goals (*"Soft"*, *"Effortless"*, *"Low-Maintenance"*).
  3. **Provide Visual Inspiration**: Upload 1–3 photos and tag specific elements (*"Like the tone, dislike the bangs"*).
  4. **Disclose Real Lifestyle**: State daily styling minutes, ponytail height habits, heat tool frequency, and wash routine.
  5. **Disclose Chemical History**: State accurate past chemical treatments (supermarket box dye, bleach, relaxers, perms, henna).
  6. **Review & Co-Sign Shared Summary**: Confirm mutual understanding before service begins.

#### Role 2: Beauty Professional / Stylist (`ROLE_STYLIST`)
* **Persona**: Licensed stylist, colorist, or salon specialist.
* **Objective**: Protect hair integrity, eliminate legal liability, and build high-trust client relationships.
* **Responsibilities**:
  1. **Tactile Diagnosis**: Perform physical assessment of strand elasticity (1–5 scale), porosity (Low/Med/High), scalp health, and density.
  2. **Review AI Reality Check**: Evaluate AI-detected conflict alerts between client desires and physical hair viability.
  3. **Professional Override**: Exercise ultimate authority over formulation, technique, and multi-session pacing.
  4. **Formulate Service Pathway**: Define whether the target look requires 1 session or a multi-session roadmap.
  5. **Co-Sign Confidence Check**: Lock the shared agreement with mutual confidence scores.

#### Role 3: Student / Apprentice (`ROLE_STUDENT`)
* **Persona**: Cosmetology school student or salon junior assistant.
* **Objective**: Master consultation psychology, tactile diagnosis accuracy, and chemical conflict detection.
* **Responsibilities**:
  1. **Shadow Consultations**: Practice structured interviews using guided prompts.
  2. **Study AI Educational Explanations**: Understand *why* contradictions occur (e.g., *Why metallic salts in box dye react exothermically with persulfate bleach*).
  3. **Submit Formulations for Review**: Create draft service plans and submit to senior instructors.
  4. **Review Synthetic Case Studies**: Practice identifying high-risk hair histories in the simulator sandbox.

#### Role 4: Academy Educator / Salon Manager (`ROLE_MANAGER`)
* **Persona**: Beauty academy instructor, salon director, or owner.
* **Objective**: Standardize consultation excellence, eliminate redo/refund costs, and evaluate learning curves.
* **Responsibilities**:
  1. **Monitor Pilot Analytics**: Track total consultations, average clarity index %, and client-stylist agreement rates.
  2. **Identify Risk Trends**: Review recurring chemical conflict trends across salon chairs or student stations.
  3. **Grade Student Consultations**: Review student physical diagnosis accuracy vs. instructor benchmarks.
  4. **Manage Salon Standards**: Update salon service menus, custom safety thresholds, and pilot parameters.

#### Role 5: Super Admin (`ROLE_ADMIN`)
* **Persona**: Platform technical administrator.
* **Objective**: Maintain system uptime, manage multi-tenant salons, configure LLM providers, and audit security.
* **Responsibilities**:
  1. Manage salon subscriptions, user quotas, and global feature toggles.
  2. Configure and switch AI models (Claude 3.5 Sonnet vs. ChatGPT GPT-4o) and API keys.
  3. Monitor system health, rate limits, token expenditures, and audit logs.

---

### RACI Matrix Across Consultation Lifecycle:
> **R** = Responsible | **A** = Accountable | **C** = Consulted | **I** = Informed

| Lifecycle Step | Screen | Client | Stylist | Student | Manager / Educator |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **01. Service Category & Language Select** | Screen 01 | **R** | C | R | I |
| **02. Vision, Feelings & Dealbreakers Input** | Screen 02 | **R** | C | C | I |
| **03. Inspo Photo Upload & Element Tagging** | Screen 03 | **R** | C | C | I |
| **04. Lifestyle, Ponytail & Routine Sliders** | Screen 04 | **R** | C | C | I |
| **05. Chemical & Color History Timeline** | Screen 05 | **R** | C | C | I |
| **06. Tactile Hands-On Assessment Entry** | Screen 06 | I | **R / A** | R | A |
| **07. AI Clarity & Conflict Detection Engine** | Screen 07 | I | **R / A** | C | A |
| **08. Shared Consultation Summary Review** | Screen 08 | **R** | **R / A** | R | I |
| **09. Dual Confidence Check & Digital Signature** | Screen 09 | **R** | **R / A** | R | I |
| **10. Pilot Dashboard & Student Analytics** | Screen 10 | — | I | I | **R / A** |

---

## 3. AI Architecture — Claude 3.5 Sonnet & ChatGPT Integration

The **Clarity Engine** acts as an objective hair chemistry auditor and educational mentor using **Anthropic Claude 3.5 Sonnet** or **OpenAI GPT-4o**.

```
                       ┌──────────────────────────────┐
                       │ Spring Boot ClarityAiService │
                       └──────────────┬───────────────┘
                                      │
               ┌──────────────────────┴──────────────────────┐
               ▼                                             ▼
  [ Primary: Claude 3.5 Sonnet ]                [ Secondary: GPT-4o ]
  • Superior nuance in chemistry                • High-speed structured JSON
  • Strict safety reasoning                     • Multi-turn reasoning
               │                                             │
               └──────────────────────┬──────────────────────┘
                                      │ (Structured JSON Response)
                                      ▼
                       ┌──────────────────────────────┐
                       │  ClarityAnalysisResponseDTO  │
                       │  - Clarity Index (0-100%)    │
                       │  - Conflict Alerts List      │
                       │  - Recommended Pathway       │
                       │  - Educational Explanations  │
                       └──────────────────────────────┘
```

### The 3 Core AI Engines:

#### Engine A: Chemical Conflict Detection
Cross-examines client goals with chemical history and elasticity scores:
* **Box Dye + Platinum Bleach:** Detects progressive metallic dye / compound hennas layered under supermarket color. Flags exothermic reactions and strand snapping.
* **Keratin Treatment + Perming/Relaxers:** Detects formaldehyde/glyoxylic acid cross-links that prevent disulfide bond reforming.
* **Compromised Elasticity (Score ≤ 2/5):** Automatically blocks single-session chemical lifting and requires a mandatory bond-building protocol.

#### Engine B: Lifestyle Feasibility Gap Analysis
* **Daily Ponytail vs. Face Framing:** Flags when requested short layers or curtain bangs cannot reach the client's mandatory ponytail height.
* **Heat Styling vs. Morning Budget:** Flags when a smooth blowout look is requested by a client who only budgets 5 minutes of air-drying.
* **Wash Frequency vs. Vibrant Color:** Flags when vivid/pastel fashion colors are requested by a client who washes hair daily with hot water.

#### Engine C: Student Education Mode ("Why AI Flagged This")
Provides chemical and anatomical reasoning behind every alert:
* Explains cortex protein loss, cuticular porosity, and melanin breakdown so apprentices learn the *science* of cosmetology.

### Structured AI Prompt & Response Schema:

#### System Prompt Template:
```text
You are VELA MUSE Clarity AI, an expert hair chemistry auditor and cosmetology educator.
Your core principle is: "AI assists. The professional decides."
You never make medical diagnoses. You audit client desires against chemical history, lifestyle habits, and tactile physical assessment findings.

Input Data Provided:
1. Target Service: {serviceCategory}
2. Client Desires: {desiredOutcome}, Loves: {currentLoves}, Dealbreakers: {dealbreakers}
3. Lifestyle: {dailyStylingMinutes} mins, Ponytail: {ponytailFrequency} at {ponytailHeight}, Tie-back mandatory: {mustTieBack}
4. Chemical History (Past 24 months): {chemicalHistoryList}
5. Tactile Assessment: Elasticity: {elasticityScore}/5, Porosity: {porosity}, Density: {density}, Scalp: {scalpCondition}, Current Level: {currentLevel}

Your Task:
Calculate a Clarity Index (0 to 100), identify all Chemical and Lifestyle conflicts, recommend a realistic phased pathway, and write educational explanations.

Respond STRICTLY with valid JSON matching this schema:
{
  "clarityScore": 75,
  "summary": "High aesthetic feasibility with moderate chemical risk.",
  "conflicts": [
    {
      "type": "CHEMICAL_RISK",
      "severity": "CRITICAL",
      "title": "Level 10 Lift on Level 3 Box Dye",
      "message": "Client requests platinum blonde, but has dark box dye history with Level 2 elasticity. High breakage risk.",
      "educationWhy": "Supermarket box dyes contain progressive metallic salts and direct dyes that lift unevenly under persulfate bleach. Low elasticity indicates weakened disulfide bonds that will snap under 30-volume developer."
    },
    {
      "type": "LIFESTYLE_GAP",
      "severity": "WARNING",
      "title": "Curtain Bangs vs. Daily High Ponytail",
      "message": "Client requires hair to be completely tied back for daily workouts, but cheekbone bangs will fall loose.",
      "educationWhy": "Cheekbone layers lack the length to reach the crown. Recommend chin-length framing or soft styling clips."
    }
  ],
  "recommendedPathway": "Phase 1: In-salon bond builder + test strand. Phase 2: Gentle balayage foil lift to Level 7. Phase 3: Final lift to platinum 6 weeks later.",
  "estimatedSessions": 2,
  "suggestedHomeCare": ["Bond repair shampoo", "Sulfate-free cold wash", "Heat protectant up to 450°F"]
}
```

---

## 4. Spring Boot Backend Architecture (10,000+ Users Scale)

```
[ Flutter Mobile App ]
         │ (HTTPS / WSS)
         ▼
[ Nginx Reverse Proxy / Cloudflare ]
         │
         ▼
[ Spring Boot 3.3 / Java 17 Service ]
   ├── Spring Security 6 (Stateless JWT Filter Chain)
   ├── Rate Limiting (Bucket4j / Redis Token Bucket)
   ├── HikariCP Connection Pool (Max: 40, Min-Idle: 10)
   ├── ClarityAiService (Claude 3.5 Sonnet / GPT-4o Gateway)
   │
   ├──► [ Redis 7 Cache & Sessions ] (TTL: 15m JWT blacklist, 30d refresh tokens)
   │
   └──► [ MySQL 8 Database ] (UTF8MB4, Indexed Consultation Records)
```

### Essential `pom.xml` Dependencies:
```xml
<!-- Core Web & Validation -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-web</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-validation</artifactId>
</dependency>

<!-- Security & JWT -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-security</artifactId>
</dependency>
<dependency>
    <groupId>io.jsonwebtoken</groupId>
    <artifactId>jjwt-api</artifactId>
    <version>0.12.5</version>
</dependency>
<dependency>
    <groupId>io.jsonwebtoken</groupId>
    <artifactId>jjwt-impl</artifactId>
    <version>0.12.5</version>
    <scope>runtime</scope>
</dependency>
<dependency>
    <groupId>io.jsonwebtoken</groupId>
    <artifactId>jjwt-jackson</artifactId>
    <version>0.12.5</version>
    <scope>runtime</scope>
</dependency>

<!-- Redis Caching & Token Store (Critical for 10k Concurrency) -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-data-redis</artifactId>
</dependency>

<!-- Database & Resilience -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-data-jpa</artifactId>
</dependency>
<dependency>
    <groupId>com.mysql</groupId>
    <artifactId>mysql-connector-j</artifactId>
    <scope>runtime</scope>
</dependency>
<dependency>
    <groupId>org.springframework.cloud</groupId>
    <artifactId>spring-cloud-starter-circuitbreaker-resilience4j</artifactId>
</dependency>
```

---

## 5. MySQL Database Relational Schema

```sql
-- 1. Salons & Academies
CREATE TABLE salons (
    salon_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(150) NOT NULL,
    salon_type ENUM('SALON', 'ACADEMY', 'HYBRID') DEFAULT 'SALON',
    address VARCHAR(255),
    phone VARCHAR(30),
    is_active BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 2. Users & Roles
CREATE TABLE users (
    user_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    salon_id BIGINT,
    email VARCHAR(120) UNIQUE,
    phone VARCHAR(30) UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(120) NOT NULL,
    role ENUM('ROLE_CLIENT', 'ROLE_STYLIST', 'ROLE_STUDENT', 'ROLE_MANAGER', 'ROLE_ADMIN') NOT NULL,
    avatar_url VARCHAR(255),
    is_verified BOOLEAN DEFAULT FALSE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (salon_id) REFERENCES salons(salon_id)
);

-- 3. Consultation Sessions
CREATE TABLE consultation_sessions (
    session_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_uuid VARCHAR(64) UNIQUE NOT NULL,
    salon_id BIGINT NOT NULL,
    client_id BIGINT NOT NULL,
    stylist_id BIGINT,
    student_id BIGINT,
    service_category VARCHAR(50) NOT NULL, -- Cut, Color, Styling, Texture, Extensions
    status ENUM('DRAFT', 'AI_ANALYZED', 'LOCKED_SIGNED', 'ARCHIVED') DEFAULT 'DRAFT',
    
    -- Client Vision (Screen 02)
    transformation_level INT DEFAULT 1, -- 1 (Subtle) to 5 (Transformation)
    desired_outcome TEXT,
    hair_loves JSON,
    desired_vibes JSON,
    dealbreakers JSON,
    
    -- Real Lifestyle (Screen 04)
    daily_styling_minutes INT DEFAULT 15,
    ponytail_frequency VARCHAR(50), -- Rarely, 1-2 days/week, Daily
    ponytail_height VARCHAR(20),    -- Low, Mid, High
    must_tie_back BOOLEAN DEFAULT TRUE,
    heat_tool_usage VARCHAR(50),
    wash_frequency VARCHAR(50),
    
    -- Physical Tactile Assessment (Screen 06)
    elasticity_score INT, -- 1 (High breakage risk) to 5 (Excellent spring)
    porosity ENUM('LOW', 'MEDIUM', 'HIGH'),
    hair_density ENUM('FINE', 'MEDIUM', 'COARSE'),
    scalp_condition VARCHAR(100),
    current_level INT, -- Level 1 to 10
    
    -- AI Clarity Results (Screen 07)
    clarity_score INT, -- 0 to 100
    ai_provider VARCHAR(30), -- CLAUDE_3_5, GPT_4O
    recommended_pathway TEXT,
    is_stylist_overridden BOOLEAN DEFAULT FALSE,
    stylist_override_notes TEXT,
    
    -- Dual Mutual Confidence Sign-off (Screen 09)
    client_confidence INT, -- 1 to 5 Stars
    stylist_confidence INT, -- 1 to 5 Stars
    client_signed_at TIMESTAMP NULL,
    stylist_signed_at TIMESTAMP NULL,
    
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    FOREIGN KEY (salon_id) REFERENCES salons(salon_id),
    FOREIGN KEY (client_id) REFERENCES users(user_id),
    FOREIGN KEY (stylist_id) REFERENCES users(user_id),
    FOREIGN KEY (student_id) REFERENCES users(user_id)
);

-- 4. Inspiration Photos & Tagged Elements (Screen 03)
CREATE TABLE inspiration_photos (
    photo_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id BIGINT NOT NULL,
    image_url VARCHAR(255) NOT NULL,
    liked_elements JSON, -- ['Color / Tone', 'Face Framing']
    disliked_elements JSON, -- ['Too short at ends']
    client_notes TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (session_id) REFERENCES consultation_sessions(session_id) ON DELETE CASCADE
);

-- 5. Chemical History Timeline (Screen 05)
CREATE TABLE chemical_history_items (
    item_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id BIGINT NOT NULL,
    treatment_type VARCHAR(100) NOT NULL, -- Bleach, Box Dye, Keratin, Perm, Henna
    is_box_dye BOOLEAN DEFAULT FALSE,
    approximate_date VARCHAR(50), -- "Past 3 months", "6-12 months ago"
    notes TEXT,
    FOREIGN KEY (session_id) REFERENCES consultation_sessions(session_id) ON DELETE CASCADE
);

-- 6. AI Conflict Items (Screen 07)
CREATE TABLE clarity_conflicts (
    conflict_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id BIGINT NOT NULL,
    conflict_type ENUM('CHEMICAL_RISK', 'LIFESTYLE_GAP', 'MAINTENANCE_WARNING') NOT NULL,
    severity ENUM('INFO', 'WARNING', 'CRITICAL') NOT NULL,
    title VARCHAR(150) NOT NULL,
    explanation TEXT NOT NULL,
    education_why TEXT,
    FOREIGN KEY (session_id) REFERENCES consultation_sessions(session_id) ON DELETE CASCADE
);
```

---

## 6. Flutter Frontend Architecture & Design Tokens

### Luxury Design Tokens:
```dart
import 'package:flutter/material.dart';

class VelaColors {
  // Luxury Light Canvas
  static const Color creamBg      = Color(0xFFFAF8F5);
  static const Color cardWhite    = Color(0xFFFFFFFF);
  static const Color surfaceWarm  = Color(0xFFF3EFEA);

  // Warm Gold Accents
  static const Color goldAccent   = Color(0xFFB89358);
  static const Color goldLight    = Color(0xFFDFCA9E);
  static const Color goldDark     = Color(0xFF8F6E36);

  // Obsidian Typography
  static const Color obsidianText = Color(0xFF1C1917);
  static const Color textMuted    = Color(0xFF6B6560);
  static const Color textLight    = Color(0xFF9E9790);

  // Semantic Status
  static const Color alertAmber   = Color(0xFFD97706);
  static const Color dangerRose   = Color(0xFFE11D48);
  static const Color successSage  = Color(0xFF15803D);
  static const Color borderLight  = Color(0xFFE7E1D8);
}
```

### The 10 Consultation Flow Screens:
```
Screen 01: ConsultationStartScreen        (Service Scope, Guest Lookup, Language)
Screen 02: ClientVisionScreen             (Transformation Slider, Feelings, Dealbreakers)
Screen 03: InspirationUploadScreen        (Photo Gallery + Liked/Disliked Tagging)
Screen 04: LifestyleHabitsScreen          (Ponytail Height/Tie-back, Morning Minutes)
Screen 05: HairHistoryScreen              (24-Month Box Dye, Bleach, Henna Timeline)
Screen 06: ProfessionalAssessmentScreen   (Hands-on Elasticity 1-5, Porosity, Scalp)
Screen 07: ClarityAnalysisScreen          (AI Reality Engine, Conflict Cards, Overrides)
Screen 08: SharedSummaryScreen            (Collaborative Mutual Agreement Card)
Screen 09: ConfidenceSignoffScreen        (Dual 5-Star Confidence + Digital Signatures)
Screen 10: PilotDashboardScreen           (Salon Analytics, Student Grading, Redo Rates)
```

---

## 7. Phased Implementation Roadmap

### Sprint 1: Foundation & Security Setup (Weeks 1–2)
* Configure Spring Boot 3.3 with Java 17, Spring Security 6, JWT, and Redis token store.
* Set up MySQL 8 database schema and Liquibase / Hibernate entity mapping.
* Build authentication endpoints (`/auth/login`, `/auth/refresh-token`, `/auth/otp`).
* Initialize Flutter project with Riverpod, Dio HTTP interceptors, and `VelaColors`.

### Sprint 2: Client Consultation Intake Flow (Weeks 3–4)
* Build Screen 01 (Start), Screen 02 (Vision), Screen 03 (Inspiration), Screen 04 (Lifestyle), Screen 05 (Chemical History).
* Implement multi-photo upload to S3 / Cloud Storage with element tagging.
* Store draft consultation sessions with real-time autosave in MySQL.

### Sprint 3: Tactile Diagnostic & AI Clarity Engine (Weeks 5–6)
* Build Screen 06 (Stylist Tactile Assessment with Elasticity 1–5 slider).
* Implement `ClarityAiService` in Spring Boot integrating Claude 3.5 Sonnet / GPT-4o.
* Build Screen 07 (Clarity Feasibility Ring, Conflict Cards, and Pathway Overrides).
* Add Student "Why AI Flagged" educational tooltips.

### Sprint 4: Collaborative Summary, Sign-off & Pilot Dashboard (Weeks 7–8)
* Build Screen 08 (Shared Summary Card) and Screen 09 (Mutual 5-Star Confidence & Canvas Signatures).
* Implement Session Locking (locks record from chemical edits once signed).
* Build Screen 10 (Salon Manager Pilot Dashboard with Clarity Index trends & student grading).
* End-to-end load testing for 10,000 users with Apache JMeter / Locust.
