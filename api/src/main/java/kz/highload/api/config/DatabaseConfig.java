package kz.highload.api.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;

@Configuration
public class DatabaseConfig {
    @Bean
    @Primary
    WalletDataSource leaders(@Value("${wallet.nodes}") String[] nodes,
                             @Value("${wallet.user}") String user,
                             @Value("${wallet.password}") String password) {
        return new WalletDataSource(nodes, user, password, false);
    }

    @Bean
    WalletDataSource followers(@Value("${wallet.history-nodes}") String[] nodes,
                               @Value("${wallet.history-password}") String password) {
        return new WalletDataSource(nodes, "history", password, true);
    }

    @Bean
    @Primary
    JdbcClient walletJdbc(WalletDataSource leaders) {
        return JdbcClient.create(leaders);
    }

    @Bean
    JdbcClient historyJdbc(@Qualifier("followers") WalletDataSource followers) {
        return JdbcClient.create(followers);
    }

    @Bean
    @Primary
    JdbcTransactionManager walletTransactions(WalletDataSource leaders) {
        return new JdbcTransactionManager(leaders);
    }

    @Bean
    JdbcTransactionManager historyTransactions(@Qualifier("followers") WalletDataSource followers) {
        return new JdbcTransactionManager(followers);
    }
}
