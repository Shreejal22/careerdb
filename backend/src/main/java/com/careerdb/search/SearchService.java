package com.careerdb.search;

import com.careerdb.common.CompanyNameNormalizer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class SearchService {

    private final JdbcTemplate jdbcTemplate;

    public SearchService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<Map<String, Object>> searchCompanies(String query) {
        String normalizedQuery = CompanyNameNormalizer.normalize(query);
        if (normalizedQuery.isBlank()) {
            return List.of();
        }

        String sql = """
            SELECT
                c.id,
                c.canonical_name,
                c.industry,
                GREATEST(
                    similarity(c.normalized_name, ?),
                    word_similarity(?, c.normalized_name),
                    COALESCE(MAX(similarity(ca.normalized_alias, ?)), 0),
                    COALESCE(MAX(word_similarity(?, ca.normalized_alias)), 0)
                ) AS match_score
            FROM company c
            LEFT JOIN company_alias ca
                ON ca.company_id = c.id
               AND ca.status = 'APPROVED'
            GROUP BY c.id, c.canonical_name, c.normalized_name, c.industry
            HAVING
                similarity(c.normalized_name, ?) > 0.15
                OR word_similarity(?, c.normalized_name) > 0.35
                OR COALESCE(MAX(similarity(ca.normalized_alias, ?)), 0) > 0.25
                OR COALESCE(MAX(word_similarity(?, ca.normalized_alias)), 0) > 0.45
                OR c.normalized_name LIKE ? || '%'
            ORDER BY match_score DESC, c.canonical_name ASC
            LIMIT 10
        """;

        return jdbcTemplate.queryForList(
                sql,
                normalizedQuery, normalizedQuery, normalizedQuery, normalizedQuery,
                normalizedQuery, normalizedQuery, normalizedQuery, normalizedQuery,
                normalizedQuery
        );
    }

    public List<Map<String, Object>> searchRoles(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String normalized = query.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");

        String sql = """
            SELECT
                r.id,
                r.name AS canonical_name,
                r.family AS industry,
                r.level,
                GREATEST(
                    similarity(LOWER(r.name), ?),
                    word_similarity(?, LOWER(r.name))
                ) AS match_score
            FROM role_canonical r
            WHERE
                similarity(LOWER(r.name), ?) > 0.15
                OR word_similarity(?, LOWER(r.name)) > 0.35
                OR LOWER(r.name) LIKE ? || '%'
            ORDER BY match_score DESC, r.level ASC, r.name ASC
            LIMIT 10
        """;

        return jdbcTemplate.queryForList(
                sql,
                normalized, normalized,
                normalized, normalized, normalized
        );
    }
}