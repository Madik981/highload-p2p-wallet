package kz.highload.api.service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import kz.highload.api.dto.Credentials;
import kz.highload.api.dto.Profile;
import kz.highload.api.repository.AccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class AuthService {
    private final JdbcClient jdbc;
    private final AccountRepository accounts;
    private final TransactionTemplate transaction;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final String dummy = encoder.encode("unused");

    public Profile register(Credentials input) {
        String login = input.login().toLowerCase(Locale.ROOT);
        String hash = encoder.encode(password(input));
        try {
            return transaction.execute(status -> {
                long id = jdbc.sql("""
                        INSERT INTO wallet_users (login,password_hash) VALUES (?,?) RETURNING user_id
                        """).params(login, hash).query(Long.class).single();
                return new Profile(id, accounts.open(id, "Основной", null).id(), login);
            });
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Login already taken");
        } catch (TransientDataAccessException e) {
            // A concurrent registration can lose certification on another Galera leader.
            if (find(login) != null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Login already taken");
            }
            throw e;
        }
    }

    public Profile login(Credentials input) {
        User user = find(input.login().toLowerCase(Locale.ROOT));
        if (!encoder.matches(password(input), user == null ? dummy : user.passwordHash()) || user == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid login or password");
        }
        return new Profile(user.userId(), user.accountId(), user.login());
    }

    private record User(long userId, long accountId, String login, String passwordHash) {}

    private User find(String login) {
        return jdbc.sql("""
                SELECT u.user_id,a.account_id,u.login,u.password_hash FROM wallet_users u
                JOIN user_accounts a ON a.user_id=u.user_id AND a.creation_key IS NULL WHERE login=?
                """)
                .param(login).query(User.class).optional().orElse(null);
    }

    private String password(Credentials input) {
        if (input.password().isBlank() || input.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Invalid password");
        }
        return input.password();
    }
}
