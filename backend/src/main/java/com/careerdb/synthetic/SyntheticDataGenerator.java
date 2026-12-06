package com.careerdb.synthetic;

import com.careerdb.common.CompanyNameNormalizer;
import com.careerdb.company.Company;
import com.careerdb.role.RoleCanonical;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Component
@Profile("generate")
public class SyntheticDataGenerator implements CommandLineRunner {

    private static final Map<String, List<String>> ARCHETYPE_ROOTS = Map.of(
            "IT_SERVICES", List.of(
                    "Kaveri", "Vayu", "Indus", "Bhasha", "Sahasra", "Pratham", "Trisul", "Nalanda",
                    "Dakshin", "Surya", "Ganga", "Vedant", "Zenith", "Cybersoft", "Astra", "Chetak",
                    "Eklavya", "Garuda", "Kalyan", "Mandala", "Neev", "Param", "Sankalp", "Tarang",
                    "Utkarsh", "Vistara", "Yantra", "Ananta", "Bodhi", "Chaitanya", "Dhruva", "Gitanjali",
                    "Himadri", "Ila", "Jaladhi", "Kavya", "Lekha", "Maitri", "Navya", "Ojas",
                    "Pavan", "Rishi", "Samarth", "Tejas", "Uday", "Varun", "Veda", "Yukti"
            ),
            "CONSULTING", List.of(
                    "Corvane", "Brightwell", "Valora", "Sterling", "Altis", "Beacon", "Crestview",
                    "Vanguard", "Stratum", "Aegis", "Clarion", "Integra", "Apex", "Merit",
                    "Nexus", "Optima", "Pinnacle", "Prism", "Sovereign", "Summit", "Venture",
                    "Veritas", "Accord", "Bespoke", "Catalyst", "Empiric", "Frontier", "Insight",
                    "Northstar", "Paladin", "Ascent", "Omnia", "Zenith", "Novus", "Credence"
            ),
            "PRODUCT", List.of(
                    "Cerebro", "Vector", "Silico", "Anvil", "Tensor", "Pulse", "Kernel", "Synapse",
                    "Quantum", "Vertex", "Hyperion", "Cobalt", "Nexus", "Cipher", "Dynamo",
                    "Helios", "Infinitum", "Krypton", "Lattice", "Matrix", "Neutron", "Omni",
                    "Photon", "Quark", "Radiant", "Strata", "Titan", "Vortex", "Zion", "Axiom",
                    "Prism", "Apex", "Signal", "Echo", "Aegis", "Horizon", "Orbit", "Spectra"
            ),
            "FINTECH", List.of(
                    "Rupee", "Mudra", "Paisa", "Kuber", "Dhan", "Coin", "Nivesh", "Khata",
                    "Laxmi", "Vitta", "Arth", "Sampatti", "Rashi", "Kosh", "Byaj", "Sikka",
                    "Chit", "Hundi", "Vyapaar", "Rin", "Saral", "Suvidha", "Labh", "Dhana",
                    "Gullak", "Batua", "Koshika", "Nidhi", "Samriddhi", "Swarna", "Kripa"
            ),
            "ECOMMERCE", List.of(
                    "Mandi", "Bharat", "Shop", "Desi", "Dukaan", "Haat", "Bazaar", "Cart",
                    "Gali", "Nagari", "Vyapar", "Kiranastore", "Melacart", "Gramin", "Pheri",
                    "Shopsutra", "ApnaStore", "Bachat", "Rojgar", "Sasta", "Swayam", "Anokhi",
                    "BazaarHub", "Kirana", "DesiBazaar", "GramStore", "BachatGhar"
            ),
            "FOOD_DELIVERY", List.of(
                    "Food", "Crave", "Meal", "Bite", "Hunger", "Daily", "Munch", "Tiffin",
                    "Rasoi", "Swad", "Zaika", "Dhaba", "Bhojan", "Khaana", "Pakwan", "Chatori",
                    "Garam", "Zesty", "Snack", "Feast", "Chulha", "Chutney", "Chaska", "Masala",
                    "Tadka", "Curry", "Biryani", "Lassi", "Roti", "Thali"
            ),
            "HARDWARE", List.of(
                    "Micro", "Silicon", "Opto", "Electro", "Nano", "Circuit", "Semicon", "Wave",
                    "Board", "Logic", "Chip", "Sensor", "Device", "Core", "Die", "Fab",
                    "Diode", "Transistor", "Relay", "Ferrite", "Inductor", "Resistor", "Capacitor",
                    "Quartz", "Photonics", "Laser", "SolidState", "Wafer", "Foundry", "Thermal"
            )
    );

