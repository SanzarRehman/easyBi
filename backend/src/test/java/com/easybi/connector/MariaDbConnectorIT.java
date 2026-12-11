package com.easybi.connector;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/** MariaDB 11 through the MySQL connector (server flavor MARIADB). */
class MariaDbConnectorIT extends MySqlFamilySupport {

    private static MySQLContainer mariadb;

    @Override
    synchronized MySQLContainer container() {
        if (mariadb == null) {
            mariadb = new MySQLContainer(DockerImageName.parse("mariadb:11").asCompatibleSubstituteFor("mysql"))
                    .withDatabaseName("shop");
            mariadb.start();
            load(mariadb);
        }
        return mariadb;
    }

    @Override
    String flavor() {
        return "MARIADB";
    }

    @AfterAll
    static void stop() {
        if (mariadb != null) {
            mariadb.stop();
        }
    }

    @Test
    void mariaDbConnectionsQueryWithTheSameSecurity() {
        runScenario();
    }
}
