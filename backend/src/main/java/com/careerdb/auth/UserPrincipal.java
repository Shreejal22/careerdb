package com.careerdb.auth;

import java.security.Principal;
import java.util.UUID;

public record UserPrincipal(UUID id, String email, String role) implements Principal {
    @Override
    public String getName() {
        return email;
    }
}