    private static final Map<String, List<String>> ARCHETYPE_SUFFIXES = Map.of(
            "IT_SERVICES", List.of(
                    "Digital", "Infotech", "Services", "Solutions", "Technologies", "Systems",
                    "Networks", "Software", "Tech", "Innovations", "Enterprises", "Computing",
                    "Global Services", "Consultancy", "Data Systems"
            ),
            "CONSULTING", List.of(
                    "Advisory", "Consulting", "Partners", "Associates", "Group", "Global",
                    "Strategy", "Management", "Worldwide", "International", "Solutions",
                    "Advisors", "Consultants", "Management Consulting"
            ),
            "PRODUCT", List.of(
                    "Labs", "Dynamics", "Systems", "Software", "Technologies", "Platforms",
                    "Engines", "Works", "Interactive", "Intelligence", "Robotics", "Analytics",
                    "Applications", "Networks", "Stack"
            ),
            "FINTECH", List.of(
                    "Pay", "Rail", "Flow", "Setu", "Finance", "Track", "Plus", "Capital",
                    "Pe", "Money", "Wallet", "Credit", "Lending", "Desk", "Secure"
            ),
            "ECOMMERCE", List.of(
                    "Hive", "Cart", "Mart", "Setu", "Deals", "Online", "Express", "Direct",
                    "Retail", "Zone", "Market", "Store", "Network", "Hub", "Club"
            ),
            "FOOD_DELIVERY", List.of(
                    "Loom", "Kart", "Jet", "Box", "Fleet", "Drop", "Run", "Express",
                    "Dine", "Eats", "Bites", "Kitchen", "Fresh", "Serve", "Dash"
            ),
            "HARDWARE", List.of(
                    "Devices", "Instruments", "Computing", "Dynamics", "Electronics", "Micro",
                    "Hardware", "Circuits", "Components", "Systems", "Solutions"
            )
    );

    private static final Map<String, Map<Integer, List<String>>> FAMILY_TITLE_VARIANTS = Map.of(
            "Engineering", Map.of(
                    1, List.of("Junior Engineer", "Jr. Software Engineer", "Associate Software Engineer", "SDE-1", "Software Engineer Trainee", "Graduate Engineer Trainee"),
                    2, List.of("Software Engineer", "SDE-1", "Software Development Engineer", "Member of Technical Staff"),
                    3, List.of("Senior Engineer", "Sr. Software Engineer", "SDE-2", "Senior Software Developer", "Senior MTS"),
                    4, List.of("Lead Engineer", "Tech Lead", "Staff Software Engineer", "SDE-3", "Principal Member of Technical Staff"),
                    5, List.of("Principal Engineer", "Staff Engineer", "Director of Engineering", "Engineering Architect", "Distinguished Engineer")
            ),
            "Data", Map.of(
                    1, List.of("Junior Data Analyst", "Data Analyst", "Associate Data Scientist"),
                    2, List.of("Data Scientist", "ML Engineer", "Analytics Engineer"),
                    3, List.of("Senior Data Scientist", "Sr. ML Engineer", "Senior Analytics Engineer"),
                    4, List.of("Lead Data Scientist", "Staff Data Scientist", "Data Science Lead"),
                    5, List.of("Principal Data Scientist", "Head of Data Science", "Director of Data")
            ),
            "Product", Map.of(
                    1, List.of("Associate Product Manager", "APM", "Junior Product Analyst"),
                    2, List.of("Product Manager", "PM", "Technical Product Manager"),
                    3, List.of("Senior Product Manager", "Sr. PM", "Senior Technical PM"),
                    4, List.of("Lead Product Manager", "Group Product Manager", "Principal PM"),
                    5, List.of("VP of Product", "Director of Product", "Head of Product")
            )
    );

    private final GeneratorProperties props;
    private final NameNoiseService noiseService;
    private final JdbcTemplate jdbcTemplate;

    private final Random careerRandom;
    private final Random samplingRandom;

    private final Map<Company, Double> companyGrowthRates = new HashMap<>();
    private final Map<Company, Double> companyBaseWeights = new HashMap<>();

    public SyntheticDataGenerator(GeneratorProperties props, NameNoiseService noiseService, JdbcTemplate jdbcTemplate) {
        this.props = props;
        this.noiseService = noiseService;
        this.jdbcTemplate = jdbcTemplate;
        this.careerRandom = new Random(props.getRandomSeed() ^ 0x9E3779B9L);
        this.samplingRandom = new Random(props.getRandomSeed() ^ 0x2545F491L);
    }

