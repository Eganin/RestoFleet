package ru.restofleet.server.data.db

import com.google.common.truth.Truth.assertThat
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import org.junit.Test
import ru.restofleet.server.data.config.DatabaseConfig
import ru.restofleet.server.data.support.Samples
import ru.restofleet.server.data.support.TestDatabase

/**
 * TimescaleDB (ДМ5, план 5.1; реш. 621, 657): гипертаблицы, политики хранения, continuous aggregates `probe_1h`,
 * `telemetry_1h` и перенос данных П миграцией V9.
 */
internal class TimescaleOnPostgresTest : PostgresTest() {

    @Test
    fun `raw time series become hypertables with daily chunks and 30-day retention`() {
        val hypertables = column(
            "SELECT hypertable_name FROM timescaledb_information.hypertables ORDER BY hypertable_name",
        )
        val chunkIntervals = column(
            "SELECT DISTINCT time_interval::text FROM timescaledb_information.dimensions " +
                "WHERE hypertable_name IN ('telemetry', 'probe_results', 'events', 'probe_agg_1m')",
        )

        assertThat(hypertables).containsAtLeast("events", "probe_agg_1m", "probe_results", "telemetry")
        assertThat(chunkIntervals).containsExactly("1 day")
        assertThat(retention()).containsAtLeast(
            "telemetry=30 days", "probe_results=30 days", "events=30 days", "probe_agg_1m=30 days",
        )
    }

    @Test
    fun `hourly aggregates exist with refresh policies and one-year retention`() {
        val aggregates = column(
            "SELECT view_name || ':' || materialized_only FROM timescaledb_information.continuous_aggregates " +
                "ORDER BY view_name",
        )
        val refresh = column(
            "SELECT hypertable_name FROM timescaledb_information.jobs " +
                "WHERE proc_name = 'policy_refresh_continuous_aggregate'",
        )

        assertThat(aggregates).containsExactly("probe_1h:false", "telemetry_1h:false")
        assertThat(refresh).hasSize(2)
        assertThat(retention()).containsAtLeast("probe_1h=1 year", "telemetry_1h=1 year")
    }

    @Test
    fun `probe_1h counts samples, successes and latency histogram per restaurant, target and hour`() {
        val restaurant = givenRestaurant()
        val first = givenDevice(restaurant)
        val second = givenDevice(restaurant)
        val hour = "2026-11-05 10:00:00+00"
        exec(
            "INSERT INTO probe_results (device_id, ts, target, ok, total_ms) VALUES " +
                "('${first.id.value}', '$hour'::timestamptz + interval '1 min', 'api', true, 90), " +
                "('${first.id.value}', '$hour'::timestamptz + interval '2 min', 'api', true, 300), " +
                "('${second.id.value}', '$hour'::timestamptz + interval '3 min', 'api', true, 4000), " +
                "('${second.id.value}', '$hour'::timestamptz + interval '4 min', 'api', false, 10000), " +
                "('${second.id.value}', '$hour'::timestamptz + interval '61 min', 'api', true, 120), " +
                "('${second.id.value}', '$hour'::timestamptz + interval '5 min', 'kds', true, 50)",
        )

        val row = TestDatabase.scalar(
            "SELECT concat_ws(',', samples, ok, sum_ms, max_ms, le_100, le_250, le_500, le_1000, le_2000, le_5000) " +
                "FROM probe_1h WHERE restaurant_id = '${restaurant.id.value}' AND target = 'api' " +
                "AND bucket = '$hour'",
        )

        assertThat(row).isEqualTo("4,3,4390,4000,1,1,2,2,2,3")
        assertThat(
            TestDatabase.scalar("SELECT count(*) FROM probe_1h WHERE restaurant_id = '${restaurant.id.value}'"),
        ).isEqualTo("3")
    }

