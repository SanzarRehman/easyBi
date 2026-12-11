package com.easybi.connector;

import com.easybi.ConnectionTestSupport;
import com.easybi.connection.SourceRegistry;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The live-database scenario on MySQL and MariaDB (database {@code shop}). */
abstract class MySqlFamilySupport extends ConnectionTestSupport {

    static final String FIXTURE = """
            create table customer (cust_id int primary key, cust_name varchar(50), region varchar(10),
                email varchar(100), vip tinyint(1)) comment 'Customers';
            create table orders (order_id int primary key, customer_ref int, order_date date,
                amount decimal(10, 2), note varchar(50), created_at datetime,
                constraint fk_orders_customer foreign key (customer_ref) references customer (cust_id));
            create view big_orders as select * from orders where amount > 60;
            insert into customer values (1, 'Ann', 'NORTH', 'ann@example.com', 1),
                (2, 'Bob', 'SOUTH', 'bob@example.org', 0), (3, 'Cid', 'NORTH', null, 0);
            insert into orders values (1, 1, '2024-01-15', 100.00, 'rush', '2024-01-15 10:00:00'),
                (2, 1, '2024-02-10', 50.00, null, null), (3, 2, '2024-01-20', 70.00, '50% off', null),
                (4, 3, '2024-02-05', 30.00, 'gift_wrap', null);
            """;

    @Autowired
    SourceRegistry sources;

    static void load(MySQLContainer container) {
        try (Connection c = DriverManager.getConnection(container.getJdbcUrl() + "?allowMultiQueries=true",
                container.getUsername(), container.getPassword()); Statement s = c.createStatement()) {
            s.execute(FIXTURE);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    abstract MySQLContainer container();

    abstract String flavor();

    void runScenario() {
        MySQLContainer db = container();
        Map<String, Object> config = new HashMap<>(Map.of("serverFlavor", flavor(), "host", db.getHost(),
                "port", db.getMappedPort(3306), "database", "shop", "username", db.getUsername(),
                "sslMode", "DISABLED", "allowPublicKeyRetrieval", true));
        JsonNode created = createConnection("MYSQL", unique(flavor()), config, Map.of("password", db.getPassword()));
        long id = created.get("id").asLong();
        String key = created.get("key").asString();

        JsonNode test = body(post(admin, "/api/connections/" + id + "/test", Map.of()), 200);
        assertThat(test.get("ok").asBoolean()).as(test.toString()).isTrue();
        assertThat(test.get("serverVersion").asString()).isNotBlank();

        securedQueriesWorkOn(key, "shop");
        analyticQueriesWorkOn(key, "shop");
        customSqlTablesWorkOn(id, key, "shop", """
                # orders with the customer's region
                select o.order_id, c.`region`, o.amount
                from orders o join customer c on c.cust_id = o.customer_ref -- trailing comment""");
        copiesWorkOn(id, key, "shop");

        long orders = tableOf(key, "shop", "orders");
        JsonNode table = body(get(admin, "/api/catalog/tables/" + orders), 200);
        assertThat(table.toString()).contains("fk_orders_customer").contains("PRIMARY_KEY");
        assertThat(body(get(admin, "/api/catalog/tables/" + tableOf(key, "shop", "customer")), 200)
                .get("table").get("comment").asString()).isEqualTo("Customers");
        assertThat(tableOf(key, "shop", "big_orders")).isPositive();
        assertThat(body(get(admin, "/api/connections/" + id), 200).get("tableCount").asLong()).isEqualTo(3);

        assertThatThrownBy(() -> sources.forKey(key).jdbc().sql("insert into customer values "
                + "(9, 'x', 'x', null, 0)").update()).as("the pool is read-only")
                .isInstanceOf(DataAccessException.class);

        Map<String, Object> wrong = new HashMap<>(Map.of("type", "MYSQL", "config", config,
                "secrets", Map.of("password", "not-the-password")));
        JsonNode refused = body(post(admin, "/api/connections/test", wrong), 200);
        assertThat(refused.get("ok").asBoolean()).isFalse();
        assertThat(refused.toString()).doesNotContain("not-the-password");
        assertThat(List.of(key)).isNotEmpty();
    }
}