    @Override
    @Transactional
    public void run(String... args) {
        System.out.println("Starting Synthetic Data Generation...");
        long start = System.currentTimeMillis();

        // Guard against duplicate execution without explicit reset flag
        boolean hasResetArg = (args != null && Arrays.asList(args).contains("--reset")) || props.isReset();
        Integer existingCompanyCount = jdbcTemplate.queryForObject("SELECT count(*) FROM company", Integer.class);
        if (existingCompanyCount != null && existingCompanyCount > 0) {
            if (!hasResetArg) {
                throw new IllegalStateException("Synthetic data generation aborted: 'company' table already contains data ("
                        + existingCompanyCount + " rows). Run with --reset flag or set generator.reset=true to truncate existing data.");
            }
            System.out.println("Reset flag detected. Truncating existing tables...");
            jdbcTemplate.execute("TRUNCATE TABLE synthetic_truth, planted_pattern, employment, company_alias, person, company, role_canonical CASCADE");
        }

        // 1. Create and save Companies & Roles
        List<Company> companies = createCompanies();
        List<RoleCanonical> roles = createRoles();
        saveCompaniesToDb(companies);
        saveRolesToDb(roles);

        Map<String, Company> patternCompanies = findPatternCompanies(companies);

        // (7) Save Planted Patterns
        savePlantedPatternsToDb(patternCompanies);

        // 2. Create and save Persons
        List<UUID> personIds = new ArrayList<>();
        for (int i = 0; i < props.getPersonCount(); i++) {
            personIds.add(UUID.randomUUID());
        }
        savePersonsToDb(personIds);

        // 3. Simulate Careers
        List<EmploymentRecord> allEmployments = new ArrayList<>();
        List<GroundTruthRecord> allGroundTruth = new ArrayList<>();

        for (UUID personId : personIds) {
            simulateCareer(personId, companies, roles, patternCompanies, allEmployments, allGroundTruth);
        }

        // 4. Save Employments and Ground Truth
        saveEmploymentsToDb(allEmployments);
        saveGroundTruthToDb(allGroundTruth);

        System.out.println("Data Generation Complete in " + (System.currentTimeMillis() - start) + "ms.");

        System.out.println("Refreshing materialized views...");
        jdbcTemplate.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY mv_company_stint"); // <-- ADD THIS
        jdbcTemplate.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY mv_monthly_headcount");
        jdbcTemplate.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY mv_monthly_hires_exits");
        jdbcTemplate.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY mv_company_transitions");
        jdbcTemplate.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY mv_tenure_boomerang");
        jdbcTemplate.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY mv_role_transitions");

    }

    // --- COMPANY GENERATION ---

    private List<Company> createCompanies() {
        List<Company> companies = new ArrayList<>();
        // 1. Create the 7 explicit pattern companies first
        companies.add(createPatternCompany(props.getPatterns().getExodusCompanyName(), "IT_SERVICES"));
        companies.add(createPatternCompany(props.getPatterns().getSlowPromotionCompanyName(), "IT_SERVICES"));
        companies.add(createPatternCompany(props.getPatterns().getFastPromotionCompanyName(), "CONSULTING"));
        companies.add(createPatternCompany(props.getPatterns().getBoomCompanyName(), "FOOD_DELIVERY"));
        companies.add(createPatternCompany(props.getPatterns().getHighBoomerangCompanyName(), "FINTECH"));
        companies.add(createPatternCompany(props.getPatterns().getTalentFlowFrom(), "FOOD_DELIVERY"));
        companies.add(createPatternCompany(props.getPatterns().getTalentFlowTo(), "FOOD_DELIVERY"));

        Set<String> usedNames = new HashSet<>();
        for (Company c : companies) {
            usedNames.add(c.getNormalizedName());
        }

        // 2. (6) Fill the rest using per-archetype word lists (no numbers, no shared prefix across whole archetype)
        int remaining = props.getCompanyCount() - companies.size();
        for (int i = 0; i < remaining; i++) {
            String archetype = WeightedRandomSelector.pick(props.getArchetypes().getDistribution(), samplingRandom);
            List<String> roots = ARCHETYPE_ROOTS.getOrDefault(archetype, List.of("Zenith"));
            List<String> suffixes = ARCHETYPE_SUFFIXES.getOrDefault(archetype, List.of("Technologies"));

            String name;
            String normalized;
            int attempts = 0;
            do {
                String root = roots.get(samplingRandom.nextInt(roots.size()));
                String suffix = suffixes.get(samplingRandom.nextInt(suffixes.size()));
                name = root + " " + suffix;
                normalized = CompanyNameNormalizer.normalize(name);
                attempts++;
                if (attempts > 500) {
                    String root2 = roots.get(samplingRandom.nextInt(roots.size()));
                    name = root + " " + root2 + " " + suffix;
                    normalized = CompanyNameNormalizer.normalize(name);
                }
            } while (usedNames.contains(normalized));

            usedNames.add(normalized);

            Company c = new Company();
            c.setId(UUID.randomUUID());
            c.setCanonicalName(name);
            c.setNormalizedName(normalized);
            c.setIndustry(archetype);
            c.setSynthetic(true);
            companies.add(c);
        }

        // (3) Per-company net headcount growth from assumptions.md Section 4
        for (Company c : companies) {
            GeneratorProperties.GrowthRange range = props.getGrowth().getRanges().get(c.getIndustry());
            double growthRate = 0.0;
            if (range != null) {
                growthRate = range.getMin() + samplingRandom.nextDouble() * (range.getMax() - range.getMin());
            }
            companyGrowthRates.put(c, growthRate);

            double archetypeShare = props.getArchetypes().getDistribution().getOrDefault(c.getIndustry(), 0.1);
            double baseWeight = Math.max(0.1, archetypeShare * (1.0 + growthRate));
            companyBaseWeights.put(c, baseWeight);
        }

        return companies;
    }

