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
    private final JdbcClient jdbc;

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
