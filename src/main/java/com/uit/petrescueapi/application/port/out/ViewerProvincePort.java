package com.uit.petrescueapi.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** The province on a user's profile, as written there (the caller resolves it to the catalogue name). */
public interface ViewerProvincePort {

    Optional<String> province(UUID userId);
}