    private Company createPatternCompany(String name, String archetype) {
        Company c = new Company();
        c.setId(UUID.randomUUID());
        c.setCanonicalName(name);
        c.setNormalizedName(CompanyNameNormalizer.normalize(name));
        c.setIndustry(archetype);
        c.setSynthetic(true);
        return c;
    }

    private Map<String, Company> findPatternCompanies(List<Company> companies) {
        Map<String, Company> map = new HashMap<>();
        for (Company c : companies) {
            String name = c.getCanonicalName();
            if (name.equals(props.getPatterns().getExodusCompanyName())) map.put("exodus", c);
            if (name.equals(props.getPatterns().getBoomCompanyName())) map.put("boom", c);
            if (name.equals(props.getPatterns().getHighBoomerangCompanyName())) map.put("boomerang", c);
            if (name.equals(props.getPatterns().getFastPromotionCompanyName())) map.put("fast", c);
            if (name.equals(props.getPatterns().getSlowPromotionCompanyName())) map.put("slow", c);
            if (name.equals(props.getPatterns().getTalentFlowFrom())) map.put("talentFrom", c);
            if (name.equals(props.getPatterns().getTalentFlowTo())) map.put("talentTo", c);
        }
        return map;
    }

    private List<RoleCanonical> createRoles() {
        List<RoleCanonical> roles = new ArrayList<>();
        Map<String, String[]> ladders = Map.of(
                "Engineering", new String[]{"Junior Engineer", "Engineer", "Senior Engineer", "Lead Engineer", "Principal Engineer"},
                "Data", new String[]{"Junior Data Analyst", "Data Scientist", "Senior Data Scientist", "Lead Data Scientist", "Principal Data Scientist"},
                "Product", new String[]{"Associate Product Manager", "Product Manager", "Senior Product Manager", "Lead Product Manager", "VP of Product"}
        );

        for (Map.Entry<String, String[]> entry : ladders.entrySet()) {
            String family = entry.getKey();
            String[] titles = entry.getValue();
            for (int i = 0; i < titles.length; i++) {
                RoleCanonical r = new RoleCanonical();
                r.setId(UUID.randomUUID());
                r.setName(titles[i]);
                r.setFamily(family);
                r.setLevel(i + 1);
                roles.add(r);
            }
        }
        return roles;
    }

    // --- (7) PLANTED PATTERNS ---

