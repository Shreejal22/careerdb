package com.careerdb;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles({"test", "generate"})
@Testcontainers
class SyntheticGeneratorTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16")
                    .asCompatibleSubstituteFor("postgres")
    );

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void testMassExodusPatternIsRecoverable() {
        String exodusCompanyId = jdbcTemplate.queryForObject(
                "SELECT id FROM company WHERE canonical_name = 'Aranya Technologies'",
                String.class
        );
        assertThat(exodusCompanyId).isNotNull();

        List<Map<String, Object>> exits = jdbcTemplate.queryForList(
                "SELECT " +
                        "  EXTRACT(YEAR FROM end_date) as year, " +
                        "  EXTRACT(QUARTER FROM end_date) as quarter, " +
                        "  COUNT(*) as exit_count " +
                        "FROM employment " +
                        "WHERE company_id = ?::uuid AND end_date IS NOT NULL " +
                        "GROUP BY year, quarter " +
                        "ORDER BY year, quarter",
                exodusCompanyId
        );

        assertThat(exits).isNotEmpty();

        BigDecimal exodusYear = BigDecimal.valueOf(2022);
        BigDecimal exodusQuarter = BigDecimal.valueOf(3);

        Map<String, Object> exodusData = exits.stream()
                .filter(row -> exodusYear.equals(row.get("year")) && exodusQuarter.equals(row.get("quarter")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Exodus quarter not found"));

        long exodusExitCount = ((Number) exodusData.get("exit_count")).longValue();

        List<Long> otherQuartersExits = exits.stream()
                .filter(row -> !(exodusYear.equals(row.get("year")) && exodusQuarter.equals(row.get("quarter"))))
                .map(row -> ((Number) row.get("exit_count")).longValue())
                .toList();

        double avgOtherExits = otherQuartersExits.stream()
                .mapToLong(Long::longValue)
                .average()
                .orElse(1.0);

        assertThat((double) exodusExitCount)
                .as("Exodus quarter (Q3 2022) should have at least 2x the exits of other quarters")
                .isGreaterThanOrEqualTo(avgOtherExits * 2.0);
    }

    @Test
    void testStintDatesAreValidAndObservationEndRespected() {
        // (1) Every employment has end_date >= start_date
        Integer invalidDatesCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM employment WHERE end_date IS NOT NULL AND end_date < start_date",
                Integer.class
        );
        assertThat(invalidDatesCount).isEqualTo(0);

        // (1) No stint after observation end (2026-10-31)
        Integer afterObservationEnd = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM employment WHERE start_date > '2026-10-31'::date OR (end_date IS NOT NULL AND end_date > '2026-10-31'::date)",
                Integer.class
        );
        assertThat(afterObservationEnd).isEqualTo(0);

        // At most 1 open stint per person
        List<Map<String, Object>> multiOpenStints = jdbcTemplate.queryForList(
                "SELECT person_id, COUNT(*) as cnt FROM employment WHERE end_date IS NULL GROUP BY person_id HAVING COUNT(*) > 1"
        );
        assertThat(multiOpenStints).isEmpty();
    }

    @Test
    void testCompanyNamesHaveNoNumbersAndNoSharedPrefixAcrossArchetype() {
        // (6) No numbers in any company name
        Integer companiesWithDigits = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company WHERE canonical_name ~ '[0-9]'",
                Integer.class
        );
        assertThat(companiesWithDigits).isEqualTo(0);

        // (6) No shared prefix across a whole archetype (multiple distinct first words in IT_SERVICES)
        Integer distinctPrefixes = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT split_part(canonical_name, ' ', 1)) FROM company WHERE industry = 'IT_SERVICES'",
                Integer.class
        );
        assertThat(distinctPrefixes).isGreaterThan(1);
    }

    @Test
    void testPlantedPatternsWrittenToDatabase() {
        // (7) Verify planted_pattern rows exist
        List<String> patternTypes = jdbcTemplate.queryForList(
                "SELECT DISTINCT pattern_type FROM planted_pattern ORDER BY pattern_type",
                String.class
        );
        assertThat(patternTypes).contains(
                "FAST_PROMOTION",
                "HIGH_BOOMERANG",
                "HIRING_BOOM",
                "MASS_EXODUS",
                "SLOW_PROMOTION",
                "TALENT_FLOW"
        );
    }

    @Test
    void testTitleVariantsAreApplied() {
        // (7) Verify raw_title variants differ from canonical role name
        Integer variantCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM employment e JOIN role_canonical r ON e.role_id = r.id WHERE e.raw_title <> r.name",
                Integer.class
        );
        assertThat(variantCount).isGreaterThan(0);
    }

    @Test
    void testEntryCohortsDistributedAcrossYears() {
        // (3) Start dates are distributed across simulation years
        Integer distinctYears = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT EXTRACT(YEAR FROM start_date)) FROM employment",
                Integer.class
        );
        assertThat(distinctYears).isGreaterThanOrEqualTo(5);
    }

    @Test
    void testUniquePartialIndexPreventsDuplicates() {
        // (Guard & Index) Unique partial index on company(normalized_name) WHERE is_synthetic
        org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbcTemplate.execute(
                        "INSERT INTO company (id, canonical_name, normalized_name, industry, is_synthetic) " +
                                "VALUES (gen_random_uuid(), 'Aranya Technologies', 'aranya technologies', 'IT_SERVICES', true)"
                )
        );
    }
}