package com.gbkhealthcare.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
@Profile("schema-test")
public class AdminBootstrapRunner {

    @Bean
    CommandLineRunner bootstrapAdmin(
            AdminAccountRepository admins,
            PasswordEncoder passwordEncoder,
            @Value("${app.security.bootstrap-admin.enabled:false}") boolean enabled,
            @Value("${ADMIN_BOOTSTRAP_PASSWORD:}") String password) {

        return args -> {
            if (!enabled) {
                return;
            }

            String email = "kadari.venkatesh89@gmail.com";

            if (password == null || password.length() < 12) {
                throw new IllegalStateException(
                        "Admin bootstrap requires a password of at least 12 characters.");
            }

            if (admins.findByEmailIgnoreCase(email).isPresent()) {
                System.out.println("Test Admin already exists; no changes made.");
                return;
            }

            AdminAccount admin = new AdminAccount();
            admin.setEmail(email);
            admin.setPasswordHash(passwordEncoder.encode(password));
            admin.setEnabled(true);

            admins.save(admin);

            System.out.println("Local test Admin account created.");
        };
    }
}