    private void savePlantedPatternsToDb(Map<String, Company> patternCompanies) {
        String sql = "INSERT INTO planted_pattern (id, pattern_type, company_id, params) VALUES (?, ?, ?, ?::jsonb)";
        List<Object[]> batch = new ArrayList<>();

        Company exodusCo = patternCompanies.get("exodus");
        if (exodusCo != null) {
            String params = String.format(Locale.US, "{\"quarter\": %d, \"year\": %d, \"multiplier\": %.1f}",
                    props.getPatterns().getExodusQuarter(), props.getPatterns().getExodusYear(), props.getAttrition().getExodusMultiplier());
            batch.add(new Object[]{UUID.randomUUID(), "MASS_EXODUS", exodusCo.getId(), params});
        }

        Company slowCo = patternCompanies.get("slow");
        if (slowCo != null) {
            String params = String.format(Locale.US, "{\"multiplier\": %.2f}", props.getPromotion().getSlowMultiplier());
            batch.add(new Object[]{UUID.randomUUID(), "SLOW_PROMOTION", slowCo.getId(), params});
        }

        Company fastCo = patternCompanies.get("fast");
        if (fastCo != null) {
            String params = String.format(Locale.US, "{\"multiplier\": %.2f}", props.getPromotion().getFastMultiplier());
            batch.add(new Object[]{UUID.randomUUID(), "FAST_PROMOTION", fastCo.getId(), params});
        }

        Company boomCo = patternCompanies.get("boom");
        if (boomCo != null) {
            String params = String.format(Locale.US, "{\"year\": %d, \"multiplier\": %.1f}",
                    props.getPatterns().getBoomYear(), props.getJobChange().getHiringBoomBoost());
            batch.add(new Object[]{UUID.randomUUID(), "HIRING_BOOM", boomCo.getId(), params});
        }

        Company boomerangCo = patternCompanies.get("boomerang");
        if (boomerangCo != null) {
            String params = String.format(Locale.US, "{\"return_probability\": %.2f}", props.getJobChange().getBoomerangHigh());
            batch.add(new Object[]{UUID.randomUUID(), "HIGH_BOOMERANG", boomerangCo.getId(), params});
        }

        Company talentFrom = patternCompanies.get("talentFrom");
        Company talentTo = patternCompanies.get("talentTo");
        if (talentFrom != null && talentTo != null) {
            String params = String.format(Locale.US, "{\"destination_company_id\": \"%s\", \"multiplier\": %.1f}",
                    talentTo.getId().toString(), props.getJobChange().getTalentFlowBoost());
            batch.add(new Object[]{UUID.randomUUID(), "TALENT_FLOW", talentFrom.getId(), params});
        }

        jdbcTemplate.batchUpdate(sql, batch);
    }

    // --- CAREER SIMULATION ---