    @Test
    fun `telemetry_1h keeps average battery and temperature and minimum free space per device and hour`() {
        val device = givenDevice()
        val id = device.id.value
        exec(
            "INSERT INTO telemetry (device_id, ts, seq, battery_level, temp_c, free_mb, payload) VALUES " +
                "('$id', '2026-11-05 10:05:00+00', 1, 80, 30.0, 900, '{}'), " +
                "('$id', '2026-11-05 10:35:00+00', 2, 60, 40.0, 700, '{}')",
        )

        val row = TestDatabase.scalar(
            "SELECT concat_ws(',', samples, round(battery_avg), round(temp_avg::numeric), free_mb_min) " +
                "FROM telemetry_1h WHERE device_id = '$id'",
        )

        assertThat(row).isEqualTo("2,70,35,700")
    }

    @Test
    fun `data written before V9 survives the hypertable conversion`() {
        val name = "rf_upgrade_${Samples.uuid().take(8).replace('-', '_')}"
        exec("CREATE DATABASE $name")
        try {
            upgradeDatabase(name).use { ds ->
                flyway(ds, target = "8").migrate()
                ds.connection.use { c ->
                    c.createStatement().use { st ->
                        st.execute(
                            "INSERT INTO restaurants (id, code, name, city, address, timezone, created_at, " +
                                "updated_at) VALUES ('00000000-0000-0000-0000-000000000001', 'UPG', 'U', 'K', " +
                                "'A', 'Europe/Moscow', now(), now())",
                        )
                        st.execute(
                            "INSERT INTO devices (id, restaurant_id, role, status, created_at) VALUES " +
                                "('d-upg', '00000000-0000-0000-0000-000000000001', 'kitchen', 'provisioned', now())",
                        )
                        st.execute(
                            "INSERT INTO events (device_id, ts, type, payload) VALUES " +
                                "('d-upg', now() - interval '2 days', 'boot', '{}'), ('d-upg', now(), 'boot', '{}')",
                        )
                        st.execute(
                            "INSERT INTO telemetry (device_id, ts, seq, payload) VALUES " +
                                "('d-upg', now() - interval '3 days', 1, '{}'), ('d-upg', now(), 2, '{}')",
                        )
                    }
                    c.commit()
                }

                val applied = flyway(ds).migrate().migrationsExecuted

                assertThat(applied).isEqualTo(MigrationsAndTransactionsTest.MIGRATIONS - 8)
                assertThat(single(ds, "SELECT count(*) FROM events")).isEqualTo("2")
                assertThat(single(ds, "SELECT count(*) FROM telemetry")).isEqualTo("2")
                assertThat(single(ds, "SELECT count(*) FROM timescaledb_information.chunks")).isNotEqualTo("0")
            }
        } finally {
            exec("DROP DATABASE IF EXISTS $name WITH (FORCE)")
        }
    }

    private fun retention(): List<String> = column(
        "SELECT hypertable_name || '=' || (config ->> 'drop_after') FROM timescaledb_information.jobs " +
            "WHERE proc_name = 'policy_retention'",
    )

    private fun column(sql: String): List<String> = TestDatabase.dataSource.connection.use { c ->
        c.createStatement().use { st ->
            st.executeQuery(sql).use { rs -> buildList { while (rs.next()) add(rs.getString(1)) } }
        }.also { c.rollback() }
    }

    private fun exec(sql: String) = TestDatabase.dataSource.connection.use { c ->
        val auto = c.autoCommit
        c.autoCommit = true
        try {
            c.createStatement().use { it.execute(sql) }
        } finally {
            c.autoCommit = auto
        }
    }

    private fun upgradeDatabase(name: String): HikariDataSource {
        val base = TestDatabase.config
        val url = base.jdbcUrl.replace(Regex("/restofleet(\\?|$)"), "/$name$1")
        return DataSources.hikari(DatabaseConfig(url, base.user, base.password, maxPoolSize = 2))
    }

    private fun flyway(ds: HikariDataSource, target: String? = null) = Flyway.configure()
        .dataSource(ds)
        .locations("classpath:db/migration")
        .apply { if (target != null) target(target) }
        .load()

    private fun single(ds: HikariDataSource, sql: String): String? = ds.connection.use { c ->
        c.createStatement().use { st -> st.executeQuery(sql).use { rs -> if (rs.next()) rs.getString(1) else null } }
    }
}
