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
            "SELECT hypertable_name || '=' || time_interval::text FROM timescaledb_information.dimensions " +
                "WHERE hypertable_name IN ('telemetry', 'probe_results', 'events', 'probe_agg_1m')",
        )

        assertThat(hypertables).containsAtLeast("events", "probe_agg_1m", "probe_results", "telemetry")
        // V11 (реш. 764): сырые ряды 10 000 устройств — часовые чанки (≈ 1,7 ГиБ/ч), чтобы сжимать их через 2 ч
        assertThat(chunkIntervals).containsExactly(
            "telemetry=01:00:00", "probe_results=01:00:00", "events=1 day", "probe_agg_1m=1 day",
        )
        assertThat(retention()).containsAtLeast(
            "telemetry=30 days", "probe_results=30 days", "events=30 days", "probe_agg_1m=30 days",
        )
    }

    @Test
    fun `raw series and hourly aggregates are compressed by policy, segmented by device or restaurant`() {
        // ДМ18, KD-4 (реш. 721, 764): без сжатия ≈ 41 ГиБ/сутки при 10 000 устройств
        val settings = column(
            "SELECT hypertable_name || ':' || string_agg(attname, ',' ORDER BY segmentby_column_index) " +
                "FROM timescaledb_information.compression_settings WHERE segmentby_column_index IS NOT NULL " +
                "GROUP BY hypertable_name",
        )
        val policies = column(
            "SELECT coalesce(ca.view_name, j.hypertable_name) || '=' || (j.config ->> 'compress_after') " +
                "FROM timescaledb_information.jobs j LEFT JOIN timescaledb_information.continuous_aggregates ca " +
                "ON ca.materialization_hypertable_name = j.hypertable_name WHERE j.proc_name = 'policy_compression'",
        )

        assertThat(settings).containsAtLeast(
            "telemetry:device_id", "probe_results:device_id", "events:device_id", "probe_agg_1m:restaurant_id,target",
        )
        assertThat(policies).containsExactly(
            "telemetry=02:00:00", "probe_results=02:00:00", "events=1 day", "probe_agg_1m=2 days",
            "probe_1h=30 days", "telemetry_1h=30 days",
        )
        // Хранение 30 сут сырых и 1 год агрегатов — на месте
        assertThat(retention()).containsAtLeast("telemetry=30 days", "probe_results=30 days", "telemetry_1h=1 year")
    }

    @Test
    fun `late telemetry lands in an already compressed chunk and a resent duplicate is still ignored`() {
        // Досылка буфера агента (до ≈ 3,5 сут): вставка в сжатый чанк с ON CONFLICT DO NOTHING, как у ingest
        val device = givenDevice()
        val id = device.id.value
        val first = "('$id', date_trunc('hour', now()) - interval '3 days', 1, '{}')"
        val second = "('$id', date_trunc('hour', now()) - interval '3 days' + interval '1 min', 2, '{}')"
        fun insert(rows: String) =
            exec("INSERT INTO telemetry (device_id, ts, seq, payload) VALUES $rows ON CONFLICT DO NOTHING")
        insert(first)
        exec(
            "SELECT compress_chunk(c, if_not_compressed => true) FROM show_chunks('telemetry', " +
                "older_than => now() - interval '2 days', newer_than => now() - interval '4 days') c",
        )

        insert("$first, $second")

        assertThat(TestDatabase.scalar("SELECT count(*) FROM telemetry WHERE device_id = '$id'")).isEqualTo("2")
        assertThat(
            TestDatabase.scalar(
                "SELECT count(*) FROM timescaledb_information.chunks WHERE hypertable_name = 'telemetry' " +
                    "AND is_compressed",
            ),
        ).isNotEqualTo("0")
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

    @Test
    fun `history older than the refresh window is materialized by the migration and survives the policy`() {
        // RV-20 (реш. 771): агрегаты WITH NO DATA и окно политики 7 сут — без начального refresh история старше 7 сут
        // в probe_1h/telemetry_1h не попала бы никогда (после первого прогона политики отметка уходит к now − 1 ч)
        val name = "rf_backfill_${Samples.uuid().take(8).replace('-', '_')}"
        exec("CREATE DATABASE $name")
        try {
            upgradeDatabase(name).use { ds ->
                flyway(ds, target = "8").migrate()
                ds.connection.use { c ->
                    c.createStatement().use { st ->
                        st.execute(
                            "INSERT INTO restaurants (id, code, name, city, address, timezone, created_at, " +
                                "updated_at) VALUES ('00000000-0000-0000-0000-000000000002', 'OLD', 'O', 'K', " +
                                "'A', 'Europe/Moscow', now(), now())",
                        )
                        st.execute(
                            "INSERT INTO devices (id, restaurant_id, role, status, created_at) VALUES " +
                                "('d-old', '00000000-0000-0000-0000-000000000002', 'kitchen', 'online', now())",
                        )
                        st.execute(
                            "INSERT INTO probe_results (device_id, ts, target, ok, total_ms) VALUES " +
                                "('d-old', date_trunc('hour', now()) - interval '10 days', 'api', true, 80)",
                        )
                        st.execute(
                            "INSERT INTO telemetry (device_id, ts, seq, battery_level, payload) VALUES " +
                                "('d-old', date_trunc('hour', now()) - interval '10 days', 1, 50, '{}')",
                        )
                    }
                    c.commit()
                }

                flyway(ds).migrate()
                ds.connection.use { c ->
                    c.autoCommit = true
                    c.createStatement().use { st ->
                        // как первый прогон политик: окно [now − 7 сут, now − 1 ч]
                        st.execute(
                            "CALL refresh_continuous_aggregate('probe_1h', now() - interval '7 days', " +
                                "now() - interval '1 hour')",
                        )
                        st.execute(
                            "CALL refresh_continuous_aggregate('telemetry_1h', now() - interval '7 days', " +
                                "now() - interval '1 hour')",
                        )
                    }
                }

                val old = "date_trunc('hour', now()) - interval '10 days'"
                assertThat(single(ds, "SELECT samples FROM probe_1h WHERE bucket = $old")).isEqualTo("1")
                assertThat(single(ds, "SELECT samples FROM telemetry_1h WHERE bucket = $old")).isEqualTo("1")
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