    private void simulateCareer(UUID personId, List<Company> companies, List<RoleCanonical> roles,
                                Map<String, Company> patterns,
                                List<EmploymentRecord> outEmployments, List<GroundTruthRecord> outTruth) {

        boolean isFresher = samplingRandom.nextDouble() < props.getPersonBudget().getFresherShare();

        LocalDate currentDate;
        int currentLevel;
        Company currentCompany;
        RoleCanonical currentRole;

        // (3) Yearly entry cohorts, joining-month weights, lateral hires, and per-company growth
        if (isFresher) {
            int startYear = props.getSimulationStart().getYear();
            int endYear = props.getObservationEnd().getYear();
            int entryYear = startYear + samplingRandom.nextInt(endYear - startYear + 1);
            int entryMonth = pickFresherJoiningMonth();

            LocalDate entryDate = LocalDate.of(entryYear, entryMonth, 1);
            if (entryDate.isAfter(props.getObservationEnd())) {
                entryDate = LocalDate.of(entryYear, props.getObservationEnd().getMonthValue(), 1);
            }
            if (entryDate.isBefore(props.getSimulationStart())) {
                entryDate = props.getSimulationStart();
            }

            currentDate = entryDate;
            currentLevel = 1;
            currentCompany = pickCandidateCompany(companies, null, patterns, currentDate);
        } else {
            long totalMonths = ChronoUnit.MONTHS.between(props.getSimulationStart(), props.getObservationEnd());
            currentDate = props.getSimulationStart()
                    .plusMonths(samplingRandom.nextInt((int) Math.max(1, totalMonths)))
                    .withDayOfMonth(1);
            currentLevel = 2 + samplingRandom.nextInt(3);
            currentCompany = pickCandidateCompany(companies, null, patterns, currentDate);
        }

        String currentFamily = pickInitialRoleFamily(currentCompany.getIndustry());

        // (1) Track stintStart so every employment has end_date >= start_date
        LocalDate stintStart = currentDate;

        // (5) Track past company history with last exit date (includes first company upon its exit)
        Map<Company, LocalDate> pastCompanyExits = new LinkedHashMap<>();
        boolean leftDataset = false;
        int safetyCounter = 0;

        while (currentDate.isBefore(props.getObservationEnd())) {
            safetyCounter++;
            if (safetyCounter > 2000) {
                throw new IllegalStateException("Infinite loop detected for person " + personId + " on date " + currentDate);
            }

            currentRole = findRoleByFamilyAndLevel(roles, currentFamily, currentLevel);

            // (2) Monthly hazard with exodus multiplier and capped probability
            double monthlyExitProb = calculateMonthlyExitProb(currentCompany, currentLevel, currentDate, patterns);

            if (careerRandom.nextDouble() < monthlyExitProb) {
                // --- THEY EXIT ---
                LocalDate endDate = currentDate.plusMonths(1).minusDays(1);
                if (endDate.isAfter(props.getObservationEnd())) {
                    endDate = props.getObservationEnd();
                }
                if (endDate.isBefore(stintStart)) {
                    endDate = stintStart;
                }

                recordEmployment(personId, currentCompany, currentRole, stintStart, endDate, outEmployments, outTruth);

                // Record exit date for this company so it is available for future boomerang checks
                pastCompanyExits.put(currentCompany, endDate);

                // (1) If leaving the dataset, exit immediately with NO subsequent open stint
                if (samplingRandom.nextDouble() < props.getJobChange().getLeaveDatasetProbability()) {
                    leftDataset = true;
                    break;
                }

                // Gap between jobs: 0 to 3 months
                int minGap = props.getJobChange().getMinGapMonths();
                int maxGap = props.getJobChange().getMaxGapMonths();
                int gapMonths = minGap + samplingRandom.nextInt(maxGap - minGap + 1);

                LocalDate nextJoiningDate = endDate.plusDays(1).plusMonths(gapMonths).withDayOfMonth(1);

                // (1) Do not start any stint at or after observation end
                if (!nextJoiningDate.isBefore(props.getObservationEnd())) {
                    break;
                }

                // (5) Boomerang evaluation: check eligible past companies (min 6 months away)
                Company nextCompany = null;
                boolean isBoomerang = false;

                List<Company> eligibleBoomerang = new ArrayList<>();
                for (Map.Entry<Company, LocalDate> entry : pastCompanyExits.entrySet()) {
                    Company pastCo = entry.getKey();
                    LocalDate exitDate = entry.getValue();
                    if (!pastCo.equals(currentCompany)) {
                        long monthsAway = ChronoUnit.MONTHS.between(exitDate, nextJoiningDate);
                        if (monthsAway >= props.getJobChange().getMinReturnMonths()) {
                            eligibleBoomerang.add(pastCo);
                        }
                    }
                }

                for (Company cand : eligibleBoomerang) {
                    double returnProb = cand.equals(patterns.get("boomerang"))
                            ? props.getJobChange().getBoomerangHigh()
                            : props.getJobChange().getBoomerangBaseline();

                    if (samplingRandom.nextDouble() < returnProb) {
                        nextCompany = cand;
                        isBoomerang = true;
                        break;
                    }
                }

                if (isBoomerang) {
                    // Boomerang: return at previous level or one higher (capped at 5)
                    if (samplingRandom.nextDouble() < props.getJobChange().getReturnLevelUpProb()) {
                        currentLevel = Math.min(5, currentLevel + 1);
                    }
                } else {
                    // (4) Regular job change: candidate company selection depends on candidate and joining date
                    nextCompany = pickCandidateCompany(companies, currentCompany, patterns, nextJoiningDate);
                    if (samplingRandom.nextDouble() < 0.20) {
                        currentLevel = Math.min(5, currentLevel + 1);
                    }
                    currentFamily = maybePivotRoleFamily(currentFamily, currentLevel, nextCompany.getIndustry());
                }

                currentCompany = nextCompany;
                currentDate = nextJoiningDate;
                stintStart = nextJoiningDate;

            } else {
                // --- THEY STAY ---
                boolean isPromoted = careerRandom.nextDouble() < getMonthlyPromotionProb(currentLevel, currentCompany, patterns);

                if (isPromoted && currentLevel < 5 && currentDate.isAfter(stintStart)) {
                    LocalDate endDate = currentDate.minusDays(1);
                    if (endDate.isBefore(stintStart)) {
                        endDate = stintStart;
                    }
                    recordEmployment(personId, currentCompany, currentRole, stintStart, endDate, outEmployments, outTruth);

                    currentLevel++;
                    stintStart = currentDate;
                }

                currentDate = currentDate.plusMonths(1);
            }
        }

        // (1) Open stint: only record if the person hasn't left the dataset and stintStart is before observation end
        if (!leftDataset && stintStart.isBefore(props.getObservationEnd())) {
            currentRole = findRoleByFamilyAndLevel(roles, currentFamily, currentLevel);
            recordEmployment(personId, currentCompany, currentRole, stintStart, null, outEmployments, outTruth);
        }
    }

    // --- HELPER METHODS ---

    private int pickFresherJoiningMonth() {
        Map<Integer, Double> weights = props.getCohort().getMonthWeights();
        return WeightedRandomSelector.pick(weights, samplingRandom);
    }

