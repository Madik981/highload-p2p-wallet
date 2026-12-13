package kz.highload.api.config;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

final class WalletDataSource extends AbstractDataSource implements AutoCloseable {
    private final List<HikariDataSource> pools = new ArrayList<>();
    private final AtomicInteger next = new AtomicInteger();

    WalletDataSource(String[] nodes, String user, String password, boolean history) {
        if (nodes.length != 3) {
            throw new IllegalArgumentException("Expected three database endpoints");
        }
        for (String node : nodes) {
            var pool = new HikariDataSource();
            pool.setJdbcUrl("jdbc:mariadb://" + node + "/wallet?connectTimeout=1500&socketTimeout=10000");
            pool.setUsername(user);
            pool.setPassword(password);
            pool.setMinimumIdle(1);
            pool.setMaximumPoolSize(12);
            pool.setConnectionTimeout(2500);
            pool.setInitializationFailTimeout(-1);
            pool.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
            pool.setReadOnly(history);
            if (!history) {
                pool.setConnectionInitSql("SET SESSION wsrep_sync_wait=1, innodb_lock_wait_timeout=3");
            }
            pools.add(pool);
        }
    }

    @Override
    public Connection getConnection() throws SQLException {
        // Spring binds this single physical connection to the entire transaction.
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request) {
            if (request.getRequest().getAttribute("wallet.leader") instanceof Integer selected) {
                return pools.get(selected - 1).getConnection();
            }
        }
        int start = Math.floorMod(next.getAndIncrement(), pools.size());
        SQLException failure = null;
        for (int i = 0; i < pools.size(); i++) {
            try {
                return pools.get((start + i) % pools.size()).getConnection();
            } catch (SQLException unavailable) {
                failure = unavailable;
            }
        }
        throw failure;
    }

    @Override
    public Connection getConnection(String user, String password) throws SQLException {
        throw new java.sql.SQLFeatureNotSupportedException("Use configured pool credentials");
    }

    @Override
    public void close() {
        pools.forEach(HikariDataSource::close);
    }
}
