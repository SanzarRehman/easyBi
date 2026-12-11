package com.easybi.connector;

import com.easybi.ConnectionTestSupport;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SQL Server 2022 in a container. The image is x86-64 only and its emulation on Apple Silicon is unreliable, so
 * this runs only with {@code -Deasybi.it.sqlserver=true} (on x86-64 CI). The generated SQL is unit-tested in
 * {@code DialectSqlTest} on every build.
 */
@EnabledIfSystemProperty(named = "easybi.it.sqlserver", matches = "true")
class SqlServerConnectorIT extends ConnectionTestSupport {

    private static MSSQLServerContainer mssql;

    static final String FIXTURE = """
            create schema shop;
            """;
    static final String TABLES = """
            create table shop.customer (cust_id int primary key, cust_name nvarchar(50), region nvarchar(10),
                email nvarchar(100), vip bit);
            create table shop.orders (order_id int primary key,
                customer_ref int constraint fk_orders_customer references shop.customer (cust_id),
                order_date date, amount decimal(10, 2), note nvarchar(50));
            insert into shop.customer values (1, 'Ann', 'NORTH', 'ann@example.com', 1),
                (2, 'Bob', 'SOUTH', 'bob@example.org', 0), (3, 'Cid', 'NORTH', null, 0);
            insert into shop.orders values (1, 1, '2024-01-15', 100.00, 'rush'), (2, 1, '2024-02-10', 50.00, null),
                (3, 2, '2024-01-20', 70.00, '50% off'), (4, 3, '2024-02-05', 30.00, 'gift_wrap');
            """;

    private static synchronized MSSQLServerContainer container() {
        if (mssql == null) {
            mssql = new MSSQLServerContainer("mcr.microsoft.com/mssql/server:2022-latest").acceptLicense();
            mssql.start();
            execute(mssql.getJdbcUrl(), "create database shopdb");
            String url = mssql.getJdbcUrl() + ";databaseName=shopdb";
            execute(url, FIXTURE);
            execute(url, TABLES);
        }
        return mssql;
    }

    private static void execute(String url, String sql) {
        try (Connection c = DriverManager.getConnection(url, mssql.getUsername(), mssql.getPassword());
             Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void stop() {
        if (mssql != null) {
            mssql.stop();
        }
    }

    @Test
    void sqlServerConnectionsQueryWithTheSameSecurity() {
        MSSQLServerContainer db = container();
        Map<String, Object> config = new HashMap<>(Map.of("host", db.getHost(), "port", db.getMappedPort(1433),
                "database", "shopdb", "username", db.getUsername(), "encrypt", "false",
                "trustServerCertificate", true));
        JsonNode created = createConnection("SQLSERVER", unique("Mssql"), config,
                Map.of("password", db.getPassword()));
        long id = created.get("id").asLong();
        JsonNode test = body(post(admin, "/api/connections/" + id + "/test", Map.of()), 200);
        assertThat(test.get("ok").asBoolean()).as(test.toString()).isTrue();
        securedQueriesWorkOn(created.get("key").asString(), "shop");
        customSqlTablesWorkOn(id, created.get("key").asString(), "shop", """
                select o.order_id, c.[region], o.amount -- orders with the customer's region
                from shop.orders o join shop.customer c on c.cust_id = o.customer_ref""");
        copiesWorkOn(id, created.get("key").asString(), "shop");
    }
}