    private double calculateMonthlyExitProb(Company company, int level, LocalDate date, Map<String, Company> patterns) {
        double annualRate = props.getArchetypes().getAnnualAttrition().getOrDefault(company.getIndustry(), 0.15);

        if (date.getYear() >= props.getAttrition().getMarketSpike().getFromYear() &&
                date.getYear() <= props.getAttrition().getMarketSpike().getToYear()) {
            annualRate *= props.getAttrition().getMarketSpike().getMultiplier();
        }

        double levelMultiplier = level <= 2 ? props.getAttrition().getJuniorMultiplier() :
                level >= 4 ? props.getAttrition().getSeniorMultiplier() :
                        props.getAttrition().getMidMultiplier();
        annualRate *= levelMultiplier;

        // Monthly exit hazard = 1 - (1 - annualRate)^(1/12)
        double monthlyHazard = 1.0 - Math.pow(1.0 - Math.min(0.9999, annualRate), 1.0 / 12.0);

        // (2) Apply exodus multiplier to monthly exit hazard
        if (company.equals(patterns.get("exodus")) &&
                date.getYear() == props.getPatterns().getExodusYear() &&
                date.getMonthValue() >= (props.getPatterns().getExodusQuarter() - 1) * 3 + 1 &&
                date.getMonthValue() <= props.getPatterns().getExodusQuarter() * 3) {
            monthlyHazard *= props.getAttrition().getExodusMultiplier();
        }

        // Cap probabilities
        return Math.min(1.0, Math.max(0.0, monthlyHazard));
    }

    private double getMonthlyPromotionProb(int level, Company company, Map<String, Company> patterns) {
        double years = props.getPromotion().getYearsToNextLevel().getOrDefault(level, 5.0);
        if (company.equals(patterns.get("fast"))) years *= props.getPromotion().getFastMultiplier();
        if (company.equals(patterns.get("slow"))) years *= props.getPromotion().getSlowMultiplier();
        return 1.0 / (years * 12);
    }

    private Company pickCandidateCompany(List<Company> companies, Company currentCompany,
                                         Map<String, Company> patterns, LocalDate joiningDate) {
        Map<Company, Double> weights = new LinkedHashMap<>();
        for (Company c : companies) {
            if (c.equals(currentCompany)) continue;

            double weight = companyBaseWeights.getOrDefault(c, 1.0);

            // (4) Talent-flow boost: candidate company is talentTo when leaving talentFrom
            if (currentCompany != null &&
                    currentCompany.equals(patterns.get("talentFrom")) &&
                    c.equals(patterns.get("talentTo"))) {
                weight *= props.getJobChange().getTalentFlowBoost();
            }

            // (4) Hiring boom boost: candidate company is boomCompany during boomYear
            if (c.equals(patterns.get("boom")) &&
                    joiningDate.getYear() == props.getPatterns().getBoomYear()) {
                weight *= props.getJobChange().getHiringBoomBoost();
            }

            weights.put(c, weight);
        }
        return WeightedRandomSelector.pick(weights, samplingRandom);
    }

    private String pickInitialRoleFamily(String industry) {
        double r = samplingRandom.nextDouble();
        if ("PRODUCT".equals(industry) || "FINTECH".equals(industry) || "ECOMMERCE".equals(industry)) {
            if (r < 0.62) return "Engineering";
            if (r < 0.82) return "Data";
            return "Product";
        }
        if (r < 0.72) return "Engineering";
        if (r < 0.88) return "Data";
        return "Product";
    }

    private String maybePivotRoleFamily(String currentFamily, int level, String nextIndustry) {
        double pivotChance = ("PRODUCT".equals(nextIndustry) || "FINTECH".equals(nextIndustry)) ? 0.18 : 0.10;
        if (level >= 2 && samplingRandom.nextDouble() < pivotChance) {
            return switch (currentFamily) {
                case "Engineering" -> samplingRandom.nextDouble() < 0.55 ? "Product" : "Data";
                case "Data" -> samplingRandom.nextDouble() < 0.60 ? "Engineering" : "Product";
                case "Product" -> samplingRandom.nextDouble() < 0.65 ? "Engineering" : "Data";
                default -> currentFamily;
            };
        }
        return currentFamily;
    }

    private RoleCanonical findRoleByFamilyAndLevel(List<RoleCanonical> roles, String family, int level) {
        return roles.stream()
                .filter(r -> r.getFamily().equals(family) && r.getLevel() == level)
                .findFirst()
                .orElseGet(() -> roles.stream().filter(r -> r.getLevel() == level).findFirst().orElse(roles.get(0)));
    }

    // (7) Title variants
    private String pickTitle(RoleCanonical role) {
        if (samplingRandom.nextDouble() >= 0.40) {
            return role.getName();
        }
        Map<Integer, List<String>> familyMap = FAMILY_TITLE_VARIANTS.get(role.getFamily());
        List<String> variants = familyMap != null ? familyMap.get(role.getLevel()) : null;
        if (variants == null || variants.isEmpty()) {
            return role.getName();
        }
        return variants.get(samplingRandom.nextInt(variants.size()));
    }

