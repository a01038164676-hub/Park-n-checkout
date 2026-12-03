package com.pnc.config;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 이전 버전에서 만들어진 DB 를 새 코드와 호환되게 맞춥니다. (서버 시작 시 1회, 이미 맞으면 아무것도 하지 않음)
 *
 * - Hibernate 6 은 enum 컬럼을 DB 의 ENUM 타입으로 만들 수 있는데, 그러면 차종(경차/소형/중형/대형/기타)을
 *   추가했을 때 기존 DB 에 새 값을 저장하지 못합니다. car_type 컬럼이 ENUM 이면 VARCHAR(10) 으로 바꿉니다.
 * - 실패해도 서버는 계속 실행됩니다(경고 로그만 남김).
 */
@Component
@Order(0)
public class SchemaCompatibilityRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaCompatibilityRunner.class);

    private static final List<String[]> ENUM_COLUMNS = List.of(
            new String[]{"users", "car_type"},
            new String[]{"guest", "car_type"},
            new String[]{"reservation", "car_type"});

    private final DataSource dataSource;

    public SchemaCompatibilityRunner(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        try (Connection c = dataSource.getConnection()) {
            DatabaseMetaData md = c.getMetaData();
            String product = String.valueOf(md.getDatabaseProductName()).toLowerCase(Locale.ROOT);
            for (String[] tc : ENUM_COLUMNS) {
                fixColumn(c, md, product, tc[0], tc[1]);
            }
        } catch (Exception e) {
            log.warn("[DB 호환성 점검] 건너뜀: {}", e.getMessage());
        }
    }

    private void fixColumn(Connection c, DatabaseMetaData md, String product, String table, String column) {
        try {
            String typeName = null;
            boolean nullable = true;
            for (String t : new String[]{table, table.toUpperCase(Locale.ROOT)}) {
                for (String col : new String[]{column, column.toUpperCase(Locale.ROOT)}) {
                    try (ResultSet rs = md.getColumns(c.getCatalog(), null, t, col)) {
                        if (rs.next()) {
                            typeName = rs.getString("TYPE_NAME");
                            nullable = rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls;
                        }
                    }
                    if (typeName != null) break;
                }
                if (typeName != null) break;
            }
            if (typeName == null || !typeName.toUpperCase(Locale.ROOT).contains("ENUM")) return;

            String sql;
            if (product.contains("mysql") || product.contains("mariadb")) {
                sql = "ALTER TABLE " + table + " MODIFY COLUMN " + column + " VARCHAR(10) " + (nullable ? "NULL" : "NOT NULL");
            } else {
                sql = "ALTER TABLE " + table + " ALTER COLUMN " + column + " SET DATA TYPE VARCHAR(10)";
            }
            try (Statement st = c.createStatement()) {
                st.execute(sql);
            }
            log.info("[DB 호환성 점검] {}.{} 컬럼을 ENUM -> VARCHAR(10) 으로 변경했습니다.", table, column);
        } catch (Exception e) {
            log.warn("[DB 호환성 점검] {}.{} 변경 실패 (기능에는 영향이 없을 수 있음): {}", table, column, e.getMessage());
        }
    }
}
