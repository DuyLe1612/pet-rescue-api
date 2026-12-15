package com.uit.petrescueapi.infrastructure.persistence.adapter;

import com.uit.petrescueapi.application.port.out.ViewerProvincePort;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ViewerProvinceJdbcAdapter implements ViewerProvincePort {

    private final NamedParameterJdbcTemplate jdbc;

    @Override
    public Optional<String> province(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return jdbc.queryForList("SELECT province_name FROM users WHERE user_id = :id AND is_deleted = FALSE",
                        Map.of("id", userId), String.class)
                .stream().filter(p -> p != null && !p.isBlank()).findFirst();
    }
}
