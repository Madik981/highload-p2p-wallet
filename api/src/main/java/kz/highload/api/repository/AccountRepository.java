package kz.highload.api.repository;

import java.util.List;
import java.util.Optional;
import kz.highload.api.dto.AccountBalance;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AccountRepository {
    public static final long DEMO_RESERVE = 65;

    private final JdbcClient jdbc;

    public record OwnedAccount(long id, String name) {}

    public List<OwnedAccount> list(long userId) {
        return jdbc.sql("""
                SELECT account_id AS id, name FROM user_accounts WHERE user_id=?
                ORDER BY creation_key IS NOT NULL, account_id
                """).param(userId).query(OwnedAccount.class).list();
    }

    public boolean owns(long userId, long accountId) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM user_accounts WHERE user_id=? AND account_id=?)")
                .params(userId, accountId).query(Boolean.class).single();
    }

    public Optional<OwnedAccount> findByKey(long userId, String key) {
        return jdbc.sql("SELECT account_id AS id, name FROM user_accounts WHERE user_id=? AND creation_key=?")
                .params(userId, key).query(OwnedAccount.class).optional();
    }

    // Caller creates the ownership record and the zero balance in one transaction.
    public OwnedAccount open(long userId, String name, String key) {
        long id = jdbc.sql("INSERT INTO user_accounts (user_id,name,creation_key) VALUES (?,?,?) RETURNING account_id")
                .params(userId, name, key).query(Long.class).single();
        jdbc.sql("INSERT INTO accounts (id,opening_minor,balance_minor) VALUES (?,0,0)").param(id).update();
        return new OwnedAccount(id, name);
    }

    public Optional<AccountBalance> find(long accountId) {
        return jdbc.sql("SELECT id, balance_minor FROM accounts WHERE id = ?")
                .param(accountId).query(AccountBalance.class).optional();
    }

    public List<AccountBalance> lockPair(long sender, long recipient) {
        return jdbc.sql("""
                SELECT id, balance_minor FROM accounts
                WHERE id IN (?, ?) ORDER BY id FOR UPDATE
                """).params(sender, recipient).query(AccountBalance.class).list();
    }

    public void applyDelta(long accountId, long delta) {
        jdbc.sql("UPDATE accounts SET balance_minor = balance_minor + ?, last_entry = last_entry + 1 WHERE id = ?")
                .params(delta, accountId).update();
    }
}
