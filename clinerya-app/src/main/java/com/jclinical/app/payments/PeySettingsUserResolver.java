package com.jclinical.app.payments;

import com.jclinical.payments.infra.adapters.in.web.PeySettingsController.ActingUserResolver;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.UUID;

/** Resuelve al usuario de la sesión a través del puerto de Users. */
@Component
public class PeySettingsUserResolver implements ActingUserResolver {

    private final UserRepositoryPort users;

    /** Recibe el directorio público de usuarios. */
    public PeySettingsUserResolver(UserRepositoryPort users) {
        this.users = users;
    }

    @Override
    public UUID resolve(Principal principal) {
        if (principal == null) {
            return null;
        }
        return users.findByEmail(principal.getName()).map(User::getId).orElse(null);
    }
}
