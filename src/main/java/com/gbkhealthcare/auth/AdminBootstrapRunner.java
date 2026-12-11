
package com.gbkhealthcare.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
@Profile("prod")
public class AdminBootstrapRunner implements ApplicationRunner {

    private final AdminAccountRepository admins;
    private final PasswordEncoder passwordEncoder;
    private final boolean enabled;
    private final String email;
    private final String password;

    public AdminBootstrapRunner(
            AdminAccountRepository admins,
            PasswordEncoder passwordEncoder,
            @Value("${app.security.bootstrap-admin.enabled:false}") boolean enabled,
            @Value("${ADMIN_BOOTSTRAP_EMAIL:}") String email,
            @Value("${ADMIN_BOOTSTRAP_PASSWORD:}") String password) {

        this.admins = admins;
        this.passwordEncoder = passwordEncoder;
        this.enabled = enabled;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {

        if (!enabled) {
            return;
        }

        if (email == null || email.isBlank()
                || email.trim().length() > 160
                || password == null
                || password.length() < 12
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException(
                    "Invalid Admin bootstrap configuration.");
        }

        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);

        if (admins.findByEmailIgnoreCase(normalizedEmail).isPresent()) {
            System.out.println(
                    "Admin bootstrap: account already exists; no changes made.");
            return;
        }

        AdminAccount admin = new AdminAccount();
        admin.setEmail(normalizedEmail);
        admin.setPasswordHash(passwordEncoder.encode(password));
        admin.setEnabled(true);

        try {
            admins.saveAndFlush(admin);
            System.out.println(
                    "Initial Admin account created successfully.");
        } catch (DataIntegrityViolationException ex) {
            System.out.println(
                    "Admin bootstrap: account already exists; no changes made.");
        }
    }
}