    private void recordEmployment(UUID personId, Company company, RoleCanonical role,
                                  LocalDate start, LocalDate end,
                                  List<EmploymentRecord> employments, List<GroundTruthRecord> truth) {
        NoiseResult noise = noiseService.applyNoise(company);
        String rawTitle = pickTitle(role);
        EmploymentRecord rec = new EmploymentRecord(
                UUID.randomUUID(), personId, company.getId(), role.getId(),
                noise.rawText(), rawTitle, start, end
        );
        employments.add(rec);
        truth.add(new GroundTruthRecord(rec.id(), company.getId(), role.getId(), noise.noiseType()));
    }

    // --- BULK INSERTION METHODS ---

    private void saveCompaniesToDb(List<Company> companies) {
        String sql = "INSERT INTO company (id, canonical_name, normalized_name, industry, is_synthetic) VALUES (?, ?, ?, ?, ?)";
        List<Object[]> batch = new ArrayList<>();
        for (Company c : companies) {
            batch.add(new Object[]{c.getId(), c.getCanonicalName(), c.getNormalizedName(), c.getIndustry(), true});
        }
        jdbcTemplate.batchUpdate(sql, batch);

        String aliasSql = "INSERT INTO company_alias (id, company_id, alias_text, normalized_alias, source, status) VALUES (?, ?, ?, ?, ?, ?)";
        List<Object[]> aliasBatch = new ArrayList<>();

        for (Company c : companies) {
            List<String> aliases = props.getNoise().getKnownVariants().get(c.getIndustry());
            if (aliases != null) {
                Set<String> usedAliases = new HashSet<>();
                String canonicalNorm = CompanyNameNormalizer.normalize(c.getCanonicalName());

                for (String alias : aliases) {
                    String raw = noiseService.expandVariantTemplate(alias, c.getCanonicalName());
                    String normalized = CompanyNameNormalizer.normalize(raw);

                    if (normalized.equals(canonicalNorm)) {
                        continue;
                    }
                    if (!usedAliases.add(normalized)) {
                        continue;
                    }
                    aliasBatch.add(new Object[]{UUID.randomUUID(), c.getId(), raw, normalized, "GENERATOR", "APPROVED"});
                }
            }
        }
        jdbcTemplate.batchUpdate(aliasSql, aliasBatch);
    }

    private void saveRolesToDb(List<RoleCanonical> roles) {
        String sql = "INSERT INTO role_canonical (id, name, family, level) VALUES (?, ?, ?, ?)";
        List<Object[]> batch = new ArrayList<>();
        for (RoleCanonical r : roles) {
            batch.add(new Object[]{r.getId(), r.getName(), r.getFamily(), r.getLevel()});
        }
        jdbcTemplate.batchUpdate(sql, batch);
    }

    private void savePersonsToDb(List<UUID> personIds) {
        String sql = "INSERT INTO person (id, is_synthetic, region) VALUES (?, ?, ?)";
        List<Object[]> batch = new ArrayList<>();
        for (UUID id : personIds) {
            batch.add(new Object[]{id, true, "India"});
        }
        jdbcTemplate.batchUpdate(sql, batch);
    }

    private void saveEmploymentsToDb(List<EmploymentRecord> employments) {
        String sql = "INSERT INTO employment (id, person_id, company_id, role_id, raw_company_text, raw_title, start_date, end_date) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        List<Object[]> batch = new ArrayList<>();
        for (EmploymentRecord e : employments) {
            batch.add(new Object[]{
                    e.id(), e.personId(), e.companyId(), e.roleId(),
                    e.rawCompanyText(), e.rawTitle(),
                    Date.valueOf(e.startDate()), e.endDate() != null ? Date.valueOf(e.endDate()) : null
            });
        }
        jdbcTemplate.batchUpdate(sql, batch);
    }

    private void saveGroundTruthToDb(List<GroundTruthRecord> truth) {
        String sql = "INSERT INTO synthetic_truth (employment_id, true_company_id, true_role_id, noise_type) VALUES (?, ?, ?, ?)";
        List<Object[]> batch = new ArrayList<>();
        for (GroundTruthRecord t : truth) {
            batch.add(new Object[]{t.employmentId(), t.trueCompanyId(), t.trueRoleId(), t.noiseType()});
        }
        jdbcTemplate.batchUpdate(sql, batch);
    }

    // --- RECORD CLASSES ---

    private record EmploymentRecord(UUID id, UUID personId, UUID companyId, UUID roleId,
                                    String rawCompanyText, String rawTitle,
                                    LocalDate startDate, LocalDate endDate) {}

    private record GroundTruthRecord(UUID employmentId, UUID trueCompanyId, UUID trueRoleId, String noiseType) {}
}