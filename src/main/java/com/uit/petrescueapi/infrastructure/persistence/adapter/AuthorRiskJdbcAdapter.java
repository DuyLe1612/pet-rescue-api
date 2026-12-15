package com.uit.petrescueapi.infrastructure.persistence.adapter;

import com.uit.petrescueapi.application.port.out.AuthorRiskPort;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The author's account age, email check, finished rescues/adoptions and centre membership, in one query. */
@Component
@RequiredArgsConstructor
public class AuthorRiskJdbcAdapter implements AuthorRiskPort {

    private final NamedParameterJdbcTemplate jdbc;

    @Override
    public AuthorFacts facts(UUID userId) {
        List<AuthorFacts> rows = jdbc.query("""
                SELECT u.created_at,
                       u.email_verified,
                       (EXISTS (SELECT 1 FROM rescue_case_completions c
                                WHERE c.created_by = u.user_id AND c.status = 'APPROVED' AND c.is_deleted = FALSE)
                        OR EXISTS (SELECT 1 FROM rescue_cases r
                                   WHERE r.reported_by = u.user_id AND r.status IN ('RESCUED', 'CLOSED') AND r.is_deleted = FALSE)
                        OR EXISTS (SELECT 1 FROM adoption_applications a
                                   WHERE a.applicant_id = u.user_id AND a.status = 'COMPLETED' AND a.is_deleted = FALSE)
                       ) AS track_record,
                       EXISTS (SELECT 1 FROM organization_members om
                               JOIN organizations o ON o.organization_id = om.organization_id
                               WHERE om.user_id = u.user_id AND om.status = 'ACTIVE' AND om.is_deleted = FALSE AND o.status = 'ACTIVE'
                      ) AS trusted
                FROM users u
                WHERE u.user_id = :id
                """, Map.of("id", userId), (rs, i) -> new AuthorFacts(
                rs.getTimestamp("created_at") == null ? null : rs.getTimestamp("created_at").toLocalDateTime(),
                rs.getBoolean("email_verified"),
                rs.getBoolean("track_record"),
                rs.getBoolean("trusted")));
        return rows.isEmpty() ? AuthorFacts.UNKNOWN : rows.get(0);
    }
}
