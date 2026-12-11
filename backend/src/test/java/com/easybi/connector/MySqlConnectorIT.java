package com.easybi.connector;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.mysql.MySQLContainer;

/** MySQL 8.4 in a container: the same queries, filters and security as PostgreSQL. */
class MySqlConnectorIT extends MySqlFamilySupport {

    private static MySQLContainer mysql;

    @Override
    synchronized MySQLContainer container() {
        if (mysql == null) {
            mysql = new MySQLContainer("mysql:8.4").withDatabaseName("shop");
            mysql.start();
            load(mysql);
        }
        return mysql;
    }

    @Override
    String flavor() {
        return "MYSQL";
    }

    @AfterAll
    static void stop() {
        if (mysql != null) {
            mysql.stop();
        }
    }

    @Test
    void mysqlConnectionsQueryWithTheSameSecurity() {
        runScenario();
    }
}
