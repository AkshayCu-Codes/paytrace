package io.github.akshaycu.paytrace;

import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Each account is one shop. Its ID is the merchant ID in the ledger. */
@Repository
public class AccountRepository {

    record Login(String id, String passwordHash) {}

    private final JdbcClient jdbc;

    AccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns nothing if the email already has an account. */
    Optional<String> create(String email, String passwordHash) {
        String id = UUID.randomUUID().toString();
        try {
            jdbc.sql("INSERT INTO account (id, email, password_hash) VALUES (?, ?, ?)").params(id, email, passwordHash).update();
            return Optional.of(id);
        } catch (DuplicateKeyException e) {
            return Optional.empty();
        }
    }

    /** An account without a login, for trying the sample. It is deleted after a day. */
    String createDemo() {
        String id = UUID.randomUUID().toString();
        jdbc.sql("INSERT INTO account (id) VALUES (?)").param(id).update();
        return id;
    }

    Optional<Login> findLogin(String email) {
        return jdbc.sql("SELECT id, password_hash FROM account WHERE email = ?").param(email)
                .query((rs, row) -> new Login(rs.getString(1), rs.getString(2))).optional();
    }

    Optional<String> emailOf(String id) {
        return jdbc.sql("SELECT email FROM account WHERE id = ? AND email IS NOT NULL").param(id).query(String.class).optional();
    }

    /** Deletes the shop's records with it, and signs it out on every device. */
    @Transactional
    void delete(String id) {
        jdbc.sql("DELETE FROM account WHERE id = ?").param(id).update();
        jdbc.sql("DELETE FROM spring_session WHERE principal_name = ?").param(id).update();
    }

    @Scheduled(fixedDelayString = "PT1H")
    void deleteOldDemos() {
        jdbc.sql("DELETE FROM account WHERE email IS NULL AND created_at < now() - INTERVAL '1 day'").update();
    }
}
