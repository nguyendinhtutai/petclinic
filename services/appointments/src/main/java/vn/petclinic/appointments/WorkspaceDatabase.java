package vn.petclinic.appointments;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.AbstractDataSource;

@Configuration(proxyBeanMethods = false)
class WorkspaceDatabase {
    @Bean(destroyMethod = "close")
    DataSource dataSource(DataSourceProperties properties, Environment environment) {
        var pool = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        pool.setMinimumIdle(1);
        pool.setMaximumPoolSize(4);
        Binder.get(environment).bind("spring.datasource.hikari", Bindable.ofInstance(pool));
        pool.setSchema("public");
        return new ScopedDataSource(pool);
    }

    static final class ScopedDataSource extends AbstractDataSource implements AutoCloseable {
        private final HikariDataSource pool;
        private final Set<String> migrated = ConcurrentHashMap.newKeySet();

        ScopedDataSource(HikariDataSource pool) {
            this.pool = pool;
        }

        @Override
        public Connection getConnection() throws SQLException {
            String workspace = WorkspaceContext.current();
            if (workspace == null) return pool.getConnection();
            String schema = "shop_" + workspace;
            if (!migrated.contains(schema)) migrate(schema);

            var connection = pool.getConnection();
            try {
                connection.setSchema(schema);
                return connection;
            } catch (SQLException error) {
                connection.close();
                throw error;
            }
        }

        private synchronized void migrate(String schema) {
            if (migrated.contains(schema)) return;
            Flyway.configure().dataSource(pool).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration", "classpath:db/workspace")
                    .load().migrate();
            migrated.add(schema);
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            throw new SQLException("Use the configured service credentials");
        }

        @Override
        public void close() {
            pool.close();
        }
    }
}
